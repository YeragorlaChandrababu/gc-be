package com.gullycricket.cricket

import com.gullycricket.identity.SessionPrincipal
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.util.UUID

@RestController
@RequestMapping("/api/v1")
class CricketController(private val service:CricketService) {
    @PostMapping("/organizations") @ResponseStatus(HttpStatus.CREATED)
    fun create(@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:OrganizationInput)=service.createOrganization(p,b)
    @GetMapping("/organizations")
    fun organizations(@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=service.organizations(p,limit,offset)
    @GetMapping("/organizations/{org}/members")
    fun members(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=service.members(org,p,limit,offset)
    @PostMapping("/organizations/{org}/invitations") @ResponseStatus(HttpStatus.CREATED)
    fun invite(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:InvitationInput)=service.invite(org,p,b)
    @GetMapping("/organization-invitations")
    fun invitations(@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=service.invitations(p,limit,offset)
    @PostMapping("/organization-invitations/{id}/decision") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun decide(@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:DecisionInput)=service.decideInvitation(id,p,b)
    @PutMapping("/organizations/{org}/members/{user}/role") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun role(@PathVariable org:UUID,@PathVariable user:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:RoleInput)=service.setRole(org,user,p,b)
    @PostMapping("/organizations/{org}/transfer-owner") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun transfer(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:OwnerInput)=service.transfer(org,p,b)
    @PostMapping("/organizations/{org}/players") @ResponseStatus(HttpStatus.CREATED)
    fun player(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:PlayerInput)=service.createPlayer(org,p,b)
    @GetMapping("/organizations/{org}/players")
    fun players(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=service.players(org,p,limit,offset)
    @PostMapping("/organizations/{org}/players/{player}/claims") @ResponseStatus(HttpStatus.CREATED)
    fun claim(@PathVariable org:UUID,@PathVariable player:UUID,@AuthenticationPrincipal p:SessionPrincipal)=service.claim(org,player,p)
    @GetMapping("/organizations/{org}/player-claims")
    fun claims(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=service.claims(org,p,limit,offset)
    @PostMapping("/organizations/{org}/player-claims/{id}/review") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun review(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:ClaimReview)=service.review(org,id,p,b)
    @PostMapping("/organizations/{org}/teams") @ResponseStatus(HttpStatus.CREATED)
    fun team(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:TeamInput)=service.createTeam(org,p,b)
    @GetMapping("/organizations/{org}/teams")
    fun teams(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=service.teams(org,p,limit,offset)
    @PostMapping("/organizations/{org}/teams/{team}/roster") @ResponseStatus(HttpStatus.CREATED)
    fun addRoster(@PathVariable org:UUID,@PathVariable team:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:RosterInput)=service.addRoster(org,team,p,b)
    @GetMapping("/organizations/{org}/teams/{team}/roster")
    fun roster(@PathVariable org:UUID,@PathVariable team:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=service.roster(org,team,p,limit,offset)
    @DeleteMapping("/organizations/{org}/teams/{team}/roster/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun remove(@PathVariable org:UUID,@PathVariable team:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=service.removeRoster(org,team,id,p)
    @PostMapping("/organizations/{org}/venues") @ResponseStatus(HttpStatus.CREATED)
    fun venue(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:VenueInput)=service.createVenue(org,p,b)
    @GetMapping("/organizations/{org}/venues")
    fun venues(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=service.venues(org,p,limit,offset)
    @DeleteMapping("/organizations/{org}/player-claims/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun withdraw(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=service.withdraw(org,id,p)
    @PutMapping("/organizations/{org}/teams/{team}/roster/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun jersey(@PathVariable org:UUID,@PathVariable team:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:RosterInput)=service.jersey(org,team,id,p,b)
    @PutMapping("/organizations/{org}/players/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun editPlayer(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:PlayerInput)=service.updatePlayer(org,id,p,b)

    @PostMapping("/organizations/{org}/players/{id}/edit") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun editPlayerById(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:PlayerInput)=service.updatePlayer(org,id,p,b)
    @PutMapping("/organizations/{org}/teams/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun editTeam(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:TeamInput)=service.updateTeam(org,id,p,b)

    @PostMapping("/organizations/{org}/teams/{id}/edit") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun editTeamById(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:TeamInput)=service.updateTeam(org,id,p,b)
    @PutMapping("/organizations/{org}/venues/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun editVenue(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:VenueInput)=service.updateVenue(org,id,p,b)

    @PostMapping("/organizations/{org}/venues/{id}/edit") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun editVenueById(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:VenueInput)=service.updateVenue(org,id,p,b)
}
