package com.gullycricket.statistics

import com.gullycricket.identity.SessionPrincipal
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.util.UUID

@RestController
@RequestMapping("/api/v1/organizations/{org}")
class AwardController(private val s:AwardService) {
    @PostMapping("/matches/{id}/awards") @ResponseStatus(HttpStatus.CREATED)
    fun match(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:AwardInput)=s.grant(org,id,p,AwardType.PLAYER_OF_MATCH,b)
    @GetMapping("/matches/{id}/awards")
    fun matchAwards(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.list(org,id,p,AwardType.PLAYER_OF_MATCH)
    @PostMapping("/tournaments/{id}/awards") @ResponseStatus(HttpStatus.CREATED)
    fun tournament(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:AwardInput)=s.grant(org,id,p,AwardType.PLAYER_OF_TOURNAMENT,b)
    @GetMapping("/tournaments/{id}/awards")
    fun tournamentAwards(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=s.list(org,id,p,AwardType.PLAYER_OF_TOURNAMENT)
    @PostMapping("/awards/{id}/revoke") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revoke(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:RevokeAward)=s.revoke(org,id,p,b)
}
