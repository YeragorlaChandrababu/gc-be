package com.gullycricket.security

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer
import org.springframework.http.HttpStatus
import org.springframework.security.web.authentication.HttpStatusEntryPoint

@Configuration
class SecurityConfig {
    @Bean
    fun passwordEncoder(): PasswordEncoder =
        Argon2PasswordEncoder(16, 32, 1, 19456, 2)

    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http.sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .formLogin { it.disable() }
            .httpBasic { it.disable() }
            .logout { it.disable() }
            .requestCache { it.disable() }
            .exceptionHandling { it.authenticationEntryPoint(HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)) }
            .authorizeHttpRequests { it.requestMatchers("/actuator/health").permitAll().anyRequest().denyAll() }
        // CSRF remains enabled until a bearer-only API security policy is implemented.
        return http.build()
    }
}
