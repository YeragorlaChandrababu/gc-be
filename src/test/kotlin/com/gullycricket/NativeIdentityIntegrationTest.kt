package com.gullycricket

import com.gullycricket.cricket.*
import com.fasterxml.jackson.databind.ObjectMapper
import com.gullycricket.identity.AuthService
import com.gullycricket.identity.Tokens
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.http.MediaType
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID

@Testcontainers
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties = ["spring.datasource.password=test-only"])
@AutoConfigureMockMvc
class NativeIdentityIntegrationTest {
    companion object {
        @Container
        @ServiceConnection
        @JvmStatic
        val postgres = PostgreSQLContainer<Nothing>("postgres:17-alpine")
    }
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var json: ObjectMapper
    @Autowired lateinit var db: JdbcTemplate
    @Autowired lateinit var cricket:CricketService
    @Autowired lateinit var auth: AuthService
    private val original = "test-password-1234"
    private val replacement = "replacement-password-5678"

    private fun postJson(path: String, payload: Any) = mvc.perform(
        post("/api/v1$path").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(payload))
    )

    private fun tokenFor(userId: UUID, purpose: String): String {
        val token = Tokens.generate()
        db.update("INSERT INTO account_tokens(id,user_id,purpose,token_hash,expires_at) VALUES (?,?,?,?,now()+interval '1 hour')",
            UUID.randomUUID(),userId,purpose,Tokens.hash(token))
        return token
    }

    private fun createAccount(): Pair<String, UUID> {
        val name = "u_" + UUID.randomUUID().toString().replace("-","")
        auth.register(name,"$name@example.test","Test Player",original)
        val id = requireNotNull(db.queryForObject("SELECT id FROM users WHERE username=?",UUID::class.java,name))
        return name to id
    }

    @org.springframework.boot.test.web.server.LocalServerPort
    private var port:Int=0

    @Test fun authenticatedPhotoOverHttp(){
        val (name,id)=createAccount()
        assertTrue(auth.verify(tokenFor(id,"EMAIL_VERIFICATION")))
        val token=requireNotNull(auth.login(name,original,"Android")).accessToken
        val base="http://127.0.0.1:$port/api/v1/users/me"
        val client=java.net.http.HttpClient.newHttpClient()
        var uri=java.net.URI.create("$base/photo")
        fun request(method:String,bytes:ByteArray=byteArrayOf(),signed:Boolean=true):java.net.http.HttpResponse<ByteArray>{
            val builder=java.net.http.HttpRequest.newBuilder(uri)
                .method(method,java.net.http.HttpRequest.BodyPublishers.ofByteArray(bytes))
            if(method=="PUT")builder.header("Content-Type","image/png")
            if(signed)builder.header("Authorization","Bearer $token")
            return client.send(builder.build(),java.net.http.HttpResponse.BodyHandlers.ofByteArray())
        }
        val out=java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(64,48,1),"png",out)
        assertEquals(401,request("PUT",out.toByteArray(),false).statusCode())
        assertEquals(400,request("PUT",byteArrayOf(1,2,3)).statusCode())
        val uploaded=request("PUT",out.toByteArray())
        assertEquals(200,uploaded.statusCode())
        assertEquals("image/jpeg",uploaded.headers().firstValue("Content-Type").orElse(""))
        assertEquals(64,javax.imageio.ImageIO.read(uploaded.body().inputStream()).width)
        fun profile(suffix:String):com.fasterxml.jackson.databind.JsonNode {
            val req=java.net.http.HttpRequest.newBuilder(java.net.URI.create("$base/profile$suffix"))
                .header("Authorization","Bearer $token").GET().build()
            val res=client.send(req,java.net.http.HttpResponse.BodyHandlers.ofByteArray())
            assertEquals(200,res.statusCode())
            assertTrue(res.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
            return json.readTree(res.body())
        }
        assertFalse(profile("").has("portrait"))
        assertArrayEquals(uploaded.body(),profile("?includePhoto=true").get("portrait").binaryValue())
        val read=request("GET")
        assertEquals(200,read.statusCode())
        assertArrayEquals(uploaded.body(),read.body())
        assertEquals(204,request("DELETE").statusCode())
        assertFalse(profile("?includePhoto=true").has("portrait"))
        assertEquals(404,request("GET").statusCode())
        val owner=requireNotNull(auth.authenticate(token))
        val org=cricket.createOrganization(owner,OrganizationInput("Venue club",OrganizationKind.CLUB)).id
        val venue=cricket.createVenue(org,owner,VenueInput("Club ground")).id
        val root="http://127.0.0.1:$port/api/v1/organizations/$org"
        val player=cricket.createPlayer(org,owner,PlayerInput("Before")).id
        fun command(path:String,method:String,data:String="{}"):java.net.http.HttpResponse<String>{
            val req=java.net.http.HttpRequest.newBuilder(java.net.URI.create("$root/$path"))
                .header("Authorization","Bearer $token").header("Content-Type","application/json")
                .method(method,java.net.http.HttpRequest.BodyPublishers.ofString(data)).build()
            return client.send(req,java.net.http.HttpResponse.BodyHandlers.ofString())
        }
        assertEquals(204,command("players/$player","PUT","""{"displayName":"After"}""").statusCode())
        assertEquals("After",cricket.players(org,owner,50,0).single()["display_name"])
        val first=command("players/$player/claims","POST")
        assertEquals(201,first.statusCode())
        val again=command("players/$player/claims","POST")
        assertEquals(first.body(),again.body())
        val pending=cricket.players(org,owner,50,0).single()["pending_claim"]
        assertEquals(204,command("player-claims/$pending","DELETE").statusCode())
        assertNull(cricket.players(org,owner,50,0).single()["pending_claim"])
        val team=cricket.createTeam(org,owner,TeamInput("Test team")).id
        for(subject in listOf("PLAYER/$player","TEAM/$team")){
            uri=java.net.URI.create("$root/photos/$subject")
            assertEquals(204,request("GET").statusCode())
            assertEquals(200,request("PUT",out.toByteArray()).statusCode())
            assertEquals(200,request("GET").statusCode())
            assertEquals(204,request("DELETE").statusCode())
            assertEquals(204,request("GET").statusCode())
        }
        uri=java.net.URI.create("$root/venues/$venue/photo")
        assertTrue(profile("").get("venuePhotoApi").asBoolean())
        assertEquals(401,request("GET",signed=false).statusCode())
        assertEquals(204,request("GET").statusCode())
        val saved=request("PUT",out.toByteArray())
        assertEquals(200,saved.statusCode())
        assertArrayEquals(saved.body(),request("GET").body())
        val large=java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(640,480,1),"png",large)
        val full=request("PUT",large.toByteArray())
        uri=java.net.URI.create("$root/venues/$venue/photo?preview=true")
        assertEquals(192,javax.imageio.ImageIO.read(request("GET").body().inputStream()).width)
        uri=java.net.URI.create("$root/photos/VENUE/$venue")
        assertArrayEquals(full.body(),request("GET").body())
        uri=java.net.URI.create("$root/venues/$venue/photo")
        assertEquals(204,request("DELETE").statusCode())
        assertEquals(204,request("GET").statusCode())
        uri=java.net.URI.create("$root/venues/${java.util.UUID.randomUUID()}/photo")
        assertEquals(404,request("GET").statusCode())
    }

    @Test fun ownPhotoLifecycleKeepsTheSession() {
        val (name,id)=createAccount()
        assertTrue(auth.verify(tokenFor(id,"EMAIL_VERIFICATION")))
        val token="Bearer "+requireNotNull(auth.login(name,original,"Android")).accessToken
        val path="/api/v1/users/me/photo"
        fun checkProfile(expected:Boolean) {
            mvc.perform(get("/api/v1/users/me/profile").header("Authorization",token))
                .andExpect(status().isOk).andExpect(jsonPath("$.hasPhoto").value(expected))
        }
        checkProfile(false)
        mvc.perform(get(path)).andExpect(status().isUnauthorized)
        mvc.perform(get(path).header("Authorization",token)).andExpect(status().isNotFound)
        val out=java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(20,20,1),"png",out)
        val image=org.springframework.mock.web.MockMultipartFile("file","portrait.png","image/png",out.toByteArray())
        mvc.perform(multipart(org.springframework.http.HttpMethod.PUT,path).file(image).header("Authorization",token))
            .andExpect(status().isOk)
        checkProfile(true)
        mvc.perform(get(path).header("Authorization",token)).andExpect(status().isOk)
            .andExpect(content().contentType(MediaType.IMAGE_JPEG))
        mvc.perform(delete(path).header("Authorization",token)).andExpect(status().isNoContent)
        checkProfile(false)
    }

    @Test fun nativeRegistrationAndReplayProtection() {
        val (name,id) = createAccount()
        assertEquals("PENDING",db.queryForObject("SELECT status FROM users WHERE id=?",String::class.java,id))
        assertEquals(1L,db.queryForObject("SELECT count(*) FROM identity_mail_jobs WHERE user_id=?",Long::class.java,id))
        postJson("/auth/login",mapOf("identifier" to name,"password" to original)).andExpect(status().isUnauthorized)
        val code = tokenFor(id,"EMAIL_VERIFICATION")
        postJson("/auth/verify-email",mapOf("token" to code)).andExpect(status().isOk)
        postJson("/auth/verify-email",mapOf("token" to code)).andExpect(status().isBadRequest)
        val login = postJson("/auth/login",mapOf("identifier" to name.uppercase(),"password" to original))
            .andExpect(status().isOk).andReturn()
        val first = json.readTree(login.response.contentAsString)
        val access = first["accessToken"].asText()
        val refresh = first["refreshToken"].asText()
        assertTrue(Tokens.valid(access))
        mvc.perform(get("/api/v1/users/me").header("Authorization","Bearer $access"))
            .andExpect(status().isOk).andExpect(jsonPath("$.username").value(name))
        val rotated = json.readTree(postJson("/auth/refresh",mapOf("token" to refresh))
            .andExpect(status().isOk).andReturn().response.contentAsString)
        val nextAccess = rotated["accessToken"].asText()
        assertNotEquals(access,nextAccess)
        assertNull(auth.authenticate(access))
        assertNotNull(auth.authenticate(nextAccess))
        postJson("/auth/refresh",mapOf("token" to refresh)).andExpect(status().isUnauthorized)
        assertNull(auth.authenticate(nextAccess))
        assertNull(auth.refresh(rotated["refreshToken"].asText()))
    }

    @Test fun recoveryRevokesAllSessionsAndTokenIsSingleUse() {
        val (name,id) = createAccount()
        assertTrue(auth.verify(tokenFor(id,"EMAIL_VERIFICATION")))
        val first = requireNotNull(auth.login(name,original,"Phone"))
        val second = requireNotNull(auth.login("$name@example.test",original,"Tablet"))
        val reset = tokenFor(id,"PASSWORD_RESET")
        assertTrue(auth.resetPassword(reset,replacement))
        assertFalse(auth.resetPassword(reset,original))
        assertNull(auth.authenticate(first.accessToken))
        assertNull(auth.authenticate(second.accessToken))
        assertNull(auth.refresh(first.refreshToken))
        assertNull(auth.login(name,original,null))
        assertNotNull(auth.login(name,replacement,null))
    }

    @Test fun scopedSessionRevocation() {
        val (firstName,firstId) = createAccount()
        val (secondName,secondId) = createAccount()
        assertTrue(auth.verify(tokenFor(firstId,"EMAIL_VERIFICATION")))
        assertTrue(auth.verify(tokenFor(secondId,"EMAIL_VERIFICATION")))
        val first = requireNotNull(auth.login(firstName,original,null))
        val second = requireNotNull(auth.login(secondName,original,null))
        val firstPrincipal = requireNotNull(auth.authenticate(first.accessToken))
        val secondPrincipal = requireNotNull(auth.authenticate(second.accessToken))
        mvc.perform(delete("/api/v1/sessions/"+secondPrincipal.sessionId).header("Authorization","Bearer "+first.accessToken))
            .andExpect(status().isNoContent)
        assertNotNull(auth.authenticate(second.accessToken))
        assertEquals(1,auth.sessions(firstPrincipal).size)
        mvc.perform(post("/api/v1/auth/logout").header("Authorization","Bearer "+first.accessToken))
            .andExpect(status().isNoContent)
        assertNull(auth.authenticate(first.accessToken))
    }
}
