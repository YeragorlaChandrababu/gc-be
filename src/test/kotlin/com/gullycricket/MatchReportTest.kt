package com.gullycricket

import com.gullycricket.scoring.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class MatchReportTest {
    @Test fun thresholdSplitsPartnershipWithoutWicket(){
        val a=(1..3).map{UUID.randomUUID()};val b=(1..3).map{UUID.randomUUID()}
        val start=ScoringEngine.start(1,UUID.randomUUID(),UUID.randomUUID(),a.toSet(),b.toSet(),Rules(2,3,retireAt=4),a[0],a[1])
        val builder=InningsReportBuilder(start,5)
        val ball=Delivery(b[0],runs=4,boundary=true,nextBatter=a[2])
        val state=ScoringEngine.apply(start,ball)
        builder.delivery(ball,state)
        val single=Delivery(b[0],runs=1)
        builder.delivery(single,ScoringEngine.apply(state,single))
        val report=builder.report()
        assertTrue(report.recentDeliveries.first().retiredAtLimit)
        assertEquals(listOf(4,1),report.partnerships.map{it.runs})
        assertTrue(report.fallOfWickets.isEmpty())
    }
    @Test fun wicketsPartnershipsAndIllegalBallsUseEffectiveSnapshots() {
        val a=(1..3).map{UUID.randomUUID()};val b=(1..3).map{UUID.randomUUID()}
        var state=ScoringEngine.start(1,UUID.randomUUID(),UUID.randomUUID(),a.toSet(),b.toSet(),Rules(2,3),a[0],a[1])
        val report=InningsReportBuilder(state,2)
        fun delivery(d:Delivery){state=ScoringEngine.apply(state,d);report.delivery(d,state)}
        delivery(Delivery(b[0],type=DeliveryType.WIDE,runKind=RunKind.WIDE))
        delivery(Delivery(b[0],runs=4,boundary=true))
        delivery(Delivery(b[0],dismissal=Dismissal.BOWLED,dismissed=a[0],nextBatter=a[2]))
        delivery(Delivery(b[0],runs=1))
        val summary=report.report()
        assertEquals(4,summary.deliveryCount)
        assertEquals(6,summary.runs)
        assertEquals(3,summary.legalBalls)
        assertEquals(1,summary.wickets)
        assertEquals(listOf(3,4),summary.recentDeliveries.map{it.sequence})
        assertEquals(5,summary.fallOfWickets.single().score)
        assertEquals(2,summary.fallOfWickets.single().legalBalls)
        assertEquals(listOf(5,1),summary.partnerships.map{it.runs})
        assertEquals(listOf(2,1),summary.partnerships.map{it.legalBalls})
        assertTrue(summary.partnerships.first().endedByWicket)
        assertFalse(summary.partnerships.last().endedByWicket)
        assertEquals(listOf("1wd","4","W","1"),summary.overs.single().balls)
        assertEquals(4,summary.partnerships.first().oneRuns)
        assertEquals(1,summary.partnerships.last().oneRuns)
        assertEquals(b[0],summary.fallOfWickets.single().bowlerId)
        assertEquals(4,summary.overs.single().deliveries)
        assertEquals(6,summary.overs.single().cumulativeRuns)
    }

    @Test fun reportsExcludeRetirementsFromBallsAndIdentifyFielder(){
        val a=List(3){UUID.randomUUID()};val b=List(3){UUID.randomUUID()}
        var state=ScoringEngine.start(1,UUID.randomUUID(),UUID.randomUUID(),a.toSet(),b.toSet(),Rules(2,3),a[0],a[1])
        val builder=InningsReportBuilder(state,20)
        fun record(d:Delivery){state=ScoringEngine.apply(state,d);builder.delivery(d,state)}
        record(Delivery(b[0],dismissal=Dismissal.RETIRED_HURT,dismissed=a[0],nextBatter=a[2]))
        record(Delivery(b[0],runs=1,dismissal=Dismissal.RUN_OUT,dismissed=a[1],nextBatter=a[0],fielder=b[2]))
        val report=builder.report()
        assertEquals(1,report.deliveryCount)
        assertEquals(1,report.overs.single().deliveries)
        assertEquals(b[2],report.fallOfWickets.single().fielderId)
        assertEquals(1,report.fallOfWickets.single().score)
    }
}
