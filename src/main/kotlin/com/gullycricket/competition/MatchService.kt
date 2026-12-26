package com.gullycricket.competition

import com.gullycricket.cricket.Created
import com.gullycricket.identity.SessionPrincipal
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.time.Duration
import java.sql.Timestamp
import java.util.UUID

@Service
class MatchService(private val db:JdbcTemplate) {
    private fun missing():Nothing=throw ResponseStatusException(HttpStatus.NOT_FOUND,"RESOURCE_NOT_FOUND")
    private fun forbidden():Nothing=throw ResponseStatusException(HttpStatus.FORBIDDEN,"INSUFFICIENT_PERMISSION")
    private fun conflict():Nothing=throw ResponseStatusException(HttpStatus.CONFLICT,"STATE_CONFLICT")
    private fun bad():Nothing=throw ResponseStatusException(HttpStatus.BAD_REQUEST,"INVALID_REQUEST")
    private fun exists(sql:String,vararg args:Any?):Boolean =
        db.query(sql,{rs,_->rs.getObject(1)},*args).isNotEmpty()
    private fun member(org:UUID,p:SessionPrincipal):String =
        db.query("SELECT role FROM organization_memberships WHERE organization_id=? AND user_id=?",{rs,_->rs.getString(1)},org,p.userId).firstOrNull()?:missing()
    private fun lock(org:UUID) {
        if(!exists("SELECT id FROM organizations WHERE id=? FOR UPDATE",org)) missing()
    }
    private fun admin(org:UUID,p:SessionPrincipal) {
        lock(org)
        if(member(org,p)=="MEMBER") forbidden()
    }
    private fun teamExists(org:UUID,team:UUID) {
        if(!exists("SELECT id FROM teams WHERE organization_id=? AND id=?",org,team)) missing()
    }
    private fun teamManage(org:UUID,team:UUID,p:SessionPrincipal) {
        lock(org); val r=member(org,p);teamExists(org,team)
        if(r=="MEMBER" && !exists("SELECT tr.user_id FROM team_roles tr WHERE tr.organization_id=? AND tr.team_id=? AND tr.user_id=? AND (tr.role IN ('MANAGER','COACH') OR (tr.role='CAPTAIN' AND EXISTS (SELECT 1 FROM players p JOIN team_memberships m ON m.player_id=p.id WHERE p.user_id=tr.user_id AND m.team_id=tr.team_id AND m.left_at IS NULL)))",org,team,p.userId)) forbidden()
    }
    private fun audit(p:SessionPrincipal,action:String,type:String,id:UUID) {
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,?,?,?)",UUID.randomUUID(),p.userId,action,type,id)
    }
    private fun eligible(org:UUID,team:UUID,player:UUID):Boolean =
        exists("SELECT id FROM team_memberships WHERE organization_id=? AND team_id=? AND player_id=? AND left_at IS NULL",org,team,player)
    @Transactional
    fun grantRole(org:UUID,team:UUID,p:SessionPrincipal,b:TeamRoleInput) {
        admin(org,p);teamExists(org,team)
        if(!exists("SELECT m.user_id FROM organization_memberships m JOIN users u ON u.id=m.user_id WHERE m.organization_id=? AND m.user_id=? AND u.status='ACTIVE'",org,b.userId)) missing()
        if(b.role in setOf(TeamRole.CAPTAIN,TeamRole.VICE_CAPTAIN) &&
            !exists("SELECT p.id FROM players p JOIN team_memberships m ON m.player_id=p.id WHERE p.organization_id=? AND p.user_id=? AND m.team_id=? AND m.left_at IS NULL",org,b.userId,team)) conflict()
        if(db.update("INSERT INTO team_roles(organization_id,team_id,user_id,role) VALUES (?,?,?,?) ON CONFLICT DO NOTHING",org,team,b.userId,b.role.name)!=1) conflict()
        audit(p,"TEAM_ROLE_GRANTED","TEAM",team)
    }
    @Transactional
    fun revokeRole(org:UUID,team:UUID,p:SessionPrincipal,user:UUID,role:TeamRole) {
        admin(org,p);teamExists(org,team)
        if(db.update("DELETE FROM team_roles WHERE organization_id=? AND team_id=? AND user_id=? AND role=?",org,team,user,role.name)!=1) missing()
        audit(p,"TEAM_ROLE_REVOKED","TEAM",team)
    }
    fun roles(org:UUID,team:UUID,p:SessionPrincipal):List<Map<String,Any>> {
        member(org,p);teamExists(org,team)
        return db.queryForList("SELECT user_id,role FROM team_roles WHERE organization_id=? AND team_id=? ORDER BY role,user_id",org,team)
    }
    @Transactional
    fun createSquad(org:UUID,team:UUID,p:SessionPrincipal,b:SquadInput):Created {
        teamManage(org,team,p)
        val id=UUID.randomUUID()
        if(db.update("INSERT INTO squads(id,organization_id,team_id,name,season) VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING",id,org,team,b.name.trim(),b.season.trim())!=1) conflict()
        audit(p,"SQUAD_CREATED","SQUAD",id);return Created(id)
    }
    @Transactional
    fun editSquad(org:UUID,team:UUID,id:UUID,p:SessionPrincipal,b:SquadInput){
        teamManage(org,team,p)
        try{
            if(db.update("UPDATE squads SET name=?,season=? WHERE organization_id=? AND team_id=? AND id=?",b.name.trim(),b.season.trim(),org,team,id)!=1)missing()
        }catch(_:org.springframework.dao.DuplicateKeyException){conflict()}
        audit(p,"SQUAD_UPDATED","SQUAD",id)
    }
    @Transactional
    fun replaceSquad(org:UUID,team:UUID,id:UUID,p:SessionPrincipal,b:SquadPlayers) {
        teamManage(org,team,p)
        if(!exists("SELECT id FROM squads WHERE organization_id=? AND team_id=? AND id=?",org,team,id)) missing()
        if(b.playerIds.size!=b.playerIds.toSet().size) bad()
        if(b.playerIds.any{!eligible(org,team,it)}) conflict()
        db.update("DELETE FROM squad_members WHERE organization_id=? AND squad_id=?",org,id)
        b.playerIds.forEach{db.update("INSERT INTO squad_members(organization_id,squad_id,player_id) VALUES (?,?,?)",org,id,it)}
        audit(p,"SQUAD_UPDATED","SQUAD",id)
    }
    fun squads(org:UUID,team:UUID,p:SessionPrincipal):List<Map<String,Any>> {
        member(org,p);teamExists(org,team)
        return db.queryForList("SELECT id,name,season,(SELECT count(*) FROM squad_members sm WHERE sm.squad_id=squads.id) AS player_count FROM squads WHERE organization_id=? AND team_id=? ORDER BY created_at,id LIMIT 100",org,team)
    }
    fun squadPlayers(org:UUID,team:UUID,id:UUID,p:SessionPrincipal):List<Map<String,Any>> {
        member(org,p)
        if(!exists("SELECT id FROM squads WHERE organization_id=? AND team_id=? AND id=?",org,team,id)) missing()
        return db.queryForList("SELECT p.id,p.display_name,p.playing_role,(SELECT updated_at FROM resource_photos ph WHERE ph.player_id=p.id) AS photo_version FROM squad_members s JOIN players p ON p.id=s.player_id WHERE s.organization_id=? AND s.squad_id=? ORDER BY p.display_name,p.id",org,id)
    }
    private fun validateSchedule(org:UUID,p:SessionPrincipal,b:MatchInput,exclude:UUID?=null) {
        if(b.publicPlayerNames && !b.publishMatch)bad()
        if(b.publishMatch && member(org,p) !in setOf("OWNER","ADMIN"))forbidden()
        val expected=when(b.format){MatchFormat.T5->5;MatchFormat.T10->10;MatchFormat.T20->20;MatchFormat.ODI->50;MatchFormat.CUSTOM,MatchFormat.SHORT_PITCH->b.overs}
        if(b.maxBowlerOvers !in 0..b.overs || b.retireAt !in 0..999 ||
            (b.maxBowlerOvers>0 && b.maxBowlerOvers*b.teamSize<b.overs) ||
            (b.format in setOf(MatchFormat.T20,MatchFormat.ODI) && (b.maxBowlerOvers!=0 || b.retireAt!=0)))bad()
        if(b.format!=MatchFormat.SHORT_PITCH && (b.sixOut || !b.wideRun || !b.noBallRun || !b.freeHitEnabled || b.lastBatter || b.consecutiveOvers || b.oneTip))bad()
        if(b.homeTeamId==b.awayTeamId || b.overs!=expected || b.overs !in 1..50 || b.teamSize !in 2..11 ||
            !b.scheduledEnd.isAfter(b.scheduledStart) || Duration.between(b.scheduledStart,b.scheduledEnd)>Duration.ofDays(1)) bad()
        requireBowlingCapacity(b.format.name,b.teamSize)
        teamExists(org,b.homeTeamId);teamExists(org,b.awayTeamId)
        if(!exists("SELECT id FROM venues WHERE organization_id=? AND id=?",org,b.venueId)) missing()
        listOf(b.homeTeamId to b.homeSquadId,b.awayTeamId to b.awaySquadId).forEach{(team,squad)->
            if(squad!=null && !exists("SELECT id FROM squads WHERE organization_id=? AND team_id=? AND id=?",org,team,squad)) missing()
        }
        if(exists("SELECT id FROM matches WHERE organization_id=? AND id IS DISTINCT FROM CAST(? AS uuid) AND status NOT IN ('CANCELLED','ABANDONED') AND scheduled_start<? AND scheduled_end>? AND (venue_id=? OR home_team_id IN (?,?) OR away_team_id IN (?,?))",
            org,exclude,Timestamp.from(b.scheduledEnd),Timestamp.from(b.scheduledStart),b.venueId,b.homeTeamId,b.awayTeamId,b.homeTeamId,b.awayTeamId)) conflict()
    }
    @Transactional
    fun editMatch(org:UUID,id:UUID,p:SessionPrincipal,revision:Long,b:MatchInput){
        admin(org,p)
        val row=db.queryForList("SELECT * FROM matches WHERE organization_id=? AND id=? FOR UPDATE",org,id).singleOrNull()?:missing()
        scheduled(row)
        if(row["kind"]=="TOURNAMENT" || (row["revision"] as Number).toLong()!=revision)conflict()
        validateSchedule(org,p,b,id)
        if(exists("SELECT player_id FROM match_lineups WHERE match_id=?",id) &&
            (row["home_team_id"]!=b.homeTeamId || row["away_team_id"]!=b.awayTeamId ||
            row["home_squad_id"]!=b.homeSquadId || row["away_squad_id"]!=b.awaySquadId ||
            (row["team_size"] as Number).toInt()!=b.teamSize))conflict()
        db.update("""UPDATE matches SET home_team_id=?,away_team_id=?,venue_id=?,home_squad_id=?,away_squad_id=?,
            kind=?,format=?,overs=?,team_size=?,scheduled_start=?,scheduled_end=?,six_out=?,wide_run=?,no_ball_run=?,
            free_hit_enabled=?,last_batter=?,consecutive_overs=?,one_tip=?,max_bowler_overs=?,retire_at=?,revision=revision+1 WHERE id=?""",
            b.homeTeamId,b.awayTeamId,b.venueId,b.homeSquadId,b.awaySquadId,b.kind.name,b.format.name,b.overs,b.teamSize,
            Timestamp.from(b.scheduledStart),Timestamp.from(b.scheduledEnd),b.sixOut,b.wideRun,b.noBallRun,b.freeHitEnabled,
            b.lastBatter,b.consecutiveOvers,b.oneTip,b.maxBowlerOvers,b.retireAt,id)
        audit(p,"MATCH_EDITED","MATCH",id)
    }
    @Transactional
    fun schedule(org:UUID,p:SessionPrincipal,b:MatchInput):Created {
        admin(org,p)
        validateSchedule(org,p,b)
        val id=UUID.randomUUID()
        db.update("INSERT INTO matches(id,organization_id,home_team_id,away_team_id,venue_id,home_squad_id,away_squad_id,kind,format,overs,team_size,scheduled_start,scheduled_end,created_by,six_out,wide_run,no_ball_run,free_hit_enabled,last_batter,consecutive_overs,one_tip,max_bowler_overs,retire_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            id,org,b.homeTeamId,b.awayTeamId,b.venueId,b.homeSquadId,b.awaySquadId,b.kind.name,b.format.name,b.overs,b.teamSize,Timestamp.from(b.scheduledStart),Timestamp.from(b.scheduledEnd),p.userId,b.sixOut,b.wideRun,b.noBallRun,b.freeHitEnabled,b.lastBatter,b.consecutiveOvers,b.oneTip,b.maxBowlerOvers,b.retireAt)
        if(b.publishMatch){
            db.update("UPDATE matches SET visibility='PUBLIC',public_player_names=? WHERE id=?",b.publicPlayerNames,id)
            audit(p,"MATCH_VISIBILITY_PUBLIC","MATCH",id)
        }
        history(id,p,null,"SCHEDULED",null)
        return Created(id)
    }
    @Transactional
    fun reschedule(org:UUID,id:UUID,p:SessionPrincipal,revision:Long,b:com.gullycricket.tournament.FixtureSchedule){
        admin(org,p)
        val row=db.queryForList("SELECT * FROM matches WHERE organization_id=? AND id=? FOR UPDATE",org,id).singleOrNull()?:missing()
        if(row["status"] !in setOf("SCHEDULED","READY") || (row["revision"] as Number).toLong()!=revision)conflict()
        if(!b.scheduledEnd.isAfter(b.scheduledStart) || Duration.between(b.scheduledStart,b.scheduledEnd)>Duration.ofDays(1))bad()
        if(!exists("SELECT id FROM venues WHERE organization_id=? AND id=?",org,b.venueId))missing()
        val start=Timestamp.from(b.scheduledStart)
        val end=Timestamp.from(b.scheduledEnd)
        val home=row["home_team_id"]
        val away=row["away_team_id"]
        if(exists("""SELECT id FROM matches WHERE organization_id=? AND id<>? AND status NOT IN ('CANCELLED','ABANDONED')
            AND scheduled_start<? AND scheduled_end>? AND (venue_id=? OR home_team_id IN (?,?) OR away_team_id IN (?,?))""",
            org,id,end,start,b.venueId,home,away,home,away))conflict()
        db.update("UPDATE matches SET venue_id=?,scheduled_start=?,scheduled_end=?,revision=revision+1 WHERE id=?",b.venueId,start,end,id)
        audit(p,"MATCH_RESCHEDULED","MATCH",id)
    }
    private fun match(org:UUID,id:UUID):Map<String,Any> =
        db.queryForList("SELECT * FROM matches WHERE organization_id=? AND id=?",org,id).firstOrNull()?:missing()
    fun details(org:UUID,id:UUID,p:SessionPrincipal):Map<String,Any> {
        member(org,p);return match(org,id)
    }
    fun matches(org:UUID,p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        member(org,p)
        if(limit !in 1..100 || offset !in 0..100000) bad()
        return db.queryForList("""SELECT m.*,h.name AS home_name,a.name AS away_name,v.name AS venue_name,
            r.outcome,r.margin,r.margin_unit,r.winner_team_id,w.name AS winner,
            (SELECT (i.state->>'runs')||'/'||(i.state->>'wickets')||' ('||((i.state->>'legalBalls')::int/6)||'.'||((i.state->>'legalBalls')::int%6)||')'
             FROM match_innings i WHERE i.match_id=m.id AND i.state->>'battingTeam'=m.home_team_id::text ORDER BY i.number DESC LIMIT 1) AS home_score,
            (SELECT (i.state->>'runs')||'/'||(i.state->>'wickets')||' ('||((i.state->>'legalBalls')::int/6)||'.'||((i.state->>'legalBalls')::int%6)||')'
             FROM match_innings i WHERE i.match_id=m.id AND i.state->>'battingTeam'=m.away_team_id::text ORDER BY i.number DESC LIMIT 1) AS away_score
            FROM matches m JOIN teams h ON h.id=m.home_team_id JOIN teams a ON a.id=m.away_team_id
            JOIN venues v ON v.id=m.venue_id LEFT JOIN match_list_results r ON r.match_id=m.id LEFT JOIN teams w ON w.id=r.winner_team_id
            WHERE m.organization_id=? ORDER BY m.scheduled_start DESC,m.id LIMIT ? OFFSET ?""",org,limit,offset)
    }
    private fun requireBowlingCapacity(format:String,size:Int) {
        if(format in setOf("T20","ODI") && size<5)
            throw ResponseStatusException(HttpStatus.BAD_REQUEST,"INSUFFICIENT_BOWLING_CAPACITY")
    }
    private fun scheduled(m:Map<String,Any>) { if(m["status"]!="SCHEDULED") conflict() }
    private fun side(m:Map<String,Any>,team:UUID):UUID? = when(team) {
        m["home_team_id"]->m["home_squad_id"] as UUID?
        m["away_team_id"]->m["away_squad_id"] as UUID?
        else->missing()
    }
    private fun tournamentEligible(matchId:UUID,team:UUID,player:UUID):Boolean =
        !exists("SELECT match_id FROM tournament_fixture_matches WHERE match_id=?",matchId) ||
        exists("SELECT p.player_id FROM tournament_fixture_matches f JOIN tournament_players p ON p.tournament_id=f.tournament_id WHERE f.match_id=? AND p.team_id=? AND p.player_id=?",matchId,team,player)
    @Transactional
    fun lineup(org:UUID,id:UUID,team:UUID,p:SessionPrincipal,b:LineupInput) {
        teamManage(org,team,p)
        val m=match(org,id);scheduled(m);val squad=side(m,team)
        val all=b.playing+b.substitutes
        if(b.playing.size!=(m["team_size"] as Number).toInt() || all.size!=all.toSet().size || b.substitutes.size>20 ||
            b.captainId !in b.playing || (b.viceCaptainId!=null && b.viceCaptainId !in b.playing) || b.captainId==b.viceCaptainId) bad()
        if(all.any{!eligible(org,team,it) || !tournamentEligible(id,team,it) || (squad!=null && !exists("SELECT player_id FROM squad_members WHERE organization_id=? AND squad_id=? AND player_id=?",org,squad,it))}) conflict()
        if(all.any{exists("SELECT player_id FROM match_lineups WHERE match_id=? AND team_id<>? AND player_id=?",id,team,it)}) conflict()
        db.update("DELETE FROM match_lineups WHERE match_id=? AND team_id=?",id,team)
        all.forEach{player->db.update("INSERT INTO match_lineups(organization_id,match_id,team_id,player_id,selection,captain,vice_captain) VALUES (?,?,?,?,?,?,?)",
            org,id,team,player,if(player in b.playing)"PLAYING" else "SUBSTITUTE",player==b.captainId,player==b.viceCaptainId)}
        bump(id);audit(p,"MATCH_LINEUP_UPDATED","MATCH",id)
    }
    fun lineups(org:UUID,id:UUID,p:SessionPrincipal):List<Map<String,Any>> {
        member(org,p);match(org,id)
        return db.queryForList("SELECT l.team_id,l.player_id,p.display_name,l.selection,l.captain,l.vice_captain FROM match_lineups l JOIN players p ON p.id=l.player_id WHERE l.organization_id=? AND l.match_id=? ORDER BY l.team_id,l.selection,l.player_id",org,id)
    }
    @Transactional
    fun assignOfficial(org:UUID,id:UUID,p:SessionPrincipal,b:OfficialInput) {
        admin(org,p);scheduled(match(org,id))
        if(!exists("SELECT m.user_id FROM organization_memberships m JOIN users u ON u.id=m.user_id WHERE m.organization_id=? AND m.user_id=? AND u.status='ACTIVE'",org,b.userId)) missing()
        if(db.update("INSERT INTO match_officials(organization_id,match_id,user_id,role) VALUES (?,?,?,?) ON CONFLICT DO NOTHING",org,id,b.userId,b.role.name)!=1) conflict()
        bump(id);audit(p,"MATCH_OFFICIAL_ASSIGNED","MATCH",id)
    }
    @Transactional
    fun removeOfficial(org:UUID,id:UUID,p:SessionPrincipal,user:UUID,role:OfficialRole) {
        admin(org,p);scheduled(match(org,id))
        if(db.update("DELETE FROM match_officials WHERE organization_id=? AND match_id=? AND user_id=? AND role=?",org,id,user,role.name)!=1) missing()
        bump(id);audit(p,"MATCH_OFFICIAL_REMOVED","MATCH",id)
    }
    fun officials(org:UUID,id:UUID,p:SessionPrincipal):List<Map<String,Any>> {
        member(org,p);match(org,id)
        return db.queryForList("SELECT user_id,role FROM match_officials WHERE organization_id=? AND match_id=? ORDER BY role,user_id",org,id)
    }
    @Transactional
    fun ready(org:UUID,id:UUID,p:SessionPrincipal) {
        admin(org,p);val m=match(org,id);scheduled(m)
        val size=(m["team_size"] as Number).toInt()
        requireBowlingCapacity(m["format"] as String,size)
        listOf(m["home_team_id"] as UUID,m["away_team_id"] as UUID).forEach{team->
            val rows=db.queryForList("SELECT player_id,selection FROM match_lineups WHERE match_id=? AND team_id=?",id,team)
            val squad=side(m,team)
            if(rows.count{it["selection"]=="PLAYING"}!=size || rows.any{
                val player=it["player_id"] as UUID
                val ineligible = !eligible(org,team,player) || !tournamentEligible(id,team,player)
                ineligible || (squad!=null && !exists("SELECT player_id FROM squad_members WHERE organization_id=? AND squad_id=? AND player_id=?",org,squad,player))
            }) conflict()
        }
        if(!exists("SELECT o.user_id FROM match_officials o JOIN users u ON u.id=o.user_id WHERE o.match_id=? AND o.role='SCORER' AND u.status='ACTIVE'",id)) conflict()
        transition(id,p,"SCHEDULED","READY",null)
    }
    @Transactional
    fun toss(org:UUID,id:UUID,p:SessionPrincipal,b:TossInput) {
        lock(org);val r=member(org,p);val m=match(org,id)
        if(r=="MEMBER" && !exists("SELECT user_id FROM match_officials WHERE match_id=? AND user_id=? AND role='UMPIRE'",id,p.userId)) forbidden()
        if(m["status"]!="READY") conflict()
        side(m,b.winnerTeamId)
        db.update("UPDATE matches SET toss_winner_id=?,toss_decision=? WHERE id=?",b.winnerTeamId,b.decision.name,id)
        transition(id,p,"READY","TOSS_COMPLETED",null)
    }
    @Transactional
    fun cancel(org:UUID,id:UUID,p:SessionPrincipal,b:CancelInput) {
        admin(org,p);val status=match(org,id)["status"] as String
        if(status !in setOf("SCHEDULED","READY","TOSS_COMPLETED")) conflict()
        transition(id,p,status,"CANCELLED",b.reason.trim())
    }
    private fun bump(id:UUID) {db.update("UPDATE matches SET revision=revision+1 WHERE id=?",id)}
    private fun transition(id:UUID,p:SessionPrincipal,from:String,to:String,reason:String?) {
        if(db.update("UPDATE matches SET status=?,revision=revision+1 WHERE id=? AND status=?",to,id,from)!=1) conflict()
        history(id,p,from,to,reason)
    }
    private fun history(id:UUID,p:SessionPrincipal,from:String?,to:String,reason:String?) {
        db.update("INSERT INTO match_status_history(id,match_id,actor_id,old_status,new_status,reason) VALUES (?,?,?,?,?,?)",UUID.randomUUID(),id,p.userId,from,to,reason)
        audit(p,"MATCH_"+to,"MATCH",id)
    }
}
