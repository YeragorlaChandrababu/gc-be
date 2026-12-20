package com.gullycricket

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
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
    @Test fun onlyUnchangedPublicReadsReturnAnEmpty304() {
        for(path in listOf("/api/v1/public/matches","/api/v1/public/tournaments")){
            val first=mvc.perform(get(path)).andExpect(status().isOk).andReturn().response
            val tag=requireNotNull(first.getHeader("ETag"))
            val repeat=mvc.perform(get(path).header("If-None-Match",tag))
                .andExpect(status().isNotModified).andReturn().response
            assertTrue(repeat.contentAsByteArray.isEmpty())
            mvc.perform(get(path).header("If-None-Match","\"different\"")).andExpect(status().isOk)
            mvc.perform(get(path).param("limit","0").header("If-None-Match",tag)).andExpect(status().isBadRequest)
        }
        mvc.perform(get("/api/v1/users/me").header("If-None-Match","*")).andExpect(status().isUnauthorized)
    }

    @Test fun errorsAreSafeAndTraceable() {
        val result = mvc.perform(post("/api/v1/auth/login").contentType("application/json")
            .content("{broken-private-data")).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
            .andExpect(jsonPath("$.message").isNotEmpty()).andReturn().response
        assertTrue(result.getHeader("X-Error-Code")=="INVALID_REQUEST")
        assertTrue(!result.contentAsString.contains("private-data"))
        assertTrue(result.contentAsString.contains(requireNotNull(result.getHeader("X-Request-ID"))))
        mvc.perform(get("/api/v1/users/me")).andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("INVALID_SESSION"))
    }
    @Test fun validationAndInvalidCredentialsHaveDistinctCodes() {
        mvc.perform(post("/api/v1/auth/login").contentType("application/json")
            .content("""{"identifier":"","password":""}"""))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
        mvc.perform(post("/api/v1/auth/login").contentType("application/json")
            .content("""{"identifier":"unknown-example","password":"not-a-valid-password"}"""))
            .andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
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
