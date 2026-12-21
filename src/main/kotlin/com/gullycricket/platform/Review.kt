package com.gullycricket.platform

import com.gullycricket.identity.SessionPrincipal
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

enum class ReviewDecision { DISMISSED, REMOVED_PHOTO, ACTION_TAKEN }
data class ReviewInput(val decision:ReviewDecision,val revision:UUID?=null)

@RestController
@RequestMapping("/api/v1/moderation")
class ReviewController(private val db:JdbcTemplate) {
    companion object {
        const val GRANTS="""club_moderators g JOIN organization_memberships m USING(organization_id,user_id)"""
        const val ELIGIBLE="""m.user_id=? AND m.role IN ('OWNER','ADMIN')"""
        const val ACCESS=""" FROM safety_reports r JOIN club_moderators g ON g.organization_id=r.organization_id
          JOIN organization_memberships m ON m.organization_id=g.organization_id AND m.user_id=g.user_id """
        const val OPEN=""" AND r.reviewed_at IS NULL AND NOT (r.kind='MEMBER' AND r.target=m.user_id) """
        const val PHOTO="""p.organization_id=r.organization_id AND p.revision=r.reported_revision AND p.updated_at<=r.created_at
          AND ((r.kind='TEAM' AND p.team_id=r.target) OR (r.kind='VENUE' AND p.venue_id=r.target)
          OR (r.kind='PLAYER' AND p.player_id=r.target))"""
    }
    private fun unavailable():Nothing=throw ResponseStatusException(HttpStatus.NOT_FOUND)
    private fun conflict():Nothing=throw ResponseStatusException(HttpStatus.CONFLICT)
    private fun <T:Any> privateResponse(value:T)=ResponseEntity.ok().header("Cache-Control","private, no-store").body(value)

    @GetMapping
    fun queue(@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="0") offset:Int) : ResponseEntity<List<Map<String,Any>>> {
        if(offset !in 0..100000)throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        if(db.queryForList("SELECT 1 FROM $GRANTS WHERE $ELIGIBLE LIMIT 1",p.userId).isEmpty())
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        val rows=db.queryForList("""SELECT r.id,r.reason,r.kind,r.created_at,o.name AS club,
          CASE r.kind WHEN 'PLAYER' THEN a.display_name WHEN 'TEAM' THEN t.name WHEN 'VENUE' THEN v.name
          WHEN 'MEMBER' THEN u.display_name || ' (@' || u.username || ')' END AS label,
          EXISTS(SELECT 1 FROM resource_photos p WHERE $PHOTO) AS preview
          $ACCESS JOIN organizations o ON o.id=r.organization_id
          LEFT JOIN players a ON r.kind='PLAYER' AND a.organization_id=r.organization_id AND a.id=r.target
          LEFT JOIN teams t ON r.kind='TEAM' AND t.organization_id=r.organization_id AND t.id=r.target
          LEFT JOIN venues v ON r.kind='VENUE' AND v.organization_id=r.organization_id AND v.id=r.target
          LEFT JOIN organization_memberships member ON r.kind='MEMBER' AND member.organization_id=r.organization_id AND member.user_id=r.target
          LEFT JOIN users u ON u.id=member.user_id
          WHERE $ELIGIBLE $OPEN ORDER BY r.created_at,r.id LIMIT 21 OFFSET ?""",p.userId,offset)
        return privateResponse(rows)
    }

    @GetMapping("/{ticket}/photo")
    fun photo(@AuthenticationPrincipal p:SessionPrincipal,@PathVariable ticket:UUID):ResponseEntity<Map<String,Any>> {
        val image=db.queryForList("SELECT p.image,p.revision $ACCESS JOIN resource_photos p ON $PHOTO WHERE $ELIGIBLE $OPEN AND r.id=?",
            p.userId,ticket).singleOrNull()?:unavailable()
        return privateResponse(image)
    }

    @Transactional @PostMapping("/{ticket}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun decide(@AuthenticationPrincipal p:SessionPrincipal,@PathVariable ticket:UUID,@RequestBody input:ReviewInput) {
        if(db.queryForList("SELECT r.id $ACCESS WHERE $ELIGIBLE $OPEN AND r.id=? FOR UPDATE OF r FOR SHARE OF m,g",
            p.userId,ticket).isEmpty())unavailable()
        val stamp=if(input.decision==ReviewDecision.REMOVED_PHOTO){
            val revision=input.revision?:conflict()
            db.queryForList("""SELECT p.updated_at FROM resource_photos p JOIN safety_reports r ON $PHOTO
              WHERE r.id=? AND p.revision=? AND r.reason='PHOTO' FOR UPDATE OF p""",ticket,revision)
                .singleOrNull()?.get("updated_at")?:conflict()
        }else null
        db.queryForList("SELECT resolve_safety_report(?,?,?::timestamptz)",ticket,input.decision.name,stamp)
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES(?,?,'REPORT_REVIEWED','REPORT',?)",
            UUID.randomUUID(),p.userId,ticket)
    }
}
