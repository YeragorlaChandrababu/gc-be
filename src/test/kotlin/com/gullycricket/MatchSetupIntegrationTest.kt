package com.gullycricket

import com.gullycricket.competition.*
import com.gullycricket.cricket.*
import com.gullycricket.scoring.*
import com.gullycricket.identity.AuthService
import com.gullycricket.identity.SessionPrincipal
import com.gullycricket.identity.Tokens
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.TextMessage
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.server.ResponseStatusException
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Instant
import java.util.UUID

@Testcontainers
@SpringBootTest(properties=["spring.datasource.password=test-only"])
class MatchSetupIntegrationTest {
    companion object {
        @Container @ServiceConnection @JvmStatic
        val postgres=PostgreSQLContainer<Nothing>("postgres:17-alpine")
    }
    @Autowired lateinit var db:JdbcTemplate
    @Autowired lateinit var auth:AuthService
    @Autowired lateinit var cricket:CricketService
    @Autowired lateinit var changes:ClubSync
    @Autowired lateinit var matches:MatchService
    @Autowired lateinit var scoring:ScoringService
    @Autowired lateinit var sync:SyncService
    @Autowired lateinit var profiles:com.gullycricket.platform.ProfileService
    @Autowired lateinit var awards:com.gullycricket.statistics.AwardService
    @Autowired lateinit var publicScores:PublicScores
    private fun account():SessionPrincipal {
        val name="u_"+UUID.randomUUID().toString().replace("-","")
        auth.register(name,"$name@example.test","Test Player","test-passphrase-12345")
        val user=requireNotNull(db.queryForObject("SELECT id FROM users WHERE username=?",UUID::class.java,name))
        val token=Tokens.generate()
        db.update("INSERT INTO account_tokens(id,user_id,purpose,token_hash,expires_at) VALUES (?,?,'EMAIL_VERIFICATION',?,now()+interval '1 hour')",UUID.randomUUID(),user,Tokens.hash(token))
        assertTrue(auth.verify(token))
        return requireNotNull(auth.authenticate(requireNotNull(auth.login(name,"test-passphrase-12345",null)).accessToken))
    }
    private fun join(org:UUID,owner:SessionPrincipal,member:SessionPrincipal) {
        val id=cricket.invite(org,owner,InvitationInput(member.userId)).id
        cricket.decideInvitation(id,member,DecisionInput(true))
    }
    private fun denied(status:HttpStatus,action:()->Unit) {
        assertEquals(status,assertThrows(ResponseStatusException::class.java){action()}.statusCode)
    }
    @Test fun schedulingLineupsAndToss() {
        val owner=account();val coach=account();val outsider=account()
        assertEquals(0,profiles.get(owner).matchSharingDefault)
        profiles.sharing(owner,com.gullycricket.platform.MatchSharingUpdate(2))
        assertEquals(2,profiles.get(owner).matchSharingDefault)
        assertEquals(0,profiles.get(outsider).matchSharingDefault)
        denied(HttpStatus.BAD_REQUEST){profiles.sharing(owner,com.gullycricket.platform.MatchSharingUpdate(3))}
        val org=cricket.createOrganization(owner,OrganizationInput("Club",OrganizationKind.CLUB)).id
        join(org,owner,coach)
        val home=cricket.createTeam(org,owner,TeamInput("Home")).id
        val away=cricket.createTeam(org,owner,TeamInput("Away")).id
        val venue=cricket.createVenue(org,owner,VenueInput("Ground")).id
        fun roster(team:UUID):List<UUID> = (1..3).map {
            val id=cricket.createPlayer(org,owner,PlayerInput("Player $it")).id
            cricket.addRoster(org,team,owner,RosterInput(id,it));id
        }
        val h=roster(home);val a=roster(away)
        denied(HttpStatus.FORBIDDEN){matches.createSquad(org,home,coach,SquadInput("Season"))}
        matches.grantRole(org,home,owner,TeamRoleInput(coach.userId,TeamRole.COACH))
        val squad=matches.createSquad(org,home,coach,SquadInput("Season","2027")).id
        denied(HttpStatus.FORBIDDEN){matches.createSquad(org,away,coach,SquadInput("Season"))}
        denied(HttpStatus.CONFLICT){matches.replaceSquad(org,home,squad,coach,SquadPlayers(a))}
        matches.replaceSquad(org,home,squad,coach,SquadPlayers(h))
        val start=Instant.parse("2027-01-01T09:00:00Z")
        val b=MatchInput(home,away,venue,homeSquadId=squad,format=MatchFormat.T5,overs=5,teamSize=2,scheduledStart=start,scheduledEnd=start.plusSeconds(3600))
        for((format,overs) in listOf(MatchFormat.T20 to 20,MatchFormat.ODI to 50)){
            denied(HttpStatus.BAD_REQUEST){matches.schedule(org,owner,b.copy(format=format,overs=overs,teamSize=4))}
        }
        val id=matches.schedule(org,owner,b).id
        denied(HttpStatus.CONFLICT){matches.schedule(org,owner,b)}
        denied(HttpStatus.NOT_FOUND){matches.details(org,id,outsider)}
        denied(HttpStatus.CONFLICT){matches.ready(org,id,owner)}
        denied(HttpStatus.CONFLICT){matches.toss(org,id,owner,TossInput(home,TossDecision.BAT))}
        denied(HttpStatus.BAD_REQUEST){matches.lineup(org,id,home,coach,LineupInput(listOf(h[0],h[0]),emptyList(),h[0]))}
        val mapper=com.fasterxml.jackson.databind.ObjectMapper()
        val lineup=ClubChange(UUID.randomUUID(),"lineup",mapper.valueToTree(LineupInput(h.take(2),listOf(h[2]),h[0],h[1])),id,home,mapper.createArrayNode())
        denied(HttpStatus.FORBIDDEN){changes.applyChange(org,coach,lineup.copy(team=away))}
        changes.applyChange(org,coach,lineup)
        val revision=matches.details(org,id,owner)["revision"]
        changes.applyChange(org,coach,lineup)
        assertEquals(revision,matches.details(org,id,owner)["revision"])
        denied(HttpStatus.CONFLICT){changes.applyChange(org,coach,lineup.copy(commandId=UUID.randomUUID()))}
        val prior=mapper.valueToTree<com.fasterxml.jackson.databind.JsonNode>(matches.lineups(org,id,coach))
        val change=lineup.copy(commandId=UUID.randomUUID(),before=prior,body=mapper.valueToTree(LineupInput(h.take(2),listOf(h[2]),h[1],h[0])))
        denied(HttpStatus.FORBIDDEN){matches.lineup(org,id,away,coach,LineupInput(a.take(2),emptyList(),a[0]))}
        matches.lineup(org,id,away,owner,LineupInput(a.take(2),listOf(a[2]),a[0]))
        changes.applyChange(org,coach,change)
        assertEquals(h[1],matches.lineups(org,id,coach).single{it["team_id"]==home && it["captain"]==true}["player_id"])
        denied(HttpStatus.CONFLICT){matches.ready(org,id,owner)}
        matches.assignOfficial(org,id,owner,OfficialInput(owner.userId,OfficialRole.SCORER))
        matches.assignOfficial(org,id,owner,OfficialInput(coach.userId,OfficialRole.UMPIRE))
        matches.ready(org,id,owner)
        denied(HttpStatus.CONFLICT){matches.lineup(org,id,home,coach,LineupInput(h.take(2),emptyList(),h[0]))}
        matches.toss(org,id,coach,TossInput(home,TossDecision.FIELD))
        assertEquals("TOSS_COMPLETED",matches.details(org,id,owner)["status"])
        assertEquals("FIELD",matches.details(org,id,owner)["toss_decision"])
        assertEquals(6,matches.lineups(org,id,owner).size)
        matches.cancel(org,id,owner,CancelInput("Weather"))
        assertEquals("CANCELLED",matches.details(org,id,owner)["status"])
        denied(HttpStatus.BAD_REQUEST){matches.schedule(org,owner,b.copy(publicPlayerNames=true))}
        val published=matches.schedule(org,owner,b.copy(publishMatch=true,publicPlayerNames=true)).id
        assertTrue(publicScores.scorecard(published).match.publicPlayerNames)
        val previous=(matches.details(org,published,owner)["revision"] as Number).toLong()
        val longer=b.copy(format=MatchFormat.CUSTOM,overs=7)
        matches.editMatch(org,published,owner,previous,longer)
        assertEquals(7,matches.details(org,published,owner)["overs"])
        assertTrue(publicScores.scorecard(published).match.publicPlayerNames)
        denied(HttpStatus.CONFLICT){matches.editMatch(org,published,owner,previous,b)}
    }
    @Test fun scoringJournalRetryUndoAndFinalResult() {
        val owner=account();val scorer=account()
        val org=cricket.createOrganization(owner,OrganizationInput("Scoring Club",OrganizationKind.CLUB)).id
        join(org,owner,scorer)
        val home=cricket.createTeam(org,owner,TeamInput("Home XI")).id
        val away=cricket.createTeam(org,owner,TeamInput("Away XI")).id
        val venue=cricket.createVenue(org,owner,VenueInput("Ground")).id
        fun roster(team:UUID):List<UUID> = (1..2).map {
            val id=cricket.createPlayer(org,owner,PlayerInput("Player $it")).id
            cricket.addRoster(org,team,owner,RosterInput(id,it));id
        }
        val h=roster(home);val a=roster(away)
        val start=Instant.parse("2027-01-02T09:00:00Z")
        val id=matches.schedule(org,owner,MatchInput(home,away,venue,format=MatchFormat.CUSTOM,overs=1,teamSize=2,scheduledStart=start,scheduledEnd=start.plusSeconds(3600))).id
        matches.lineup(org,id,home,owner,LineupInput(h,captainId=h[0]))
        matches.lineup(org,id,away,owner,LineupInput(a,captainId=a[0]))
        matches.assignOfficial(org,id,owner,OfficialInput(scorer.userId,OfficialRole.SCORER))
        matches.ready(org,id,owner)
        matches.toss(org,id,owner,TossInput(home,TossDecision.BAT))
        val rev=scoring.scorecard(org,id,owner).revision
        sync.acquire(org,id,scorer,LeaseRequest(rev))
        denied(HttpStatus.NOT_FOUND){publicScores.scorecard(id)}
        val opening=StartInnings(UUID.randomUUID(),rev,h[0],h[1])
        denied(HttpStatus.FORBIDDEN){scoring.start(org,id,owner,opening)}
        var receipt=scoring.start(org,id,scorer,opening)
        val command=RecordDelivery(UUID.randomUUID(),receipt.acceptedRevision,Delivery(a[0],runs=4,boundary=true))
        receipt=scoring.record(org,id,scorer,command)
        assertEquals(4,receipt.scorecard.innings[0].runs)
        assertEquals(receipt.acceptedRevision,scoring.record(org,id,scorer,command).acceptedRevision)
        denied(HttpStatus.CONFLICT){scoring.record(org,id,scorer,command.copy(eventId=UUID.randomUUID()))}
        denied(HttpStatus.CONFLICT){scoring.record(org,id,scorer,command.copy(delivery=Delivery(a[0])))}
        receipt=scoring.undo(org,id,scorer,UndoDelivery(UUID.randomUUID(),receipt.acceptedRevision,"Incorrect boundary"))
        assertEquals(0,receipt.scorecard.innings[0].runs)
        assertEquals(0,scoring.report(org,id,owner,60).innings[0].deliveryCount)
        denied(HttpStatus.NOT_FOUND){scoring.report(org,id,account(),60)}
        val username=requireNotNull(db.queryForObject("SELECT username FROM users WHERE id=?",String::class.java,scorer.userId))
        val alternate=requireNotNull(auth.authenticate(requireNotNull(auth.login(username,"test-passphrase-12345","Second device")).accessToken))
        denied(HttpStatus.CONFLICT){scoring.record(org,id,alternate,RecordDelivery(UUID.randomUUID(),receipt.acceptedRevision,Delivery(a[0])))}
        val lease=sync.acquire(org,id,alternate,LeaseRequest(receipt.acceptedRevision,1,"Device change"))
        assertEquals(2L,lease.generation)
        denied(HttpStatus.CONFLICT){scoring.record(org,id,scorer,RecordDelivery(UUID.randomUUID(),lease.matchRevision,Delivery(a[0])))}
        val wide=RecordDelivery(UUID.randomUUID(),lease.matchRevision,Delivery(a[0],type=DeliveryType.WIDE,runKind=RunKind.WIDE))
        val commands=listOf(wide)+(0..5).map{index->RecordDelivery(UUID.randomUUID(),lease.matchRevision+index+1,Delivery(a[0],runs=if(index==0)1 else 0))}
        val invalid=commands.take(1)+commands[1].copy(expectedRevision=lease.matchRevision)
        denied(HttpStatus.CONFLICT){sync.batch(org,id,alternate,BatchRequest(invalid))}
        assertEquals(0,scoring.scorecard(org,id,owner).innings[0].runs)
        // A valid first delivery must roll back when a later one is rejected.
        val wrongBowler=commands[1].copy(delivery=commands[1].delivery.copy(bowler=UUID.randomUUID()))
        denied(HttpStatus.BAD_REQUEST){sync.batch(org,id,alternate,BatchRequest(listOf(wide,wrongBowler)))}
        assertEquals(lease.matchRevision,scoring.scorecard(org,id,owner).revision)
        // Simulate losing the response, scoring more balls offline, then resending the entire queue.
        val prefix=sync.batch(org,id,alternate,BatchRequest(commands.take(2)))
        denied(HttpStatus.CONFLICT){sync.batch(org,id,alternate,BatchRequest(commands.take(2).reversed()))}
        val batch=sync.batch(org,id,alternate,BatchRequest(commands))
        assertEquals(prefix.acknowledged,batch.acknowledged.take(2))
        assertEquals(lease.matchRevision+7L,batch.scorecard.revision)
        assertEquals(2,batch.scorecard.innings[0].runs)
        assertEquals(7,batch.acknowledged.size)
        assertEquals(batch.acknowledged,sync.batch(org,id,alternate,BatchRequest(commands)).acknowledged)
        receipt=Receipt(commands.last().eventId,batch.acknowledged.last().acceptedRevision,batch.scorecard)
        assertEquals("INNINGS_BREAK",receipt.scorecard.status)
        receipt=scoring.start(org,id,alternate,StartInnings(UUID.randomUUID(),receipt.acceptedRevision,a[0],a[1]))
        assertEquals(3,receipt.scorecard.innings[1].target)
        receipt=scoring.record(org,id,alternate,RecordDelivery(UUID.randomUUID(),receipt.acceptedRevision,Delivery(h[0],runs=3)))
        assertEquals("AWAITING_RESULT_APPROVAL",receipt.scorecard.status)
        assertEquals(away,receipt.scorecard.result?.winnerTeamId)
        val provisional=matches.matches(org,owner,100,0).first{it["id"]==id}
        assertEquals("Away XI",provisional["winner"])
        assertEquals("2/0 (1.0)",provisional["home_score"])
        assertEquals("3/0 (0.1)",provisional["away_score"])
        assertEquals("WICKETS",provisional["margin_unit"])
        assertEquals(1,provisional["margin"])
        assertTrue(db.queryForList("SELECT 1 FROM match_results WHERE match_id=?",id).isEmpty())
        denied(HttpStatus.FORBIDDEN){scoring.approve(org,id,scorer,ApproveResult(UUID.randomUUID(),receipt.acceptedRevision))}
        receipt=scoring.approve(org,id,owner,ApproveResult(UUID.randomUUID(),receipt.acceptedRevision))
        assertTrue(receipt.scorecard.finalized)
        val eligible=awards.list(org,id,owner,com.gullycricket.statistics.AwardType.PLAYER_OF_MATCH,true)
        assertEquals(4,eligible.size)
        assertTrue(eligible.all{it["matches"].toString()=="1" && it["wickets"]!=null})
        val report=scoring.report(org,id,owner,3)
        assertEquals(receipt.scorecard.revision,report.revision)
        val first=report.innings[0]
        assertEquals(7,first.deliveryCount)
        assertEquals(3,first.recentDeliveries.size)
        assertEquals(5,first.recentDeliveries.first().sequence)
        assertEquals(2,first.overs.single().runs)
        assertEquals(6,first.overs.single().legalBalls)
        assertEquals(7,first.overs.single().deliveries)
        assertEquals(2,first.partnerships.single().runs)
        assertEquals(6,first.partnerships.single().legalBalls)
        assertEquals(3,report.innings[1].runs)
        denied(HttpStatus.BAD_REQUEST){scoring.report(org,id,owner,0)}
        sync.visibility(org,id,owner,VisibilityRequest(true,receipt.acceptedRevision))
        assertEquals(away,report.result?.winnerTeamId)
        assertEquals("Away XI",matches.matches(org,owner,100,0).first{it["id"]==id}["winner"])
        assertEquals("Away XI",publicScores.list(100,0,"RESULTS").first{it.id==id}.result?.winner)
        val listCard=publicScores.list(100,0,"RESULTS").first{it.id==id}
        assertEquals("2/0 (1.0)",listCard.homeScore)
        assertEquals("3/0 (0.1)",listCard.awayScore)
        val publicCard=publicScores.scorecard(id)
        assertEquals(publicCard.match.home,publicCard.match.tossWinner)
        assertEquals("BAT",publicCard.match.tossDecision)
        assertTrue(publicCard.innings.first().batting.keys.all{it.startsWith("Batter ")})
        assertTrue(publicCard.innings.first().bowling.keys.all{it.startsWith("Bowler ")})
        assertEquals(report.revision,report.scorecard?.revision)
        val expanded=publicScores.scorecard(id,true)
        assertEquals(2,expanded.breakdown.size)
        assertEquals(first.deliveryCount,first.overs.sumOf{it.plays.size})
        assertTrue(expanded.breakdown.toString().contains("striker=Batter "))
        assertTrue(expanded.breakdown.toString().contains("bowler=Bowler "))
        assertFalse(expanded.breakdown.toString().contains(Regex("[a-f0-9]{8}-[a-f0-9]{4}-")))
        assertEquals("Away XI",publicCard.result?.winner)
        assertEquals(2,publicCard.innings[0].runs)
        assertEquals(6,publicCard.innings[0].legalBalls)
        assertEquals(1,publicCard.innings[0].wides)
        assertEquals(0,publicCard.innings[0].noBalls)
        assertEquals(0,publicCard.innings[0].byes)
        assertEquals(0,publicCard.innings[0].legByes)
        assertEquals(3,publicCard.innings[1].target)
        assertFalse(expanded.match.publicPlayerNames)
        assertFalse(expanded.breakdown.toString().contains("Player 1"))
        denied(HttpStatus.FORBIDDEN){sync.visibility(org,id,scorer,VisibilityRequest(true,receipt.acceptedRevision+1,true))}
        sync.visibility(org,id,owner,VisibilityRequest(true,receipt.acceptedRevision+1,true))
        val named=publicScores.scorecard(id,true)
        val feed=PublicScoreFeed(db,publicScores,com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules())
        val sent=mutableListOf<String>()
        var closed=false
        val socketType=WebSocketSession::class.java
        val spectator=java.lang.reflect.Proxy.newProxyInstance(socketType.classLoader,arrayOf(socketType)){_,method,args->
            when(method.name){
                "getId"->"spectator"
                "getUri"->java.net.URI.create("ws://localhost/ws/public/matches/$id")
                "isOpen"->!closed
                "sendMessage"->{sent.add((args!![0] as TextMessage).payload);null}
                "close"->{closed=true;null}
                else->null
            }
        } as WebSocketSession
        feed.afterConnectionEstablished(spectator)
        feed.tick()
        feed.tick()
        assertEquals(listOf("""{"revision":${named.match.revision}}"""),sent)
        assertTrue(named.match.publicPlayerNames)
        assertTrue(expanded.playerStats.isEmpty())
        assertTrue(named.playerStats.isNotEmpty())
        assertTrue(named.playerStats.values.all{it["matches"].toString()=="1" && "player_id" !in it})
        assertTrue(publicScores.scorecard(id).playerStats.isEmpty())
        assertTrue(named.innings.first().batting.keys.any{it.startsWith("Player 1 (C)")})
        assertTrue(named.innings.first().bowling.keys.any{it.startsWith("Player 1 (C)")})
        assertTrue(named.breakdown.toString().contains("striker=Player "))
        assertTrue(named.breakdown.toString().contains("bowler=Player "))
        assertFalse(named.breakdown.toString().contains(Regex("[a-f0-9]{8}-[a-f0-9]{4}-")))
        assertEquals(expanded.innings.map{it.runs},named.innings.map{it.runs})
        assertEquals(expanded.result,named.result)
        assertEquals(2,named.innings.first().batting.size)
        assertEquals(expanded.innings.first().bowling.size,named.innings.first().bowling.size)
        assertEquals(named.innings.first().batting.keys,publicScores.scorecard(id).innings.first().batting.keys)
        assertTrue(named.innings[0].batting.keys.intersect(named.innings[1].batting.keys).isEmpty())
        assertTrue(named.innings[1].batting.keys.containsAll(named.innings[0].bowling.keys))
        assertTrue(named.innings[0].batting.keys.containsAll(named.innings[1].bowling.keys))
        sync.visibility(org,id,owner,VisibilityRequest(true,receipt.acceptedRevision+2,false))
        assertTrue(publicScores.scorecard(id,true).playerStats.isEmpty())
        assertTrue(publicScores.scorecard(id,true).innings.first().batting.keys.all{it.startsWith("Batter ")})
        feed.tick()
        assertEquals(2,sent.size)
        sync.visibility(org,id,owner,VisibilityRequest(false,receipt.acceptedRevision+3))
        feed.tick()
        assertTrue(closed)
        assertEquals(2,sent.size)
        denied(HttpStatus.NOT_FOUND){publicScores.scorecard(id)}
        denied(HttpStatus.CONFLICT){scoring.undo(org,id,alternate,UndoDelivery(UUID.randomUUID(),receipt.acceptedRevision+4,"Too late"))}
        assertEquals(13,scoring.events(org,id,owner,0,100).size)
        assertEquals(1L,db.queryForObject("SELECT count(*) FROM match_results WHERE match_id=?",Long::class.java,id))
    }
}
