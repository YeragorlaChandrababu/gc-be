package com.gullycricket.tournament

import com.fasterxml.jackson.databind.ObjectMapper
import com.gullycricket.competition.*
import com.gullycricket.cricket.Created
import com.gullycricket.identity.SessionPrincipal
import com.gullycricket.scoring.InningsState
import com.gullycricket.scoring.wicketLimit
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

@Service
class TournamentService(private val db:JdbcTemplate,private val matches:MatchService,private val json:ObjectMapper) {
    private fun missing():Nothing=throw ResponseStatusException(HttpStatus.NOT_FOUND,"TOURNAMENT_RESOURCE_NOT_FOUND")
    private fun bad():Nothing=throw ResponseStatusException(HttpStatus.BAD_REQUEST,"INVALID_TOURNAMENT_REQUEST")
    private fun conflict():Nothing=throw ResponseStatusException(HttpStatus.CONFLICT,"TOURNAMENT_STATE_CONFLICT")
    private fun forbidden():Nothing=throw ResponseStatusException(HttpStatus.FORBIDDEN,"TOURNAMENT_PERMISSION_REQUIRED")
    private fun exists(sql:String,vararg args:Any?):Boolean=db.query(sql,{rs,_->rs.getObject(1)},*args).isNotEmpty()
    private fun member(org:UUID,p:SessionPrincipal):String=db.query("SELECT role FROM organization_memberships WHERE organization_id=? AND user_id=?",{rs,_->rs.getString(1)},org,p.userId).firstOrNull()?:missing()
    private fun lock(org:UUID,p:SessionPrincipal):String {
        if(!exists("SELECT id FROM organizations WHERE id=? FOR UPDATE",org))missing()
        return member(org,p)
    }
    private fun admin(org:UUID,p:SessionPrincipal) {if(lock(org,p)=="MEMBER")forbidden()}
    private fun tournament(org:UUID,id:UUID):Map<String,Any> =
        db.queryForList("SELECT * FROM tournaments WHERE organization_id=? AND id=?",org,id).firstOrNull()?:missing()
    private fun registration(t:Map<String,Any>){if(t["status"]!="REGISTRATION")conflict()}
    private fun active(t:Map<String,Any>){if(t["status"]!="IN_PROGRESS")conflict()}
    private fun audit(p:SessionPrincipal,id:UUID,action:String) {
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,?,'TOURNAMENT',?)",UUID.randomUUID(),p.userId,action,id)
    }
    private fun page(limit:Int,offset:Int){if(limit !in 1..100 || offset !in 0..100000)bad()}
    @Transactional
    fun create(org:UUID,p:SessionPrincipal,b:TournamentInput):Created {
        admin(org,p)
        validateRules(b)
        return createValidated(org,p,b)
    }
    private fun validateRules(b:TournamentInput){
        val overs=when(b.format){MatchFormat.T5->5;MatchFormat.T10->10;MatchFormat.T20->20;MatchFormat.ODI->50;MatchFormat.CUSTOM,MatchFormat.SHORT_PITCH->b.overs}
        if(b.maxBowlerOvers !in 0..b.overs || b.retireAt !in 0..999 ||
            (b.maxBowlerOvers>0 && b.maxBowlerOvers*b.teamSize<b.overs) ||
            (b.format in setOf(MatchFormat.T20,MatchFormat.ODI) && (b.maxBowlerOvers!=0 || b.retireAt!=0)))bad()
        if(b.format!=MatchFormat.SHORT_PITCH && (b.sixOut || !b.wideRun || !b.noBallRun || !b.freeHitEnabled || b.lastBatter || b.consecutiveOvers || b.oneTip))bad()
        if(b.name.isBlank() || b.name.length>120 || b.season.length>80 || b.overs!=overs || b.overs !in 1..50 ||
            b.teamSize !in 2..11 || b.winPoints !in 1..10 || b.tiePoints !in 0..b.winPoints ||
            (b.competitionType==CompetitionType.GROUP_LEAGUE && b.groupCount !in 2..8) ||
            (b.competitionType==CompetitionType.GROUP_KNOCKOUT && b.groupCount!=2) ||
            (b.competitionType !in setOf(CompetitionType.GROUP_LEAGUE,CompetitionType.GROUP_KNOCKOUT) && b.groupCount!=1))bad()
        if(b.format in setOf(MatchFormat.T20,MatchFormat.ODI) && b.teamSize<5)bad()
    }
    private fun createValidated(org:UUID,p:SessionPrincipal,b:TournamentInput):Created {
        val id=UUID.randomUUID()
        db.update("INSERT INTO tournaments(id,organization_id,name,season,competition_type,format,overs,team_size,win_points,tie_points,group_count,created_by,six_out,wide_run,no_ball_run,free_hit_enabled,last_batter,consecutive_overs,one_tip,max_bowler_overs,retire_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            id,org,b.name.trim(),b.season.trim(),b.competitionType.name,b.format.name,b.overs,b.teamSize,b.winPoints,b.tiePoints,b.groupCount,p.userId,b.sixOut,b.wideRun,b.noBallRun,b.freeHitEnabled,b.lastBatter,b.consecutiveOvers,b.oneTip,b.maxBowlerOvers,b.retireAt)
        audit(p,id,"TOURNAMENT_CREATED");return Created(id)
    }
    fun list(org:UUID,p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        member(org,p);page(limit,offset)
        return db.queryForList("SELECT * FROM tournaments WHERE organization_id=? ORDER BY created_at DESC,id LIMIT ? OFFSET ?",org,limit,offset)
    }
    // Bind irreversible queued progression to the entries, squads and results the organizer saw.
    internal fun progressVersion(id:UUID):String {
        val settings=db.queryForList("SELECT * FROM tournaments WHERE id=?",id)
        val entries=db.queryForList("""SELECT e.team_id,e.status,e.squad_id,e.seed,e.group_number,s.player_id,tm.left_at IS NULL AND tm.id IS NOT NULL AS active
            FROM tournament_entries e LEFT JOIN squad_members s ON s.squad_id=e.squad_id
            LEFT JOIN team_memberships tm ON tm.player_id=s.player_id AND tm.team_id=e.team_id AND tm.left_at IS NULL
            WHERE e.tournament_id=? ORDER BY e.team_id,s.player_id""",id)
        val fixtures=db.queryForList("""SELECT f.id,f.current_match_id,m.status,m.revision,r.outcome,r.winner_team_id
            FROM tournament_fixtures f LEFT JOIN matches m ON m.id=f.current_match_id
            LEFT JOIN match_results r ON r.match_id=m.id WHERE f.tournament_id=? ORDER BY f.id""",id)
        return UUID.nameUUIDFromBytes("$settings|$entries|$fixtures".toByteArray()).toString()
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun detail(org:UUID,id:UUID,p:SessionPrincipal):Map<String,Any> {
        member(org,p)
        val t=tournament(org,id)
        // Classify current fixture attempts only. Earlier replays must not inflate competition progress.
        val counts=db.queryForList("""
            SELECT state,count(*) AS total FROM (
                SELECT CASE
                    WHEN f.current_match_id IS NULL THEN 'unscheduled'
                    WHEN m.status IN ('CANCELLED','ABANDONED') OR (m.status='COMPLETED' AND f.phase='KNOCKOUT' AND r.outcome='TIE') THEN 'replayRequired'
                    WHEN m.status='COMPLETED' AND r.match_id IS NOT NULL THEN 'resolved'
                    WHEN m.status IN ('SCHEDULED','READY','TOSS_COMPLETED') THEN 'upcoming'
                    WHEN m.status IN ('IN_PROGRESS','INNINGS_BREAK','SUSPENDED','AWAITING_RESULT_APPROVAL') THEN 'inProgress'
                    ELSE 'other'
                END AS state
                FROM tournament_fixtures f LEFT JOIN matches m ON m.id=f.current_match_id
                LEFT JOIN match_results r ON r.match_id=m.id
                WHERE f.organization_id=? AND f.tournament_id=?
            ) classified GROUP BY state
        """.trimIndent(),org,id).associate{it["state"] as String to (it["total"] as Number).toLong()}
        val progress=listOf("unscheduled","replayRequired","resolved","upcoming","inProgress","other").associateWith{counts[it]?:0L}
        // A generated knockout bracket has at most 31 fixtures. Return it independently of league fixture pages.
        val bracket=db.queryForList("""
            SELECT f.id,f.round_number,f.slot,h.name AS home_name,a.name AS away_name,
                f.current_match_id,m.status AS match_status,r.outcome,
                CASE WHEN r.winner_team_id=f.home_team_id THEN 'HOME' WHEN r.winner_team_id=f.away_team_id THEN 'AWAY' END AS winner_side
            FROM tournament_fixtures f JOIN teams h ON h.id=f.home_team_id JOIN teams a ON a.id=f.away_team_id
            LEFT JOIN matches m ON m.id=f.current_match_id LEFT JOIN match_results r ON r.match_id=m.id
            WHERE f.organization_id=? AND f.tournament_id=? AND f.phase='KNOCKOUT' ORDER BY f.round_number,f.slot
        """.trimIndent(),org,id)
        return t+mapOf("progressVersion" to progressVersion(id),"fixtureProgress" to (progress+("total" to progress.values.sum())),"bracket" to bracket)
    }
    @Transactional
    fun register(org:UUID,id:UUID,p:SessionPrincipal,b:EntryInput) {
        val role=lock(org,p);val t=tournament(org,id);registration(t)
        if(role=="MEMBER" && !exists("SELECT user_id FROM team_roles WHERE organization_id=? AND team_id=? AND user_id=? AND role='MANAGER'",org,b.teamId,p.userId))forbidden()
        if(b.seed !in 1..32 || b.groupNumber !in 1..(t["group_count"] as Number).toInt())bad()
        if(!exists("SELECT id FROM squads WHERE organization_id=? AND team_id=? AND id=?",org,b.teamId,b.squadId))missing()
        if(db.update("INSERT INTO tournament_entries(organization_id,tournament_id,team_id,squad_id,seed,group_number,registered_by) VALUES (?,?,?,?,?,?,?) ON CONFLICT DO NOTHING",
            org,id,b.teamId,b.squadId,b.seed,b.groupNumber,p.userId)!=1)conflict()
        audit(p,id,"TOURNAMENT_ENTRY_REGISTERED")
    }
    @Transactional
    fun review(org:UUID,id:UUID,team:UUID,p:SessionPrincipal,b:EntryReview) {
        admin(org,p);registration(tournament(org,id))
        if(db.update("UPDATE tournament_entries SET status=?,reviewed_by=? WHERE organization_id=? AND tournament_id=? AND team_id=? AND status='PENDING'",
            if(b.approve)"APPROVED" else "REJECTED",p.userId,org,id,team)!=1)conflict()
        audit(p,id,"TOURNAMENT_ENTRY_REVIEWED")
    }
    @Transactional
    fun edit(org:UUID,id:UUID,p:SessionPrincipal,b:TournamentInput) {
        admin(org,p)
        val current=tournament(org,id)
        validateRules(b)
        if(current["status"]!="REGISTRATION"){
            if((current["win_points"] as Number).toInt()!=b.winPoints || (current["tie_points"] as Number).toInt()!=b.tiePoints){
                active(current)
                if(exists("SELECT id FROM tournament_fixtures WHERE tournament_id=? AND phase='KNOCKOUT'",id))conflict()
                db.update("UPDATE tournaments SET win_points=?,tie_points=? WHERE id=?",b.winPoints,b.tiePoints,id)
                audit(p,id,"TOURNAMENT_POINTS_EDITED")
            }
            db.update("UPDATE tournaments SET name=?,season=? WHERE id=?",b.name.trim(),b.season.trim(),id)
        }else{
            if(exists("SELECT team_id FROM tournament_entries WHERE tournament_id=? AND group_number>?",id,b.groupCount))conflict()
            db.update("""UPDATE tournaments SET name=?,season=?,competition_type=?,format=?,overs=?,team_size=?,
                win_points=?,tie_points=?,group_count=?,six_out=?,wide_run=?,no_ball_run=?,free_hit_enabled=?,
                last_batter=?,consecutive_overs=?,one_tip=?,max_bowler_overs=?,retire_at=? WHERE id=?""",
                b.name.trim(),b.season.trim(),b.competitionType.name,b.format.name,b.overs,b.teamSize,
                b.winPoints,b.tiePoints,b.groupCount,b.sixOut,b.wideRun,b.noBallRun,b.freeHitEnabled,
                b.lastBatter,b.consecutiveOvers,b.oneTip,b.maxBowlerOvers,b.retireAt,id)
        }
        audit(p,id,"TOURNAMENT_EDITED")
    }

    @Transactional
    fun reviseEntry(org:UUID,id:UUID,team:UUID,p:SessionPrincipal,b:EntryInput?) {
        admin(org,p)
        val t=tournament(org,id)
        registration(t)
        if(b==null){
            if(db.update("DELETE FROM tournament_entries WHERE tournament_id=? AND team_id=?",id,team)!=1)conflict()
            audit(p,id,"TOURNAMENT_ENTRY_REMOVED")
            return
        }
        if(b.teamId!=team || b.groupNumber !in 1..(t["group_count"] as Number).toInt())bad()
        if(!exists("SELECT id FROM squads WHERE organization_id=? AND team_id=? AND id=?",org,team,b.squadId))missing()
        if(exists("SELECT team_id FROM tournament_entries WHERE tournament_id=? AND team_id<>? AND seed=?",id,team,b.seed))conflict()
        if(db.update("""UPDATE tournament_entries SET squad_id=?,seed=?,group_number=?,status='PENDING',reviewed_by=NULL
            WHERE tournament_id=? AND team_id=?""",b.squadId,b.seed,b.groupNumber,id,team)!=1)conflict()
        audit(p,id,"TOURNAMENT_ENTRY_EDITED")
    }

    fun entries(org:UUID,id:UUID,p:SessionPrincipal):List<Map<String,Any>> {
        member(org,p);tournament(org,id)
        return db.queryForList("""WITH members AS (
            SELECT e.team_id,sm.player_id,tm.id IS NOT NULL AS active,
                count(*) FILTER(WHERE e.status='APPROVED') OVER(PARTITION BY sm.player_id) AS copies
            FROM tournament_entries e JOIN squad_members sm ON sm.squad_id=e.squad_id
            LEFT JOIN team_memberships tm ON tm.player_id=sm.player_id AND tm.team_id=e.team_id AND tm.left_at IS NULL
            WHERE e.organization_id=? AND e.tournament_id=?
        )
        SELECT e.team_id,t.name,e.squad_id,s.name AS squad_name,e.seed,e.group_number,e.status,
            count(m.player_id) FILTER(WHERE m.active) AS active_count,
            count(m.player_id) FILTER(WHERE NOT m.active) AS inactive_count,
            count(m.player_id) FILTER(WHERE m.copies>1) AS shared_count
        FROM tournament_entries e JOIN teams t ON t.id=e.team_id JOIN squads s ON s.id=e.squad_id
        LEFT JOIN members m ON m.team_id=e.team_id WHERE e.organization_id=? AND e.tournament_id=?
        GROUP BY e.tournament_id,e.team_id,t.name,s.name ORDER BY e.seed""",org,id,org,id)
    }
    private fun insertFixtures(org:UUID,id:UUID,fixtures:List<Pairing>,phase:String="LEAGUE") {
        fixtures.forEach{f->db.update("INSERT INTO tournament_fixtures(id,organization_id,tournament_id,round_number,slot,group_number,home_team_id,away_team_id,phase) VALUES (?,?,?,?,?,?,?,?,?)",
            UUID.randomUUID(),org,id,f.round,f.slot,f.group,f.home,f.away,phase)}
    }
    @Transactional
    fun generate(org:UUID,id:UUID,p:SessionPrincipal) {
        admin(org,p);val t=tournament(org,id);registration(t)
        if(exists("SELECT team_id FROM tournament_entries WHERE tournament_id=? AND status='PENDING'",id))conflict()
        val entries=db.queryForList("SELECT team_id,squad_id,seed,group_number FROM tournament_entries WHERE tournament_id=? AND status='APPROVED' ORDER BY seed",id)
        if(entries.size !in 2..32)conflict()
        val type=CompetitionType.valueOf(t["competition_type"] as String)
        val seeded=entries.map{SeededTeam(it["team_id"] as UUID,(it["seed"] as Number).toInt(),(it["group_number"] as Number).toInt())}
        if(type==CompetitionType.KNOCKOUT && entries.size !in setOf(2,4,8,16,32))conflict()
        if(type!=CompetitionType.KNOCKOUT && (seeded.groupBy{it.group}.size!=(t["group_count"] as Number).toInt() || seeded.groupBy{it.group}.values.any{it.size<2}))conflict()
        val all=mutableSetOf<UUID>()
        for(e in entries) {
            val team=e["team_id"] as UUID;val squad=e["squad_id"] as UUID
            val players=db.query("SELECT sm.player_id FROM squad_members sm JOIN team_memberships tm ON tm.player_id=sm.player_id AND tm.team_id=? AND tm.left_at IS NULL WHERE sm.squad_id=? AND sm.organization_id=?",
                {rs,_->rs.getObject(1,UUID::class.java)},team,squad,org)
            val count=db.queryForObject("SELECT count(*) FROM squad_members WHERE squad_id=?",Long::class.java,squad)
            if(players.size<(t["team_size"] as Number).toInt() || players.size.toLong()!=count || players.any{!all.add(it)})conflict()
            players.forEach{db.update("INSERT INTO tournament_players(organization_id,tournament_id,team_id,player_id) VALUES (?,?,?,?)",org,id,team,it)}
        }
        insertFixtures(org,id,if(type==CompetitionType.KNOCKOUT)TournamentEngine.knockout(seeded) else TournamentEngine.roundRobin(seeded),if(type==CompetitionType.KNOCKOUT)"KNOCKOUT" else "LEAGUE")
        db.update("UPDATE tournaments SET status='IN_PROGRESS' WHERE id=?",id);audit(p,id,"TOURNAMENT_FIXTURES_GENERATED")
    }
    fun fixtures(org:UUID,id:UUID,p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        member(org,p);tournament(org,id);page(limit,offset)
        return db.queryForList("SELECT f.*,h.name AS home_name,a.name AS away_name,m.venue_id,m.scheduled_start,m.scheduled_end,m.revision,m.status AS match_status,r.outcome,r.winner_team_id,r.margin,r.margin_unit,(SELECT name FROM teams WHERE id=r.winner_team_id) AS winner FROM tournament_fixtures f JOIN teams h ON h.id=f.home_team_id JOIN teams a ON a.id=f.away_team_id LEFT JOIN matches m ON m.id=f.current_match_id LEFT JOIN match_results r ON r.match_id=m.id WHERE f.organization_id=? AND f.tournament_id=? ORDER BY f.round_number,f.slot LIMIT ? OFFSET ?",org,id,limit,offset)
    }
    @Transactional
    fun schedule(org:UUID,id:UUID,fixture:UUID,p:SessionPrincipal,b:FixtureSchedule):Created {
        admin(org,p);val t=tournament(org,id);active(t)
        val f=db.queryForList("SELECT * FROM tournament_fixtures WHERE organization_id=? AND tournament_id=? AND id=?",org,id,fixture).firstOrNull()?:missing()
        val previous=f["current_match_id"] as UUID?
        if(previous!=null) {
            val prior=db.queryForList("SELECT m.status,r.outcome FROM matches m LEFT JOIN match_results r ON r.match_id=m.id WHERE m.id=?",previous).first()
            val replay=prior["status"]=="COMPLETED" && prior["outcome"]=="TIE" && f["phase"]=="KNOCKOUT"
            if(prior["status"] !in setOf("CANCELLED","ABANDONED") && !replay)conflict()
        }
        val match=matches.schedule(org,p,MatchInput(f["home_team_id"] as UUID,f["away_team_id"] as UUID,b.venueId,
            format=MatchFormat.valueOf(t["format"] as String),overs=(t["overs"] as Number).toInt(),teamSize=(t["team_size"] as Number).toInt(),
            scheduledStart=b.scheduledStart,scheduledEnd=b.scheduledEnd,
            sixOut=t["six_out"] as Boolean,wideRun=t["wide_run"] as Boolean,
            noBallRun=t["no_ball_run"] as Boolean,freeHitEnabled=t["free_hit_enabled"] as Boolean,
            lastBatter=t["last_batter"] as Boolean,consecutiveOvers=t["consecutive_overs"] as Boolean,oneTip=t["one_tip"] as Boolean,
            maxBowlerOvers=t["max_bowler_overs"] as Int,retireAt=t["retire_at"] as Int))
        db.update("UPDATE matches SET kind='TOURNAMENT' WHERE id=?",match.id)
        db.update("INSERT INTO tournament_fixture_matches(organization_id,tournament_id,fixture_id,match_id) VALUES (?,?,?,?)",org,id,fixture,match.id)
        db.update("UPDATE tournament_fixtures SET current_match_id=? WHERE id=?",match.id,fixture)
        audit(p,id,"TOURNAMENT_MATCH_SCHEDULED");return match
    }
    fun attempts(org:UUID,id:UUID,fixture:UUID,p:SessionPrincipal):List<Map<String,Any>> {
        member(org,p);tournament(org,id)
        if(!exists("SELECT id FROM tournament_fixtures WHERE organization_id=? AND tournament_id=? AND id=?",org,id,fixture))missing()
        return db.queryForList("SELECT a.match_id,m.status,m.scheduled_start,r.outcome,r.winner_team_id,r.margin,r.margin_unit,(SELECT name FROM teams WHERE id=r.winner_team_id) AS winner FROM tournament_fixture_matches a JOIN matches m ON m.id=a.match_id LEFT JOIN match_results r ON r.match_id=m.id WHERE a.fixture_id=? ORDER BY a.created_at,a.match_id",fixture)
    }
    private fun standingsInternal(id:UUID,t:Map<String,Any>):List<Standing> {
        if(t["competition_type"]=="KNOCKOUT")bad()
        val teams=db.query("SELECT e.team_id,e.group_number,t.name FROM tournament_entries e JOIN teams t ON t.id=e.team_id WHERE e.tournament_id=? AND e.status='APPROVED'",
            {rs,_->LeagueTeam(rs.getObject(1,UUID::class.java),rs.getString("name"),rs.getInt("group_number"))},id)
        val rows=db.queryForList("SELECT f.current_match_id,r.winner_team_id FROM tournament_fixtures f JOIN matches m ON m.id=f.current_match_id JOIN match_results r ON r.match_id=m.id WHERE f.tournament_id=? AND f.phase='LEAGUE' AND m.status='COMPLETED'",id)
        val played=rows.map{r->
            val states=db.query("SELECT state::text FROM match_innings WHERE match_id=? ORDER BY number",{rs,_->json.readValue(rs.getString(1),InningsState::class.java)},r["current_match_id"])
            if(states.size!=2 || states.any{!it.complete})conflict()
            fun innings(s:InningsState)=LeagueInnings(s.battingTeam,s.runs,s.legalBalls,s.rules.overs*6,s.wickets>=s.rules.wicketLimit())
            LeagueMatch(innings(states[0]),innings(states[1]),r["winner_team_id"] as UUID?)
        }
        return StandingsEngine.calculate(teams,played,(t["win_points"] as Number).toInt(),(t["tie_points"] as Number).toInt())
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun standings(org:UUID,id:UUID,p:SessionPrincipal):List<Standing> {member(org,p);return standingsInternal(id,tournament(org,id))}
    @Transactional
    fun advance(org:UUID,id:UUID,p:SessionPrincipal) {
        admin(org,p);val t=tournament(org,id);active(t)
        if(t["competition_type"] !in setOf("KNOCKOUT","GROUP_KNOCKOUT"))bad()
        if(t["competition_type"]=="GROUP_KNOCKOUT" && !exists("SELECT id FROM tournament_fixtures WHERE tournament_id=? AND phase='KNOCKOUT'",id)) {
            if(exists("SELECT f.id FROM tournament_fixtures f LEFT JOIN matches m ON m.id=f.current_match_id LEFT JOIN match_results r ON r.match_id=m.id WHERE f.tournament_id=? AND f.phase='LEAGUE' AND (m.status IS DISTINCT FROM 'COMPLETED' OR r.match_id IS NULL)",id))conflict()
            val next=(db.queryForObject("SELECT max(round_number) FROM tournament_fixtures WHERE tournament_id=?",Int::class.java,id)?:conflict())+1
            val qualifiers=try{TournamentEngine.crossGroupSemifinals(next,standingsInternal(id,t))}catch(_:IllegalArgumentException){conflict()}catch(_:NoSuchElementException){conflict()}
            insertFixtures(org,id,qualifiers,"KNOCKOUT")
            audit(p,id,"TOURNAMENT_PLAYOFFS_GENERATED")
            return
        }
        val round=db.queryForObject("SELECT max(round_number) FROM tournament_fixtures WHERE tournament_id=?",Int::class.java,id)?:conflict()
        val rows=db.queryForList("SELECT f.current_match_id,m.status,r.winner_team_id FROM tournament_fixtures f LEFT JOIN matches m ON m.id=f.current_match_id LEFT JOIN match_results r ON r.match_id=m.id WHERE f.tournament_id=? AND f.round_number=? ORDER BY f.slot",id,round)
        if(rows.isEmpty() || rows.any{it["status"]!="COMPLETED" || it["winner_team_id"]==null})conflict()
        val winners=rows.map{it["winner_team_id"] as UUID}
        if(winners.size==1) {
            db.update("UPDATE tournaments SET status='COMPLETED',champion_team_id=? WHERE id=?",winners[0],id)
            audit(p,id,"TOURNAMENT_COMPLETED")
        } else {
            insertFixtures(org,id,TournamentEngine.nextRound(round,winners),"KNOCKOUT");audit(p,id,"TOURNAMENT_ROUND_ADVANCED")
        }
    }
    @Transactional
    fun finishLeague(org:UUID,id:UUID,p:SessionPrincipal) {
        admin(org,p);val t=tournament(org,id);active(t)
        if(t["competition_type"] !in setOf("ROUND_ROBIN","GROUP_LEAGUE"))bad()
        if(exists("SELECT f.id FROM tournament_fixtures f LEFT JOIN matches m ON m.id=f.current_match_id LEFT JOIN match_results r ON r.match_id=m.id WHERE f.tournament_id=? AND (m.status IS DISTINCT FROM 'COMPLETED' OR r.match_id IS NULL)",id))conflict()
        val leaders=standingsInternal(id,t).filter{it.rank==1}
        val champion=if(t["competition_type"]=="ROUND_ROBIN" && leaders.size==1)leaders.first().teamId else null
        db.update("UPDATE tournaments SET status='COMPLETED',champion_team_id=? WHERE id=?",champion,id)
        audit(p,id,"TOURNAMENT_COMPLETED")
    }
}
