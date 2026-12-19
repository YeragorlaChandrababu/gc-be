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
        val area=when(request.requestURI.substringAfter("/api/v1/","").substringBefore('/')){
            "auth","sessions"->"identity"
            "organizations"->"organization"
            "users"->"account"
            "public"->"public"
            else->if(request.requestURI.startsWith("/ws/"))"live" else "other"
        }
        var failed=true
        try{
            chain.doFilter(request,response)
            failed=false
        }finally{
            val elapsed=(System.nanoTime()-start)/1_000_000
            val status=if(failed && response.status<400)500 else response.status
            if(status>=400 || elapsed>=2000){
                log.warn("gc_request requestId={} area={} status={} elapsedMs={}",id,area,status,elapsed)
            }
        }
    }
}
