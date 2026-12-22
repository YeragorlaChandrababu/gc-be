package com.gullycricket

import com.gullycricket.cricket.*
import com.gullycricket.platform.*
import com.gullycricket.identity.AuthService
import com.gullycricket.identity.SessionPrincipal
import com.gullycricket.identity.Tokens
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.dao.DataAccessException
import org.springframework.web.server.ResponseStatusException
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*

@AutoConfigureMockMvc
@Testcontainers
@SpringBootTest(properties=["spring.datasource.password=test-only"])
class CricketOrganizationIntegrationTest {
    companion object {
        @Container @ServiceConnection @JvmStatic
        val postgres=PostgreSQLContainer<Nothing>("postgres:17-alpine")
    }
    @Autowired lateinit var mvc:MockMvc
    @Autowired lateinit var db:JdbcTemplate
    @Autowired lateinit var auth:AuthService
    @Autowired lateinit var cricket:CricketService
    @Autowired lateinit var notifications:NotificationService
    @Autowired lateinit var audit:AuditService
    @Autowired lateinit var profiles:ProfileService
    @Autowired lateinit var media:MediaService

    @Autowired lateinit var privacy:PrivacyController

    @Test fun privacyRequestsAreScopedAndIdempotent(){
        val owner=account()
        val member=account()
        val org=organization(owner)
        val other=organization(owner)
        join(org,owner,member)
        val report=SafetyInput(org,SafetyKind.MEMBER,owner.userId,ReportReason.ABUSE)
        denied(HttpStatus.NOT_FOUND){privacy.report(member,report.copy(organization=other))}
        repeat(2){privacy.report(member,report)}
        assertEquals(1,db.queryForList("SELECT id FROM safety_reports WHERE reporter=?",member.userId).size)
        val invitation=cricket.invite(other,owner,InvitationInput(member.userId,OrganizationRole.MEMBER))
        privacy.block(member,BlockInput(owner.userId))
        assertTrue(cricket.invitations(member,10,0).isEmpty())
        denied(HttpStatus.CONFLICT){cricket.decideInvitation(invitation.id,member,DecisionInput(true))}
        denied(HttpStatus.NOT_FOUND){cricket.invite(other,owner,InvitationInput(member.userId,OrganizationRole.MEMBER))}
        privacy.unblock(member,owner.userId)
        join(other,owner,member)
        val input=RemovalInput("test-passphrase-12345",confirm=true)
        denied(HttpStatus.BAD_REQUEST){privacy.requestRemoval(member,input.copy(password="wrong"))}
        denied(HttpStatus.BAD_REQUEST){privacy.requestRemoval(member,input.copy(confirm=false))}
        // Rejected confirmations must still consume the per-account rate budget.
        val key=Tokens.hash("delete-app:"+member.userId)
        assertEquals(2L,db.queryForObject("SELECT sum(hits) FROM auth_rate_windows WHERE subject_hash=?",Long::class.java,key))
        assertEquals(false,privacy.status(member)["pending"])
        repeat(2){privacy.requestRemoval(member,input)}
        assertEquals(true,privacy.status(member)["pending"])
        assertEquals(false,privacy.status(owner)["pending"])
        mvc.perform(get("/api/v1/delete-account")).andExpect(status().isOk)
        mvc.perform(get("/api/v1/users/me/privacy")).andExpect(status().isUnauthorized)
        val email=db.queryForObject("SELECT email FROM users WHERE id=?",String::class.java,owner.userId)
        mvc.perform(post("/api/v1/delete-account").contentType("application/json")
            .content("""{"email":"$email","password":"test-passphrase-12345","confirm":true}""")).andExpect(status().isAccepted)
        assertEquals(true,privacy.status(owner)["pending"])
    }

    @Test fun erasureRequiresExactRequestAndHandoff(){
        val owner=account()
        val successor=account()
        val org=organization(owner)
        join(org,owner,successor)
        val player=cricket.createPlayer(org,owner,PlayerInput("Private name")).id
        val claim=cricket.claim(org,player,owner).id
        cricket.transfer(org,owner,OwnerInput(successor.userId))
        cricket.review(org,claim,successor,ClaimReview(true,"Verified"))
        cricket.transfer(org,successor,OwnerInput(owner.userId))
        val id=owner.userId
        val email=db.queryForObject("SELECT email FROM users WHERE id=?",String::class.java,id)
        fun erase() { db.queryForList("SELECT erase_requested_account(?,(SELECT requested_at FROM deletion_requests WHERE user_id=?))",id,id) }
        assertThrows(DataAccessException::class.java){erase()}
        privacy.accept(owner,CommunityTerms(1))
        assertEquals(1,privacy.status(owner)["termsRevision"])
        privacy.requestRemoval(owner,RemovalInput("test-passphrase-12345",confirm=true))
        assertThrows(DataAccessException::class.java){erase()}
        assertEquals(true,privacy.status(owner)["pending"])
        cricket.transfer(org,owner,OwnerInput(successor.userId))
        erase()
        assertNull(auth.login(requireNotNull(email),"test-passphrase-12345",null))
        assertEquals("DELETED",db.queryForObject("SELECT status FROM users WHERE id=?",String::class.java,id))
        assertTrue(db.queryForList("SELECT id FROM user_sessions WHERE user_id=?",id).isEmpty())
        assertEquals("Former player",db.queryForObject("SELECT display_name FROM players WHERE id=? AND user_id IS NULL",String::class.java,player))
        assertEquals(1,cricket.members(org,successor,10,0).size)
        assertThrows(DataAccessException::class.java){erase()}
    }

    @Test fun moderationProtectsNewerImages(){
        val owner=account()
        val org=organization(owner)
        val team=cricket.createTeam(org,owner,TeamInput("Test XI")).id
        fun upload(){db.update("INSERT INTO resource_photos(id,organization_id,team_id,image,width,height,uploaded_by) VALUES (?,?,?, ?,1,1,?)",UUID.randomUUID(),org,team,byteArrayOf(1),owner.userId)}
        upload()
        privacy.report(owner,SafetyInput(org,SafetyKind.TEAM,team,ReportReason.PHOTO))
        fun resolve(){db.queryForList("SELECT resolve_safety_report(r.id,'REMOVED_PHOTO',p.updated_at) FROM safety_reports r JOIN resource_photos p ON r.target=p.team_id WHERE r.target=?",team)}
        db.update("UPDATE resource_photos SET updated_at=now()+interval '1 hour' WHERE team_id=?",team)
        assertThrows(DataAccessException::class.java){resolve()}
        db.update("UPDATE resource_photos SET updated_at=now()-interval '1 hour' WHERE team_id=?",team)
        resolve()
        assertTrue(db.queryForList("SELECT id FROM resource_photos WHERE team_id=?",team).isEmpty())
        assertEquals("REMOVED_PHOTO",db.queryForObject("SELECT resolution FROM safety_reports WHERE target=?",String::class.java,team))
    }

    @Autowired lateinit var reviews:ReviewController

    @Test fun clubReviewIsScopedAndProtectsReplacements(){
        val owner=account()
        val reporter=account()
        val org=organization(owner)
        val second=organization(owner)
        join(org,owner,reporter)
        val team=cricket.createTeam(org,owner,TeamInput("Reported team")).id
        db.update("INSERT INTO resource_photos(id,organization_id,team_id,image,width,height,uploaded_by) VALUES (?,?,?, ?,1,1,?)",UUID.randomUUID(),org,team,byteArrayOf(1),owner.userId)
        privacy.report(reporter,SafetyInput(org,SafetyKind.TEAM,team,ReportReason.PHOTO))
        privacy.report(reporter,SafetyInput(org,SafetyKind.MEMBER,owner.userId,ReportReason.ABUSE))
        val ticket=db.queryForObject("SELECT id FROM safety_reports WHERE target=?",UUID::class.java,team)!!
        denied(HttpStatus.FORBIDDEN){reviews.queue(owner,0)}
        db.update("INSERT INTO club_moderators VALUES (?,?)",second,owner.userId)
        assertTrue(reviews.queue(owner,0).body!!.isEmpty())
        denied(HttpStatus.NOT_FOUND){reviews.photo(owner,ticket)}
        denied(HttpStatus.NOT_FOUND){reviews.decide(owner,ticket,ReviewInput(ReviewDecision.DISMISSED))}
        db.update("INSERT INTO club_moderators VALUES (?,?)",org,owner.userId)
        val row=reviews.queue(owner,0).body!!.single()
        assertEquals("Reported team",row["label"])
        assertFalse(row.containsKey("reporter"))
        val rev=reviews.photo(owner,ticket).body!!["revision"] as UUID
        db.update("UPDATE resource_photos SET image=? WHERE team_id=?",byteArrayOf(2),team)
        denied(HttpStatus.CONFLICT){reviews.decide(owner,ticket,ReviewInput(ReviewDecision.REMOVED_PHOTO,rev))}
        denied(HttpStatus.NOT_FOUND){reviews.photo(owner,ticket)}
        repeat(2){privacy.report(reporter,SafetyInput(org,SafetyKind.TEAM,team,ReportReason.PHOTO))}
        assertEquals(2,reviews.queue(owner,0).body!!.size)
        reviews.decide(owner,ticket,ReviewInput(ReviewDecision.DISMISSED))
        denied(HttpStatus.NOT_FOUND){reviews.decide(owner,ticket,ReviewInput(ReviewDecision.DISMISSED))}
        privacy.report(reporter,SafetyInput(org,SafetyKind.TEAM,team,ReportReason.PHOTO))
        val next=reviews.queue(owner,0).body!!.single()["id"] as UUID
        val current=reviews.photo(owner,next).body!!["revision"] as UUID
        reviews.decide(owner,next,ReviewInput(ReviewDecision.REMOVED_PHOTO,current))
        assertTrue(db.queryForList("SELECT id FROM resource_photos WHERE team_id=?",team).isEmpty())
        assertEquals(owner.userId,db.queryForObject("SELECT actor_id FROM audit_events WHERE resource_id=? AND action='REPORT_REVIEWED'",UUID::class.java,next))
        assertEquals(true,privacy.status(owner)["moderator"])
        db.update("DELETE FROM club_moderators WHERE user_id=?",owner.userId)
        assertEquals(false,privacy.status(owner)["moderator"])
        denied(HttpStatus.FORBIDDEN){reviews.queue(owner,0)}
        mvc.perform(get("/api/v1/moderation")).andExpect(status().isUnauthorized)
    }

    @Autowired lateinit var changes:ClubSync
    @Test fun retryDirectoryWriteAndRejectStaleEdits(){
        val p=account()
        val org=organization(p)
        val json=com.fasterxml.jackson.databind.ObjectMapper()
        val command=ClubChange(UUID.randomUUID(),"teams",json.readTree("""{"name":"North"}"""))
        val team=changes.applyChange(org,p,command)
        assertEquals(team,changes.applyChange(org,p,command))
        denied(HttpStatus.FORBIDDEN){changes.applyChange(org,account(),command)}
        denied(HttpStatus.CONFLICT){changes.applyChange(org,p,command.copy(kind="players"))}
        val edit=ClubChange(UUID.randomUUID(),"teams",json.readTree("""{"name":"East"}"""),team.id,
            before=json.readTree("""{"name":"North","description":""}"""))
        changes.applyChange(org,p,edit)
        assertEquals(team,changes.applyChange(org,p,edit))
        denied(HttpStatus.CONFLICT){changes.applyChange(org,p,edit.copy(commandId=UUID.randomUUID()))}
        assertEquals("East",cricket.teams(org,p,50,0).single()["name"])
    }

    @Test fun offlineClaimIsBoundToTheMemberAndCannotReopenAfterWithdrawal(){
        val owner=account()
        val member=account()
        val org=organization(owner)
        join(org,owner,member)
        val player=cricket.createPlayer(org,owner,PlayerInput("Local batter")).id
        val empty=com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
        val request=ClubChange(UUID.randomUUID(),"claim",empty,player)
        denied(HttpStatus.FORBIDDEN){changes.applyChange(org,account(),request)}
        denied(HttpStatus.FORBIDDEN){changes.applyChange(org,member,request.copy(kind="teams"))}
        val claim=changes.applyChange(org,member,request)
        val cancel=ClubChange(UUID.randomUUID(),"withdraw",empty,claim.id)
        denied(HttpStatus.CONFLICT){changes.applyChange(org,owner,cancel)}
        repeat(2){assertEquals(claim,changes.applyChange(org,member,cancel))}
        assertEquals(claim,changes.applyChange(org,member,request))
        assertEquals("CANCELLED",cricket.claims(org,member,50,0).single()["status"])
    }

    private fun account():SessionPrincipal {
        val name="u_"+UUID.randomUUID().toString().replace("-","")
        auth.register(name,"$name@example.test","Test Player","test-passphrase-12345")
        val user=requireNotNull(db.queryForObject("SELECT id FROM users WHERE username=?",UUID::class.java,name))
        val token=Tokens.generate()
        db.update("INSERT INTO account_tokens(id,user_id,purpose,token_hash,expires_at) VALUES (?,?,'EMAIL_VERIFICATION',?,now()+interval '1 hour')",UUID.randomUUID(),user,Tokens.hash(token))
        assertTrue(auth.verify(token))
        return requireNotNull(auth.authenticate(requireNotNull(auth.login(name,"test-passphrase-12345",null)).accessToken))
    }
    private fun organization(p:SessionPrincipal)=cricket.createOrganization(p,OrganizationInput("Local club",OrganizationKind.CLUB)).id
    private fun join(org:UUID,owner:SessionPrincipal,member:SessionPrincipal,role:OrganizationRole=OrganizationRole.MEMBER) {
        val invite=cricket.invite(org,owner,InvitationInput(member.userId,role)).id
        cricket.decideInvitation(invite,member,DecisionInput(true))
    }
    private fun denied(status:HttpStatus,action:()->Unit) {
        val error=assertThrows(ResponseStatusException::class.java) { action() }
        assertEquals(status,error.statusCode)
    }

    @Test fun organizationIsolationAndRoleEscalation() {
        val owner=account(); val member=account(); val stranger=account()
        val org=organization(owner)
        val invite=cricket.invite(org,owner,InvitationInput(member.userId)).id
        denied(HttpStatus.NOT_FOUND){ cricket.decideInvitation(invite,stranger,DecisionInput(true)) }
        cricket.decideInvitation(invite,member,DecisionInput(true))
        denied(HttpStatus.NOT_FOUND){ cricket.players(org,stranger,50,0) }
        denied(HttpStatus.FORBIDDEN){ cricket.createTeam(org,member,TeamInput("Unauthorized")) }
        denied(HttpStatus.FORBIDDEN){ cricket.setRole(org,member.userId,member,RoleInput(OrganizationRole.ADMIN)) }
        cricket.setRole(org,member.userId,owner,RoleInput(OrganizationRole.ADMIN))
        assertNotNull(cricket.createTeam(org,member,TeamInput("Authorized")).id)
        denied(HttpStatus.FORBIDDEN){ cricket.invite(org,member,InvitationInput(stranger.userId,OrganizationRole.ADMIN)) }
        cricket.transfer(org,owner,OwnerInput(member.userId))
        denied(HttpStatus.FORBIDDEN){ cricket.setRole(org,owner.userId,owner,RoleInput(OrganizationRole.MEMBER)) }
        cricket.setRole(org,owner.userId,member,RoleInput(OrganizationRole.MEMBER))
    }

    @Test fun claimsRequireIndependentReviewAndPreserveIdentity() {
        val owner=account(); val member=account(); val other=account()
        val org=organization(owner)
        join(org,owner,member,OrganizationRole.ADMIN)
        join(org,owner,other)
        val player=cricket.createPlayer(org,owner,PlayerInput("Unclaimed player")).id
        val team=cricket.createTeam(org,owner,TeamInput("First XI")).id
        val membership=cricket.addRoster(org,team,owner,RosterInput(player,7)).id
        val claim=cricket.claim(org,player,member).id
        assertEquals(claim,cricket.claim(org,player,member).id)
        denied(HttpStatus.CONFLICT){cricket.withdraw(org,claim,other)}
        val otherClaim=cricket.claim(org,player,other).id
        denied(HttpStatus.FORBIDDEN){ cricket.review(org,claim,member,ClaimReview(true,"Self review")) }
        cricket.review(org,claim,owner,ClaimReview(true,"Identity reviewed"))
        assertEquals(member.userId,db.queryForObject("SELECT user_id FROM players WHERE id=?",UUID::class.java,player))
        assertEquals("REJECTED",db.queryForObject("SELECT status FROM player_claims WHERE id=?",String::class.java,otherClaim))
        assertEquals(player,db.queryForObject("SELECT player_id FROM team_memberships WHERE id=?",UUID::class.java,membership))
        denied(HttpStatus.CONFLICT){ cricket.claim(org,player,other) }
    }

    @Test fun rosterConstraintsAndHistory() {
        val owner=account()
        val org=organization(owner); val other=organization(owner)
        val player=cricket.createPlayer(org,owner,PlayerInput("Local player")).id
        val foreign=cricket.createPlayer(other,owner,PlayerInput("External player")).id
        val teammate=cricket.createPlayer(org,owner,PlayerInput("Teammate")).id
        val team=cricket.createTeam(org,owner,TeamInput("Local team")).id
        denied(HttpStatus.NOT_FOUND){ cricket.addRoster(org,team,owner,RosterInput(foreign,8)) }
        val membership=cricket.addRoster(org,team,owner,RosterInput(player,8)).id
        denied(HttpStatus.CONFLICT){ cricket.addRoster(org,team,owner,RosterInput(player,9)) }
        denied(HttpStatus.CONFLICT){ cricket.addRoster(org,team,owner,RosterInput(teammate,8)) }
        val json=com.fasterxml.jackson.databind.ObjectMapper()
        val prior=json.readTree("""{"player_id":"$player","jersey_number":8}""")
        val edit=ClubChange(UUID.randomUUID(),"jersey",json.readTree("""{"playerId":"$player","jerseyNumber":null}"""),membership,team,prior)
        val removal=ClubChange(UUID.randomUUID(),"endRoster",json.createObjectNode(),membership,team,prior)
        repeat(2){assertEquals(membership,changes.applyChange(org,owner,edit).id)}
        denied(HttpStatus.CONFLICT){changes.applyChange(org,owner,removal)}
        val current=removal.copy(before=json.readTree("""{"player_id":"$player","jersey_number":null}"""))
        changes.applyChange(org,owner,current)
        cricket.addRoster(org,team,owner,RosterInput(player,8))
        assertEquals(membership,changes.applyChange(org,owner,current).id)
        denied(HttpStatus.CONFLICT){changes.applyChange(org,owner,current.copy(commandId=UUID.randomUUID()))}
        assertEquals(2,cricket.roster(org,team,owner,50,0).size)
        assertEquals(1L,db.queryForObject("SELECT count(*) FROM team_memberships WHERE team_id=? AND left_at IS NULL",Long::class.java,team))
        val venue=cricket.createVenue(org,owner,VenueInput("Club ground","",Surface.TURF)).id
        assertTrue(cricket.venues(org,owner,50,0).any { it["id"]==venue })
        assertTrue(cricket.venues(other,owner,50,0).isEmpty())
    }
    @Test fun inboxProfileAndMediaIsolation() {
        val owner=account();val member=account();val stranger=account()
        val org=organization(owner)
        val invite=cricket.invite(org,owner,InvitationInput(member.userId)).id
        val inbox=notifications.inbox(member,50,0,false)
        assertEquals(1L,inbox.unread)
        assertEquals(invite,inbox.notifications.single()["resource_id"])
        val note=inbox.notifications.single()["id"] as UUID
        denied(HttpStatus.NOT_FOUND){notifications.read(stranger,note)}
        notifications.read(member,note)
        assertEquals(0L,notifications.inbox(member,50,0,false).unread)
        cricket.decideInvitation(invite,member,DecisionInput(true))
        val team=cricket.createTeam(org,owner,TeamInput("Photo team")).id
        val bytes=java.io.ByteArrayOutputStream().also{javax.imageio.ImageIO.write(java.awt.image.BufferedImage(8,8,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",it)}.toByteArray()
        val initial=profiles.get(owner).portraitRevision
        val first=PortraitChange(owner.userId,UUID.randomUUID(),initial,false,java.util.Base64.getEncoder().encodeToString(bytes))
        val second=PortraitChange(owner.userId,UUID.randomUUID(),initial,true)
        denied(HttpStatus.FORBIDDEN){media.changeOwn(member,first)}
        repeat(2){assertEquals(initial+1,media.changeOwn(owner,first).revision)}
        denied(HttpStatus.CONFLICT){media.changeOwn(owner,second)}
        denied(HttpStatus.CONFLICT){media.changeOwn(owner,second.copy(commandId=first.commandId))}
        assertTrue(profiles.get(owner).hasPhoto)
        val remove=second.copy(expectedRevision=initial+1)
        repeat(2){assertEquals(initial+2,media.changeOwn(owner,remove).revision)}
        denied(HttpStatus.CONFLICT){media.changeOwn(owner,first)}
        assertFalse(profiles.get(owner).hasPhoto)
        val photo=ImageNormalizer.normalize(bytes)
        denied(HttpStatus.FORBIDDEN){media.put(org,team,PhotoResource.TEAM,member,photo)}
        val mapper=com.fasterxml.jackson.databind.ObjectMapper()
        val upload=ClubChange(UUID.randomUUID(),"photo",mapper.createObjectNode().put("type","TEAM").put("image",java.util.Base64.getEncoder().encodeToString(bytes)),team,
            before=mapper.createObjectNode().putNull("version"))
        repeat(2){changes.applyChange(org,owner,upload)}
        denied(HttpStatus.CONFLICT){changes.applyChange(org,owner,upload.copy(commandId=UUID.randomUUID()))}
        assertArrayEquals(photo.bytes,media.get(org,team,PhotoResource.TEAM,member))
        denied(HttpStatus.NOT_FOUND){media.get(org,team,PhotoResource.TEAM,stranger)}
        media.remove(org,team,PhotoResource.TEAM,owner)
        denied(HttpStatus.NOT_FOUND){media.get(org,team,PhotoResource.TEAM,member)}
        assertEquals(ThemePreference.DARK,profiles.update(member,ProfileUpdate("New name","Bio",ThemePreference.DARK)).theme)
        assertTrue(audit.organization(org,owner,50,0).any{it["action"]=="TEAM_CREATED"})
        denied(HttpStatus.FORBIDDEN){audit.organization(org,member,50,0)}
        assertTrue(audit.account(member,50,0).any{it["action"]=="PROFILE_UPDATED"})
        notifications.setPreferences(stranger,NotificationPreferences(invitations=false))
        cricket.invite(org,owner,InvitationInput(stranger.userId))
        assertEquals(0L,notifications.inbox(stranger,50,0,false).unread)
        assertTrue(auth.changePassword(member,"test-passphrase-12345","new-passphrase-12345"))
        assertTrue(auth.sessions(member).isEmpty())
    }

    @Test fun directorySyncHttpEditsAreReplayableAcrossBothRoutes(){
        val owner=account()
        val org=organization(owner)
        val username=db.queryForObject("SELECT username FROM users WHERE id=?",String::class.java,owner.userId)!!
        val bearer="Bearer "+requireNotNull(auth.login(username,"test-passphrase-12345",null)).accessToken
        val base="/api/v1/organizations/$org"
        val json=com.fasterxml.jackson.databind.ObjectMapper()
        val ids=mapOf("players" to cricket.createPlayer(org,owner,PlayerInput("First")).id,
            "teams" to cricket.createTeam(org,owner,TeamInput("Club")).id,
            "venues" to cricket.createVenue(org,owner,VenueInput("Ground")).id)
        for((kind,id) in ids){
            val row=json.readTree(mvc.perform(get("$base/$kind").header("Authorization",bearer))
                .andExpect(status().isOk).andReturn().response.contentAsString)[0]
            val before=json.createObjectNode()
            for(field in listOf("name","display_name","playing_role","batting_style","bowling_style","surface","address","description"))
                if(row.has(field))before.put(field,row.get(field).asText())
            val key=if(kind=="players")"displayName" else "name"
            val edit=json.createObjectNode().put("kind",kind).put("target",id.toString())
                .put("commandId",UUID.randomUUID().toString())
            edit.set<com.fasterxml.jackson.databind.JsonNode>("before",before)
            edit.putObject("body").put(key,"Updated")
            fun send(route:String)=mvc.perform(post("$base/$route").header("Authorization",bearer)
                .contentType("application/json").content(edit.toString()))
            for(route in listOf("directory-edits","changes","directory-edits"))
                send(route).andExpect(status().isOk).andExpect(jsonPath("$.id").value(id.toString()))
            edit.put("commandId",UUID.randomUUID().toString())
            send("directory-edits").andExpect(status().isConflict)
            mvc.perform(get("$base/$kind").header("Authorization",bearer))
                .andExpect(jsonPath("$[0]."+if(kind=="players")"display_name" else "name").value("Updated"))
        }
    }

    @Test fun directoryHttpContract(){
        val owner=account()
        val org=organization(owner)
        val username=db.queryForObject("SELECT username FROM users WHERE id=?",String::class.java,owner.userId)!!
        val bearer="Bearer "+requireNotNull(auth.login(username,"test-passphrase-12345",null)).accessToken
        val base="/api/v1/organizations/$org"
        val player=cricket.createPlayer(org,owner,PlayerInput("First")).id
        val team=cricket.createTeam(org,owner,TeamInput("Club")).id
        val venue=cricket.createVenue(org,owner,VenueInput("Ground")).id
        cricket.addRoster(org,team,owner,RosterInput(player,7))
        for((kind,id) in mapOf("players" to player,"teams" to team,"venues" to venue)){
            val key=if(kind=="players")"displayName" else "name"
            val route="$base/$kind/$id"
            val type=kind.dropLast(1).uppercase()
            mvc.perform(get("$base/photos/$type/$id").header("Authorization",bearer)).andExpect(status().isNoContent)
            mvc.perform(put(route).header("Authorization",bearer).contentType("application/json").content("""{"$key":"Updated"}""")).andExpect(status().isNoContent)
            mvc.perform(post("$route/edit").header("Authorization",bearer).contentType("application/json").content("""{"$key":"Revised"}""")).andExpect(status().isNoContent)
            val list=mvc.perform(get("$base/$kind").header("Authorization",bearer)).andExpect(status().isOk)
                .andExpect(jsonPath("$[0].created_at").exists())
                .andExpect(jsonPath("$[0]."+if(kind=="players")"display_name" else "name").value("Revised"))
            if(kind=="teams")list.andExpect(jsonPath("$[0].roster_count").value(1)).andExpect(jsonPath("$[0].squads").value(0))
            if(kind=="players")list.andExpect(jsonPath("$[0].active_teams").value("Club"))
        }
    }

    @Test fun directoryEditsRequireOrganizationManagement(){
        val owner=account();val member=account();val org=organization(owner)
        join(org,owner,member)
        val player=cricket.createPlayer(org,owner,PlayerInput("First")).id
        val team=cricket.createTeam(org,owner,TeamInput("Club")).id
        val venue=cricket.createVenue(org,owner,VenueInput("Ground")).id
        denied(HttpStatus.FORBIDDEN){cricket.updateTeam(org,team,member,TeamInput("Denied"))}
        val other=organization(owner)
        denied(HttpStatus.NOT_FOUND){cricket.updateVenue(other,venue,owner,VenueInput("Wrong club"))}
        cricket.updatePlayer(org,player,owner,PlayerInput("Second"))
        cricket.updateTeam(org,team,owner,TeamInput("Updated"))
        cricket.updateVenue(org,venue,owner,VenueInput("Park"))
        assertEquals("Second",cricket.players(org,member,50,0).single()["display_name"])
        assertEquals("Updated",cricket.teams(org,member,50,0).single()["name"])
        assertEquals("Park",cricket.venues(org,member,50,0).single()["name"])
    }
}
