package com.gullycricket.competition

import jakarta.validation.constraints.*
import java.time.Instant
import java.util.UUID

enum class TeamRole { MANAGER, COACH, CAPTAIN, VICE_CAPTAIN }
enum class MatchKind { FRIENDLY, PRACTICE }
enum class MatchFormat { T5, T10, T20, ODI, CUSTOM, SHORT_PITCH }
enum class OfficialRole { SCORER, UMPIRE, REFEREE, COMMENTATOR }
enum class TossDecision { BAT, FIELD }
data class TeamRoleInput(val userId:UUID,val role:TeamRole)
data class SquadInput(@field:NotBlank @field:Size(max=120) val name:String,@field:Size(max=80) val season:String="")
data class SquadPlayers(@field:Size(max=40) val playerIds:List<UUID>)
data class MatchInput(val homeTeamId:UUID,val awayTeamId:UUID,val venueId:UUID,
 val homeSquadId:UUID?=null,val awaySquadId:UUID?=null,val kind:MatchKind=MatchKind.FRIENDLY,
 val format:MatchFormat=MatchFormat.T20,@field:Min(1) @field:Max(50) val overs:Int=20,
 @field:Min(2) @field:Max(11) val teamSize:Int=11,val scheduledStart:Instant,val scheduledEnd:Instant,
    val sixOut:Boolean=format==MatchFormat.SHORT_PITCH,val wideRun:Boolean=true,
    val noBallRun:Boolean=true,val freeHitEnabled:Boolean=true,
    val lastBatter:Boolean=false,val consecutiveOvers:Boolean=false,val oneTip:Boolean=false,val maxBowlerOvers:Int=0,val retireAt:Int=0,
    val publishMatch:Boolean=false,val publicPlayerNames:Boolean=false)
data class LineupInput(@field:Size(min=2,max=11) val playing:List<UUID>,
 @field:Size(max=20) val substitutes:List<UUID> = emptyList(),val captainId:UUID,val viceCaptainId:UUID?=null)
data class OfficialInput(val userId:UUID,val role:OfficialRole)
data class TossInput(val winnerTeamId:UUID,val decision:TossDecision)
data class CancelInput(@field:NotBlank @field:Size(max=500) val reason:String)
