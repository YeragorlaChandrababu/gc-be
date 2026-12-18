package com.gullycricket

import com.gullycricket.cricket.*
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
import org.springframework.web.server.ResponseStatusException
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID

@Testcontainers
@SpringBootTest(properties=["spring.datasource.password=test-only"])
class CricketOrganizationIntegrationTest {
    companion object {
        @Container @ServiceConnection @JvmStatic
        val postgres=PostgreSQLContainer<Nothing>("postgres:17-alpine")
    }
    @Autowired lateinit var db:JdbcTemplate
    @Autowired lateinit var auth:AuthService
    @Autowired lateinit var cricket:CricketService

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
        cricket.removeRoster(org,team,membership,owner)
        cricket.addRoster(org,team,owner,RosterInput(player,8))
        assertEquals(2,cricket.roster(org,team,owner,50,0).size)
        assertEquals(1L,db.queryForObject("SELECT count(*) FROM team_memberships WHERE team_id=? AND left_at IS NULL",Long::class.java,team))
        val venue=cricket.createVenue(org,owner,VenueInput("Club ground","",Surface.TURF)).id
        assertTrue(cricket.venues(org,owner,50,0).any { it["id"]==venue })
        assertTrue(cricket.venues(other,owner,50,0).isEmpty())
    }
}
