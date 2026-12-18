package com.gullycricket.scoring

import com.gullycricket.identity.SessionPrincipal
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.util.UUID

@RestController
@RequestMapping("/api/v1/organizations/{org}/matches/{id}")
class SyncController(private val sync:SyncService) {
    @GetMapping("/scoring-device")
    fun device(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal):Map<String,DeviceLease?> =
        mapOf("lease" to sync.leaseStatus(org,id,p))
    @PostMapping("/scoring-device")
    fun acquire(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:LeaseRequest)=sync.acquire(org,id,p,b)
    @PostMapping("/events/batch")
    fun batch(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:BatchRequest)=sync.batch(org,id,p,b)
    @PutMapping("/visibility") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun visibility(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:VisibilityRequest)=sync.visibility(org,id,p,b)
}
