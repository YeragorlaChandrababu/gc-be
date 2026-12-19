package com.gullycricket

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers
@SpringBootTest(properties = ["spring.datasource.password=test-only"])
@AutoConfigureMockMvc
class FoundationIntegrationTest {
    companion object {
        @Container
        @ServiceConnection
        @JvmStatic
        val postgres = PostgreSQLContainer<Nothing>("postgres:17-alpine")
    }

    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var encoder: PasswordEncoder

    @Test fun healthAndDefaultDeny() {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk)
        val denied=mvc.perform(get("/api/v1/users").header("X-Request-ID","untrusted")).andExpect(status().isUnauthorized).andReturn()
        val first=java.util.UUID.fromString(requireNotNull(denied.response.getHeader("X-Request-ID")))
        val ok=mvc.perform(get("/api/v1/public/matches")).andExpect(status().isOk).andReturn()
        assertTrue(first!=java.util.UUID.fromString(requireNotNull(ok.response.getHeader("X-Request-ID"))))
    }
    @Test fun migrationApplied() {
        assertTrue(jdbc.queryForObject("select count(*) from users", Long::class.java) == 0L)
    }
    @Test fun passwordHashing() {
        val hash = encoder.encode("test-passphrase-123")
        assertTrue(hash.startsWith("\$argon2id\$"))
        assertTrue(encoder.matches("test-passphrase-123", hash))
        assertTrue(!encoder.matches("wrong", hash))
    }
}
