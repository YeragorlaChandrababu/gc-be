package com.gullycricket.cricket

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Max
import java.util.UUID

enum class OrganizationKind { CLUB, ACADEMY, ASSOCIATION, CORPORATE, LOCAL_GROUP, ORGANIZER, INDEPENDENT_TEAM }
enum class OrganizationRole { OWNER, ADMIN, MEMBER }
enum class BattingStyle { RIGHT_HAND, LEFT_HAND, UNSPECIFIED }
enum class BowlingStyle { RIGHT_FAST, LEFT_FAST, RIGHT_MEDIUM, LEFT_MEDIUM, OFF_SPIN, LEG_SPIN, LEFT_ORTHODOX, LEFT_WRIST_SPIN, NONE, UNSPECIFIED }
enum class PlayingRole { BATTER, BOWLER, ALL_ROUNDER, WICKETKEEPER, UNSPECIFIED }
enum class Surface { TURF, MATTING, CONCRETE, ARTIFICIAL, OTHER, UNSPECIFIED }

data class OrganizationInput(@field:NotBlank @field:Size(max=120) val name:String, val kind:OrganizationKind,
 @field:Size(max=1000) val description:String="")
data class InvitationInput(val userId:UUID, val role:OrganizationRole=OrganizationRole.MEMBER)
data class RoleInput(val role:OrganizationRole)
data class OwnerInput(val userId:UUID)
data class DecisionInput(val accept:Boolean)
data class PlayerInput(@field:NotBlank @field:Size(max=120) val displayName:String,
 val battingStyle:BattingStyle=BattingStyle.UNSPECIFIED, val bowlingStyle:BowlingStyle=BowlingStyle.UNSPECIFIED,
 val playingRole:PlayingRole=PlayingRole.UNSPECIFIED)
data class ClaimReview(val approve:Boolean,@field:NotBlank @field:Size(max=500) val note:String)
data class TeamInput(@field:NotBlank @field:Size(max=120) val name:String,@field:Size(max=1000) val description:String="")
data class RosterInput(val playerId:UUID,@field:Min(0) @field:Max(999) val jerseyNumber:Int?=null)
data class VenueInput(@field:NotBlank @field:Size(max=120) val name:String,
 @field:Size(max=500) val address:String="",val surface:Surface=Surface.UNSPECIFIED)
data class Created(val id:UUID)
