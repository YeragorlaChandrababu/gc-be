package com.gullycricket.scoring

import java.util.UUID

enum class DeliveryType { LEGAL, WIDE, NO_BALL }
enum class Dismissal { BOWLED, CAUGHT, LBW, STUMPED, HIT_WICKET, RUN_OUT, SIX_OUT }
enum class RunKind { BAT, BYE, LEG_BYE, WIDE }
data class Rules(val overs:Int,val teamSize:Int,val maxBowlerOvers:Int=overs,val freeHitEnabled:Boolean=true,
    val sixOut:Boolean=false,val wideRun:Boolean=true,val noBallRun:Boolean=true)
data class Delivery(val bowler:UUID,val type:DeliveryType=DeliveryType.LEGAL,
    val runKind:RunKind=RunKind.BAT,val runs:Int=0,val boundary:Boolean=false,
    val dismissal:Dismissal?=null,val dismissed:UUID?=null,val nextBatter:UUID?=null)
data class Batting(val runs:Int=0,val balls:Int=0,val fours:Int=0,val sixes:Int=0,val dismissal:Dismissal?=null)
data class Bowling(val balls:Int=0,val runs:Int=0,val wickets:Int=0,val wides:Int=0,val noBalls:Int=0)
data class InningsState(val number:Int,val battingTeam:UUID,val bowlingTeam:UUID,val battingPlayers:Set<UUID>,
    val bowlingPlayers:Set<UUID>,val rules:Rules,val striker:UUID,val nonStriker:UUID,val target:Int?=null,
    val runs:Int=0,val wickets:Int=0,val legalBalls:Int=0,val wides:Int=0,val noBalls:Int=0,
    val byes:Int=0,val legByes:Int=0,val freeHit:Boolean=false,val currentBowler:UUID?=null,
    val previousBowler:UUID?=null,val batting:Map<UUID,Batting> = emptyMap(),val bowling:Map<UUID,Bowling> = emptyMap(),
    val complete:Boolean=false)
class InvalidDelivery(message:String):IllegalArgumentException(message)

object ScoringEngine {
    private fun check(condition:Boolean, message:String) { if(!condition) throw InvalidDelivery(message) }
    fun start(number:Int,battingTeam:UUID,bowlingTeam:UUID,batting:Set<UUID>,bowling:Set<UUID>,
        rules:Rules,striker:UUID,nonStriker:UUID,target:Int?=null):InningsState {
        check(number in 1..2 && rules.overs in 1..50 && rules.teamSize in 2..11 &&
            rules.maxBowlerOvers in 1..rules.overs,"Invalid innings rules")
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
        val legal=d.type==DeliveryType.LEGAL
        // A six-out is an explicit wicket so replay, statistics and undo all see the same event.
        val sixOut=s.rules.sixOut && legal && !s.freeHit
        check(!sixOut || d.runs!=6,"Record six out and choose the incoming batter")
        check(d.dismissal!=Dismissal.SIX_OUT || (sixOut && d.runKind==RunKind.BAT),"Six out is unavailable on this ball")
        val overStart=s.legalBalls%6==0 && s.currentBowler==null
        if(overStart) check(s.previousBowler!=d.bowler,"Consecutive overs by same bowler")
        else check(s.currentBowler==d.bowler,"Bowler change within over is unsupported")
        val oldBowling=s.bowling[d.bowler]?:Bowling()
        check(oldBowling.balls<s.rules.maxBowlerOvers*6,"Bowler limit reached")
        if(d.dismissal==null) check(d.dismissed==null && d.nextBatter==null,"Unexpected wicket fields")
        else {
            // Initial ruleset supports wickets without completed runs; run-outs with running need explicit end data.
            check(d.runs==0 && !d.boundary,"Wicket with completed runs unsupported")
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
        val complete=wickets>=s.rules.teamSize-1 || balls>=s.rules.overs*6 || (s.target!=null && score>=s.target)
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
        var striker=s.striker;var nonStriker=s.nonStriker
        if(d.dismissal!=null) {
            val out=requireNotNull(d.dismissed)
            bat[out]=bat.getValue(out).copy(dismissal=d.dismissal)
            if(!complete) {
                val next=d.nextBatter
                check(next!=null && next in s.battingPlayers && next !in bat,"Select a new eligible batter")
                val incoming=requireNotNull(next)
                bat[incoming]=Batting()
                if(out==striker)striker=incoming else nonStriker=incoming
            } else check(d.nextBatter==null,"No replacement after innings completion")
        } else if(d.runs%2==1) { val temp=striker;striker=nonStriker;nonStriker=temp }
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
        second.runs>first.runs->MatchResult("WIN",second.battingTeam,second.rules.teamSize-1-second.wickets,"WICKETS")
        second.runs<first.runs->MatchResult("WIN",first.battingTeam,first.runs-second.runs,"RUNS")
        else->MatchResult("TIE",null,0,null)
    }
}
