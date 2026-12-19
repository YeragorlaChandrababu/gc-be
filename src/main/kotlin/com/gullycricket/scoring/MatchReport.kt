package com.gullycricket.scoring

import java.util.UUID

data class DeliverySummary(val sequence:Int,val over:Int,val ball:Int,val strikerId:UUID,val bowlerId:UUID,
    val type:DeliveryType,val runKind:RunKind,val boundary:Boolean,val runsAdded:Int,
    val dismissal:Dismissal?,val dismissed:UUID?,val score:Int,val wickets:Int)
data class OverSummary(val number:Int,val runs:Int,val wickets:Int,val legalBalls:Int,val deliveries:Int,val cumulativeRuns:Int)
data class WicketSummary(val number:Int,val score:Int,val legalBalls:Int,val batterId:UUID,val dismissal:Dismissal)
data class PartnershipSummary(val batterOne:UUID,val batterTwo:UUID,val runs:Int,val legalBalls:Int,val endedByWicket:Boolean)
data class InningsReport(val number:Int,val battingTeam:UUID,val runs:Int,val wickets:Int,val legalBalls:Int,val complete:Boolean,
    val deliveryCount:Int,val recentDeliveries:List<DeliverySummary>,val overs:List<OverSummary>,
    val fallOfWickets:List<WicketSummary>,val partnerships:List<PartnershipSummary>)
data class MatchReport(val matchId:UUID,val revision:Long,val status:String,val innings:List<InningsReport>)

/** Builds an innings report from the START and non-reversed DELIVERY snapshots in revision order.
 * Only the recent commentary window is retained; overs and partnerships summarize all effective deliveries.
 */
internal class InningsReportBuilder(initial:InningsState,private val recentLimit:Int) {
    private var current=initial
    private var sequence=0
    private val recent=ArrayDeque<DeliverySummary>()
    private val overs=linkedMapOf<Int,OverSummary>()
    private val wickets=mutableListOf<WicketSummary>()
    private val partnerships=mutableListOf<PartnershipSummary>()
    private var pair=initial.striker to initial.nonStriker
    private var pairStartRuns=initial.runs
    private var pairStartBalls=initial.legalBalls
    private var pairOpen=true

    fun delivery(d:Delivery,after:InningsState) {
        val before=current
        check(after.number==before.number && !before.complete)
        val over=before.legalBalls/6+1
        val ball=before.legalBalls%6+1
        val runs=after.runs-before.runs
        val outs=after.wickets-before.wickets
        val legal=after.legalBalls-before.legalBalls
        sequence++
        recent.addLast(DeliverySummary(sequence,over,ball,before.striker,d.bowler,d.type,d.runKind,d.boundary,
            runs,d.dismissal,d.dismissed,after.runs,after.wickets))
        if(recent.size>recentLimit)recent.removeFirst()
        val previous=overs[over]?:OverSummary(over,0,0,0,0,before.runs)
        overs[over]=previous.copy(runs=previous.runs+runs,wickets=previous.wickets+outs,
            legalBalls=previous.legalBalls+legal,deliveries=previous.deliveries+1,cumulativeRuns=after.runs)
        if(d.dismissal!=null){
            wickets.add(WicketSummary(after.wickets,after.runs,after.legalBalls,requireNotNull(d.dismissed),d.dismissal))
            partnerships.add(PartnershipSummary(pair.first,pair.second,after.runs-pairStartRuns,
                after.legalBalls-pairStartBalls,true))
            pairOpen=!after.complete
            if(pairOpen){
                pair=after.striker to after.nonStriker
                pairStartRuns=after.runs
                pairStartBalls=after.legalBalls
            }
        }
        current=after
    }
    fun report():InningsReport {
        val active=if(pairOpen)listOf(PartnershipSummary(pair.first,pair.second,current.runs-pairStartRuns,
            current.legalBalls-pairStartBalls,false))else emptyList()
        return InningsReport(current.number,current.battingTeam,current.runs,current.wickets,current.legalBalls,
            current.complete,sequence,recent.toList(),overs.values.toList(),wickets.toList(),partnerships+active)
    }
}
