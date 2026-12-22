package com.gullycricket.identity

import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.util.UUID

data class Registration(
    @field:Pattern(regexp="[A-Za-z0-9_]{3,64}") val username: String,
    @field:Email @field:NotBlank @field:Size(max=254) val email: String,
    @field:NotBlank @field:Size(max=120) val displayName: String,
    @field:Size(min=12,max=128) val password: String, val termsRevision:Int=0
)
data class Login(@field:NotBlank @field:Size(max=254) val identifier: String,
    @field:Size(min=1,max=128) val password: String, @field:Size(max=120) val deviceLabel: String? = null)
data class TokenRequest(@field:Size(min=43,max=43) val token: String)
data class MailRequest(@field:Email @field:NotBlank @field:Size(max=254) val email: String)
data class ResetRequest(@field:Size(min=43,max=43) val token: String, @field:Size(min=12,max=128) val password: String)

@RestController
@RequestMapping("/api/v1")
class AuthController(private val auth: AuthService, private val rate: AuthRateLimiter) {
    private fun error(status: Int, code: String): ResponseEntity<Any> =
        throw org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.valueOf(status), code)
    private fun limited(request: HttpServletRequest, action: String, max: Int) = !rate.allow(request.remoteAddr, action, max)
    private fun accepted(): ResponseEntity<Any> = ResponseEntity.accepted().body(mapOf("status" to "accepted"))
    private fun ok(): ResponseEntity<Any> = ResponseEntity.ok(mapOf("status" to "ok"))

    @PostMapping("/auth/register")
    fun register(@Valid @RequestBody body: Registration, request: HttpServletRequest): ResponseEntity<Any> {
        if (limited(request,"register",5)) return error(429,"RATE_LIMITED")
        auth.register(body.username,body.email,body.displayName,body.password,body.termsRevision)
        return accepted()
    }
    @PostMapping("/auth/login")
    fun login(@Valid @RequestBody body: Login, request: HttpServletRequest): ResponseEntity<Any> {
        if (limited(request,"login",10)) return error(429,"RATE_LIMITED")
        val tokens = auth.login(body.identifier,body.password,body.deviceLabel) ?: return error(401,"INVALID_CREDENTIALS")
        return ResponseEntity.ok(tokens)
    }
    @PostMapping("/auth/refresh")
    fun refresh(@Valid @RequestBody body: TokenRequest, request: HttpServletRequest): ResponseEntity<Any> {
        if (limited(request,"refresh",60)) return error(429,"RATE_LIMITED")
        val tokens = auth.refresh(body.token) ?: return error(401,"INVALID_SESSION")
        return ResponseEntity.ok(tokens)
    }
    @PostMapping("/auth/verify-email")
    fun verify(@Valid @RequestBody body: TokenRequest, request: HttpServletRequest): ResponseEntity<Any> {
        if (limited(request,"verify",10)) return error(429,"RATE_LIMITED")
        return if(auth.verify(body.token)) ok() else error(400,"INVALID_TOKEN")
    }
    @PostMapping("/auth/resend-verification")
    fun resend(@Valid @RequestBody body: MailRequest, request: HttpServletRequest): ResponseEntity<Any> {
        if (limited(request,"resend",5)) return error(429,"RATE_LIMITED")
        auth.requestMail(body.email,"EMAIL_VERIFICATION")
        return accepted()
    }
    @PostMapping("/auth/forgot-password")
    fun forgot(@Valid @RequestBody body: MailRequest, request: HttpServletRequest): ResponseEntity<Any> {
        if (limited(request,"forgot",5)) return error(429,"RATE_LIMITED")
        auth.requestMail(body.email,"PASSWORD_RESET")
        return accepted()
    }
    @PostMapping("/auth/reset-password")
    fun reset(@Valid @RequestBody body: ResetRequest, request: HttpServletRequest): ResponseEntity<Any> {
        if (limited(request,"reset",10)) return error(429,"RATE_LIMITED")
        return if(auth.resetPassword(body.token,body.password)) ok() else error(400,"INVALID_TOKEN")
    }
    @GetMapping("/users/me")
    fun me(@AuthenticationPrincipal principal: SessionPrincipal): ResponseEntity<Any> {
        val profile = auth.profile(principal) ?: return error(401,"INVALID_SESSION")
        return ResponseEntity.ok(profile)
    }
    @GetMapping("/sessions")
    fun sessions(@AuthenticationPrincipal principal: SessionPrincipal): List<DeviceSession> = auth.sessions(principal)
    @PostMapping("/auth/logout")
    fun logout(@AuthenticationPrincipal principal: SessionPrincipal): ResponseEntity<Void> {
        auth.revoke(principal,principal.sessionId)
        return ResponseEntity.noContent().build()
    }
    @DeleteMapping("/sessions/{id}")
    fun revoke(@AuthenticationPrincipal principal: SessionPrincipal,@PathVariable id: UUID): ResponseEntity<Void> {
        auth.revoke(principal,id)
        return ResponseEntity.noContent().build()
    }
    @DeleteMapping("/sessions")
    fun revokeAll(@AuthenticationPrincipal principal: SessionPrincipal): ResponseEntity<Void> {
        auth.revoke(principal,null)
        return ResponseEntity.noContent().build()
    }
}
