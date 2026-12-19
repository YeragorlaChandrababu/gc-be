package com.gullycricket.scoring

import com.gullycricket.identity.SessionPrincipal
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.util.UUID

@RestController
@RequestMapping("/api/v1/organizations/{org}/matches/{id}")
class ScoringController(private val scoring:ScoringService) {
    @GetMapping("/scorecard")
    fun scorecard(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=scoring.scorecard(org,id,p)
    @GetMapping("/report")
    fun report(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,
        @RequestParam(defaultValue="60") recentLimit:Int)=scoring.report(org,id,p,recentLimit)
    @GetMapping("/events")
    fun events(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,
        @RequestParam(defaultValue="0") after:Long,@RequestParam(defaultValue="100") limit:Int)=scoring.events(org,id,p,after,limit)
    @PostMapping("/innings/start")
    fun start(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:StartInnings)=scoring.start(org,id,p,b)
    @PostMapping("/events")
    fun record(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:RecordDelivery)=scoring.record(org,id,p,b)
    @PostMapping("/events/undo")
    fun undo(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:UndoDelivery)=scoring.undo(org,id,p,b)
    @PostMapping("/result/approve")
    fun approve(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:ApproveResult)=scoring.approve(org,id,p,b)
}
