package com.gullycricket.platform

import com.gullycricket.identity.AuthRateLimiter
import com.gullycricket.identity.SessionPrincipal
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

data class CommunityTerms(val revision:Int)
data class RemovalInput(@field:Size(min=1,max=128) val password:String,
    @field:Size(max=254) val email:String="",val confirm:Boolean=false)
enum class ReportReason { PHOTO, ABUSE, SPAM, PRIVACY, OTHER }
enum class SafetyKind { MEMBER, TEAM, PLAYER, VENUE }
data class SafetyInput(val organization:UUID,val kind:SafetyKind,val target:UUID,val reason:ReportReason)
data class BlockInput(val sender:UUID)

@RestController
@RequestMapping("/api/v1")
class PrivacyController(private val db:JdbcTemplate,private val encoder:PasswordEncoder,private val rate:AuthRateLimiter) {
    private val dummy=encoder.encode(UUID.randomUUID().toString())

    @PostMapping("/users/me/terms") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun accept(@AuthenticationPrincipal p:SessionPrincipal,@RequestBody terms:CommunityTerms){
        if(terms.revision!=1)throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        db.update("""INSERT INTO community_acceptances(user_id,revision) VALUES (?,?)
          ON CONFLICT(user_id) DO UPDATE SET revision=excluded.revision,accepted_at=now()
          WHERE community_acceptances.revision<excluded.revision""",p.userId,terms.revision)
    }

    @GetMapping("/privacy",produces=["text/html;charset=UTF-8"])
    fun notice()="""<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Gully Cricket | Privacy and community rules</title>
<style>body{font:17px/1.55 system-ui;max-width:40rem;margin:auto;padding:1rem;color:#12382f}a{color:#00684e}</style>
<h1>Gully Cricket</h1><h2>Privacy during testing</h2>
<p>Your configured server uses your email, username, password hash and sessions for sign-in, recovery and security. Verification messages use the operator’s mail service. Profiles, photos, memberships and scoring records support club play. Club members can view shared records. Public matches can expose player names and scores to anyone.</p>
<p>Devices store cached data and unsent scores. Sync before clearing app storage. The operator processes reports, diagnostics and security records and manages backups. Contact the server operator who provided access for privacy questions or a copy of their retention schedule.</p>
<p><a href="/api/v1/delete-account">Request account deletion</a>. Operators review club ownership and scoring handoff before clearing sign-in data, personal photos and linked profile details. Pseudonymous historical references, shared club material, reports and backups can remain. Backup expiry depends on the server operator.</p>
<h2>Community rules · Version 1</h2>
<p>Only share content you have permission to use. Obtain consent for identifiable people and guardian permission for minors. No harassment, hate, sexual exploitation, threats, impersonation, spam or disclosure of private information. Report abuse from club options. Operators may remove content or restrict access.</p></html>"""

    @GetMapping("/users/me/privacy")
    fun status(@AuthenticationPrincipal p:SessionPrincipal)=mapOf(
        "moderator" to db.queryForList("SELECT 1 FROM ${ReviewController.GRANTS} WHERE ${ReviewController.ELIGIBLE} LIMIT 1",p.userId).isNotEmpty(),
        "termsRevision" to (db.queryForList("SELECT revision FROM community_acceptances WHERE user_id=?",Int::class.java,p.userId).firstOrNull() ?: 0),
        "pending" to db.queryForList("SELECT 1 FROM deletion_requests WHERE user_id=?",p.userId).isNotEmpty(),
        "blocks" to db.queryForList("SELECT u.id,u.display_name,u.username FROM invitation_blocks b JOIN users u ON u.id=b.sender WHERE recipient=? ORDER BY u.username",p.userId)
    )

    @Transactional @PostMapping("/users/me/blocks")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun block(@AuthenticationPrincipal p:SessionPrincipal,@RequestBody input:BlockInput) {
        db.queryForList("SELECT id FROM users WHERE id=? FOR NO KEY UPDATE",p.userId)
        val known=db.queryForList("""SELECT 1 FROM organization_memberships a JOIN organization_memberships b USING(organization_id)
          WHERE a.user_id=? AND b.user_id=? UNION ALL SELECT 1 FROM organization_invitations
          WHERE invited_user_id=? AND invited_by=? LIMIT 1""",p.userId,input.sender,p.userId,input.sender)
        if(input.sender==p.userId || known.isEmpty())missing()
        db.update("INSERT INTO invitation_blocks VALUES (?,?) ON CONFLICT DO NOTHING",p.userId,input.sender)
        db.update("UPDATE organization_invitations SET status='DECLINED',decided_at=now() WHERE invited_user_id=? AND invited_by=? AND status='PENDING'",p.userId,input.sender)
    }

    @DeleteMapping("/users/me/blocks/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unblock(@AuthenticationPrincipal p:SessionPrincipal,@PathVariable id:UUID) {
        db.update("DELETE FROM invitation_blocks WHERE recipient=? AND sender=?",p.userId,id)
    }

    @Transactional @PostMapping("/users/me/reports") @ResponseStatus(HttpStatus.ACCEPTED)
    fun report(@AuthenticationPrincipal p:SessionPrincipal,@RequestBody input:SafetyInput) {
        throttle(p.userId.toString(),"report",30)
        val resource=when(input.kind){
            SafetyKind.MEMBER -> "organization_memberships WHERE user_id=?"
            SafetyKind.TEAM -> "teams WHERE id=?"
            SafetyKind.PLAYER -> "players WHERE id=?"
            SafetyKind.VENUE -> "venues WHERE id=?"
        }
        if(db.queryForList("SELECT 1 FROM $resource AND organization_id=? AND EXISTS (SELECT 1 FROM organization_memberships WHERE organization_id=? AND user_id=?)",
            input.target,input.organization,input.organization,p.userId).isEmpty())missing()
        db.update("INSERT INTO safety_reports(id,reporter,organization_id,kind,target,reason) VALUES (?,?,?,?,?,?) ON CONFLICT DO NOTHING",
            UUID.randomUUID(),p.userId,input.organization,input.kind.name,input.target,input.reason.name)
    }

    @Transactional(noRollbackFor=[ResponseStatusException::class]) @PostMapping("/users/me/deletion") @ResponseStatus(HttpStatus.ACCEPTED)
    fun requestRemoval(@AuthenticationPrincipal p:SessionPrincipal,@Valid @RequestBody input:RemovalInput){
        throttle(p.userId.toString(),"delete-app",5)
        submit(input,"u.id=?",p.userId,"APP")
    }

    @Transactional(noRollbackFor=[ResponseStatusException::class]) @PostMapping("/delete-account",consumes=["application/json"]) @ResponseStatus(HttpStatus.ACCEPTED)
    fun web(@Valid @RequestBody input:RemovalInput,request:HttpServletRequest){
        throttle(request.remoteAddr,"delete-web",5)
        val email=input.email.trim().lowercase()
        throttle(email,"delete-email",5)
        submit(input,"lower(u.email)=?",email,"WEB")
    }

    private fun submit(input:RemovalInput,condition:String,key:Any,source:String){
        if(!input.confirm)throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        val row=db.queryForList("SELECT u.id,c.password_hash FROM users u JOIN credentials c ON c.user_id=u.id WHERE $condition AND u.status IN ('PENDING','ACTIVE','SUSPENDED') FOR NO KEY UPDATE OF u",key).singleOrNull()
        if(!encoder.matches(input.password,row?.get("password_hash") as? String ?: dummy) || row==null)
            throw ResponseStatusException(HttpStatus.BAD_REQUEST,"INVALID_CURRENT_PASSWORD")
        db.update("INSERT INTO deletion_requests(user_id,source) VALUES (?,?) ON CONFLICT DO NOTHING",row["id"],source)
    }

    private fun missing():Nothing=throw ResponseStatusException(HttpStatus.NOT_FOUND,"RESOURCE_NOT_FOUND")
    private fun throttle(key:String,action:String,max:Int){
        if(!rate.allow(key,action,max))throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
    }

    @GetMapping("/delete-account",produces=["text/html;charset=UTF-8"])
    fun page()="""<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Delete your Gully Cricket account</title>
<style>body{font:17px/1.55 system-ui;max-width:32rem;margin:6vh auto;padding:1rem;color:#12382f}input,button{font:inherit;padding:.55rem;max-width:90%}button{background:#854020;color:white;border:0;border-radius:.5rem}label{display:block;margin:1rem 0}</style>
<h1>Delete your Gully Cricket account</h1>
<p>Send a request to the server operator for manual deletion of your account, profile and personal photos. Access continues until processing. Sync offline scores first. Club ownership needs review. Shared scorecards and club records may remain with personal details removed.</p>
<form id="remove" method="post"><label>Account email<br><input required type="email" autocomplete="username" maxlength="254"></label>
<label>Current password<br><input type="password" autocomplete="current-password" required maxlength="128"></label>
<label><input required type="checkbox"> I request permanent deletion of my account and personal data.</label>
<button>Request deletion</button></form><p role="status" id="result"></p>
<script>
const form=document.querySelector('form'),result=document.querySelector('#result');
form.onsubmit=async event=>{
 event.preventDefault();
 const [email,password,confirm,button]=form.elements;
 button.disabled=true;
 try{
 const response=await fetch(location.pathname,{method:'POST',credentials:'omit',redirect:'error',headers:{'Content-Type':'application/json'},body:JSON.stringify({email:email.value,password:password.value,confirm:confirm.checked})});
 if(response.status===202){form.reset();form.hidden=true;result.textContent='Request received. Manual review is pending.'}
 else result.textContent=response.status===400?'Check your email and password.':'Please try again later.'
 }catch{result.textContent='Unable to confirm receipt. Retry later.'}
 finally{password.value='';button.disabled=false}
}
</script></html>"""
}
