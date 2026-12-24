package com.gullycricket.statistics

import com.gullycricket.cricket.Created
import com.gullycricket.identity.SessionPrincipal
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

enum class AwardType { PLAYER_OF_MATCH, PLAYER_OF_TOURNAMENT }
data class AwardInput(val playerId:UUID,@field:NotBlank @field:Size(max=500) val reason:String)
data class RevokeAward(@field:NotBlank @field:Size(max=500) val reason:String)

@Service
class AwardService(private val db:JdbcTemplate) {
    private fun missing():Nothing=throw ResponseStatusException(HttpStatus.NOT_FOUND)
    private fun conflict():Nothing=throw ResponseStatusException(HttpStatus.CONFLICT,"AWARD_STATE_CONFLICT")
    private fun forbidden():Nothing=throw ResponseStatusException(HttpStatus.FORBIDDEN)
    private fun exists(sql:String,vararg args:Any?):Boolean=db.query(sql,{rs,_->rs.getObject(1)},*args).isNotEmpty()
    private fun member(org:UUID,p:SessionPrincipal):String=db.query("SELECT role FROM organization_memberships WHERE organization_id=? AND user_id=?",{rs,_->rs.getString(1)},org,p.userId).firstOrNull()?:missing()
    private fun admin(org:UUID,p:SessionPrincipal) {
        if(!exists("SELECT id FROM organizations WHERE id=? FOR UPDATE",org))missing()
        if(member(org,p)=="MEMBER")forbidden()
    }
    private fun reason(value:String):String {
        if(value.isBlank() || value.length>500)throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        return value.trim()
    }
    private fun audit(p:SessionPrincipal,id:UUID,action:String) {
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,?,'AWARD',?)",UUID.randomUUID(),p.userId,action,id)
    }
    @Transactional
    fun grant(org:UUID,subject:UUID,p:SessionPrincipal,type:AwardType,b:AwardInput):Created {
        admin(org,p);val note=reason(b.reason)
        val isMatch=type==AwardType.PLAYER_OF_MATCH
        val table=if(isMatch)"matches" else "tournaments"
        val state=db.query("SELECT status FROM $table WHERE organization_id=? AND id=?",{rs,_->rs.getString(1)},org,subject).firstOrNull()?:missing()
        if(state!="COMPLETED")conflict()
        val scope=if(isMatch)"match_id" else "tournament_id"
        if(!exists("SELECT player_id FROM finalized_player_matches WHERE organization_id=? AND $scope=? AND player_id=?",org,subject,b.playerId))conflict()
        val id=UUID.randomUUID()
        if(db.update("INSERT INTO cricket_awards(id,organization_id,match_id,tournament_id,player_id,award_type,reason,awarded_by) VALUES (?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING",
            id,org,if(isMatch)subject else null,if(isMatch)null else subject,b.playerId,type.name,note,p.userId)!=1)conflict()
        audit(p,id,"AWARD_GRANTED");return Created(id)
    }
    @Transactional
    fun revoke(org:UUID,id:UUID,p:SessionPrincipal,b:RevokeAward) {
        admin(org,p);val note=reason(b.reason)
        if(db.update("UPDATE cricket_awards SET revoked_at=now(),revoked_by=?,revocation_reason=? WHERE organization_id=? AND id=? AND revoked_at IS NULL",p.userId,note,org,id)!=1)missing()
        audit(p,id,"AWARD_REVOKED")
    }
    @Transactional(readOnly=true)
    fun list(org:UUID,subject:UUID,p:SessionPrincipal,type:AwardType,candidates:Boolean=false):List<Map<String,Any>> {
        member(org,p)
        val isMatch=type==AwardType.PLAYER_OF_MATCH
        val table=if(isMatch)"matches" else "tournaments"
        val scope=if(isMatch)"match_id" else "tournament_id"
        if(!exists("SELECT id FROM $table WHERE organization_id=? AND id=?",org,subject))missing()
        if(candidates){
            if(member(org,p) !in setOf("OWNER","ADMIN"))forbidden()
            if(!exists("SELECT id FROM $table WHERE organization_id=? AND id=? AND status='COMPLETED'",org,subject))return emptyList()
            return db.queryForList("""WITH selected AS (
                SELECT match_id,player_id FROM finalized_player_matches WHERE organization_id=? AND $scope=?
            ) $figureTotals
            SELECT p.id,p.display_name,t.* FROM totals t JOIN players p ON p.id=t.player_id
            ORDER BY t.runs DESC,t.wickets DESC,p.display_name,p.id""",org,subject)
        }
        return db.queryForList("SELECT a.id,a.player_id,p.display_name,a.award_type,a.reason,a.awarded_at,a.revoked_at,a.revocation_reason FROM cricket_awards a JOIN players p ON p.id=a.player_id WHERE a.organization_id=? AND a.$scope=? ORDER BY a.awarded_at DESC,a.id",org,subject)
    }
}

// Aggregate each discipline separately to avoid multiplying figures across innings.
internal const val figureTotals="""
, bat AS (
 SELECT player_id,sum(runs) runs,sum(balls) balls,sum(fours) fours,sum(sixes) sixes
 FROM finalized_batting JOIN selected USING(match_id,player_id) GROUP BY player_id
), bowl AS (
 SELECT player_id,sum(wickets) wickets,sum(runs) conceded,sum(balls) deliveries
 FROM finalized_bowling JOIN selected USING(match_id,player_id) GROUP BY player_id
), totals AS (
 SELECT player_id,matches,coalesce(runs,0) runs,coalesce(balls,0) balls,
 coalesce(fours,0) fours,coalesce(sixes,0) sixes,coalesce(wickets,0) wickets,
 coalesce(conceded,0) conceded,coalesce(deliveries,0) deliveries
 FROM (SELECT player_id,count(*) matches FROM selected GROUP BY player_id) played
 LEFT JOIN bat USING(player_id) LEFT JOIN bowl USING(player_id)
)
"""
