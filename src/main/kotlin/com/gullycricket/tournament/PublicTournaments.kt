package com.gullycricket.tournament

import com.gullycricket.identity.SessionPrincipal
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

data class TournamentVisibility(val public:Boolean)

@Service
class PublicTournaments(private val db:JdbcTemplate) {
    private fun missing():Nothing=throw ResponseStatusException(HttpStatus.NOT_FOUND)
    private fun page(limit:Int,offset:Int) {if(limit !in 1..100 || offset !in 0..100000)throw ResponseStatusException(HttpStatus.BAD_REQUEST)}
    private val projection="SELECT t.id,t.name,t.season,t.competition_type,t.format,t.overs,t.team_size,t.status,c.name AS champion FROM tournaments t LEFT JOIN teams c ON c.id=t.champion_team_id"
    @Transactional
    fun visibility(org:UUID,id:UUID,p:SessionPrincipal,b:TournamentVisibility) {
        if(db.query("SELECT id FROM organizations WHERE id=? FOR UPDATE",{rs,_->rs.getObject(1)},org).isEmpty())missing()
        val role=db.query("SELECT role FROM organization_memberships WHERE organization_id=? AND user_id=?",{rs,_->rs.getString(1)},org,p.userId).firstOrNull()?:missing()
        if(role=="MEMBER")throw ResponseStatusException(HttpStatus.FORBIDDEN)
        if(db.update("UPDATE tournaments SET visibility=? WHERE organization_id=? AND id=?",if(b.public)"PUBLIC" else "PRIVATE",org,id)!=1)missing()
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,?,'TOURNAMENT',?)",UUID.randomUUID(),p.userId,if(b.public)"TOURNAMENT_PUBLISHED" else "TOURNAMENT_HIDDEN",id)
    }
    @Transactional(readOnly=true)
    fun list(limit:Int,offset:Int):List<Map<String,Any>> {
        page(limit,offset)
        return db.queryForList(projection+" WHERE t.visibility='PUBLIC' ORDER BY t.created_at DESC,t.id LIMIT ? OFFSET ?",limit,offset)
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun detail(id:UUID,limit:Int,offset:Int):Map<String,Any> {
        page(limit,offset)
        val t=db.queryForList(projection+" WHERE t.visibility='PUBLIC' AND t.id=?",id).firstOrNull()?:missing()
        // Independently private matches expose no match IDs, scores, result, schedule or match status.
        val fixtureProjection="""SELECT f.id,f.round_number,f.slot,f.group_number,f.phase,h.name AS home,a.name AS away,
            m.id AS public_match_id,m.status AS match_status,m.scheduled_start,r.outcome,r.margin,r.margin_unit,w.name AS winner,
            CASE WHEN r.winner_team_id=f.home_team_id THEN 'HOME' WHEN r.winner_team_id=f.away_team_id THEN 'AWAY' END AS winner_side
            FROM tournament_fixtures f JOIN teams h ON h.id=f.home_team_id JOIN teams a ON a.id=f.away_team_id
            LEFT JOIN matches m ON m.id=f.current_match_id AND m.visibility='PUBLIC'
            LEFT JOIN match_results r ON r.match_id=m.id LEFT JOIN teams w ON w.id=r.winner_team_id
            WHERE f.tournament_id=?"""
        val fixtures=db.queryForList(fixtureProjection+" ORDER BY f.round_number,f.slot LIMIT ? OFFSET ?",id,limit,offset)
        val bracket=db.queryForList(fixtureProjection+" AND f.phase='KNOCKOUT' ORDER BY f.round_number,f.slot",id)
        val fixtureCount=db.queryForObject("SELECT count(*) FROM tournament_fixtures WHERE tournament_id=?",Long::class.java,id)?:0L
        return mapOf("tournament" to t,"fixtures" to fixtures,"bracket" to bracket,"fixtureCount" to fixtureCount)
    }
}
@RestController
class PublicTournamentController(private val s:PublicTournaments) {
    @PutMapping("/api/v1/organizations/{org}/tournaments/{id}/visibility") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun visibility(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:TournamentVisibility)=s.visibility(org,id,p,b)
    @GetMapping("/api/v1/public/tournaments")
    fun list(@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=s.list(limit,offset)
    @GetMapping("/api/v1/public/tournaments/{id}")
    fun detail(@PathVariable id:UUID,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=s.detail(id,limit,offset)
}
