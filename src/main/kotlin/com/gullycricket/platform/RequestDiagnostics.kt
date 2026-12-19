package com.gullycricket.platform

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.util.UUID

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class RequestDiagnostics : OncePerRequestFilter() {
    private val log=LoggerFactory.getLogger(RequestDiagnostics::class.java)
    override fun shouldNotFilter(request:HttpServletRequest)=
        !request.requestURI.startsWith("/api/v1/") && !request.requestURI.startsWith("/ws/")
    override fun doFilterInternal(request:HttpServletRequest,response:HttpServletResponse,chain:FilterChain){
        val id=UUID.randomUUID().toString()
        response.setHeader("X-Request-ID",id)
        val start=System.nanoTime()
        val segments=request.requestURI.substringAfter("/api/v1/","").split('/')
        val method=request.method.takeIf { it in setOf("GET","POST","PUT","PATCH","DELETE","OPTIONS","HEAD") } ?: "OTHER"
        val area=when {
            request.requestURI.startsWith("/ws/")->"live"
            "tournaments" in segments->"tournament"
            "matches" in segments->"match"
            "photo" in segments || "photos" in segments->"media"
            else->when(segments.first()){
            "auth","sessions"->"identity"
            "organizations"->"organization"
            "users"->"account"
            "public"->"public"
            else->"other"
            }
        }
        var failed=true
        try{
            chain.doFilter(request,response)
            failed=false
        }finally{
            val elapsed=(System.nanoTime()-start)/1_000_000
            val status=if(failed && response.status<400)500 else response.status
            val code=response.getHeader("X-Error-Code") ?: "-"
            val event="gc_request requestId={} method={} area={} status={} code={} elapsedMs={}"
            when {
                status>=500 -> log.error(event,id,method,area,status,code,elapsed)
                status>=400 || elapsed>=2000 -> log.warn(event,id,method,area,status,code,elapsed)
                method!="GET" && method!="HEAD" && method!="OPTIONS" -> log.info(event,id,method,area,status,code,elapsed)
                else -> log.debug(event,id,method,area,status,code,elapsed)
            }
        }
    }
}
