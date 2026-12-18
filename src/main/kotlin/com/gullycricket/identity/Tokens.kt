package com.gullycricket.identity

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

object Tokens {
    private val random = SecureRandom()
    fun generate(): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(ByteArray(32).also(random::nextBytes))
    fun hash(value: String): ByteArray = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
    fun valid(value: String): Boolean = value.length == 43 &&
        value.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
}

data class SessionPrincipal(val userId: UUID, val sessionId: UUID)
data class TokenPair(val accessToken: String, val refreshToken: String, val expiresIn: Int = 900, val tokenType: String = "Bearer")
