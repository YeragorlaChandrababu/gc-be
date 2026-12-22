package com.gullycricket.statistics

import com.gullycricket.identity.SessionPrincipal
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import org.springframework.web.server.ResponseStatusException
import java.util.UUID
import java.math.BigDecimal
import java.math.RoundingMode

enum class StatMetric { RUNS, WICKETS, SIXES, FOURS }
data class PlayerStats(val playerId:UUID,val name:String,val matches:Long,val battingInnings:Long,
 val runs:Long,val ballsFaced:Long,val outs:Long,val notOuts:Long,val highest:Int,val fifties:Long,val hundreds:Long,
 val fours:Long,val sixes:Long,val battingAverage:BigDecimal?,val strikeRate:BigDecimal?,
 val bowlingInnings:Long,val legalBalls:Long,val runsConceded:Long,val wickets:Long,val wides:Long,val noBalls:Long,
 val bowlingAverage:BigDecimal?,val economy:BigDecimal?,val bowlingStrikeRate:BigDecimal?,val runsRank:Long?=null,val wicketsRank:Long?=null,
 val photoVersion:String?=null,val playingRole:String?=null,val battingStyle:String?=null,val bowlingStyle:String?=null)
data class TeamStats(val teamId:UUID,val name:String,val played:Long,val won:Long,val lost:Long,val tied:Long,val winPercentage:BigDecimal?)

@Service
class StatisticsService(private val db:JdbcTemplate) {
    private fun missing():Nothing=throw ResponseStatusException(HttpStatus.NOT_FOUND)
    private fun bad():Nothing=throw ResponseStatusException(HttpStatus.BAD_REQUEST,"INVALID_STATISTICS_FILTER")
    private fun member(org:UUID,p:SessionPrincipal) {
        if(db.query("SELECT user_id FROM organization_memberships WHERE organization_id=? AND user_id=?",{rs,_->rs.getObject(1)},org,p.userId).isEmpty())missing()
    }
    private fun scope(org:UUID,tournament:UUID?,format:String?,limit:Int,offset:Int) {
        if(limit !in 1..100 || offset !in 0..100000 || (format!=null && format !in setOf("T5","T10","T20","ODI","CUSTOM","SHORT_PITCH")))bad()
        if(tournament!=null && db.query("SELECT id FROM tournaments WHERE organization_id=? AND id=?",{rs,_->rs.getObject(1)},org,tournament).isEmpty())missing()
    }
    private fun ratio(n:Long,d:Long,m:Int=1):BigDecimal? =
        if(d==0L)null else BigDecimal.valueOf(n).multiply(BigDecimal.valueOf(m.toLong())).divide(BigDecimal.valueOf(d),2,RoundingMode.HALF_UP)
    private val aggregate="""
      WITH selected AS (
       SELECT * FROM finalized_player_matches WHERE organization_id=?
        AND (CAST(? AS uuid) IS NULL OR tournament_id=CAST(? AS uuid))
        AND (CAST(? AS text) IS NULL OR format=CAST(? AS text))
        AND (CAST(? AS uuid) IS NULL OR player_id=CAST(? AS uuid))
      ), appearances AS (SELECT player_id,count(*) AS matches FROM selected GROUP BY player_id),
      bat AS (
       SELECT b.player_id,count(*) AS batting_innings,sum(b.runs) AS runs,sum(b.balls) AS balls_faced,
       count(b.dismissal) FILTER (WHERE b.dismissal <> 'RETIRED_HURT') AS outs,max(b.runs) AS highest,
       count(*) FILTER (WHERE b.runs BETWEEN 50 AND 99) AS fifties,
       count(*) FILTER (WHERE b.runs>=100) AS hundreds,sum(b.fours) AS fours,sum(b.sixes) AS sixes
       FROM finalized_batting b JOIN selected s ON s.match_id=b.match_id AND s.player_id=b.player_id GROUP BY b.player_id
      ), bowl AS (
       SELECT b.player_id,count(*) AS bowling_innings,sum(b.balls) AS legal_balls,sum(b.runs) AS conceded,
       sum(b.wickets) AS wickets,sum(b.wides) AS wides,sum(b.no_balls) AS no_balls
       FROM finalized_bowling b JOIN selected s ON s.match_id=b.match_id AND s.player_id=b.player_id GROUP BY b.player_id
      )
      SELECT p.id,p.display_name,coalesce(a.matches,0) AS matches,
       coalesce(bat.batting_innings,0) AS batting_innings,coalesce(bat.runs,0) AS runs,
       coalesce(bat.balls_faced,0) AS balls_faced,coalesce(bat.outs,0) AS outs,
       coalesce(bat.highest,0) AS highest,coalesce(bat.fifties,0) AS fifties,coalesce(bat.hundreds,0) AS hundreds,
       coalesce(bat.fours,0) AS fours,coalesce(bat.sixes,0) AS sixes,
       coalesce(bowl.bowling_innings,0) AS bowling_innings,coalesce(bowl.legal_balls,0) AS legal_balls,
       coalesce(bowl.conceded,0) AS conceded,coalesce(bowl.wickets,0) AS wickets,
       coalesce(bowl.wides,0) AS wides,coalesce(bowl.no_balls,0) AS no_balls
      FROM players p LEFT JOIN appearances a ON a.player_id=p.id LEFT JOIN bat ON bat.player_id=p.id
       LEFT JOIN bowl ON bowl.player_id=p.id WHERE p.organization_id=?
    """.trimIndent()
    private fun row(rs:java.sql.ResultSet):PlayerStats {
        val runs=rs.getLong("runs");val faced=rs.getLong("balls_faced");val outs=rs.getLong("outs")
        val innings=rs.getLong("batting_innings");val balls=rs.getLong("legal_balls")
        val conceded=rs.getLong("conceded");val wickets=rs.getLong("wickets")
        return PlayerStats(rs.getObject("id",UUID::class.java),rs.getString("display_name"),rs.getLong("matches"),innings,
            runs,faced,outs,innings-outs,rs.getInt("highest"),rs.getLong("fifties"),rs.getLong("hundreds"),
            rs.getLong("fours"),rs.getLong("sixes"),ratio(runs,outs),ratio(runs,faced,100),
            rs.getLong("bowling_innings"),balls,conceded,wickets,rs.getLong("wides"),rs.getLong("no_balls"),
            ratio(conceded,wickets),ratio(conceded,balls,6),ratio(balls,wickets))
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun player(org:UUID,id:UUID,p:SessionPrincipal,format:String?,tournament:UUID?):PlayerStats {
        member(org,p);scope(org,tournament,format,1,0)
        val query="""WITH totals AS ($aggregate), ranked AS (
            SELECT totals.*, CASE WHEN runs>0 AND matches>0 THEN rank() OVER (ORDER BY runs DESC) END AS runs_rank,
                CASE WHEN wickets>0 AND matches>0 THEN rank() OVER (ORDER BY wickets DESC) END AS wickets_rank
            FROM totals)
            SELECT ranked.*,p.playing_role,p.batting_style,p.bowling_style,ph.updated_at AS photo_version
            FROM ranked JOIN players p ON p.id=ranked.id LEFT JOIN resource_photos ph ON ph.player_id=ranked.id
            WHERE ranked.id=?"""
        return db.query(query,{rs,_->row(rs).copy(runsRank=rs.getLong("runs_rank").takeIf{it>0},
            wicketsRank=rs.getLong("wickets_rank").takeIf{it>0},photoVersion=rs.getTimestamp("photo_version")?.toInstant()?.toString(),
            playingRole=rs.getString("playing_role"),battingStyle=rs.getString("batting_style"),bowlingStyle=rs.getString("bowling_style"))},
            org,tournament,tournament,format,format,null,null,org,id).firstOrNull()?:missing()
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun leaders(org:UUID,p:SessionPrincipal,metric:StatMetric,format:String?,tournament:UUID?,limit:Int,offset:Int):List<PlayerStats> {
        member(org,p);scope(org,tournament,format,limit,offset)
        val order=when(metric){StatMetric.RUNS->"runs";StatMetric.WICKETS->"wickets";StatMetric.SIXES->"sixes";StatMetric.FOURS->"fours"}
        // Equal metric values are tied; UUID supplies stable pagination only, not sporting tie-breaks.
        return db.query(aggregate+" AND a.matches>0 ORDER BY $order DESC,p.id LIMIT ? OFFSET ?",{rs,_->row(rs)},org,tournament,tournament,format,format,null,null,org,limit,offset)
    }
    @Transactional(readOnly=true)
    fun history(org:UUID,id:UUID,p:SessionPrincipal,limit:Int,offset:Int):List<Map<String,Any>> {
        member(org,p);scope(org,null,null,limit,offset)
        if(db.query("SELECT id FROM players WHERE organization_id=? AND id=?",{rs,_->rs.getObject(1)},org,id).isEmpty())missing()
        return db.queryForList("""SELECT s.match_id,s.team_id,s.format,s.kind,s.scheduled_start,s.tournament_id,r.outcome,r.winner_team_id,
            b.runs,b.balls AS balls_faced,b.dismissal,w.balls AS legal_balls,w.runs AS runs_conceded,w.wickets
            FROM finalized_player_matches s JOIN match_results r ON r.match_id=s.match_id
            LEFT JOIN finalized_batting b ON b.match_id=s.match_id AND b.player_id=s.player_id
            LEFT JOIN finalized_bowling w ON w.match_id=s.match_id AND w.player_id=s.player_id
            WHERE s.organization_id=? AND s.player_id=? ORDER BY s.scheduled_start DESC,s.match_id LIMIT ? OFFSET ?""",org,id,limit,offset)
    }
    @Transactional(readOnly=true)
    fun team(org:UUID,id:UUID,p:SessionPrincipal,format:String?,tournament:UUID?):TeamStats {
        member(org,p);scope(org,tournament,format,1,0)
        val sql="""SELECT t.id,t.name,count(m.id) AS played,
          count(m.id) FILTER(WHERE r.winner_team_id=t.id) AS won,
          count(m.id) FILTER(WHERE r.winner_team_id<>t.id) AS lost,
          count(m.id) FILTER(WHERE r.outcome='TIE') AS tied
          FROM teams t LEFT JOIN (matches m JOIN match_results r ON r.match_id=m.id
          LEFT JOIN tournament_fixture_matches a ON a.match_id=m.id)
          ON m.organization_id=t.organization_id AND m.status='COMPLETED' AND t.id IN (m.home_team_id,m.away_team_id)
          AND (CAST(? AS uuid) IS NULL OR a.tournament_id=CAST(? AS uuid))
          AND (CAST(? AS text) IS NULL OR m.format=CAST(? AS text))
          WHERE t.organization_id=? AND t.id=? GROUP BY t.id,t.name"""
        return db.query(sql,{rs,_->val played=rs.getLong("played");val won=rs.getLong("won")
            TeamStats(id,rs.getString("name"),played,won,rs.getLong("lost"),rs.getLong("tied"),ratio(won,played,100))},
            tournament,tournament,format,format,org,id).firstOrNull()?:missing()
    }
    @Transactional(readOnly=true)
    fun search(org:UUID,p:SessionPrincipal,query:String,limit:Int,offset:Int):Map<String,List<Map<String,Any>>> {
        member(org,p);scope(org,null,null,limit,offset)
        val term=query.trim();if(term.length !in 2..120)bad()
        val players=db.queryForList("SELECT id,display_name,playing_role FROM players WHERE organization_id=? AND strpos(lower(display_name),lower(?))>0 ORDER BY lower(display_name),id LIMIT ? OFFSET ?",org,term,limit,offset)
        val teams=db.queryForList("SELECT id,name FROM teams WHERE organization_id=? AND strpos(lower(name),lower(?))>0 ORDER BY lower(name),id LIMIT ? OFFSET ?",org,term,limit,offset)
        return mapOf("players" to players,"teams" to teams)
    }
}
