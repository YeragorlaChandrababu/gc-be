package com.gullycricket.tournament

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

object TournamentEngine {
    fun roundRobin(teams:List<SeededTeam>):List<Pairing> {
        require(teams.size>=2 && teams.map{it.id}.toSet().size==teams.size)
        val result=mutableListOf<Pairing>()
        val slots=mutableMapOf<Int,Int>()
        for((group,members) in teams.groupBy{it.group}.toSortedMap()) {
            require(members.size>=2)
            val rotating=members.sortedBy{it.seed}.map<SeededTeam,UUID?>{it.id}.toMutableList()
            if(rotating.size%2!=0)rotating.add(null)
            repeat(rotating.size-1){index->
                val round=index+1
                for(i in 0 until rotating.size/2) {
                    val a=rotating[i];val b=rotating[rotating.lastIndex-i]
                    if(a!=null && b!=null) {
                        val slot=(slots[round]?:0)+1;slots[round]=slot
                        val flip=(index+i)%2==1
                        result.add(Pairing(round,slot,group,if(flip)b else a,if(flip)a else b))
                    }
                }
                rotating.add(1,rotating.removeAt(rotating.lastIndex))
            }
        }
        return result.sortedWith(compareBy<Pairing>{it.round}.thenBy{it.slot})
    }
    fun knockout(teams:List<SeededTeam>):List<Pairing> {
        require(teams.size in setOf(2,4,8,16,32) && teams.map{it.id}.toSet().size==teams.size)
        val seeded=teams.sortedBy{it.seed}
        var bracket=listOf(1,2)
        while(bracket.size<seeded.size) {
            val sum=bracket.size*2+1
            bracket=bracket.flatMap{listOf(it,sum-it)}
        }
        return bracket.chunked(2).mapIndexed{i,p->Pairing(1,i+1,1,seeded[p[0]-1].id,seeded[p[1]-1].id)}
    }
    fun crossGroupSemifinals(round:Int,standings:List<Standing>):List<Pairing> {
        val groups=standings.groupBy{it.group}
        require(groups.keys==setOf(1,2))
        fun qualified(group:Int,rank:Int):UUID=groups.getValue(group).filter{it.rank==rank}.single().teamId
        return listOf(Pairing(round,1,1,qualified(1,1),qualified(2,2)),
            Pairing(round,2,1,qualified(2,1),qualified(1,2)))
    }
    fun nextRound(round:Int,winners:List<UUID>):List<Pairing> {
        require(winners.size>=2 && winners.size%2==0 && winners.distinct().size==winners.size)
        return winners.chunked(2).mapIndexed{i,p->Pairing(round+1,i+1,1,p[0],p[1])}
    }
}
data class LeagueTeam(val id:UUID,val name:String,val group:Int)
data class LeagueInnings(val team:UUID,val runs:Int,val legalBalls:Int,val scheduledBalls:Int,val allOut:Boolean) {
    fun nrrBalls()=if(allOut)scheduledBalls else legalBalls
}
data class LeagueMatch(val first:LeagueInnings,val second:LeagueInnings,val winner:UUID?)
data class Standing(val teamId:UUID,val teamName:String,val group:Int,val rank:Int,val played:Int,val won:Int,
    val lost:Int,val tied:Int,val points:Int,val runsFor:Long,val ballsFor:Long,val runsAgainst:Long,val ballsAgainst:Long,
    val netRunRate:BigDecimal?)
object StandingsEngine {
    private data class Totals(var played:Int=0,var won:Int=0,var lost:Int=0,var tied:Int=0,
        var points:Int=0,var runsFor:Long=0,var ballsFor:Long=0,var runsAgainst:Long=0,var ballsAgainst:Long=0) {
        // Keep the exact NRR fraction for comparisons; round only for presentation.
        fun numerator()=java.math.BigInteger.valueOf(6).multiply(
            java.math.BigInteger.valueOf(runsFor).multiply(java.math.BigInteger.valueOf(ballsAgainst))
                .subtract(java.math.BigInteger.valueOf(runsAgainst).multiply(java.math.BigInteger.valueOf(ballsFor))))
        fun denominator()=java.math.BigInteger.valueOf(ballsFor).multiply(java.math.BigInteger.valueOf(ballsAgainst))
        fun rate():BigDecimal?=if(denominator().signum()==0)null else BigDecimal(numerator()).divide(BigDecimal(denominator()),3,RoundingMode.HALF_UP)
    }
    private fun compareRate(a:Totals,b:Totals):Int {
        if(a.denominator().signum()==0)return if(b.denominator().signum()==0)0 else -1
        if(b.denominator().signum()==0)return 1
        return a.numerator().multiply(b.denominator()).compareTo(b.numerator().multiply(a.denominator()))
    }
    fun calculate(teams:List<LeagueTeam>,matches:List<LeagueMatch>,winPoints:Int,tiePoints:Int):List<Standing> {
        val totals=teams.associate{it.id to Totals()}
        for(m in matches) {
            require(m.first.team!=m.second.team && (m.winner==null || m.winner in setOf(m.first.team,m.second.team)))
            val a=totals.getValue(m.first.team);val b=totals.getValue(m.second.team)
            fun add(t:Totals,own:LeagueInnings,other:LeagueInnings) {
                t.played++;t.runsFor+=own.runs.toLong();t.ballsFor+=own.nrrBalls().toLong()
                t.runsAgainst+=other.runs.toLong();t.ballsAgainst+=other.nrrBalls().toLong()
                when(m.winner){null->{t.tied++;t.points+=tiePoints};own.team->{t.won++;t.points+=winPoints};else->t.lost++}
            }
            add(a,m.first,m.second);add(b,m.second,m.first)
        }
        return teams.groupBy{it.group}.toSortedMap().flatMap{(_,group)->
            fun compare(a:LeagueTeam,b:LeagueTeam):Int {
                val x=totals.getValue(a.id);val y=totals.getValue(b.id)
                val points=y.points.compareTo(x.points)
                return if(points!=0)points else -compareRate(x,y)
            }
            val sorted=group.sortedWith(Comparator{a,b->val c=compare(a,b);if(c!=0)c else a.id.compareTo(b.id)})
            var rank=1
            sorted.mapIndexed{i,t->
                if(i>0 && compare(sorted[i-1],t)!=0)rank=i+1
                val x=totals.getValue(t.id)
                Standing(t.id,t.name,t.group,rank,x.played,x.won,x.lost,x.tied,x.points,x.runsFor,x.ballsFor,x.runsAgainst,x.ballsAgainst,x.rate())
            }
        }
    }
}
