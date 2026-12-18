package com.gullycricket.identity

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.MailException
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Component
@ConditionalOnProperty(prefix = "gc.mail", name = ["enabled"], havingValue = "true")
class VerificationMailWorker(private val db: JdbcTemplate, private val mail: JavaMailSender,
    @Value("\${gc.mail.from}") private val from: String) {
    private data class Job(val id: UUID, val user: UUID, val purpose: String, val email: String, val status: String)
    @Scheduled(fixedDelay = 2000)
    @Transactional
    fun deliver() {
        val job = db.query(
            "SELECT j.id,j.user_id,j.purpose,u.email,u.status FROM identity_mail_jobs j JOIN users u ON u.id=j.user_id WHERE j.available_at<=now() ORDER BY j.available_at LIMIT 1 FOR UPDATE OF j SKIP LOCKED",
            { rs, _ -> Job(rs.getObject("id",UUID::class.java),rs.getObject("user_id",UUID::class.java),rs.getString("purpose"),rs.getString("email"),rs.getString("status")) }
        ).firstOrNull() ?: return
        val verify = job.purpose == "EMAIL_VERIFICATION"
        if ((verify && job.status != "PENDING") || (!verify && job.status != "ACTIVE")) {
            db.update("DELETE FROM identity_mail_jobs WHERE id=?", job.id)
            return
        }
        val token = Tokens.generate()
        val tokenId = UUID.randomUUID()
        val expiry = if (verify) "24 hours" else "30 minutes"
        db.update("INSERT INTO account_tokens(id,user_id,purpose,token_hash,expires_at) VALUES (?,?,?,?,now()+cast(? as interval))",
            tokenId,job.user,job.purpose,Tokens.hash(token),expiry)
        val message = SimpleMailMessage().apply {
            setFrom(this@VerificationMailWorker.from)
            setTo(job.email)
            subject = if (verify) "Verify your Gully Cricket account" else "Reset your Gully Cricket password"
            text = "Enter this one-time code in the Gully Cricket app: $token\nExpires in $expiry. Ignore this message if you did not request it."
        }
        try {
            mail.send(message)
            db.update("DELETE FROM identity_mail_jobs WHERE id=?",job.id)
        } catch (_: MailException) {
            db.update("DELETE FROM account_tokens WHERE id=?",tokenId)
            db.update("UPDATE identity_mail_jobs SET attempts=attempts+1,available_at=now()+interval '5 minutes' WHERE id=?",job.id)
        }
    }
}
