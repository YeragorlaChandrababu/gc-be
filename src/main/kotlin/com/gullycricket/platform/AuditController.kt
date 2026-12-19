package com.gullycricket.platform

import com.gullycricket.identity.SessionPrincipal
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

@Service
class AuditService(private val db:JdbcTemplate) {
    private fun page(limit:Int,offset:Int){if(limit !in 1..100 || offset !in 0..100000)throw ResponseStatusException(HttpStatus.BAD_REQUEST)}
    fun account(p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        page(limit,offset)
        // Never expose session identifiers, even to account activity clients.
        return db.queryForList("""SELECT id,action,occurred_at FROM audit_events WHERE actor_id=?
            AND action IN ('ACCOUNT_REGISTERED','EMAIL_VERIFIED','LOGIN','PASSWORD_RESET','PASSWORD_CHANGED','REFRESH_REPLAY','SESSION_REVOKED','PROFILE_UPDATED')
            ORDER BY occurred_at DESC,id LIMIT ? OFFSET ?""",p.userId,limit,offset)
    }
    fun organization(org:UUID,p:SessionPrincipal,limit:Int,offset:Int,resourceType:String?=null):List<Map<String,Any>> {
        page(limit,offset)
        if(resourceType!=null && !Regex("[A-Z_]{1,40}").matches(resourceType))throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        val role=db.query("SELECT role FROM organization_memberships WHERE organization_id=? AND user_id=?",{rs,_->rs.getString(1)},org,p.userId).firstOrNull()
            ?:throw ResponseStatusException(HttpStatus.NOT_FOUND)
        if(role=="MEMBER")throw ResponseStatusException(HttpStatus.FORBIDDEN)
        // Only events whose resource is provably scoped to this organization. Legacy user-target events are excluded.
        return db.queryForList("""WITH resources AS (
            SELECT 'ORGANIZATION' AS kind,id FROM organizations WHERE id=?
            UNION ALL SELECT 'MATCH',id FROM matches WHERE organization_id=?
            UNION ALL SELECT 'TOURNAMENT',id FROM tournaments WHERE organization_id=?
            UNION ALL SELECT 'PLAYER',id FROM players WHERE organization_id=?
            UNION ALL SELECT 'TEAM',id FROM teams WHERE organization_id=?
            UNION ALL SELECT 'VENUE',id FROM venues WHERE organization_id=?
            UNION ALL SELECT 'SQUAD',id FROM squads WHERE organization_id=?
            UNION ALL SELECT 'INVITATION',id FROM organization_invitations WHERE organization_id=?
            UNION ALL SELECT 'PLAYER_CLAIM',id FROM player_claims WHERE organization_id=?
            UNION ALL SELECT 'TEAM_MEMBERSHIP',id FROM team_memberships WHERE organization_id=?
            UNION ALL SELECT 'AWARD',id FROM cricket_awards WHERE organization_id=?
        ) SELECT a.id,a.actor_id,a.action,a.resource_type,a.resource_id,a.occurred_at
          FROM audit_events a JOIN resources r ON r.kind=a.resource_type AND r.id=a.resource_id
          WHERE (CAST(? AS text) IS NULL OR a.resource_type=?)
          ORDER BY a.occurred_at DESC,a.id LIMIT ? OFFSET ?""",org,org,org,org,org,org,org,org,org,org,org,resourceType,resourceType,limit,offset)
    }
}
@RestController
@RequestMapping("/api/v1")
class AuditController(private val s:AuditService) {
    @GetMapping("/users/me/security-activity")
    fun account(@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=s.account(p,limit,offset)
    @GetMapping("/organizations/{org}/audit")
    fun organization(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int,@RequestParam(required=false) resourceType:String?)=s.organization(org,p,limit,offset,resourceType)
}
