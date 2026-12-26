package com.gullycricket

import com.gullycricket.competition.*
import com.gullycricket.cricket.*
import com.gullycricket.identity.AuthService
import com.gullycricket.identity.SessionPrincipal
import com.gullycricket.identity.Tokens
import com.gullycricket.scoring.*
import com.gullycricket.platform.NotificationService
import com.gullycricket.platform.AuditService
import com.gullycricket.tournament.*
import com.gullycricket.statistics.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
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
class TournamentIntegrationTest {
    companion object {
        @Container @ServiceConnection @JvmStatic
        val postgres=PostgreSQLContainer<Nothing>("postgres:17-alpine")
    }
    @Autowired lateinit var db:JdbcTemplate
    @Autowired lateinit var auth:AuthService
    @Autowired lateinit var cricket:CricketService
    @Autowired lateinit var matches:MatchService
    @Autowired lateinit var changes:ClubSync
    @Autowired lateinit var tournaments:TournamentService
    @Autowired lateinit var scoring:ScoringService
    @Autowired lateinit var sync:SyncService
    @Autowired lateinit var statistics:StatisticsService
    @Autowired lateinit var notifications:NotificationService
    @Autowired lateinit var audit:AuditService
    @Autowired lateinit var awards:AwardService
    @Autowired lateinit var publicTournaments:PublicTournaments
    private fun account():SessionPrincipal {
        val name="u_"+UUID.randomUUID().toString().replace("-","")
        auth.register(name,"$name@example.test","Test Player","test-passphrase-12345")
        val user=requireNotNull(db.queryForObject("SELECT id FROM users WHERE username=?",UUID::class.java,name))
        val token=Tokens.generate()
        db.update("INSERT INTO account_tokens(id,user_id,purpose,token_hash,expires_at) VALUES (?,?,'EMAIL_VERIFICATION',?,now()+interval '1 hour')",UUID.randomUUID(),user,Tokens.hash(token))
        assertTrue(auth.verify(token))
        return requireNotNull(auth.authenticate(requireNotNull(auth.login(name,"test-passphrase-12345",null)).accessToken))
    }
    private fun denied(status:HttpStatus,action:()->Unit) {
        assertEquals(status,assertThrows(ResponseStatusException::class.java){action()}.statusCode)
    }
    private data class Team(val id:UUID,val squad:UUID,val players:List<UUID>,val reserve:UUID)
    private fun team(org:UUID,owner:SessionPrincipal,name:String):Team {
        val id=cricket.createTeam(org,owner,TeamInput(name)).id
        val players=(1..3).map{
            val player=cricket.createPlayer(org,owner,PlayerInput("$name Player $it")).id
            cricket.addRoster(org,id,owner,RosterInput(player,it));player
        }
        val squad=matches.createSquad(org,id,owner,SquadInput("$name squad","2027")).id
        val mapper=com.fasterxml.jackson.databind.ObjectMapper()
        val selection=ClubChange(UUID.randomUUID(),"selection",mapper.valueToTree(SquadPlayers(players.take(2))),squad,id,mapper.createArrayNode())
        repeat(2){changes.applyChange(org,owner,selection)}
        denied(HttpStatus.CONFLICT){changes.applyChange(org,owner,selection.copy(commandId=UUID.randomUUID()))}
        return Team(id,squad,players.take(2),players.last())
    }
    private fun invite(org:UUID,owner:SessionPrincipal,scorer:SessionPrincipal) {
        val invite=cricket.invite(org,owner,InvitationInput(scorer.userId)).id
        cricket.decideInvitation(invite,scorer,DecisionInput(true))
    }
    private fun play(org:UUID,id:UUID,owner:SessionPrincipal,scorer:SessionPrincipal,home:Team,away:Team) {
        denied(HttpStatus.CONFLICT){matches.lineup(org,id,home.id,owner,LineupInput(listOf(home.players[0],home.reserve),captainId=home.players[0]))}
        matches.lineup(org,id,home.id,owner,LineupInput(home.players,captainId=home.players[0]))
        matches.lineup(org,id,away.id,owner,LineupInput(away.players,captainId=away.players[0]))
        matches.assignOfficial(org,id,owner,OfficialInput(scorer.userId,OfficialRole.SCORER))
        matches.ready(org,id,owner);matches.toss(org,id,owner,TossInput(home.id,TossDecision.BAT))
        val rev=scoring.scorecard(org,id,owner).revision
        sync.acquire(org,id,scorer,LeaseRequest(rev))
        var receipt=scoring.start(org,id,scorer,StartInnings(UUID.randomUUID(),rev,home.players[0],home.players[1]))
        receipt=scoring.record(org,id,scorer,RecordDelivery(UUID.randomUUID(),receipt.acceptedRevision,Delivery(away.players[0],runs=1)))
        repeat(5){receipt=scoring.record(org,id,scorer,RecordDelivery(UUID.randomUUID(),receipt.acceptedRevision,Delivery(away.players[0])))}
        receipt=scoring.start(org,id,scorer,StartInnings(UUID.randomUUID(),receipt.acceptedRevision,away.players[0],away.players[1]))
        receipt=scoring.record(org,id,scorer,RecordDelivery(UUID.randomUUID(),receipt.acceptedRevision,Delivery(home.players[0],runs=2)))
        scoring.approve(org,id,owner,ApproveResult(UUID.randomUUID(),receipt.acceptedRevision))
    }
    @Test fun leagueUsesApprovedResultsAndFrozenSquads() {
        val owner=account();val scorer=account();val outsider=account()
        val org=cricket.createOrganization(owner,OrganizationInput("Tournament Club",OrganizationKind.CLUB)).id
        invite(org,owner,scorer)
        val a=team(org,owner,"A");val b=team(org,owner,"B")
        val venue=cricket.createVenue(org,owner,VenueInput("Ground")).id
        val t=tournaments.create(org,owner,TournamentInput("League",format=MatchFormat.SHORT_PITCH,overs=1,teamSize=2,wideRun=false,noBallRun=false,freeHitEnabled=false,oneTip=true,maxBowlerOvers=1,retireAt=25,lastBatter=true,consecutiveOvers=true)).id
        denied(HttpStatus.NOT_FOUND){tournaments.detail(org,t,outsider)}
        denied(HttpStatus.FORBIDDEN){tournaments.register(org,t,scorer,EntryInput(a.id,a.squad,1))}
        val request=ClubChange(UUID.randomUUID(),"entry",com.fasterxml.jackson.databind.ObjectMapper().valueToTree(EntryInput(a.id,a.squad,1)),t)
        repeat(2){changes.applyChange(org,owner,request)}
        tournaments.register(org,t,owner,EntryInput(b.id,b.squad,2))
        denied(HttpStatus.CONFLICT){tournaments.generate(org,t,owner)}
        val mapper=com.fasterxml.jackson.databind.ObjectMapper()
        fun generation()=ClubChange(UUID.randomUUID(),"generate",mapper.createObjectNode(),t,
            before=mapper.createObjectNode().put("version",tournaments.detail(org,t,owner)["progressVersion"].toString()))
        val beforeEdit=generation()
        val change=ClubChange(UUID.randomUUID(),"editEntry",mapper.valueToTree(EntryInput(a.id,a.squad,3)),t,a.id,beforeEdit.before)
        denied(HttpStatus.FORBIDDEN){changes.applyChange(org,scorer,change)}
        repeat(2){changes.applyChange(org,owner,change)}
        val revised=tournaments.entries(org,t,owner).first{it["team_id"]==a.id}
        assertEquals(3,revised["seed"])
        assertEquals(2L,revised["active_count"])
        assertEquals(0L,revised["shared_count"])
        tournaments.reviseEntry(org,t,a.id,owner,EntryInput(a.id,a.squad,1))
        val stale=generation()
        for(side in listOf(a,b)){
            val review=ClubChange(UUID.randomUUID(),"review",mapper.valueToTree(EntryReview(true)),t,side.id)
            repeat(2){changes.applyChange(org,owner,review)}
        }
        denied(HttpStatus.CONFLICT){changes.applyChange(org,owner,stale)}
        val generate=generation()
        repeat(2){changes.applyChange(org,owner,generate)}
        denied(HttpStatus.CONFLICT){tournaments.generate(org,t,owner)}
        matches.replaceSquad(org,a.id,a.squad,owner,SquadPlayers(a.players+listOf(a.reserve)))
        matches.replaceSquad(org,b.id,b.squad,owner,SquadPlayers(b.players+listOf(b.reserve)))
        tournaments.edit(org,t,owner,TournamentInput("League",winPoints=3))
        assertEquals(3,tournaments.detail(org,t,owner)["win_points"])
        tournaments.edit(org,t,owner,TournamentInput("League",winPoints=2))
        val f=tournaments.fixtures(org,t,owner,50,0).single()
        val initialProgress=tournaments.detail(org,t,owner)["fixtureProgress"] as Map<*,*>
        assertEquals(1L,initialProgress["total"])
        assertEquals(1L,initialProgress["unscheduled"])
        val fixture=f["id"] as UUID
        val start=Instant.parse("2027-02-01T10:00:00Z")
        val schedule=FixtureSchedule(venue,start,start.plusSeconds(3600))
        val cancelled=tournaments.schedule(org,t,fixture,owner,schedule).id
        denied(HttpStatus.CONFLICT){tournaments.reviseEntry(org,t,a.id,owner,null)}
        val initial=(matches.details(org,cancelled,owner)["revision"] as Number).toLong()
        matches.reschedule(org,cancelled,owner,initial,schedule.copy(scheduledEnd=start.plusSeconds(7200)))
        denied(HttpStatus.CONFLICT){matches.reschedule(org,cancelled,owner,initial,schedule)}
        denied(HttpStatus.CONFLICT){matches.editMatch(org,cancelled,owner,initial+1,
            MatchInput(a.id,b.id,venue,scheduledStart=start,scheduledEnd=start.plusSeconds(3600)))}
        val settings=matches.details(org,cancelled,owner)
        assertEquals(1,settings["max_bowler_overs"])
        assertEquals(25,settings["retire_at"])
        for(key in listOf("six_out","one_tip","consecutive_overs","last_batter"))assertEquals(true,settings[key])
        for(key in listOf("wide_run","no_ball_run","free_hit_enabled"))assertEquals(false,settings[key])
        denied(HttpStatus.CONFLICT){tournaments.schedule(org,t,fixture,owner,schedule)}
        matches.cancel(org,cancelled,owner,CancelInput("Weather"))
        assertEquals(1L,(tournaments.detail(org,t,owner)["fixtureProgress"] as Map<*,*>)["replayRequired"])
        val match=tournaments.schedule(org,t,fixture,owner,schedule).id
        assertEquals("TOURNAMENT",matches.details(org,match,owner)["kind"])
        assertEquals(2,tournaments.attempts(org,t,fixture,owner).size)
        denied(HttpStatus.CONFLICT){tournaments.finishLeague(org,t,owner)}
        val home=if(f["home_team_id"]==a.id)a else b
        val away=if(home.id==a.id)b else a
        notifications.follow(owner,match)
        denied(HttpStatus.NOT_FOUND){notifications.follow(outsider,match)}
        play(org,match,owner,scorer,home,away)
        val inbox=notifications.inbox(owner,50,0,true)
        val notice=inbox.notifications.single{it["kind"]=="MATCH_RESULT"}
        assertEquals(match,notice["resource_id"])
        assertEquals("WIN",notice["outcome"])
        assertNotNull(notice["winner"])
        assertNull(notice["public_match_id"])
        assertEquals(org,notice["member_org_id"])
        assertEquals(org,notifications.follows(owner,50,0).single()["member_org_id"])
        val scoped=audit.organization(org,owner,50,0,"MATCH")
        assertTrue(scoped.isNotEmpty() && scoped.all{it["resource_type"]=="MATCH"})
        denied(HttpStatus.BAD_REQUEST){audit.organization(org,owner,50,0,"bad filter")}
        val revision=scoring.scorecard(org,match,owner).revision
        sync.visibility(org,match,owner,VisibilityRequest(true,revision))
        notifications.follow(outsider,match)
        val visible=notifications.follows(outsider,50,0).single()
        assertEquals(match,visible["public_match_id"])
        assertNull(visible["member_org_id"])
        sync.visibility(org,match,owner,VisibilityRequest(false,revision+1))
        assertTrue(notifications.follows(outsider,50,0).isEmpty())
        assertNull(notifications.follows(owner,50,0).single()["public_match_id"])
        denied(HttpStatus.NOT_FOUND){notifications.read(outsider,notice["id"] as UUID)}
        notifications.read(owner,notice["id"] as UUID)
        assertEquals(0L,notifications.inbox(owner,50,0,true).unread)
        assertTrue(audit.organization(org,owner,50,0).isNotEmpty())
        denied(HttpStatus.FORBIDDEN){audit.organization(org,scorer,50,0)}
        denied(HttpStatus.NOT_FOUND){audit.organization(org,outsider,50,0)}
        val completedProgress=tournaments.detail(org,t,owner)["fixtureProgress"] as Map<*,*>
        assertEquals(1L,completedProgress["total"])
        assertEquals(1L,completedProgress["resolved"])
        assertEquals(0L,completedProgress["replayRequired"])
        val rows=tournaments.standings(org,t,owner)
        assertEquals(away.id,rows[0].teamId);assertEquals(2,rows[0].points)
        assertEquals(1,rows[0].played);assertEquals(1,rows[1].lost)
        val batter=statistics.player(org,away.players[0],owner,null,t)
        assertEquals(2L,batter.runs);assertEquals(1L,batter.matches);assertNull(batter.battingAverage)
        assertEquals(1L,batter.runsRank)
        assertEquals(1L,statistics.player(org,away.players[0],owner,"SHORT_PITCH",t).runsRank)
        assertNull(statistics.player(org,away.players[0],owner,"T20",t).runsRank)
        assertNotNull(batter.playingRole)
        assertEquals(away.players[0],statistics.leaders(org,owner,StatMetric.RUNS,null,t,20,0).first().playerId)
        assertEquals(1L,statistics.team(org,away.id,owner,null,t).won)
        assertEquals(1,statistics.history(org,away.players[0],owner,20,0).size)
        denied(HttpStatus.NOT_FOUND){statistics.player(org,away.players[0],outsider,null,t)}
        denied(HttpStatus.CONFLICT){awards.grant(org,t,owner,AwardType.PLAYER_OF_TOURNAMENT,AwardInput(away.players[0],"Not finalized"))}
        denied(HttpStatus.CONFLICT){awards.grant(org,match,owner,AwardType.PLAYER_OF_MATCH,AwardInput(away.reserve,"Not selected"))}
        val award=awards.grant(org,match,owner,AwardType.PLAYER_OF_MATCH,AwardInput(away.players[0],"Winning chase")).id
        denied(HttpStatus.CONFLICT){awards.grant(org,match,owner,AwardType.PLAYER_OF_MATCH,AwardInput(away.players[0],"Duplicate"))}
        awards.revoke(org,award,owner,RevokeAward("Review"))
        assertNotNull(awards.list(org,match,owner,AwardType.PLAYER_OF_MATCH).single()["revoked_at"])
        tournaments.finishLeague(org,t,owner)
        assertEquals(away.id,tournaments.detail(org,t,owner)["champion_team_id"])
        awards.grant(org,t,owner,AwardType.PLAYER_OF_TOURNAMENT,AwardInput(away.players[0],"Tournament performance"))
        denied(HttpStatus.NOT_FOUND){publicTournaments.detail(t,50,0)}
        publicTournaments.visibility(org,t,owner,TournamentVisibility(true))
        val publicFixture=(publicTournaments.detail(t,50,0)["fixtures"] as List<*>).single() as Map<*,*>
        assertNull(publicFixture["public_match_id"])
        assertNull(publicFixture["winner"])
        assertNull(publicFixture["winner_side"])
        publicTournaments.visibility(org,t,owner,TournamentVisibility(false))
        denied(HttpStatus.NOT_FOUND){publicTournaments.detail(t,50,0)}
    }
    @Test fun knockoutDoesNotAdvanceWithoutApprovedWinner() {
        val owner=account()
        val org=cricket.createOrganization(owner,OrganizationInput("Cup Club",OrganizationKind.CLUB)).id
        val t=tournaments.create(org,owner,TournamentInput("Cup",competitionType=CompetitionType.KNOCKOUT,format=MatchFormat.CUSTOM,overs=1,teamSize=2)).id
        (1..4).forEach{i->val team=team(org,owner,"Team $i")
            tournaments.register(org,t,owner,EntryInput(team.id,team.squad,i))
            tournaments.review(org,t,team.id,owner,EntryReview(true))}
        tournaments.generate(org,t,owner)
        assertEquals(2,tournaments.fixtures(org,t,owner,50,0).size)
        val privateBracket=tournaments.detail(org,t,owner)["bracket"] as List<*>
        assertEquals(2,privateBracket.size)
        publicTournaments.visibility(org,t,owner,TournamentVisibility(true))
        val publicPage=publicTournaments.detail(t,1,0)
        assertEquals(1,(publicPage["fixtures"] as List<*>).size)
        assertEquals(2L,publicPage["fixtureCount"])
        val bracket=publicPage["bracket"] as List<*>
        assertEquals(2,bracket.size)
        bracket.forEach{f->
            val row=f as Map<*,*>
            assertNull(row["public_match_id"])
            assertNull(row["winner_side"])
            assertFalse(row.containsKey("current_match_id"))
        }
        denied(HttpStatus.CONFLICT){tournaments.advance(org,t,owner)}
        denied(HttpStatus.BAD_REQUEST){tournaments.standings(org,t,owner)}
    }
}
