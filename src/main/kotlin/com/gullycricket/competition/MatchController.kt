package com.gullycricket.competition

import com.gullycricket.identity.SessionPrincipal
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.util.UUID

@RestController
@RequestMapping("/api/v1/organizations/{org}")
class MatchController(private val s:MatchService) {
    @PostMapping("/teams/{team}/roles") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun grant(@PathVariable org:UUID,@PathVariable team:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:TeamRoleInput)=s.grantRole(org,team,p,b)
    @DeleteMapping("/teams/{team}/roles/{user}/{role}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revoke(@PathVariable org:UUID,@PathVariable team:UUID,@PathVariable user:UUID,@PathVariable role:TeamRole,@AuthenticationPrincipal p:SessionPrincipal)=s.revokeRole(org,team,p,user,role)
    @GetMapping("/teams/{team}/roles")
    fun roles(@PathVariable org:UUID,@PathVariable team:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.roles(org,team,p)
    @PostMapping("/teams/{team}/squads") @ResponseStatus(HttpStatus.CREATED)
    fun createSquad(@PathVariable org:UUID,@PathVariable team:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:SquadInput)=s.createSquad(org,team,p,b)
    @GetMapping("/teams/{team}/squads")
    fun squads(@PathVariable org:UUID,@PathVariable team:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.squads(org,team,p)
    @PutMapping("/teams/{team}/squads/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun editSquad(@PathVariable org:UUID,@PathVariable team:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:SquadInput)=s.editSquad(org,team,id,p,b)
    @PutMapping("/teams/{team}/squads/{id}/players") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun replace(@PathVariable org:UUID,@PathVariable team:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:SquadPlayers)=s.replaceSquad(org,team,id,p,b)
    @GetMapping("/teams/{team}/squads/{id}/players")
    fun players(@PathVariable org:UUID,@PathVariable team:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.squadPlayers(org,team,id,p)
    @PostMapping("/matches") @ResponseStatus(HttpStatus.CREATED)
    fun schedule(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:MatchInput)=s.schedule(org,p,b)
    @GetMapping("/matches")
    fun matches(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=s.matches(org,p,limit,offset)
    @GetMapping("/matches/{id}")
    fun details(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.details(org,id,p)
    @PutMapping("/matches/{id}/lineups/{team}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun lineup(@PathVariable org:UUID,@PathVariable id:UUID,@PathVariable team:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:LineupInput)=s.lineup(org,id,team,p,b)
    @GetMapping("/matches/{id}/lineups")
    fun lineups(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.lineups(org,id,p)
    @PostMapping("/matches/{id}/officials") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun official(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:OfficialInput)=s.assignOfficial(org,id,p,b)
    @DeleteMapping("/matches/{id}/officials/{user}/{role}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun remove(@PathVariable org:UUID,@PathVariable id:UUID,@PathVariable user:UUID,@PathVariable role:OfficialRole,@AuthenticationPrincipal p:SessionPrincipal)=s.removeOfficial(org,id,p,user,role)
    @GetMapping("/matches/{id}/officials")
    fun officials(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.officials(org,id,p)
    @PostMapping("/matches/{id}/ready") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun ready(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.ready(org,id,p)
    @PostMapping("/matches/{id}/toss") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun toss(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:TossInput)=s.toss(org,id,p,b)
    @PostMapping("/matches/{id}/cancel") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun cancel(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:CancelInput)=s.cancel(org,id,p,b)
}
