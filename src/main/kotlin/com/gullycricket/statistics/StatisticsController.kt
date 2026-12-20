package com.gullycricket.statistics

import com.gullycricket.identity.SessionPrincipal
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.util.UUID

@RestController
@RequestMapping("/api/v1/organizations/{org}")
class StatisticsController(private val s:StatisticsService) {
    @GetMapping("/players/{id}/statistics")
    fun player(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(required=false) format:String?,@RequestParam(required=false) tournament:UUID?,@RequestParam(defaultValue="false") includeHistory:Boolean):Any {
        val stats=s.player(org,id,p,format,tournament)
        return if(includeHistory)mapOf("stats" to stats,"history" to s.history(org,id,p,50,0)) else stats
    }
    @GetMapping("/players/{id}/match-history")
    fun history(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=s.history(org,id,p,limit,offset)
    @GetMapping("/teams/{id}/statistics")
    fun team(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(required=false) format:String?,@RequestParam(required=false) tournament:UUID?)=s.team(org,id,p,format,tournament)
    @GetMapping("/leaderboards")
    fun leaders(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="RUNS") metric:StatMetric,@RequestParam(required=false) format:String?,@RequestParam(required=false) tournament:UUID?,@RequestParam(defaultValue="20") limit:Int,@RequestParam(defaultValue="0") offset:Int)=s.leaders(org,p,metric,format,tournament,limit,offset)
    @GetMapping("/search")
    fun search(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestParam q:String,@RequestParam(defaultValue="20") limit:Int,@RequestParam(defaultValue="0") offset:Int)=s.search(org,p,q,limit,offset)
}
