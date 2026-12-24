package com.gullycricket.security

import com.gullycricket.identity.AuthService
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import com.gullycricket.platform.apiProblem
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.web.SecurityFilterChain
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.web.filter.OncePerRequestFilter

@Configuration
@EnableScheduling
class SecurityConfig {
    @Bean
    fun passwordEncoder(): PasswordEncoder = Argon2PasswordEncoder(16,32,1,19456,2)

    @Bean
    fun securityFilterChain(http: HttpSecurity, auth: AuthService): SecurityFilterChain {
        http.sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .formLogin { it.disable() }.httpBasic { it.disable() }.logout { it.disable() }
            .requestCache { it.disable() }
            // Only explicit bearer headers are accepted; cookies and form login are not authentication mechanisms.
            .csrf { it.ignoringRequestMatchers("/api/v1/**") }
            .exceptionHandling {
                it.authenticationEntryPoint { _, response, _ -> securityFailure(response, 401) }
                it.accessDeniedHandler { _, response, _ -> securityFailure(response, 403) }
            }
            .authorizeHttpRequests {
                it.requestMatchers(HttpMethod.GET,"/actuator/health").permitAll()
                    .requestMatchers(HttpMethod.POST,"/api/v1/auth/register","/api/v1/auth/login","/api/v1/auth/refresh",
                        "/api/v1/auth/verify-email","/api/v1/auth/resend-verification","/api/v1/auth/forgot-password","/api/v1/auth/reset-password").permitAll()
                    .requestMatchers(HttpMethod.GET,"/api/v1/users/me","/api/v1/sessions").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/auth/logout").authenticated()
                    .requestMatchers(HttpMethod.DELETE,"/api/v1/sessions","/api/v1/sessions/*").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/organizations","/api/v1/organizations/*/members","/api/v1/organization-invitations",
                        "/api/v1/organizations/*/players","/api/v1/organizations/*/player-claims","/api/v1/organizations/*/teams",
                        "/api/v1/organizations/*/teams/*/roster","/api/v1/organizations/*/venues").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/organizations","/api/v1/organizations/*/invitations","/api/v1/organization-invitations/*/decision",
                        "/api/v1/organizations/*/players/*/edit","/api/v1/organizations/*/teams/*/edit","/api/v1/organizations/*/venues/*/edit",
                        "/api/v1/organizations/*/transfer-owner","/api/v1/organizations/*/players","/api/v1/organizations/*/players/*/claims",
                        "/api/v1/organizations/*/player-claims/*/review","/api/v1/organizations/*/teams",
                        "/api/v1/organizations/*/teams/*/roster","/api/v1/organizations/*/venues").authenticated()
                    .requestMatchers(HttpMethod.PUT,"/api/v1/organizations/*/players/*","/api/v1/organizations/*/teams/*","/api/v1/organizations/*/venues/*","/api/v1/organizations/*/members/*/role").authenticated()
                    .requestMatchers(HttpMethod.PUT,"/api/v1/organizations/*/teams/*/roster/*","/api/v1/organizations/*/teams/*/squads/*").authenticated()
                    .requestMatchers(HttpMethod.DELETE,"/api/v1/organizations/*/player-claims/*","/api/v1/organizations/*/teams/*/roster/*").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/organizations/*/teams/*/roles","/api/v1/organizations/*/teams/*/squads",
                        "/api/v1/organizations/*/teams/*/squads/*/players","/api/v1/organizations/*/matches",
                        "/api/v1/organizations/*/matches/*","/api/v1/organizations/*/matches/*/lineups","/api/v1/organizations/*/matches/*/officials").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/organizations/*/teams/*/roles","/api/v1/organizations/*/teams/*/squads",
                        "/api/v1/organizations/*/matches","/api/v1/organizations/*/matches/*/officials","/api/v1/organizations/*/matches/*/ready",
                        "/api/v1/organizations/*/matches/*/toss","/api/v1/organizations/*/matches/*/cancel").authenticated()
                    .requestMatchers(HttpMethod.PUT,"/api/v1/organizations/*/teams/*/squads/*/players","/api/v1/organizations/*/matches/*/lineups/*").authenticated()
                    .requestMatchers(HttpMethod.DELETE,"/api/v1/organizations/*/teams/*/roles/*/*","/api/v1/organizations/*/matches/*/officials/*/*").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/organizations/*/matches/*/scorecard","/api/v1/organizations/*/matches/*/events","/api/v1/organizations/*/matches/*/report").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/organizations/*/matches/*/innings/start","/api/v1/organizations/*/matches/*/events",
                        "/api/v1/organizations/*/matches/*/events/undo","/api/v1/organizations/*/matches/*/result/approve").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/organizations/*/matches/*/scoring-device").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/organizations/*/matches/*/scoring-device","/api/v1/organizations/*/matches/*/events/batch").authenticated()
                    .requestMatchers(HttpMethod.PUT,"/api/v1/organizations/*/matches/*/visibility").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/public/matches","/api/v1/public/matches/*/scorecard").permitAll()
                    .requestMatchers(HttpMethod.GET,"/ws/public/live","/ws/public/matches/*").permitAll()
                    .requestMatchers(HttpMethod.GET,"/ws/scores/*/*").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/organizations/*/tournaments","/api/v1/organizations/*/tournaments/*",
                        "/api/v1/organizations/*/tournaments/*/entries","/api/v1/organizations/*/tournaments/*/fixtures",
                        "/api/v1/organizations/*/tournaments/*/fixtures/*/attempts","/api/v1/organizations/*/tournaments/*/standings").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/organizations/*/tournaments","/api/v1/organizations/*/tournaments/*/entries",
                        "/api/v1/organizations/*/tournaments/*/entries/*/review","/api/v1/organizations/*/tournaments/*/generate",
                        "/api/v1/organizations/*/tournaments/*/fixtures/*/schedule","/api/v1/organizations/*/tournaments/*/advance",
                        "/api/v1/organizations/*/tournaments/*/finish").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/organizations/*/players/*/statistics","/api/v1/organizations/*/players/*/match-history",
                        "/api/v1/organizations/*/teams/*/statistics","/api/v1/organizations/*/leaderboards","/api/v1/organizations/*/search").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/organizations/*/matches/*/awards","/api/v1/organizations/*/tournaments/*/awards").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/organizations/*/matches/*/awards","/api/v1/organizations/*/tournaments/*/awards","/api/v1/organizations/*/awards/*/revoke").authenticated()
                    .requestMatchers(HttpMethod.PUT,"/api/v1/organizations/*/tournaments/*/visibility").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/public/tournaments","/api/v1/public/tournaments/*").permitAll()
                    .requestMatchers(HttpMethod.GET,"/api/v1/users/me/profile","/api/v1/users/me/photo","/api/v1/organizations/*/photos/*/*","/api/v1/organizations/*/venues/*/photo").authenticated()
                    .requestMatchers(HttpMethod.PUT,"/api/v1/users/me/profile","/api/v1/users/me/photo","/api/v1/organizations/*/photos/*/*","/api/v1/organizations/*/venues/*/photo").authenticated()
                    .requestMatchers(HttpMethod.DELETE,"/api/v1/users/me/photo","/api/v1/organizations/*/photos/*/*","/api/v1/organizations/*/venues/*/photo").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/users/me/photo/changes","/api/v1/users/me/password").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/users/me/notification-preferences","/api/v1/users/me/notifications","/api/v1/users/me/followed-matches",
                        "/api/v1/users/me/security-activity","/api/v1/organizations/*/audit").authenticated()
                    .requestMatchers(HttpMethod.PUT,"/api/v1/users/me/notification-preferences","/api/v1/users/me/followed-matches/*").authenticated()
                    .requestMatchers(HttpMethod.DELETE,"/api/v1/users/me/followed-matches/*").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/users/me/notifications/*/read","/api/v1/users/me/notifications/read-all").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/delete-account","/api/v1/privacy").permitAll()
                    .requestMatchers(HttpMethod.POST,"/api/v1/delete-account").permitAll()
                    .requestMatchers(HttpMethod.GET,"/api/v1/users/me/privacy").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/users/me/terms","/api/v1/users/me/deletion","/api/v1/users/me/reports","/api/v1/users/me/blocks").authenticated()
                    .requestMatchers(HttpMethod.DELETE,"/api/v1/users/me/blocks/*").authenticated()
                    .requestMatchers(HttpMethod.GET,"/api/v1/moderation","/api/v1/moderation/*/photo").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/moderation/*").authenticated()
                    .requestMatchers(HttpMethod.POST,"/api/v1/organizations/*/changes","/api/v1/organizations/*/directory-edits").authenticated()
                    .anyRequest().denyAll()
            }
            .addFilterBefore(BearerFilter(auth),UsernamePasswordAuthenticationFilter::class.java)
        return http.build()
    }
}

private class BearerFilter(private val auth: AuthService): OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest,response: HttpServletResponse,chain: FilterChain) {
        val header = request.getHeader("Authorization")
        if (header != null && header.startsWith("Bearer ",ignoreCase=true)) {
            auth.authenticate(header.substring(7))?.let { principal ->
                val context = SecurityContextHolder.createEmptyContext()
                context.authentication = UsernamePasswordAuthenticationToken.authenticated(principal,null,emptyList())
                SecurityContextHolder.setContext(context)
            }
        }
        chain.doFilter(request,response)
    }
}

private val errorMapper = com.fasterxml.jackson.databind.ObjectMapper()
private fun securityFailure(response: HttpServletResponse, status: Int) {
    response.status = status
    response.contentType = "application/json"
    errorMapper.writeValue(response.outputStream, apiProblem(status, null, response))
}
