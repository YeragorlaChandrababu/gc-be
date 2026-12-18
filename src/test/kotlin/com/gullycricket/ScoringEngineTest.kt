package com.gullycricket

import com.gullycricket.scoring.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class ScoringEngineTest {
    private val bat=(1..3).map{UUID.randomUUID()}
    private val bowl=(1..3).map{UUID.randomUUID()}
    private val home=UUID.randomUUID()
    private val away=UUID.randomUUID()
    private fun initial(overs:Int=2)=ScoringEngine.start(1,home,away,bat.toSet(),bowl.toSet(),Rules(overs,3),bat[0],bat[1])
    @Test fun illegalBallsAndFreeHit() {
        var s=ScoringEngine.apply(initial(),Delivery(bowl[0],DeliveryType.NO_BALL,RunKind.BAT,4,true))
        assertEquals(5,s.runs);assertEquals(0,s.legalBalls);assertTrue(s.freeHit)
        s=ScoringEngine.apply(s,Delivery(bowl[0],DeliveryType.WIDE,RunKind.WIDE,1))
        assertEquals(7,s.runs);assertEquals(0,s.legalBalls);assertTrue(s.freeHit);assertEquals(bat[1],s.striker)
        assertThrows(InvalidDelivery::class.java){ScoringEngine.apply(s,Delivery(bowl[0],dismissal=Dismissal.BOWLED,dismissed=s.striker,nextBatter=bat[2]))}
        s=ScoringEngine.apply(s,Delivery(bowl[0]))
        assertFalse(s.freeHit);assertEquals(1,s.legalBalls)
    }
    @Test fun wicketsAndOvers() {
        var s=initial()
        s=ScoringEngine.apply(s,Delivery(bowl[0],dismissal=Dismissal.CAUGHT,dismissed=bat[0],nextBatter=bat[2]))
        assertEquals(bat[2],s.striker);assertEquals(1,s.wickets)
        repeat(5){s=ScoringEngine.apply(s,Delivery(bowl[0]))}
        assertEquals(6,s.legalBalls);assertEquals(bat[1],s.striker)
        assertThrows(InvalidDelivery::class.java){ScoringEngine.apply(s,Delivery(bowl[0]))}
        s=ScoringEngine.apply(s,Delivery(bowl[1],dismissal=Dismissal.RUN_OUT,dismissed=bat[2]))
        assertTrue(s.complete);assertEquals(2,s.wickets);assertEquals(0,s.bowling.getValue(bowl[1]).wickets)
    }
    @Test fun extrasAndTarget() {
        var s=ScoringEngine.apply(initial(1),Delivery(bowl[0],runKind=RunKind.LEG_BYE,runs=1))
        assertEquals(1,s.legByes);assertEquals(0,s.bowling.getValue(bowl[0]).runs)
        repeat(5){s=ScoringEngine.apply(s,Delivery(bowl[0]))}
        val second=ScoringEngine.start(2,away,home,bowl.toSet(),bat.toSet(),Rules(1,3),bowl[0],bowl[1],s.runs+1)
        val won=ScoringEngine.apply(second,Delivery(bat[0],runs=4,boundary=true))
        assertTrue(won.complete);assertEquals(away,result(s,won).winnerTeamId);assertEquals(2,result(s,won).margin)
        val tieStart=ScoringEngine.apply(second,Delivery(bat[0],runs=1))
        var tie=tieStart
        repeat(5){tie=ScoringEngine.apply(tie,Delivery(bat[0]))}
        assertEquals("TIE",result(s,tie).outcome)
    }
}
