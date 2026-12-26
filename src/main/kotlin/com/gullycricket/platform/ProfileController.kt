package com.gullycricket.platform

import com.gullycricket.identity.AuthService
import com.gullycricket.identity.AuthRateLimiter
import com.gullycricket.identity.SessionPrincipal
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.transaction.annotation.Transactional
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

enum class ThemePreference { SYSTEM,LIGHT,DARK }
data class ProfileUpdate(@field:NotBlank @field:Size(max=120) val displayName:String,
 @field:Size(max=500) val bio:String="",val theme:ThemePreference=ThemePreference.SYSTEM)
data class MatchSharingUpdate(@field:Min(0) @field:Max(2) val level:Int)
data class PasswordChange(@field:Size(min=1,max=128) val currentPassword:String,
 @field:Size(min=12,max=128) val newPassword:String)
data class AccountProfile(val id:UUID,val username:String,val email:String,val displayName:String,val bio:String,val theme:ThemePreference,val version:Long,val hasPhoto:Boolean=false,val directPhotoUpload:Boolean=true,val venuePhotoApi:Boolean=true,
    @get:com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    val portrait:ByteArray?=null,val termsRevision:Int=0,val clubChanges:Boolean=true,val clubChangeVersion:Int=6,val portraitRevision:Long=0,val matchSharingDefault:Int=0)
@Service
class ProfileService(private val db:JdbcTemplate) {
    fun get(p:SessionPrincipal,includePhoto:Boolean=false):AccountProfile =
        db.query("SELECT id,username,email,display_name,bio,preferred_theme,version,match_sharing_default,portrait_revision,COALESCE((SELECT revision FROM community_acceptances WHERE user_id=users.id),0) terms_revision,EXISTS(SELECT 1 FROM resource_photos rp WHERE rp.user_id=users.id) AS has_photo,CASE WHEN ? THEN (SELECT image FROM resource_photos rp WHERE rp.user_id=users.id) END AS portrait FROM users WHERE id=? AND status='ACTIVE'",
            {rs,_->AccountProfile(rs.getObject("id",UUID::class.java),rs.getString("username"),rs.getString("email"),rs.getString("display_name"),rs.getString("bio"),ThemePreference.valueOf(rs.getString("preferred_theme")),rs.getLong("version"),rs.getBoolean("has_photo"),matchSharingDefault=rs.getInt("match_sharing_default"),portraitRevision=rs.getLong("portrait_revision"),portrait=rs.getBytes("portrait"),termsRevision=rs.getInt("terms_revision"))},includePhoto,p.userId).firstOrNull()
            ?:throw ResponseStatusException(HttpStatus.NOT_FOUND)
    @Transactional
    fun sharing(p:SessionPrincipal,b:MatchSharingUpdate):AccountProfile {
        if(b.level !in 0..2)throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        if(db.update("UPDATE users SET match_sharing_default=?,updated_at=now(),version=version+1 WHERE id=? AND status='ACTIVE'",b.level,p.userId)!=1)
            throw ResponseStatusException(HttpStatus.NOT_FOUND)
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,'MATCH_SHARING_DEFAULT','ACCOUNT',?)",UUID.randomUUID(),p.userId,p.userId)
        return get(p)
    }
    @Transactional
    fun update(p:SessionPrincipal,b:ProfileUpdate):AccountProfile {
        if(b.displayName.isBlank() || b.displayName.length>120 || b.bio.length>500)throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        if(db.update("UPDATE users SET display_name=?,bio=?,preferred_theme=?,updated_at=now(),version=version+1 WHERE id=? AND status='ACTIVE'",b.displayName.trim(),b.bio.trim(),b.theme.name,p.userId)!=1)throw ResponseStatusException(HttpStatus.NOT_FOUND)
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,'PROFILE_UPDATED','ACCOUNT',?)",UUID.randomUUID(),p.userId,p.userId)
        return get(p)
    }
}
@RestController
@RequestMapping("/api/v1/users/me")
class ProfileController(private val profiles:ProfileService,private val auth:AuthService,private val rate:AuthRateLimiter) {
    @GetMapping("/profile")
    fun get(@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="false") includePhoto:Boolean)=
        org.springframework.http.ResponseEntity.ok().header("Cache-Control","private, no-store").body(profiles.get(p,includePhoto))
    @PutMapping("/profile",params=["sharing=true"])
    fun sharing(@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:MatchSharingUpdate)=profiles.sharing(p,b)
    @PutMapping("/profile",params=["!sharing"])
    fun update(@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:ProfileUpdate)=profiles.update(p,b)
    @PostMapping("/password") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun change(@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody b:PasswordChange,request:HttpServletRequest) {
        if(!rate.allow(request.remoteAddr,"password-change",5) || !rate.allow(p.userId.toString(),"password-change-user",5))throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
        if(!auth.changePassword(p,b.currentPassword,b.newPassword))throw ResponseStatusException(HttpStatus.BAD_REQUEST,"INVALID_CURRENT_PASSWORD")
    }
}
