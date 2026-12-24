package com.gullycricket.scoring

import com.gullycricket.identity.SessionPrincipal
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

data class LeaseRequest(val expectedRevision:Long,val expectedGeneration:Long=0,val handoverReason:String?=null)
data class DeviceLease(val sessionId:UUID,val generation:Long,val matchRevision:Long,val currentDevice:Boolean)
data class BatchRequest(val deliveries:List<RecordDelivery>)
data class EventAck(val eventId:UUID,val acceptedRevision:Long)
data class BatchReceipt(val acknowledged:List<EventAck>,val scorecard:Scorecard)
data class VisibilityRequest(val public:Boolean,val expectedRevision:Long,val publicPlayerNames:Boolean?=null)

@Service
class SyncService(private val db:JdbcTemplate,private val scoring:ScoringService) {
    private fun fail(status:HttpStatus,code:String):Nothing=throw ResponseStatusException(status,code)
    private fun conflict():Nothing=fail(HttpStatus.CONFLICT,"SYNC_CONFLICT")
    private fun missing():Nothing=fail(HttpStatus.NOT_FOUND,"MATCH_NOT_FOUND")
    private fun forbidden():Nothing=fail(HttpStatus.FORBIDDEN,"SCORING_PERMISSION_REQUIRED")
    private fun match(org:UUID,id:UUID,p:SessionPrincipal,write:Boolean):Map<String,Any> {
        if(write && db.query("SELECT id FROM organizations WHERE id=? FOR UPDATE",{rs,_->rs.getObject(1)},org).isEmpty())missing()
        if(db.query("SELECT user_id FROM organization_memberships WHERE organization_id=? AND user_id=?",{rs,_->rs.getObject(1)},org,p.userId).isEmpty())missing()
        return db.queryForList("SELECT * FROM matches WHERE organization_id=? AND id=?",org,id).firstOrNull()?:missing()
    }
    private fun assigned(id:UUID,p:SessionPrincipal) {
        if(db.query("SELECT user_id FROM match_officials WHERE match_id=? AND user_id=? AND role='SCORER'",{rs,_->rs.getObject(1)},id,p.userId).isEmpty())forbidden()
        if(db.query("SELECT s.id FROM user_sessions s JOIN users u ON u.id=s.user_id WHERE s.id=? AND s.user_id=? AND s.revoked_at IS NULL AND s.expires_at>now() AND u.status='ACTIVE'",{rs,_->rs.getObject(1)},p.sessionId,p.userId).isEmpty())forbidden()
    }
    private fun lease(id:UUID,revision:Long,p:SessionPrincipal):DeviceLease? =
        db.query("SELECT session_id,generation FROM scoring_device_leases WHERE match_id=?",
            {rs,_->val sid=rs.getObject("session_id",UUID::class.java);DeviceLease(sid,rs.getLong("generation"),revision,sid==p.sessionId)},id).firstOrNull()
    @Transactional(readOnly=true)
    fun leaseStatus(org:UUID,id:UUID,p:SessionPrincipal):DeviceLease? {
        val m=match(org,id,p,false);assigned(id,p)
        return lease(id,(m["revision"] as Number).toLong(),p)
    }
    @Transactional
    fun acquire(org:UUID,id:UUID,p:SessionPrincipal,b:LeaseRequest):DeviceLease {
        val m=match(org,id,p,true);assigned(id,p)
        val rev=(m["revision"] as Number).toLong()
        val old=lease(id,rev,p)
        if(old?.currentDevice==true) return old
        if(m["status"] !in setOf("READY","TOSS_COMPLETED","IN_PROGRESS","INNINGS_BREAK","AWAITING_RESULT_APPROVAL"))conflict()
        if(b.expectedRevision!=rev || b.expectedGeneration!=(old?.generation?:0L))conflict()
        if(old==null) {
            db.update("INSERT INTO scoring_device_leases(match_id,session_id) VALUES (?,?)",id,p.sessionId)
        } else {
            val reason=b.handoverReason
            if(reason.isNullOrBlank() || reason.length>500)fail(HttpStatus.BAD_REQUEST,"HANDOVER_REASON_REQUIRED")
            db.update("UPDATE scoring_device_leases SET session_id=?,generation=generation+1,updated_at=now() WHERE match_id=?",p.sessionId,id)
            db.update("UPDATE matches SET revision=revision+1 WHERE id=?",id)
            db.update("INSERT INTO match_status_history(id,match_id,actor_id,old_status,new_status,reason) VALUES (?,?,?,?,?,?)",UUID.randomUUID(),id,p.userId,m["status"],m["status"],"Device handover: "+reason.take(480))
            db.update("INSERT INTO score_outbox(id,match_id,revision) VALUES (?,?,?)",UUID.randomUUID(),id,rev+1)
        }
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,?,'MATCH',?)",UUID.randomUUID(),p.userId,if(old==null)"SCORING_DEVICE_ACQUIRED" else "SCORING_DEVICE_HANDOVER",id)
        return requireNotNull(lease(id,rev+if(old==null)0L else 1L,p))
    }
    // All commands commit or roll back together, including prior successful commands in this request.
    @Transactional
    fun batch(org:UUID,id:UUID,p:SessionPrincipal,b:BatchRequest):BatchReceipt {
        if(b.deliveries.size !in 1..100 || b.deliveries.map{it.eventId}.toSet().size!=b.deliveries.size)
            fail(HttpStatus.BAD_REQUEST,"INVALID_BATCH")
        val m=match(org,id,p,true);assigned(id,p)
        if(lease(id,(m["revision"] as Number).toLong(),p)?.currentDevice!=true)conflict()
        // A retry may include already committed events followed by new deliveries.
        // Require one ordered sequence so a reversed replay cannot produce a misleading receipt.
        if(b.deliveries.zipWithNext().any { (a,next) -> next.expectedRevision != a.expectedRevision + 1L }) conflict()
        val acks=ArrayList<EventAck>()
        var last:Scorecard?=null
        for(command in b.deliveries) {
            val receipt=scoring.record(org,id,p,command)
            acks.add(EventAck(receipt.eventId,receipt.acceptedRevision))
            last=receipt.scorecard
        }
        return BatchReceipt(acks,requireNotNull(last))
    }
    @Transactional
    fun visibility(org:UUID,id:UUID,p:SessionPrincipal,b:VisibilityRequest) {
        val m=match(org,id,p,true)
        val role=db.queryForObject("SELECT role FROM organization_memberships WHERE organization_id=? AND user_id=?",String::class.java,org,p.userId)
        if(role !in setOf("OWNER","ADMIN"))forbidden()
        val rev=(m["revision"] as Number).toLong()
        if(rev!=b.expectedRevision)conflict()
        val value=if(b.public)"PUBLIC" else "PRIVATE"
        val oldNames=m["public_player_names"]==true
        val names=b.public && (b.publicPlayerNames ?: oldNames)
        if(m["visibility"]==value && oldNames==names)return
        db.update("UPDATE matches SET visibility=?,public_player_names=?,revision=revision+1 WHERE id=?",value,names,id)
        db.update("INSERT INTO score_outbox(id,match_id,revision) VALUES (?,?,?)",UUID.randomUUID(),id,rev+1)
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,?,'MATCH',?)",UUID.randomUUID(),p.userId,"MATCH_VISIBILITY_"+value,id)
    }
}
