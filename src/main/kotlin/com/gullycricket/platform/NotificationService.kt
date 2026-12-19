package com.gullycricket.platform

import com.gullycricket.identity.SessionPrincipal
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

data class NotificationPreferences(val invitations:Boolean=true,val claims:Boolean=true,val matchResults:Boolean=true)
data class Inbox(val notifications:List<Map<String,Any>>,val unread:Long)
@Service
class NotificationService(private val db:JdbcTemplate) {
    private fun missing():Nothing=throw ResponseStatusException(HttpStatus.NOT_FOUND)
    private fun page(limit:Int,offset:Int){if(limit !in 1..100 || offset !in 0..100000)throw ResponseStatusException(HttpStatus.BAD_REQUEST)}
    private val visible="""(n.kind<>'MATCH_RESULT' OR EXISTS(SELECT 1 FROM matches m WHERE m.id=n.resource_id
        AND (m.visibility='PUBLIC' OR EXISTS(SELECT 1 FROM organization_memberships om WHERE om.organization_id=m.organization_id AND om.user_id=n.user_id))))"""
    fun preferences(p:SessionPrincipal):NotificationPreferences =
        db.query("SELECT invitations,claims,match_results FROM notification_preferences WHERE user_id=?",
            {rs,_->NotificationPreferences(rs.getBoolean(1),rs.getBoolean(2),rs.getBoolean(3))},p.userId).firstOrNull()?:NotificationPreferences()
    @Transactional
    fun setPreferences(p:SessionPrincipal,b:NotificationPreferences):NotificationPreferences {
        db.update("INSERT INTO notification_preferences(user_id,invitations,claims,match_results) VALUES (?,?,?,?) ON CONFLICT(user_id) DO UPDATE SET invitations=excluded.invitations,claims=excluded.claims,match_results=excluded.match_results",
            p.userId,b.invitations,b.claims,b.matchResults)
        return b
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    fun inbox(p:SessionPrincipal,limit:Int,offset:Int,unreadOnly:Boolean):Inbox {
        page(limit,offset)
        val filter=if(unreadOnly)" AND n.read_at IS NULL" else ""
        val rows=db.queryForList("""
            SELECT n.id,n.kind,n.resource_id,n.created_at,n.read_at,
                h.name AS home,a.name AS away,w.name AS winner,r.outcome,r.margin,r.margin_unit,
                CASE WHEN m.visibility='PUBLIC' THEN m.id END AS public_match_id,
                CASE WHEN m.visibility<>'PUBLIC' THEN m.organization_id END AS member_org_id,
                o.name AS organization_name,i.status AS invitation_status,c.status AS claim_status
            FROM notifications n
            LEFT JOIN matches m ON n.kind='MATCH_RESULT' AND m.id=n.resource_id
            LEFT JOIN teams h ON h.id=m.home_team_id LEFT JOIN teams a ON a.id=m.away_team_id
            LEFT JOIN match_results r ON r.match_id=m.id LEFT JOIN teams w ON w.id=r.winner_team_id
            LEFT JOIN organization_invitations i ON n.kind='INVITATION' AND i.id=n.resource_id AND i.invited_user_id=n.user_id
            LEFT JOIN organizations o ON o.id=i.organization_id
            LEFT JOIN player_claims c ON n.kind='CLAIM_REVIEW' AND c.id=n.resource_id AND c.claimant_id=n.user_id
            WHERE n.user_id=? AND $visible $filter ORDER BY n.created_at DESC,n.id LIMIT ? OFFSET ?
        """.trimIndent(),p.userId,limit,offset)
        val unread=db.queryForObject("SELECT count(*) FROM notifications n WHERE n.user_id=? AND n.read_at IS NULL AND $visible",Long::class.java,p.userId)?:0L
        return Inbox(rows,unread)
    }
    @Transactional
    fun read(p:SessionPrincipal,id:UUID) {
        if(db.update("UPDATE notifications n SET read_at=coalesce(read_at,now()) WHERE n.user_id=? AND n.id=? AND $visible",p.userId,id)!=1)missing()
    }
    @Transactional
    fun readAll(p:SessionPrincipal) {
        db.update("UPDATE notifications n SET read_at=now() WHERE n.user_id=? AND n.read_at IS NULL AND $visible",p.userId)
    }
    @Transactional
    fun follow(p:SessionPrincipal,id:UUID) {
        val org=db.query("SELECT organization_id FROM matches WHERE id=?",{rs,_->rs.getObject(1,UUID::class.java)},id).firstOrNull()?:missing()
        db.query("SELECT id FROM organizations WHERE id=? FOR UPDATE",{rs,_->rs.getObject(1)},org)
        if(db.query("SELECT m.id FROM matches m WHERE m.id=? AND (m.visibility='PUBLIC' OR EXISTS(SELECT 1 FROM organization_memberships om WHERE om.organization_id=m.organization_id AND om.user_id=?))",{rs,_->rs.getObject(1)},id,p.userId).isEmpty())missing()
        db.update("INSERT INTO followed_matches(user_id,match_id) VALUES (?,?) ON CONFLICT DO NOTHING",p.userId,id)
    }
    @Transactional
    fun unfollow(p:SessionPrincipal,id:UUID) {
        db.update("DELETE FROM followed_matches WHERE user_id=? AND match_id=?",p.userId,id)
    }
    fun follows(p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        page(limit,offset)
        return db.queryForList("""SELECT m.id,h.name AS home,a.name AS away,m.status,m.revision,m.scheduled_start,
            CASE WHEN m.visibility='PUBLIC' THEN m.id END AS public_match_id,CASE WHEN m.visibility<>'PUBLIC' THEN m.organization_id END AS member_org_id,w.name AS winner,r.outcome,r.margin,r.margin_unit
            FROM followed_matches f JOIN matches m ON m.id=f.match_id JOIN teams h ON h.id=m.home_team_id JOIN teams a ON a.id=m.away_team_id
            LEFT JOIN match_results r ON r.match_id=m.id LEFT JOIN teams w ON w.id=r.winner_team_id
            WHERE f.user_id=? AND (m.visibility='PUBLIC' OR EXISTS(SELECT 1 FROM organization_memberships om WHERE om.organization_id=m.organization_id AND om.user_id=f.user_id))
            ORDER BY f.created_at DESC,m.id LIMIT ? OFFSET ?""",p.userId,limit,offset)
    }
}
