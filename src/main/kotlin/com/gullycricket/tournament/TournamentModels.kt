package com.gullycricket.tournament

import com.gullycricket.competition.MatchFormat
import jakarta.validation.constraints.*
import java.time.Instant
import java.util.UUID

enum class CompetitionType { ROUND_ROBIN, GROUP_LEAGUE, KNOCKOUT, GROUP_KNOCKOUT }
data class TournamentInput(@field:NotBlank @field:Size(max=120) val name:String,
    @field:Size(max=80) val season:String="",val competitionType:CompetitionType=CompetitionType.ROUND_ROBIN,
    val format:MatchFormat=MatchFormat.T20,@field:Min(1) @field:Max(50) val overs:Int=20,
    @field:Min(2) @field:Max(11) val teamSize:Int=11,@field:Min(1) @field:Max(10) val winPoints:Int=2,
    @field:Min(0) @field:Max(10) val tiePoints:Int=1,@field:Min(1) @field:Max(8) val groupCount:Int=1,
    val sixOut:Boolean=format==MatchFormat.SHORT_PITCH,val wideRun:Boolean=true,
    val noBallRun:Boolean=true,val freeHitEnabled:Boolean=true,
    val lastBatter:Boolean=false,val consecutiveOvers:Boolean=false,val oneTip:Boolean=false,val maxBowlerOvers:Int=0,val retireAt:Int=0)
data class EntryInput(val teamId:UUID,val squadId:UUID,@field:Min(1) @field:Max(32) val seed:Int,
    @field:Min(1) @field:Max(8) val groupNumber:Int=1)
data class EntryReview(val approve:Boolean)
data class FixtureSchedule(val venueId:UUID,val scheduledStart:Instant,val scheduledEnd:Instant)
data class SeededTeam(val id:UUID,val seed:Int,val group:Int=1)
data class Pairing(val round:Int,val slot:Int,val group:Int,val home:UUID,val away:UUID)
