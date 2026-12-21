package com.gullycricket.scoring

import java.util.UUID

enum class DeliveryType { LEGAL, WIDE, NO_BALL }
enum class Dismissal { BOWLED, CAUGHT, LBW, STUMPED, HIT_WICKET, RUN_OUT, SIX_OUT, RETIRED_HURT, RETIRED_OUT, ONE_TIP }
enum class RunKind { BAT, BYE, LEG_BYE, WIDE }
data class Rules(val overs:Int,val teamSize:Int,val maxBowlerOvers:Int=overs,val freeHitEnabled:Boolean=true,
    val sixOut:Boolean=false,val wideRun:Boolean=true,val noBallRun:Boolean=true,
    val lastBatter:Boolean=false,val consecutiveOvers:Boolean=false,val oneTip:Boolean=false,val retireAt:Int=0,val guardRotation:Boolean=false)
data class Delivery(val bowler:UUID,val type:DeliveryType=DeliveryType.LEGAL,
    val runKind:RunKind=RunKind.BAT,val runs:Int=0,val boundary:Boolean=false,
    val dismissal:Dismissal?=null,val dismissed:UUID?=null,val nextBatter:UUID?=null,
    val fielder:UUID?=null,val crossed:Boolean=false)
data class Batting(val runs:Int=0,val balls:Int=0,val fours:Int=0,val sixes:Int=0,val dismissal:Dismissal?=null,val retiredAtLimit:Boolean=false)
data class Bowling(val balls:Int=0,val runs:Int=0,val wickets:Int=0,val wides:Int=0,val noBalls:Int=0)
data class InningsState(val number:Int,val battingTeam:UUID,val bowlingTeam:UUID,val battingPlayers:Set<UUID>,
    val bowlingPlayers:Set<UUID>,val rules:Rules,val striker:UUID,val nonStriker:UUID,val target:Int?=null,
    val runs:Int=0,val wickets:Int=0,val legalBalls:Int=0,val wides:Int=0,val noBalls:Int=0,
    val byes:Int=0,val legByes:Int=0,val freeHit:Boolean=false,val currentBowler:UUID?=null,
    val previousBowler:UUID?=null,val batting:Map<UUID,Batting> = emptyMap(),val bowling:Map<UUID,Bowling> = emptyMap(),
    val complete:Boolean=false)
class InvalidDelivery(message:String):IllegalArgumentException(message)

fun Rules.wicketLimit()=if(lastBatter)teamSize else teamSize-1
fun InningsState.replacements()=battingPlayers.filter{it !in batting || batting[it]?.dismissal==Dismissal.RETIRED_HURT}
fun Delivery.retirement()=dismissal==Dismissal.RETIRED_HURT || dismissal==Dismissal.RETIRED_OUT

// Only unused players enter automatically. Retired players can return at a later wicket.
fun InningsState.needsRetirement(d:Delivery):Boolean {
    val limit=rules.retireAt
    if(limit<=0 || complete || d.dismissal!=null || d.runKind!=RunKind.BAT || d.type==DeliveryType.WIDE)return false
    val prior=batting.getValue(striker).runs
    if(prior>=limit || prior+d.runs<limit || battingPlayers.all{it in batting})return false
    if(d.type==DeliveryType.LEGAL && legalBalls+1>=rules.overs*6)return false
    val penalty=if(d.type==DeliveryType.NO_BALL && rules.noBallRun)1 else 0
    return target==null || runs+d.runs+penalty<target
}

// Reserve enough alternating slots for every over left after this selection.
fun InningsState.canFinishRotation(candidate:UUID):Boolean {
    if(!rules.guardRotation || rules.consecutiveOvers || currentBowler!=null)return true
    val left=rules.overs-legalBalls/6-1
    if(left<=0)return true
    return bowlingPlayers.sumOf{player->
        val available=rules.maxBowlerOvers-(bowling[player]?.balls?:0)/6-(if(player==candidate)1 else 0)
        val slots=if(player==candidate)left/2 else (left+1)/2
        minOf(available.coerceAtLeast(0),slots)
    }>=left
}

object ScoringEngine {
    private fun replaceBatter(s:InningsState,d:Delivery,bat:MutableMap<UUID,Batting>,strike:UUID,other:UUID,complete:Boolean):Pair<UUID,UUID>{
        val out=requireNotNull(d.dismissed)
        bat[out]=bat.getValue(out).copy(dismissal=d.dismissal)
        if(complete){
            check(d.nextBatter==null,"No replacement after innings completion")
            return strike to other
        }
        if(s.rules.lastBatter && s.wickets+1==s.rules.teamSize-1 && d.dismissal!=Dismissal.RETIRED_HURT){
            check(d.nextBatter==null,"The last batter continues alone")
            val survivor=if(out==strike)other else strike
            return survivor to survivor
        }
        val incoming=d.nextBatter
        check(incoming!=null && incoming in s.replacements(),"Select an eligible incoming batter")
        val next=requireNotNull(incoming)
        bat[next]=bat[next]?.copy(dismissal=null,retiredAtLimit=false)?:Batting()
        return if(out==strike)next to other else strike to next
    }
    private fun check(condition:Boolean, message:String) { if(!condition) throw InvalidDelivery(message) }
    fun start(number:Int,battingTeam:UUID,bowlingTeam:UUID,batting:Set<UUID>,bowling:Set<UUID>,
        rules:Rules,striker:UUID,nonStriker:UUID,target:Int?=null):InningsState {
        check(number in 1..2 && rules.overs in 1..50 && rules.teamSize in 2..11 &&
            rules.maxBowlerOvers in 1..rules.overs && rules.retireAt in 0..999,"Invalid innings rules")
        check(batting.size==rules.teamSize && bowling.size==rules.teamSize &&
            batting.intersect(bowling).isEmpty() && battingTeam!=bowlingTeam,"Invalid lineups")
        check(striker!=nonStriker && striker in batting && nonStriker in batting,"Invalid opening batters")
        check((number==1 && target==null)||(number==2 && target!=null && target>0),"Invalid target")
        return InningsState(number,battingTeam,bowlingTeam,batting,bowling,rules,striker,nonStriker,target,
            batting=mapOf(striker to Batting(),nonStriker to Batting()))
    }
    fun apply(s:InningsState,d:Delivery):InningsState {
        check(!s.complete,"Innings completed")
        check(d.bowler in s.bowlingPlayers,"Bowler not selected")
        check(d.runs in 0..6,"Unsupported run total")
        check((d.type==DeliveryType.WIDE)==(d.runKind==RunKind.WIDE),"Invalid extras combination")
        check(!d.boundary || (d.runs==4 || (d.runs==6 && d.runKind==RunKind.BAT)),"Invalid boundary")
        check(d.runs!=6 || d.boundary,"Unsupported completed runs")
        check(!d.crossed || d.dismissal==Dismissal.RUN_OUT,"Crossing only applies to run-outs")
        check(d.fielder==null || (d.fielder in s.bowlingPlayers && d.dismissal in setOf(Dismissal.RUN_OUT,Dismissal.CAUGHT,Dismissal.STUMPED,Dismissal.ONE_TIP)),"Invalid fielder")
        check(d.dismissal!=Dismissal.STUMPED || d.fielder!=d.bowler,"Choose the wicketkeeper")
        if(d.retirement()){
            check(d.type==DeliveryType.LEGAL && d.runKind==RunKind.BAT && d.runs==0 && !d.boundary,"Retirement is between balls")
            check(d.dismissed==s.striker || d.dismissed==s.nonStriker,"Select a current batter")
            val wickets=s.wickets+if(d.dismissal==Dismissal.RETIRED_OUT)1 else 0
            val complete=wickets>=s.rules.wicketLimit() || (d.dismissal==Dismissal.RETIRED_HURT && s.replacements().isEmpty())
            val bat=s.batting.toMutableMap()
            val pair=replaceBatter(s,d,bat,s.striker,s.nonStriker,complete)
            return s.copy(batting=bat.toMap(),striker=pair.first,nonStriker=pair.second,wickets=wickets,complete=complete)
        }
        val legal=d.type==DeliveryType.LEGAL
        check(d.dismissal!=Dismissal.ONE_TIP || (s.rules.oneTip && legal && !s.freeHit && d.runKind==RunKind.BAT),"One-tip catch is unavailable")
        // A six-out is an explicit wicket so replay, statistics and undo all see the same event.
        val sixOut=s.rules.sixOut && legal && !s.freeHit
        check(!sixOut || d.runs!=6,"Record six out and choose the incoming batter")
        check(d.dismissal!=Dismissal.SIX_OUT || (sixOut && d.runKind==RunKind.BAT),"Six out is unavailable on this ball")
        val overStart=s.legalBalls%6==0 && s.currentBowler==null
        if(overStart) check(s.rules.consecutiveOvers || s.previousBowler!=d.bowler,"Consecutive overs by same bowler")
        else check(s.currentBowler==d.bowler,"Bowler change within over is unsupported")
        val oldBowling=s.bowling[d.bowler]?:Bowling()
        check(oldBowling.balls<s.rules.maxBowlerOvers*6,"Bowler limit reached")
        val retire=s.needsRetirement(d)
        check(s.canFinishRotation(d.bowler),"Choose a bowler who leaves a legal rotation")
        if(d.dismissal==null) check(d.dismissed==null && (retire || d.nextBatter==null),"Unexpected wicket fields")
        else {
            check(!d.boundary && (d.runs==0 || d.dismissal==Dismissal.RUN_OUT),"Only run-outs can include completed runs")
            check(d.dismissed==s.striker || (d.dismissal==Dismissal.RUN_OUT && d.dismissed==s.nonStriker),"Invalid dismissed batter")
            val allowed=when {
                s.freeHit || d.type==DeliveryType.NO_BALL -> setOf(Dismissal.RUN_OUT)
                d.type==DeliveryType.WIDE -> setOf(Dismissal.RUN_OUT,Dismissal.STUMPED,Dismissal.HIT_WICKET)
                else -> Dismissal.entries.toSet()
            }
            check(d.dismissal in allowed,"Dismissal not permitted")
        }
        val penalty=when(d.type){
            DeliveryType.LEGAL->0
            DeliveryType.WIDE->if(s.rules.wideRun)1 else 0
            DeliveryType.NO_BALL->if(s.rules.noBallRun)1 else 0
        }
        val added=d.runs+penalty
        val score=s.runs+added
        val wickets=s.wickets+if(d.dismissal!=null)1 else 0
        val balls=s.legalBalls+if(legal)1 else 0
        val complete=wickets>=s.rules.wicketLimit() || balls>=s.rules.overs*6 || (s.target!=null && score>=s.target)
        // A winning wide/no-ball penalty ends the match before a subsequent dismissal or additional run.
        check(!(s.target!=null && s.runs+penalty>=s.target && (d.runs>0 || d.dismissal!=null)),"Winning penalty ends innings")
        // A completed run ends a chase when the target is reached; full boundary allowance may exceed it.
        check(!(s.target!=null && !d.boundary && score>s.target),"Runs exceed winning target")
        check(!(s.target!=null && score>=s.target && d.dismissal!=null),"Wicket after winning run")
        val bat=s.batting.toMutableMap()
        val b=bat.getValue(s.striker)
        bat[s.striker]=b.copy(runs=b.runs+if(d.runKind==RunKind.BAT)d.runs else 0,
            balls=b.balls+if(d.type!=DeliveryType.WIDE)1 else 0,
            fours=b.fours+if(d.boundary && d.runKind==RunKind.BAT && d.runs==4)1 else 0,
            sixes=b.sixes+if(d.boundary && d.runKind==RunKind.BAT && d.runs==6)1 else 0)
        // Only completed runs and crossing on an unfinished run affect the ends.
        val swap=(d.runs%2==1) != d.crossed
        var striker=if(swap)s.nonStriker else s.striker
        var nonStriker=if(swap)s.striker else s.nonStriker
        if(d.dismissal!=null){
            val ends=replaceBatter(s,d,bat,striker,nonStriker,complete)
            striker=ends.first
            nonStriker=ends.second
        }
        if(retire){
            val next=d.nextBatter
            check(next!=null && next in s.battingPlayers && next !in bat,"Select a new batter for retirement")
            requireNotNull(next)
            bat[s.striker]=bat.getValue(s.striker).copy(dismissal=Dismissal.RETIRED_HURT,retiredAtLimit=true)
            bat[next]=Batting()
            if(striker==s.striker)striker=next else nonStriker=next
        }
        val overEnd=legal && balls%6==0
        if(overEnd && !complete) { val temp=striker;striker=nonStriker;nonStriker=temp }
        val bowlerRuns=penalty+if(d.runKind==RunKind.BAT || d.runKind==RunKind.WIDE)d.runs else 0
        val credited=d.dismissal!=null && d.dismissal!=Dismissal.RUN_OUT
        val bowling=s.bowling+(d.bowler to oldBowling.copy(
            balls=oldBowling.balls+if(legal)1 else 0,runs=oldBowling.runs+bowlerRuns,
            wickets=oldBowling.wickets+if(credited)1 else 0,
            wides=oldBowling.wides+if(d.type==DeliveryType.WIDE)added else 0,
            noBalls=oldBowling.noBalls+if(d.type==DeliveryType.NO_BALL)penalty else 0))
        return s.copy(striker=striker,nonStriker=nonStriker,runs=score,wickets=wickets,legalBalls=balls,
            wides=s.wides+if(d.type==DeliveryType.WIDE)added else 0,noBalls=s.noBalls+if(d.type==DeliveryType.NO_BALL)penalty else 0,
            byes=s.byes+if(d.runKind==RunKind.BYE)d.runs else 0,legByes=s.legByes+if(d.runKind==RunKind.LEG_BYE)d.runs else 0,
            freeHit=s.rules.freeHitEnabled && (d.type==DeliveryType.NO_BALL || (s.freeHit && !legal)),
            currentBowler=if(overEnd)null else d.bowler,previousBowler=if(overEnd)d.bowler else s.previousBowler,
            batting=bat.toMap(),bowling=bowling,complete=complete)
    }
}
data class MatchResult(val outcome:String,val winnerTeamId:UUID?,val margin:Int,val marginUnit:String?)
fun result(first:InningsState,second:InningsState):MatchResult {
    require(first.complete && second.complete && first.number==1 && second.number==2 &&
        second.target==first.runs+1 && first.battingTeam==second.bowlingTeam && first.bowlingTeam==second.battingTeam)
    return when {
        second.runs>first.runs->MatchResult("WIN",second.battingTeam,second.rules.wicketLimit()-second.wickets,"WICKETS")
        second.runs<first.runs->MatchResult("WIN",first.battingTeam,first.runs-second.runs,"RUNS")
        else->MatchResult("TIE",null,0,null)
    }
}
