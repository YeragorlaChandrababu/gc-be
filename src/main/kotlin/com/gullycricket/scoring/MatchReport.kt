package com.gullycricket.scoring

import java.util.UUID

data class DeliverySummary(val sequence:Int,val over:Int,val ball:Int,val strikerId:UUID,val bowlerId:UUID,
    val type:DeliveryType,val runKind:RunKind,val boundary:Boolean,val runsAdded:Int,
    val dismissal:Dismissal?,val dismissed:UUID?,val score:Int,val wickets:Int,val fielderId:UUID?=null,val retiredAtLimit:Boolean=false)
data class OverSummary(val number:Int,val runs:Int,val wickets:Int,val legalBalls:Int,val deliveries:Int,val cumulativeRuns:Int,val cumulativeWickets:Int=0,val bowlerId:UUID?=null,val balls:List<String> = emptyList(),val chargedRuns:Int=0,val plays:List<DeliverySummary> = emptyList())
data class WicketSummary(val number:Int,val score:Int,val legalBalls:Int,val batterId:UUID,val dismissal:Dismissal,val bowlerId:UUID,val batterRuns:Int,val batterBalls:Int,val fielderId:UUID?=null)
data class PartnershipSummary(val batterOne:UUID,val batterTwo:UUID,val runs:Int,val legalBalls:Int,val endedByWicket:Boolean,val oneRuns:Int,val twoRuns:Int,val oneBalls:Int,val twoBalls:Int)
data class InningsReport(val number:Int,val battingTeam:UUID,val runs:Int,val wickets:Int,val legalBalls:Int,val complete:Boolean,
    val deliveryCount:Int,val recentDeliveries:List<DeliverySummary>,val overs:List<OverSummary>,
    val fallOfWickets:List<WicketSummary>,val partnerships:List<PartnershipSummary>)
data class MatchReport(val matchId:UUID,val revision:Long,val status:String,val innings:List<InningsReport>,val result:MatchResult?,val finalized:Boolean,val scorecard:Scorecard?=null)

/** Builds an innings report from the START and non-reversed DELIVERY snapshots in revision order.
 * Only the recent commentary window is retained; overs and partnerships summarize all effective deliveries.
 */
internal class InningsReportBuilder(initial:InningsState,private val recentLimit:Int) {
    private var current=initial
    private var sequence=0
    private var deliveries=0
    private val recent=ArrayDeque<DeliverySummary>()
    private val plays=mutableMapOf<Int,MutableList<DeliverySummary>>()
    private val overs=linkedMapOf<Int,OverSummary>()
    private val wickets=mutableListOf<WicketSummary>()
    private val partnerships=mutableListOf<PartnershipSummary>()
    private var pair=initial.striker to initial.nonStriker
    private var pairStartRuns=initial.runs
    private var pairStartBalls=initial.legalBalls
    private var pairOpen=true
    private var start=initial
    private val tokens=mutableMapOf<Int,MutableList<String>>()
    private fun partnership(end:InningsState,wicket:Boolean):PartnershipSummary{
        fun runs(id:UUID)=(end.batting[id]?.runs?:0)-(start.batting[id]?.runs?:0)
        fun balls(id:UUID)=(end.batting[id]?.balls?:0)-(start.batting[id]?.balls?:0)
        return PartnershipSummary(pair.first,pair.second,end.runs-pairStartRuns,end.legalBalls-pairStartBalls,
            wicket,runs(pair.first),if(pair.first==pair.second)0 else runs(pair.second),balls(pair.first),if(pair.first==pair.second)0 else balls(pair.second))
    }

    fun delivery(d:Delivery,after:InningsState) {
        val before=current
        check(after.number==before.number && !before.complete)
        val over=before.legalBalls/6+1
        val ball=before.legalBalls%6+1
        val runs=after.runs-before.runs
        val outs=after.wickets-before.wickets
        val legal=after.legalBalls-before.legalBalls
        val limit=before.needsRetirement(d)
        sequence++
        recent.addLast(DeliverySummary(sequence,over,ball,before.striker,d.bowler,d.type,d.runKind,d.boundary,
            runs,d.dismissal,d.dismissed,after.runs,after.wickets,d.fielder,limit))
        if(!d.retirement())plays.getOrPut(over){mutableListOf()}.add(recent.last())
        if(recent.size>recentLimit)recent.removeFirst()
        if(!d.retirement()){
        deliveries++
        val token=when{
            d.type==DeliveryType.WIDE->"${runs}wd"
            d.type==DeliveryType.NO_BALL->"${runs}nb"
            d.runKind==RunKind.BYE->"${runs}b"
            d.runKind==RunKind.LEG_BYE->"${runs}lb"
            runs==0->"·"
            else->runs.toString()
        }
        tokens.getOrPut(over){mutableListOf()}.add(if(d.dismissal==Dismissal.SIX_OUT)"6W" else if(outs==0)token else if(runs==0 && legal==1)"W" else "$token+W")
        val previous=overs[over]?:OverSummary(over,0,0,0,0,before.runs)
        overs[over]=previous.copy(runs=previous.runs+runs,wickets=previous.wickets+outs,
            legalBalls=previous.legalBalls+legal,deliveries=previous.deliveries+1,cumulativeRuns=after.runs,cumulativeWickets=after.wickets,bowlerId=d.bowler,
            chargedRuns=previous.chargedRuns+(after.bowling[d.bowler]?.runs?:0)-(before.bowling[d.bowler]?.runs?:0))
        }
        if(d.dismissal!=null){
            val out=requireNotNull(d.dismissed)
            val batter=after.batting.getValue(out)
            if(outs>0)wickets.add(WicketSummary(after.wickets,after.runs,after.legalBalls,out,d.dismissal,d.bowler,batter.runs,batter.balls,d.fielder))
        }
        if(d.dismissal!=null || limit){
            partnerships.add(partnership(after,outs>0))
            pairOpen=!after.complete
            if(pairOpen){
                start=after
                pair=after.striker to after.nonStriker
                pairStartRuns=after.runs
                pairStartBalls=after.legalBalls
            }
        }
        current=after
    }
    fun report():InningsReport {
        val active=if(pairOpen)listOf(partnership(current,false))else emptyList()
        return InningsReport(current.number,current.battingTeam,current.runs,current.wickets,current.legalBalls,
            current.complete,deliveries,recent.toList(),overs.values.map{it.copy(plays=plays[it.number].orEmpty(),balls=tokens.getValue(it.number).toList())},wickets.toList(),partnerships+active)
    }
}
