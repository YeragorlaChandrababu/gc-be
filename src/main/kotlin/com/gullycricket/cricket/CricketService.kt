package com.gullycricket.cricket

import com.gullycricket.identity.SessionPrincipal
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

@Service
class CricketService(private val db:JdbcTemplate) {
    private fun fail(status:HttpStatus,code:String):Nothing = throw ResponseStatusException(status,code)
    private fun missing():Nothing = fail(HttpStatus.NOT_FOUND,"RESOURCE_NOT_FOUND")
    private fun conflict():Nothing = fail(HttpStatus.CONFLICT,"STATE_CONFLICT")
    private fun forbidden():Nothing = fail(HttpStatus.FORBIDDEN,"INSUFFICIENT_PERMISSION")
    private fun bad():Nothing = fail(HttpStatus.BAD_REQUEST,"INVALID_REQUEST")
    private fun role(org:UUID,user:UUID):String? = db.query(
        "SELECT role FROM organization_memberships WHERE organization_id=? AND user_id=?",
        {rs,_->rs.getString(1)},org,user).firstOrNull()
    private fun requireMember(org:UUID,p:SessionPrincipal):String = role(org,p.userId) ?: missing()
    // All organization writes serialize on the organization row before authorization.
    private fun lock(org:UUID) {
        if(db.query("SELECT id FROM organizations WHERE id=? FOR UPDATE",{rs,_->rs.getObject(1,UUID::class.java)},org).isEmpty()) missing()
    }
    private fun manage(org:UUID,p:SessionPrincipal,ownerOnly:Boolean=false) {
        lock(org)
        val r=requireMember(org,p)
        if(r!="OWNER" && (ownerOnly || r!="ADMIN")) forbidden()
    }
    private fun audit(p:SessionPrincipal,action:String,type:String,id:UUID) {
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,?,?,?)",
            UUID.randomUUID(),p.userId,action,type,id)
    }
    private fun page(limit:Int,offset:Int) {
        if(limit !in 1..100 || offset !in 0..100000) bad()
    }
    @Transactional
    fun createOrganization(p:SessionPrincipal,b:OrganizationInput):Created {
        val id=UUID.randomUUID()
        db.update("INSERT INTO organizations(id,name,kind,description,created_by) VALUES (?,?,?,?,?)",id,b.name.trim(),b.kind.name,b.description,p.userId)
        db.update("INSERT INTO organization_memberships(organization_id,user_id,role) VALUES (?,?,'OWNER')",id,p.userId)
        audit(p,"ORGANIZATION_CREATED","ORGANIZATION",id)
        return Created(id)
    }
    fun organizations(p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        page(limit,offset)
        return db.queryForList("SELECT o.id,o.name,o.kind,o.description,m.role FROM organizations o JOIN organization_memberships m ON m.organization_id=o.id WHERE m.user_id=? ORDER BY o.created_at,o.id LIMIT ? OFFSET ?",p.userId,limit,offset)
    }
    @Transactional(readOnly=true)
    fun members(org:UUID,p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        page(limit,offset); requireMember(org,p)
        return db.queryForList("SELECT m.user_id,u.display_name,u.username,m.role,m.joined_at FROM organization_memberships m JOIN users u ON u.id=m.user_id WHERE m.organization_id=? ORDER BY m.joined_at,m.user_id LIMIT ? OFFSET ?",org,limit,offset)
    }
    @Transactional
    fun invite(org:UUID,p:SessionPrincipal,b:InvitationInput):Created {
        manage(org,p,b.role==OrganizationRole.ADMIN)
        if(b.role==OrganizationRole.OWNER) bad()
        if(role(org,b.userId)!=null) conflict()
        if(db.query("SELECT id FROM users WHERE id=? AND status='ACTIVE' FOR NO KEY UPDATE",{rs,_->rs.getObject(1,UUID::class.java)},b.userId).isEmpty()) missing()
        if(db.queryForList("SELECT 1 FROM invitation_blocks WHERE recipient=? AND sender=?",b.userId,p.userId).isNotEmpty()) missing()
        db.update("UPDATE organization_invitations SET status='EXPIRED',decided_at=now() WHERE organization_id=? AND invited_user_id=? AND status='PENDING' AND expires_at<=now()",org,b.userId)
        val id=UUID.randomUUID()
        if(db.update("INSERT INTO organization_invitations(id,organization_id,invited_user_id,invited_by,role) VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING",id,org,b.userId,p.userId,b.role.name)!=1) conflict()
        audit(p,"ORGANIZATION_INVITED","INVITATION",id)
        return Created(id)
    }
    fun invitations(p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        page(limit,offset)
        return db.queryForList("SELECT i.id,i.invited_by,i.organization_id,o.name AS organization_name,i.role,i.expires_at FROM organization_invitations i JOIN organizations o ON o.id=i.organization_id WHERE i.invited_user_id=? AND i.status='PENDING' AND i.expires_at>now() ORDER BY i.created_at,i.id LIMIT ? OFFSET ?",p.userId,limit,offset)
    }
    @Transactional
    fun decideInvitation(id:UUID,p:SessionPrincipal,b:DecisionInput) {
        val org=db.query("SELECT organization_id FROM organization_invitations WHERE id=? AND invited_user_id=?",{rs,_->rs.getObject(1,UUID::class.java)},id,p.userId).firstOrNull() ?: missing()
        lock(org)
        val row=db.queryForList("SELECT role,invited_by FROM organization_invitations WHERE id=? AND invited_user_id=? AND status='PENDING' AND expires_at>now() FOR UPDATE",id,p.userId).firstOrNull() ?: conflict()
        if(b.accept) {
            val inviterRole=role(org,row["invited_by"] as UUID)
            if(inviterRole!="OWNER" && (inviterRole!="ADMIN" || row["role"]=="ADMIN")) conflict()
            if(db.update("INSERT INTO organization_memberships(organization_id,user_id,role) VALUES (?,?,?) ON CONFLICT DO NOTHING",org,p.userId,row["role"])!=1) conflict()
        }
        db.update("UPDATE organization_invitations SET status=?,decided_at=now() WHERE id=?",if(b.accept)"ACCEPTED" else "DECLINED",id)
        audit(p,"INVITATION_DECIDED","INVITATION",id)
    }
    @Transactional
    fun setRole(org:UUID,user:UUID,p:SessionPrincipal,b:RoleInput) {
        manage(org,p,true)
        val current=role(org,user) ?: missing()
        if(current=="OWNER" || b.role==OrganizationRole.OWNER) bad()
        db.update("UPDATE organization_memberships SET role=? WHERE organization_id=? AND user_id=?",b.role.name,org,user)
        audit(p,"MEMBERSHIP_ROLE_CHANGED","USER",user)
    }
    @Transactional
    fun transfer(org:UUID,p:SessionPrincipal,b:OwnerInput) {
        manage(org,p,true)
        if(b.userId==p.userId || role(org,b.userId)==null) bad()
        if(db.query("SELECT id FROM users WHERE id=? AND status='ACTIVE' FOR NO KEY UPDATE",{rs,_->rs.getObject(1,UUID::class.java)},b.userId).isEmpty()) conflict()
        db.update("UPDATE organization_memberships SET role='ADMIN' WHERE organization_id=? AND user_id=?",org,p.userId)
        db.update("UPDATE organization_memberships SET role='OWNER' WHERE organization_id=? AND user_id=?",org,b.userId)
        audit(p,"ORGANIZATION_OWNER_TRANSFERRED","ORGANIZATION",org)
    }
    @Transactional
    fun createPlayer(org:UUID,p:SessionPrincipal,b:PlayerInput):Created {
        manage(org,p)
        val id=UUID.randomUUID()
        db.update("INSERT INTO players(id,organization_id,display_name,batting_style,bowling_style,playing_role,created_by) VALUES (?,?,?,?,?,?,?)",
            id,org,b.displayName.trim(),b.battingStyle.name,b.bowlingStyle.name,b.playingRole.name,p.userId)
        audit(p,"PLAYER_CREATED","PLAYER",id)
        return Created(id)
    }
    @Transactional(readOnly=true)
    fun players(org:UUID,p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        page(limit,offset); requireMember(org,p)
        return db.queryForList("SELECT id,display_name,batting_style,bowling_style,playing_role,user_id IS NOT NULL AS claimed,COALESCE(user_id=?,false) AS mine,(SELECT id FROM player_claims c WHERE c.player_id=players.id AND c.claimant_id=? AND c.status='PENDING') AS pending_claim,EXISTS(SELECT 1 FROM players linked WHERE linked.user_id=?) AS account_linked,COALESCE((SELECT string_agg(t.name,', ' ORDER BY t.name) FROM team_memberships m JOIN teams t ON t.id=m.team_id WHERE m.player_id=players.id AND m.left_at IS NULL),'') AS active_teams,created_at,(SELECT updated_at FROM resource_photos ph WHERE ph.player_id=players.id) AS photo_version FROM players WHERE organization_id=? ORDER BY created_at,id LIMIT ? OFFSET ?",p.userId,p.userId,p.userId,org,limit,offset)
    }
    @Transactional
    fun claim(org:UUID,player:UUID,p:SessionPrincipal):Created {
        lock(org); requireMember(org,p)
        val row=db.queryForList("SELECT user_id FROM players WHERE organization_id=? AND id=?",org,player).firstOrNull() ?: missing()
        if(row["user_id"]!=null) conflict()
        if(db.queryForObject("SELECT EXISTS(SELECT 1 FROM players WHERE user_id=?)",Boolean::class.java,p.userId)==true) conflict()
        val pending=db.query("SELECT id FROM player_claims WHERE organization_id=? AND player_id=? AND claimant_id=? AND status='PENDING'",{rs,_->rs.getObject(1,UUID::class.java)},org,player,p.userId).firstOrNull()
        if(pending!=null)return Created(pending)
        val id=UUID.randomUUID()
        if(db.update("INSERT INTO player_claims(id,organization_id,player_id,claimant_id) VALUES (?,?,?,?) ON CONFLICT DO NOTHING",id,org,player,p.userId)!=1) conflict()
        audit(p,"PLAYER_CLAIM_REQUESTED","PLAYER_CLAIM",id)
        return Created(id)
    }
    @Transactional(readOnly=true)
    fun claims(org:UUID,p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        page(limit,offset); val r=requireMember(org,p)
        return db.queryForList("SELECT id,player_id,claimant_id,status,requested_at,reviewed_at,(SELECT display_name FROM players WHERE id=player_claims.player_id) AS player_name,(SELECT display_name FROM users WHERE id=player_claims.claimant_id) AS claimant_name,(SELECT username FROM users WHERE id=player_claims.claimant_id) AS claimant_username FROM player_claims WHERE organization_id=? AND (CAST(? AS boolean) OR claimant_id=?) ORDER BY (status='PENDING') DESC,requested_at DESC,id LIMIT ? OFFSET ?",org,r!="MEMBER",p.userId,limit,offset)
    }
    @Transactional
    fun review(org:UUID,id:UUID,p:SessionPrincipal,b:ClaimReview) {
        manage(org,p)
        val row=db.queryForList("SELECT player_id,claimant_id FROM player_claims WHERE organization_id=? AND id=? AND status='PENDING'",org,id).firstOrNull() ?: missing()
        val claimant=row["claimant_id"] as UUID
        val player=row["player_id"] as UUID
        if(claimant==p.userId) forbidden()
        if(b.approve) {
            if(role(org,claimant)==null) conflict()
            if(db.query("SELECT id FROM users WHERE id=? AND status='ACTIVE' AND email_verified_at IS NOT NULL FOR NO KEY UPDATE",{rs,_->rs.getObject(1,UUID::class.java)},claimant).isEmpty()) conflict()
            if(db.query("SELECT id FROM players WHERE user_id=?",{rs,_->rs.getObject(1,UUID::class.java)},claimant).isNotEmpty()) conflict()
            if(db.update("UPDATE players SET user_id=? WHERE organization_id=? AND id=? AND user_id IS NULL",claimant,org,player)!=1) conflict()
            db.update("UPDATE player_claims SET status='REJECTED',reviewed_at=now(),reviewed_by=?,review_note='Another claim approved' WHERE player_id=? AND id<>? AND status='PENDING'",p.userId,player,id)
        }
        db.update("UPDATE player_claims SET status=?,reviewed_by=?,reviewed_at=now(),review_note=? WHERE id=?",if(b.approve)"APPROVED" else "REJECTED",p.userId,b.note,id)
        audit(p,"PLAYER_CLAIM_REVIEWED","PLAYER_CLAIM",id)
    }
    @Transactional
    fun createTeam(org:UUID,p:SessionPrincipal,b:TeamInput):Created {
        manage(org,p)
        val id=UUID.randomUUID()
        if(db.update("INSERT INTO teams(id,organization_id,name,description) VALUES (?,?,?,?) ON CONFLICT DO NOTHING",id,org,b.name.trim(),b.description)!=1) conflict()
        audit(p,"TEAM_CREATED","TEAM",id)
        return Created(id)
    }
    @Transactional(readOnly=true)
    fun teams(org:UUID,p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        page(limit,offset); requireMember(org,p)
        return db.queryForList("SELECT id,name,description,created_at,(SELECT updated_at FROM resource_photos ph WHERE ph.team_id=teams.id) AS photo_version,(SELECT count(*) FROM team_memberships tm WHERE tm.team_id=teams.id AND tm.left_at IS NULL) AS roster_count,(SELECT count(*) FROM squads sq WHERE sq.team_id=teams.id) AS squads FROM teams WHERE organization_id=? ORDER BY created_at,id LIMIT ? OFFSET ?",org,limit,offset)
    }
    private fun teamExists(org:UUID,team:UUID) {
        if(db.query("SELECT id FROM teams WHERE organization_id=? AND id=?",{rs,_->rs.getObject(1,UUID::class.java)},org,team).isEmpty()) missing()
    }
    @Transactional
    fun addRoster(org:UUID,team:UUID,p:SessionPrincipal,b:RosterInput):Created {
        manage(org,p); teamExists(org,team)
        if(db.query("SELECT id FROM players WHERE organization_id=? AND id=?",{rs,_->rs.getObject(1,UUID::class.java)},org,b.playerId).isEmpty()) missing()
        val id=UUID.randomUUID()
        if(db.update("INSERT INTO team_memberships(id,organization_id,team_id,player_id,jersey_number) VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING",id,org,team,b.playerId,b.jerseyNumber)!=1) conflict()
        audit(p,"TEAM_PLAYER_ADDED","TEAM_MEMBERSHIP",id)
        return Created(id)
    }
    @Transactional(readOnly=true)
    fun roster(org:UUID,team:UUID,p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        page(limit,offset); requireMember(org,p); teamExists(org,team)
        return db.queryForList("SELECT m.id,m.player_id,p.display_name,p.playing_role,(SELECT updated_at FROM resource_photos ph WHERE ph.player_id=p.id) AS photo_version,m.jersey_number,m.joined_at,m.left_at FROM team_memberships m JOIN players p ON p.id=m.player_id WHERE m.organization_id=? AND m.team_id=? ORDER BY (m.left_at IS NULL) DESC,m.joined_at,m.id LIMIT ? OFFSET ?",org,team,limit,offset)
    }
    @Transactional
    fun removeRoster(org:UUID,team:UUID,id:UUID,p:SessionPrincipal) {
        manage(org,p)
        if(db.update("UPDATE team_memberships SET left_at=now() WHERE organization_id=? AND team_id=? AND id=? AND left_at IS NULL",org,team,id)!=1) missing()
        audit(p,"TEAM_PLAYER_REMOVED","TEAM_MEMBERSHIP",id)
    }
    @Transactional
    fun createVenue(org:UUID,p:SessionPrincipal,b:VenueInput):Created {
        manage(org,p)
        val id=UUID.randomUUID()
        db.update("INSERT INTO venues(id,organization_id,name,address,surface) VALUES (?,?,?,?,?)",id,org,b.name.trim(),b.address,b.surface.name)
        audit(p,"VENUE_CREATED","VENUE",id)
        return Created(id)
    }
    @Transactional(readOnly=true)
    fun venues(org:UUID,p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        page(limit,offset); requireMember(org,p)
        return db.queryForList("SELECT id,name,address,surface,created_at,(SELECT updated_at FROM resource_photos ph WHERE ph.venue_id=venues.id) AS photo_version,(SELECT count(*) FROM matches m WHERE m.venue_id=venues.id) AS match_count,(SELECT count(*) FROM matches m WHERE m.venue_id=venues.id AND m.status IN ('COMPLETED','CORRECTED_FINALIZED')) AS completed_count,(SELECT max(m.scheduled_start) FROM matches m WHERE m.venue_id=venues.id AND m.status IN ('COMPLETED','CORRECTED_FINALIZED')) AS last_match,(SELECT min(m.scheduled_start) FROM matches m WHERE m.venue_id=venues.id AND m.scheduled_start>=now() AND m.status IN ('SCHEDULED','READY')) AS next_match FROM venues WHERE organization_id=? ORDER BY created_at,id LIMIT ? OFFSET ?",org,limit,offset)
    }

    @Transactional
    fun withdraw(org:UUID,id:UUID,p:SessionPrincipal){
        lock(org);requireMember(org,p)
        if(db.update("UPDATE player_claims SET status='CANCELLED' WHERE organization_id=? AND id=? AND claimant_id=? AND status='PENDING'",org,id,p.userId)!=1) conflict()
        audit(p,"PLAYER_CLAIM_CANCELLED","PLAYER_CLAIM",id)
    }
    @Transactional
    fun jersey(org:UUID,team:UUID,id:UUID,p:SessionPrincipal,b:RosterInput){
        manage(org,p)
        try{
            if(db.update("UPDATE team_memberships SET jersey_number=? WHERE organization_id=? AND team_id=? AND id=? AND player_id=? AND left_at IS NULL",b.jerseyNumber,org,team,id,b.playerId)!=1)missing()
        }catch(_:org.springframework.dao.DuplicateKeyException){conflict()}
        audit(p,"JERSEY_CHANGED","TEAM_MEMBERSHIP",id)
    }
    @Transactional
    fun updatePlayer(org:UUID,id:UUID,p:SessionPrincipal,b:PlayerInput){
        manage(org,p)
        try{
            if(db.update("UPDATE players SET display_name=?,batting_style=?,bowling_style=?,playing_role=? WHERE organization_id=? AND id=?",b.displayName.trim(),b.battingStyle.name,b.bowlingStyle.name,b.playingRole.name,org,id)!=1)missing()
        }catch(_:org.springframework.dao.DuplicateKeyException){conflict()}
        audit(p,"PLAYER_UPDATED","PLAYER",id)
    }

    @Transactional
    fun updateTeam(org:UUID,id:UUID,p:SessionPrincipal,b:TeamInput){
        manage(org,p)
        try{
            if(db.update("UPDATE teams SET name=?,description=? WHERE organization_id=? AND id=?",b.name.trim(),b.description,org,id)!=1)missing()
        }catch(_:org.springframework.dao.DuplicateKeyException){conflict()}
        audit(p,"TEAM_UPDATED","TEAM",id)
    }

    @Transactional
    fun updateVenue(org:UUID,id:UUID,p:SessionPrincipal,b:VenueInput){
        manage(org,p)
        try{
            if(db.update("UPDATE venues SET name=?,address=?,surface=? WHERE organization_id=? AND id=?",b.name.trim(),b.address,b.surface.name,org,id)!=1)missing()
        }catch(_:org.springframework.dao.DuplicateKeyException){conflict()}
        audit(p,"VENUE_UPDATED","VENUE",id)
    }
}
