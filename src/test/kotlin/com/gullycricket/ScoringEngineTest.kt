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
    @Test fun thresholdPreservesStrikeFiguresAndAllowsReturn(){
        val start=initial().copy(rules=Rules(2,3,retireAt=3))
        val run=Delivery(bowl[0],runs=3,nextBatter=bat[2])
        val s=ScoringEngine.apply(start,run)
        assertEquals(bat[1],s.striker)
        assertEquals(bat[2],s.nonStriker)
        assertEquals(0,s.wickets)
        assertTrue(s.batting.getValue(bat[0]).retiredAtLimit)
        val back=ScoringEngine.apply(s,Delivery(bowl[0],dismissal=Dismissal.BOWLED,dismissed=bat[1],nextBatter=bat[0]))
        assertEquals(3,back.batting.getValue(bat[0]).runs)
        assertNull(back.batting.getValue(bat[0]).dismissal)
        assertFalse(back.needsRetirement(Delivery(bowl[0],runs=1)))
        assertFalse(start.copy(target=3).needsRetirement(run))
        assertFalse(start.copy(legalBalls=11).needsRetirement(run))
        assertFalse(start.needsRetirement(run.copy(runKind=RunKind.BYE)))
        assertTrue(runCatching{ScoringEngine.apply(start,run.copy(nextBatter=null))}.isFailure)
        val nb=ScoringEngine.apply(start,run.copy(type=DeliveryType.NO_BALL,runs=4,boundary=true))
        assertEquals(5,nb.runs)
        assertEquals(0,nb.legalBalls)
        assertTrue(nb.freeHit)
        assertEquals(bat[2],nb.striker)
    }
    @Test fun avoidLeavingOneBowlerForTwoOvers(){
        var s=initial(6).copy(rules=Rules(6,3,maxBowlerOvers=2,guardRotation=true))
        for(i in listOf(0,1,0))repeat(6){s=ScoringEngine.apply(s,Delivery(bowl[i]))}
        assertFalse(s.canFinishRotation(bowl[1]))
        assertTrue(runCatching{ScoringEngine.apply(s,Delivery(bowl[1]))}.isFailure)
        for(i in listOf(2,1,2))repeat(6){s=ScoringEngine.apply(s,Delivery(bowl[i]))}
        assertTrue(s.complete)
    }
    @Test fun customCapOnlyCountsLegalBalls(){
        var s=initial().copy(rules=Rules(2,3,maxBowlerOvers=1,consecutiveOvers=true))
        repeat(5){s=ScoringEngine.apply(s,Delivery(bowl[0]))}
        s=ScoringEngine.apply(s,Delivery(bowl[0],DeliveryType.WIDE,RunKind.WIDE))
        s=ScoringEngine.apply(s,Delivery(bowl[0]))
        assertTrue(runCatching{ScoringEngine.apply(s,Delivery(bowl[0]))}.isFailure)
        assertEquals(7,ScoringEngine.apply(s,Delivery(bowl[1])).legalBalls)
    }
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

    @Test fun shortPitchSixIsAnExplicitWicket(){
        val first=initial()
        val s=first.copy(rules=first.rules.copy(sixOut=true))
        val six=Delivery(bowl[0],runs=6,boundary=true)
        val out=Delivery(bowl[0],dismissal=Dismissal.SIX_OUT,dismissed=bat[0],nextBatter=bat[2])
        assertEquals(6,ScoringEngine.apply(first,six).runs)
        assertTrue(runCatching{ScoringEngine.apply(first,out)}.isFailure)
        assertTrue(runCatching{ScoringEngine.apply(s,six)}.isFailure)
        assertTrue(runCatching{ScoringEngine.apply(s,out.copy(nextBatter=null))}.isFailure)
        val after=ScoringEngine.apply(s,out)
        assertEquals(0,after.runs)
        assertEquals(1,after.wickets)
        assertEquals(1,after.legalBalls)
        assertEquals(1,after.bowling.getValue(bowl[0]).wickets)
        assertEquals(0,after.batting.getValue(bat[0]).sixes)
        assertEquals(Dismissal.SIX_OUT,after.batting.getValue(bat[0]).dismissal)
        assertEquals(bat[2],after.striker)
        assertTrue(ScoringEngine.apply(after,out.copy(dismissed=bat[2],nextBatter=null)).complete)
        var finalOver=initial(1).copy(rules=s.rules.copy(overs=1,maxBowlerOvers=1))
        repeat(5){finalOver=ScoringEngine.apply(finalOver,Delivery(bowl[0]))}
        assertTrue(ScoringEngine.apply(finalOver,out.copy(nextBatter=null)).complete)
        assertEquals(6,ScoringEngine.apply(s.copy(freeHit=true),six).runs)
        assertEquals(7,ScoringEngine.apply(s,six.copy(type=DeliveryType.NO_BALL)).runs)
        assertTrue(runCatching{ScoringEngine.apply(s.copy(freeHit=true),out)}.isFailure)
    }
    @Test fun optionalPenaltiesDoNotConsumeBalls(){
        val first=initial()
        val s=first.copy(rules=first.rules.copy(wideRun=false,noBallRun=false,freeHitEnabled=false))
        val wide=Delivery(bowl[0],DeliveryType.WIDE,RunKind.WIDE)
        val dot=ScoringEngine.apply(s,wide)
        assertEquals(0,dot.runs)
        assertEquals(0,dot.legalBalls)
        assertEquals(0,dot.wides)
        val single=ScoringEngine.apply(dot,wide.copy(runs=1))
        assertEquals(1,single.wides)
        assertEquals(1,single.bowling.getValue(bowl[0]).runs)
        assertEquals(bat[1],single.striker)
        val nb=ScoringEngine.apply(single,Delivery(bowl[0],DeliveryType.NO_BALL,runs=4,boundary=true))
        assertEquals(5,nb.runs)
        assertEquals(0,nb.legalBalls)
        assertEquals(0,nb.noBalls)
        assertFalse(nb.freeHit)
        assertFalse(ScoringEngine.apply(s.copy(number=2,target=1),wide).complete)
        assertTrue(ScoringEngine.apply(first.copy(number=2,target=1),wide).complete)
    }

    @Test fun runningAndFielders(){
        val d=Delivery(bowl[0],runs=1,dismissal=Dismissal.RUN_OUT,dismissed=bat[0],nextBatter=bat[2],fielder=bowl[2])
        val s=ScoringEngine.apply(initial(),d)
        assertEquals(1,s.runs)
        assertEquals(1,s.batting.getValue(bat[0]).runs)
        assertEquals(0,s.bowling.getValue(bowl[0]).wickets)
        assertEquals(bat[1],s.striker)
        assertEquals(bat[2],s.nonStriker)
        assertEquals(bat[2],ScoringEngine.apply(initial(),d.copy(crossed=true)).striker)
        val wide=ScoringEngine.apply(initial(),d.copy(type=DeliveryType.WIDE,runKind=RunKind.WIDE,dismissed=bat[1]))
        assertEquals(2,wide.wides)
        assertEquals(0,wide.legalBalls)
        assertEquals(bat[2],wide.striker)
        assertTrue(runCatching{ScoringEngine.apply(initial(),d.copy(fielder=bat[1]))}.isFailure)
        assertTrue(runCatching{ScoringEngine.apply(initial(),d.copy(dismissal=Dismissal.CAUGHT))}.isFailure)
        assertTrue(runCatching{ScoringEngine.apply(initial().copy(number=2,target=1),d)}.isFailure)
        var end=initial()
        repeat(5){end=ScoringEngine.apply(end,Delivery(bowl[0]))}
        assertEquals(bat[2],ScoringEngine.apply(end,d).striker)
    }
    @Test fun retirementBetweenBallsAndReturn(){
        val s=ScoringEngine.apply(initial(),Delivery(bowl[0],runs=2))
        val retire=Delivery(bowl[0],dismissal=Dismissal.RETIRED_HURT,dismissed=bat[0],nextBatter=bat[2])
        val hurt=ScoringEngine.apply(s,retire)
        assertEquals(s.legalBalls,hurt.legalBalls)
        assertEquals(s.bowling,hurt.bowling)
        assertEquals(0,hurt.wickets)
        val back=ScoringEngine.apply(hurt,Delivery(bowl[0],dismissal=Dismissal.BOWLED,dismissed=bat[2],nextBatter=bat[0]))
        assertEquals(bat[0],back.striker)
        assertEquals(s.batting[bat[0]],back.batting[bat[0]])
        val out=ScoringEngine.apply(s,retire.copy(dismissal=Dismissal.RETIRED_OUT))
        assertEquals(1,out.wickets)
        assertEquals(s.bowling,out.bowling)
        assertFalse(bat[0] in out.replacements())
    }
    @Test fun optionalLocalRules(){
        val first=initial()
        var s=first.copy(rules=first.rules.copy(lastBatter=true,oneTip=true,consecutiveOvers=true))
        val tip=Delivery(bowl[0],dismissal=Dismissal.ONE_TIP,dismissed=bat[0],nextBatter=bat[2],fielder=bowl[1])
        assertTrue(runCatching{ScoringEngine.apply(first,tip)}.isFailure)
        s=ScoringEngine.apply(s,tip)
        s=ScoringEngine.apply(s,Delivery(bowl[0],dismissal=Dismissal.BOWLED,dismissed=bat[2]))
        assertFalse(s.complete)
        assertEquals(bat[1],s.striker)
        repeat(4){s=ScoringEngine.apply(s,Delivery(bowl[0]))}
        s=ScoringEngine.apply(s,Delivery(bowl[0],runs=1))
        assertEquals(bat[1],s.striker)
        assertTrue(ScoringEngine.apply(s,Delivery(bowl[0],dismissal=Dismissal.BOWLED,dismissed=bat[1])).complete)
    }
}
