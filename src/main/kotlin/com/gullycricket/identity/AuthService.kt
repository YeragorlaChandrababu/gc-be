package com.gullycricket.identity

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.Locale
import java.util.UUID

@Service
class AuthService(private val db: JdbcTemplate, private val passwords: PasswordEncoder) {
    private val dummyHash = passwords.encode(Tokens.generate())
    private fun normalized(value: String) = value.trim().lowercase(Locale.ROOT)
    private data class Account(val id: UUID, val status: String, val password: String)
    private data class Refresh(val session: UUID, val consumed: Boolean, val valid: Boolean)
    private data class AccountToken(val id: UUID, val userId: UUID)

    @Transactional
    fun register(username: String, email: String, displayName: String, password: String, termsRevision:Int=0) {
        val id = UUID.randomUUID()
        val hash = passwords.encode(password)
        val count = db.update(
            "INSERT INTO users(id, username, email, display_name) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING",
            id, normalized(username), normalized(email), displayName.trim()
        )
        if (count == 0) return
        db.update("INSERT INTO credentials(user_id, password_hash) VALUES (?, ?)", id, hash)
        if(termsRevision==1)db.update("INSERT INTO community_acceptances(user_id,revision) VALUES (?,1)",id)
        enqueue(id, "EMAIL_VERIFICATION")
        audit(id, "ACCOUNT_REGISTERED", id)
    }

    @Transactional
    fun requestMail(identifier: String, purpose: String) {
        val status = if (purpose == "EMAIL_VERIFICATION") "PENDING" else "ACTIVE"
        val ids = db.query(
            "SELECT id FROM users WHERE lower(email) = ? AND status = ? FOR NO KEY UPDATE",
            { rs, _ -> rs.getObject("id", UUID::class.java) }, normalized(identifier), status
        )
        ids.firstOrNull()?.let { enqueue(it, purpose) }
    }

    private fun enqueue(user: UUID, purpose: String) {
        db.update("INSERT INTO identity_mail_jobs(id, user_id, purpose) VALUES (?, ?, ?) ON CONFLICT (user_id, purpose) DO NOTHING",
            UUID.randomUUID(), user, purpose)
    }

    @Transactional
    fun verify(token: String): Boolean {
        val account = consumeAccountToken(token, "EMAIL_VERIFICATION", "PENDING") ?: return false
        db.update("UPDATE users SET status='ACTIVE', email_verified_at=now(), updated_at=now(), version=version+1 WHERE id=?", account.userId)
        audit(account.userId, "EMAIL_VERIFIED", account.userId)
        return true
    }

    @Transactional
    fun resetPassword(token: String, password: String): Boolean {
        val account = consumeAccountToken(token, "PASSWORD_RESET", "ACTIVE") ?: return false
        db.update("UPDATE credentials SET password_hash=?, changed_at=now() WHERE user_id=?", passwords.encode(password), account.userId)
        db.update("UPDATE user_sessions SET revoked_at=now() WHERE user_id=? AND revoked_at IS NULL", account.userId)
        audit(account.userId, "PASSWORD_RESET", account.userId)
        return true
    }

    private fun consumeAccountToken(token: String, purpose: String, status: String): AccountToken? {
        if (!Tokens.valid(token)) return null
        val account = db.query("SELECT id,user_id FROM account_tokens WHERE token_hash=? AND purpose=?",
            { rs, _ -> AccountToken(rs.getObject("id", UUID::class.java), rs.getObject("user_id", UUID::class.java)) },
            Tokens.hash(token), purpose).firstOrNull() ?: return null
        if (lockUser(account.userId) != status) return null
        val updated = db.update("UPDATE account_tokens SET consumed_at=now() WHERE id=? AND consumed_at IS NULL AND expires_at>now()", account.id)
        if (updated != 1) return null
        db.update("UPDATE account_tokens SET consumed_at=now() WHERE user_id=? AND purpose=? AND consumed_at IS NULL", account.userId, purpose)
        return account
    }

    @Transactional
    fun login(identifier: String, password: String, deviceLabel: String?): TokenPair? {
        val key = normalized(identifier)
        val account = db.query(
            "SELECT u.id,u.status,c.password_hash FROM users u JOIN credentials c ON c.user_id=u.id WHERE lower(u.username)=? OR lower(u.email)=? FOR NO KEY UPDATE OF u",
            { rs, _ -> Account(rs.getObject("id", UUID::class.java), rs.getString("status"), rs.getString("password_hash")) }, key, key
        ).firstOrNull()
        val matches = passwords.matches(password, account?.password ?: dummyHash)
        if (!matches || account == null || account.status != "ACTIVE") return null
        val session = UUID.randomUUID()
        db.update("INSERT INTO user_sessions(id,user_id,device_label,expires_at) VALUES (?,?,?,now()+interval '30 days')",
            session, account.id, deviceLabel)
        audit(account.id, "LOGIN", session)
        return issue(session)
    }

    @Transactional
    fun refresh(token: String): TokenPair? {
        if (!Tokens.valid(token)) return null
        val hash = Tokens.hash(token)
        val owner = db.query("SELECT s.user_id FROM refresh_tokens t JOIN user_sessions s ON s.id=t.session_id WHERE t.token_hash=?",
            { rs, _ -> rs.getObject("user_id", UUID::class.java) }, hash).firstOrNull() ?: return null
        if (lockUser(owner) != "ACTIVE") return null
        val row = db.query(
            "SELECT s.id AS session_id, t.consumed_at IS NOT NULL AS consumed, (s.revoked_at IS NULL AND s.expires_at>now() AND t.expires_at>now()) AS valid FROM refresh_tokens t JOIN user_sessions s ON s.id=t.session_id WHERE t.token_hash=?",
            { rs, _ -> Refresh(rs.getObject("session_id", UUID::class.java), rs.getBoolean("consumed"), rs.getBoolean("valid")) }, hash
        ).firstOrNull() ?: return null
        if (row.consumed) {
            db.update("UPDATE user_sessions SET revoked_at=now() WHERE id=? AND revoked_at IS NULL", row.session)
            audit(owner, "REFRESH_REPLAY", row.session)
            return null // commit revocation; do not throw a rollback-triggering exception
        }
        if (!row.valid) return null
        db.update("UPDATE refresh_tokens SET consumed_at=now() WHERE token_hash=?", hash)
        return issue(row.session)
    }

    private fun issue(session: UUID): TokenPair {
        val access = Tokens.generate()
        val refresh = Tokens.generate()
        db.update("UPDATE user_sessions SET access_token_hash=?,access_expires_at=least(expires_at,now()+interval '15 minutes') WHERE id=?", Tokens.hash(access), session)
        db.update("INSERT INTO refresh_tokens(id,session_id,token_hash,expires_at) SELECT ?,id,?,expires_at FROM user_sessions WHERE id=?",
            UUID.randomUUID(), Tokens.hash(refresh), session)
        return TokenPair(access, refresh)
    }

    fun authenticate(token: String): SessionPrincipal? {
        if (!Tokens.valid(token)) return null
        return db.query(
            "SELECT s.user_id,s.id FROM user_sessions s JOIN users u ON u.id=s.user_id WHERE s.access_token_hash=? AND s.access_expires_at>now() AND s.expires_at>now() AND s.revoked_at IS NULL AND u.status='ACTIVE'",
            { rs, _ -> SessionPrincipal(rs.getObject("user_id", UUID::class.java), rs.getObject("id", UUID::class.java)) }, Tokens.hash(token)
        ).firstOrNull()
    }

    @Transactional
    fun revoke(principal: SessionPrincipal, sessionId: UUID?) {
        lockUser(principal.userId)
        if (sessionId == null) {
            db.update("UPDATE user_sessions SET revoked_at=now() WHERE user_id=? AND revoked_at IS NULL", principal.userId)
        } else {
            db.update("UPDATE user_sessions SET revoked_at=now() WHERE user_id=? AND id=? AND revoked_at IS NULL", principal.userId, sessionId)
        }
        audit(principal.userId, "SESSION_REVOKED", sessionId ?: principal.userId)
    }

    fun profile(principal: SessionPrincipal): Profile? =
        db.query("SELECT id,username,email,display_name FROM users WHERE id=? AND status='ACTIVE'",
            { rs, _ -> Profile(rs.getObject("id", UUID::class.java),rs.getString("username"),rs.getString("email"),rs.getString("display_name")) },
            principal.userId).firstOrNull()

    fun sessions(principal: SessionPrincipal): List<DeviceSession> =
        db.query("SELECT id,device_label,created_at,expires_at FROM user_sessions WHERE user_id=? AND revoked_at IS NULL AND expires_at>now() ORDER BY created_at DESC",
            { rs, _ -> DeviceSession(rs.getObject("id",UUID::class.java),rs.getString("device_label"),rs.getTimestamp("created_at").toInstant(),rs.getTimestamp("expires_at").toInstant(),rs.getObject("id",UUID::class.java)==principal.sessionId) }, principal.userId)

    @Transactional
    fun changePassword(principal:SessionPrincipal,current:String,replacement:String):Boolean {
        if(current.length !in 1..128 || replacement.length !in 12..128 || lockUser(principal.userId)!="ACTIVE")return false
        val active=db.query("SELECT id FROM user_sessions WHERE id=? AND user_id=? AND revoked_at IS NULL AND expires_at>now()",
            {rs,_->rs.getObject(1)},principal.sessionId,principal.userId).isNotEmpty()
        if(!active)return false
        val hash=db.queryForObject("SELECT password_hash FROM credentials WHERE user_id=?",String::class.java,principal.userId)?:return false
        if(!passwords.matches(current,hash))return false
        db.update("UPDATE credentials SET password_hash=?,changed_at=now() WHERE user_id=?",passwords.encode(replacement),principal.userId)
        db.update("UPDATE user_sessions SET revoked_at=now() WHERE user_id=? AND revoked_at IS NULL",principal.userId)
        db.update("UPDATE account_tokens SET consumed_at=now() WHERE user_id=? AND purpose='PASSWORD_RESET' AND consumed_at IS NULL",principal.userId)
        db.update("DELETE FROM identity_mail_jobs WHERE user_id=? AND purpose='PASSWORD_RESET'",principal.userId)
        audit(principal.userId,"PASSWORD_CHANGED",principal.userId)
        return true
    }

    private fun lockUser(id: UUID): String? =
        db.query("SELECT status FROM users WHERE id=? FOR NO KEY UPDATE", { rs, _ -> rs.getString("status") }, id).firstOrNull()

    private fun audit(user: UUID, action: String, resource: UUID) {
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_id) VALUES (?,?,?,?)", UUID.randomUUID(),user,action,resource)
    }
}

data class Profile(val id: UUID, val username: String, val email: String, val displayName: String)
data class DeviceSession(val id: UUID, val deviceLabel: String?, val createdAt: java.time.Instant, val expiresAt: java.time.Instant, val current: Boolean)
