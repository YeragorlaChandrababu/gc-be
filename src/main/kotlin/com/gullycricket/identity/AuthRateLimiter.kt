package com.gullycricket.identity

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class AuthRateLimiter(private val db: JdbcTemplate) {
    fun allow(ip: String, action: String, limit: Int): Boolean {
        val bucket = Instant.now().epochSecond / 60
        val hits = db.queryForObject(
            "INSERT INTO auth_rate_windows(subject_hash,bucket,hits) VALUES (?,?,1) ON CONFLICT(subject_hash,bucket) DO UPDATE SET hits=least(auth_rate_windows.hits+1,1000000) RETURNING hits",
            Int::class.java, Tokens.hash("$action:$ip"), bucket
        ) ?: return false
        return hits <= limit
    }
    @Scheduled(fixedDelay = 3600000)
    fun cleanup() {
        db.update("DELETE FROM auth_rate_windows WHERE bucket < ?", Instant.now().epochSecond / 60 - 120)
    }
}
