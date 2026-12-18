package com.gullycricket.tournament

import com.gullycricket.identity.SessionPrincipal
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.util.UUID

@RestController
@RequestMapping("/api/v1/organizations/{org}/tournaments")
class TournamentController(private val s:TournamentService) {
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    fun create(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:TournamentInput)=s.create(org,p,b)
    @GetMapping
    fun list(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=s.list(org,p,limit,offset)
    @GetMapping("/{id}")
    fun detail(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.detail(org,id,p)
    @PostMapping("/{id}/entries") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun register(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:EntryInput)=s.register(org,id,p,b)
    @GetMapping("/{id}/entries")
    fun entries(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.entries(org,id,p)
    @PostMapping("/{id}/entries/{team}/review") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun review(@PathVariable org:UUID,@PathVariable id:UUID,@PathVariable team:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:EntryReview)=s.review(org,id,team,p,b)
    @PostMapping("/{id}/generate") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun generate(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.generate(org,id,p)
    @GetMapping("/{id}/fixtures")
    fun fixtures(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=s.fixtures(org,id,p,limit,offset)
    @PostMapping("/{id}/fixtures/{fixture}/schedule") @ResponseStatus(HttpStatus.CREATED)
    fun schedule(@PathVariable org:UUID,@PathVariable id:UUID,@PathVariable fixture:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:FixtureSchedule)=s.schedule(org,id,fixture,p,b)
    @GetMapping("/{id}/fixtures/{fixture}/attempts")
    fun attempts(@PathVariable org:UUID,@PathVariable id:UUID,@PathVariable fixture:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.attempts(org,id,fixture,p)
    @GetMapping("/{id}/standings")
    fun standings(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.standings(org,id,p)
    @PostMapping("/{id}/advance") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun advance(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.advance(org,id,p)
    @PostMapping("/{id}/finish") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun finish(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.finishLeague(org,id,p)
}
