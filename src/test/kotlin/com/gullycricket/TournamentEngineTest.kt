package com.gullycricket

import com.gullycricket.tournament.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.UUID

class TournamentEngineTest {
    private fun teams(n:Int)=(1..n).map{SeededTeam(UUID.randomUUID(),it)}
    @Test fun roundRobinWithByeHasEveryPairExactlyOnce() {
        val t=teams(5);val fixtures=TournamentEngine.roundRobin(t)
        assertEquals(10,fixtures.size)
        assertEquals(10,fixtures.map{setOf(it.home,it.away)}.toSet().size)
        assertEquals(5,fixtures.maxOf{it.round})
        fixtures.groupBy{it.round}.values.forEach{round->assertEquals(round.size*2,round.flatMap{listOf(it.home,it.away)}.distinct().size)}
    }
    @Test fun groupsAndSeededKnockout() {
        val t=teams(8)
        val groups=TournamentEngine.roundRobin(t.map{it.copy(group=if(it.seed<=4)1 else 2)})
        assertEquals(12,groups.size)
        assertTrue(groups.all{f->(t.first{it.id==f.home}.seed<=4)==(t.first{it.id==f.away}.seed<=4)})
        val first=TournamentEngine.knockout(t)
        assertEquals(4,first.size)
        assertTrue(first.any{setOf(it.home,it.away)==setOf(t[0].id,t[7].id)})
        val semi=TournamentEngine.nextRound(1,first.map{it.home})
        assertEquals(2,semi.size);assertEquals(2,semi.first().round)
    }
    @Test fun nrrUsesFullQuotaForAllOutAndActualChaseBalls() {
        val t=teams(2);val a=t[0].id;val b=t[1].id
        val standings=StandingsEngine.calculate(listOf(LeagueTeam(a,"A",1),LeagueTeam(b,"B",1)),
            listOf(LeagueMatch(LeagueInnings(a,60,30,60,true),LeagueInnings(b,61,36,60,false),b)),2,1)
        assertEquals(b,standings[0].teamId);assertEquals(2,standings[0].points)
        assertEquals(BigDecimal("4.167"),standings[0].netRunRate)
        assertEquals(BigDecimal("-4.167"),standings[1].netRunRate)
        assertEquals(60L,standings[1].ballsFor)
    }
    @Test fun unplayedTeamsShareRank() {
        val t=teams(2)
        val rows=StandingsEngine.calculate(t.map{LeagueTeam(it.id,"Team "+it.seed,1)},emptyList(),2,1)
        assertTrue(rows.all{it.rank==1 && it.netRunRate==null})
    }
    @Test fun crossGroupQualificationRejectsAmbiguousRanks() {
        val teams=teams(4)
        fun row(i:Int,g:Int,rank:Int)=Standing(teams[i].id,"T$i",g,rank,1,1,0,0,2,10,6,5,6,BigDecimal("5"))
        val standings=listOf(row(0,1,1),row(1,1,2),row(2,2,1),row(3,2,2))
        val semis=TournamentEngine.crossGroupSemifinals(3,standings)
        assertEquals(setOf(teams[0].id,teams[3].id),setOf(semis[0].home,semis[0].away))
        assertEquals(setOf(teams[2].id,teams[1].id),setOf(semis[1].home,semis[1].away))
        assertThrows(IllegalArgumentException::class.java){
            TournamentEngine.crossGroupSemifinals(3,standings.map{if(it.group==1)it.copy(rank=1) else it})
        }
    }
}
