package com.gullycricket.scoring

import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.util.UUID
import com.gullycricket.statistics.figureTotals
import java.time.Instant

data class PublicMatch(val id:UUID,val home:String,val away:String,val venue:String,
    val format:String,val overs:Int,val scheduledStart:Instant,val status:String,val revision:Long,val homeScore:String?=null,val awayScore:String?=null,val result:PublicResult?=null,val tossWinner:String?=null,val tossDecision:String?=null,
    val sixOut:Boolean=false,val wideRun:Boolean=true,val noBallRun:Boolean=true,val freeHitEnabled:Boolean=true,
    val lastBatter:Boolean=false,val consecutiveOvers:Boolean=false,val oneTip:Boolean=false,val maxBowlerOvers:Int=0,val retireAt:Int=0,val publicPlayerNames:Boolean=false)
data class PublicInnings(val number:Int,val battingTeam:String,val runs:Int,val wickets:Int,val legalBalls:Int,
    val target:Int?,val complete:Boolean,val wides:Int=0,val noBalls:Int=0,val byes:Int=0,val legByes:Int=0,val fours:Int=0,val sixes:Int=0,
    val batting:Map<String,Batting>,val bowling:Map<String,Bowling>,
    val striker:String?,val nonStriker:String?,val currentBowler:String?,val previousBowler:String?)
data class PublicResult(val outcome:String,val winner:String?,val margin:Int,val marginUnit:String?)
data class PublicScorecard(val match:PublicMatch,val innings:List<PublicInnings>,val result:PublicResult?,val breakdown:List<Map<String,Any>> = emptyList(),
    val playerStats:Map<String,Map<String,Any>> = emptyMap())
@Service
class PublicScores(private val db:JdbcTemplate,private val json:ObjectMapper,private val scoring:ScoringService) {
    private val projection="SELECT m.id,m.public_player_names,h.name AS home,a.name AS away,v.name AS venue,m.format,m.six_out,m.wide_run,m.no_ball_run,m.free_hit_enabled,m.last_batter,m.consecutive_overs,m.one_tip,m.max_bowler_overs,m.retire_at,m.overs,m.scheduled_start,m.status,m.revision,CASE WHEN m.toss_winner_id=m.home_team_id THEN h.name WHEN m.toss_winner_id=m.away_team_id THEN a.name END AS toss_winner,m.toss_decision,(SELECT (i.state->>'runs')||'/'||(i.state->>'wickets')||' ('||((i.state->>'legalBalls')::int/6)||'.'||((i.state->>'legalBalls')::int%6)||')' FROM match_innings i WHERE i.match_id=m.id AND i.state->>'battingTeam'=m.home_team_id::text ORDER BY i.number DESC LIMIT 1) AS home_score,(SELECT (i.state->>'runs')||'/'||(i.state->>'wickets')||' ('||((i.state->>'legalBalls')::int/6)||'.'||((i.state->>'legalBalls')::int%6)||')' FROM match_innings i WHERE i.match_id=m.id AND i.state->>'battingTeam'=m.away_team_id::text ORDER BY i.number DESC LIMIT 1) AS away_score,r.outcome,w.name AS winner,r.margin,r.margin_unit FROM matches m JOIN teams h ON h.id=m.home_team_id JOIN teams a ON a.id=m.away_team_id JOIN venues v ON v.id=m.venue_id LEFT JOIN match_list_results r ON r.match_id=m.id LEFT JOIN teams w ON w.id=r.winner_team_id"
    private fun row(rs:java.sql.ResultSet)=PublicMatch(rs.getObject("id",UUID::class.java),rs.getString("home"),
        rs.getString("away"),rs.getString("venue"),rs.getString("format"),rs.getInt("overs"),rs.getTimestamp("scheduled_start").toInstant(),rs.getString("status"),rs.getLong("revision"),rs.getString("home_score"),rs.getString("away_score"),
        rs.getString("outcome")?.let{PublicResult(it,rs.getString("winner"),rs.getInt("margin"),rs.getString("margin_unit"))},rs.getString("toss_winner"),rs.getString("toss_decision"),
        rs.getBoolean("six_out"),rs.getBoolean("wide_run"),rs.getBoolean("no_ball_run"),rs.getBoolean("free_hit_enabled"),
        rs.getBoolean("last_batter"),rs.getBoolean("consecutive_overs"),rs.getBoolean("one_tip"),rs.getInt("max_bowler_overs"),rs.getInt("retire_at"),rs.getBoolean("public_player_names"))
    @Transactional(readOnly=true)
    fun list(limit:Int,offset:Int,status:String?):List<PublicMatch> {
        if(limit !in 1..100 || offset !in 0..100000 || (status!=null && status !in setOf("LIVE","UPCOMING","RESULTS"))) throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        val filter=when(status){
            "LIVE"->" AND m.status IN ('IN_PROGRESS','INNINGS_BREAK','SUSPENDED','AWAITING_RESULT_APPROVAL')"
            "UPCOMING"->" AND m.status IN ('SCHEDULED','READY','TOSS_COMPLETED')"
            "RESULTS"->" AND m.status IN ('COMPLETED','CORRECTED_FINALIZED')"
            else->""
        }
        return db.query(projection+" WHERE m.visibility='PUBLIC'"+filter+" ORDER BY m.scheduled_start DESC,m.id LIMIT ? OFFSET ?",{rs,_->row(rs)},limit,offset)
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun scorecard(id:UUID,full:Boolean=false):PublicScorecard {
        val m=db.query(projection+" WHERE m.visibility='PUBLIC' AND m.id=?",{rs,_->row(rs)},id).firstOrNull()
            ?:throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val labels=mutableMapOf<Int,Map<UUID,String>>()
        val roles=if(!full)emptyMap() else db.query("SELECT player_id,captain,vice_captain FROM match_lineups WHERE match_id=? AND (captain OR vice_captain)",
            {rs,_->rs.getObject(1,UUID::class.java) to if(rs.getBoolean(2))" (C)" else " (VC)"},id).toMap()
        // Publishing identities requires a separate, explicit match-level permission.
        // Only match participants' cricket display names are eligible, never account details.
        val publishedLabels=if(!m.publicPlayerNames) emptyMap() else {
            val players=db.query("""SELECT l.player_id,p.display_name,l.captain,l.vice_captain
                FROM match_lineups l JOIN players p ON p.id=l.player_id AND p.organization_id=l.organization_id
                WHERE l.match_id=? AND l.selection='PLAYING' ORDER BY l.player_id""",
                {rs,_->val role=if(rs.getBoolean(3))" (C)" else if(rs.getBoolean(4))" (VC)" else ""
                    rs.getObject(1,UUID::class.java) to (rs.getString(2).trim().ifEmpty{"Player"}+role)},id)
            val used=mutableSetOf<String>()
            players.associate{(key,name)->
                var label=name
                var suffix=2
                while(!used.add(label)){label="$name ($suffix)";suffix++}
                key to label
            }
        }
        val innings=db.query("SELECT i.state::text,t.name FROM match_innings i JOIN teams t ON t.id=CAST(i.state->>'battingTeam' AS uuid) WHERE i.match_id=? ORDER BY i.number",
            {rs,_->val s=json.readValue(rs.getString(1),InningsState::class.java)
                // Per-innings labels only. Never serialize internal player identifiers or rosters.
                val used=publishedLabels.values.toMutableSet()
                fun label(key:UUID,fallback:String):String {
                    publishedLabels[key]?.let{return it}
                    var candidate=fallback+roles[key].orEmpty()
                    var suffix=2
                    while(!used.add(candidate)){candidate="$fallback ($suffix)"+roles[key].orEmpty();suffix++}
                    return candidate
                }
                val bat=s.battingPlayers.mapIndexed{i,key->key to label(key,"Batter ${i+1}")}.toMap()
                val bowl=s.bowlingPlayers.mapIndexed{i,key->key to label(key,"Bowler ${i+1}")}.toMap()
                labels[s.number]=bat+bowl
                PublicInnings(s.number,rs.getString(2),s.runs,s.wickets,s.legalBalls,s.target,s.complete,s.wides,s.noBalls,s.byes,s.legByes,s.batting.values.sumOf{it.fours},s.batting.values.sumOf{it.sixes},
                    s.batting.mapKeys{bat.getValue(it.key)},s.bowling.mapKeys{bowl.getValue(it.key)},
                    bat[s.striker],bat[s.nonStriker],s.currentBowler?.let{bowl[it]},s.previousBowler?.let{bowl[it]})},id)
        // Explicit allow-list. Never return internal event, team, session or player IDs.
        val report=if(full && innings.isNotEmpty())scoring.publicBreakdown(id) else null
        val sections=report?.innings.orEmpty().map{line->
            val names=labels[line.number].orEmpty()
            mapOf<String,Any>("number" to line.number,
                "overs" to line.overs.map{over->mapOf("number" to over.number,"balls" to over.balls,
                    "plays" to over.plays.map{ball->mapOf("ball" to ball.ball,"striker" to names[ball.strikerId],
                        "bowler" to names[ball.bowlerId],"type" to ball.type.name,"runKind" to ball.runKind.name,
                        "runsAdded" to ball.runsAdded,"boundary" to ball.boundary,"dismissal" to ball.dismissal?.name,
                        "out" to names[ball.dismissed],"fielder" to names[ball.fielderId],"score" to ball.score,"wickets" to ball.wickets)},
                    "bowler" to names[over.bowlerId],"runs" to over.runs,"wickets" to over.wickets,
                    "total" to "${over.cumulativeRuns}/${over.cumulativeWickets}")},
                "wickets" to line.fallOfWickets.map{w->mapOf("name" to names[w.batterId],"how" to w.dismissal.name,
                    "score" to "${w.score}/${w.number}","balls" to w.legalBalls)},
                "partnerships" to line.partnerships.map{p->mapOf("first" to names[p.batterOne],"second" to names[p.batterTwo],
                    "runs" to p.runs,"balls" to p.legalBalls)})
        }
        val result=m.result?:report?.result?.let{r->
            val index=report.scorecard?.innings?.indexOfFirst{it.battingTeam==r.winnerTeamId}?:-1
            PublicResult(r.outcome,innings.getOrNull(index)?.battingTeam,r.margin,r.marginUnit)
        }
        // Only include participants already shown in the public figures. Never key a response by UUID.
        val visible=innings.flatMap{it.batting.keys+it.bowling.keys}.toSet()
        val stats=if(!full || publishedLabels.isEmpty() || visible.isEmpty())emptyMap() else
            db.queryForList("""WITH selected AS (
                SELECT f.match_id,f.player_id FROM finalized_player_matches f
                JOIN matches past ON past.id=f.match_id AND past.visibility='PUBLIC' AND past.public_player_names
                JOIN match_lineups here ON here.player_id=f.player_id AND here.organization_id=f.organization_id
                WHERE here.match_id=? AND here.selection='PLAYING'
            ) $figureTotals SELECT * FROM totals""",id).mapNotNull{row->
                val key=publishedLabels[row["player_id"] as UUID]?.takeIf{it in visible} ?: return@mapNotNull null
                key to row.filterKeys{it in setOf("matches","runs","balls","fours","sixes","wickets","conceded","deliveries")}
            }.toMap()
        return PublicScorecard(m.copy(result=result),innings,result,sections,stats)
    }
}
@RestController
@RequestMapping("/api/v1/public/matches")
class PublicScoreController(private val scores:PublicScores) {
    @GetMapping
    fun list(@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int,
        @RequestParam(required=false) status:String?)=scores.list(limit,offset,status)
    @GetMapping("/{id}/scorecard")
    fun scorecard(@PathVariable id:UUID,@RequestParam(defaultValue="false") full:Boolean)=scores.scorecard(id,full)
}
