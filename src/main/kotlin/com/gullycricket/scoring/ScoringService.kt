package com.gullycricket.scoring

import com.fasterxml.jackson.databind.ObjectMapper
import com.gullycricket.identity.SessionPrincipal
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

data class StartInnings(val eventId:UUID,val expectedRevision:Long,val striker:UUID,val nonStriker:UUID)
data class RecordDelivery(val eventId:UUID,val expectedRevision:Long,val delivery:Delivery)
data class UndoDelivery(val eventId:UUID,val expectedRevision:Long,val reason:String)
data class ApproveResult(val eventId:UUID,val expectedRevision:Long)
data class Scorecard(val matchId:UUID,val revision:Long,val status:String,val innings:List<InningsState>,val result:MatchResult?,val finalized:Boolean)
data class Receipt(val eventId:UUID,val acceptedRevision:Long,val scorecard:Scorecard)
data class EventView(val eventId:UUID,val revision:Long,val inningsNumber:Int,val kind:String,val request:com.fasterxml.jackson.databind.JsonNode,val reversesEventId:UUID?)

@Service
class ScoringService(private val db:JdbcTemplate,private val json:ObjectMapper) {
    private fun fail(status:HttpStatus,code:String):Nothing=throw ResponseStatusException(status,code)
    private fun conflict():Nothing=fail(HttpStatus.CONFLICT,"SCORING_STATE_CONFLICT")
    private fun missing():Nothing=fail(HttpStatus.NOT_FOUND,"MATCH_NOT_FOUND")
    private fun forbidden():Nothing=fail(HttpStatus.FORBIDDEN,"SCORING_PERMISSION_REQUIRED")
    private fun role(org:UUID,p:SessionPrincipal):String=db.query("SELECT role FROM organization_memberships WHERE organization_id=? AND user_id=?",
        {rs,_->rs.getString(1)},org,p.userId).firstOrNull()?:missing()
    private fun official(id:UUID,p:SessionPrincipal,role:String):Boolean=db.query(
        "SELECT user_id FROM match_officials WHERE match_id=? AND user_id=? AND role=?",
        {rs,_->rs.getObject(1)},id,p.userId,role).isNotEmpty()
    private fun match(org:UUID,id:UUID):Map<String,Any> = db.queryForList("SELECT * FROM matches WHERE organization_id=? AND id=?",org,id).firstOrNull()?:missing()
    private fun lock(org:UUID,id:UUID,p:SessionPrincipal,approval:Boolean=false):Map<String,Any> {
        if(db.query("SELECT id FROM organizations WHERE id=? FOR UPDATE",{rs,_->rs.getObject(1)},org).isEmpty()) missing()
        val r=role(org,p)
        val m=match(org,id)
        if(approval) {
            if(r=="MEMBER" && !official(id,p,"REFEREE") && !official(id,p,"UMPIRE")) forbidden()
         } else {
            if(!official(id,p,"SCORER")) forbidden()
            if(db.query("SELECT l.session_id FROM scoring_device_leases l JOIN user_sessions s ON s.id=l.session_id JOIN users u ON u.id=s.user_id WHERE l.match_id=? AND l.session_id=? AND s.user_id=? AND s.revoked_at IS NULL AND s.expires_at>now() AND u.status='ACTIVE'",{rs,_->rs.getObject(1)},id,p.sessionId,p.userId).isEmpty()) conflict()
        }
        return m
    }
    private fun states(id:UUID):List<InningsState> = db.query("SELECT state::text FROM match_innings WHERE match_id=? ORDER BY number",
        {rs,_->json.readValue(rs.getString(1),InningsState::class.java)},id)
    private fun card(id:UUID,m:Map<String,Any>):Scorecard {
        val list=states(id)
        val outcome=if(list.size==2 && list.all{it.complete}) result(list[0],list[1]) else null
        return Scorecard(id,(m["revision"] as Number).toLong(),m["status"] as String,list,outcome,m["status"]=="COMPLETED")
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun scorecard(org:UUID,id:UUID,p:SessionPrincipal):Scorecard {
        role(org,p);return card(id,match(org,id))
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun report(org:UUID,id:UUID,p:SessionPrincipal,recentLimit:Int):MatchReport {
        role(org,p)
        val m=match(org,id)
        if(recentLimit !in 1..100)fail(HttpStatus.BAD_REQUEST,"INVALID_REPORT_LIMIT")
        return buildReport(id,m,recentLimit)
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun publicBreakdown(id:UUID):MatchReport {
        val row=db.queryForList("SELECT * FROM matches WHERE id=? AND visibility='PUBLIC'",id).singleOrNull()?:missing()
        return buildReport(id,row,50)
    }

    private fun buildReport(id:UUID,m:Map<String,Any>,recentLimit:Int):MatchReport{
        val builders=linkedMapOf<Int,InningsReportBuilder>()
        var count=0
        // Exclude the compensating UNDO records AND their reversed delivery targets.
        // A bounded query avoids pathological journals with unbounded illegal deliveries.
        db.query("""
            SELECT e.kind,e.innings_number,e.request::text,e.state_after::text
            FROM scoring_events e
            WHERE e.match_id=? AND e.kind IN ('START','DELIVERY')
              AND NOT EXISTS (SELECT 1 FROM scoring_events u WHERE u.match_id=e.match_id AND u.reverses_event_id=e.event_id)
            ORDER BY e.revision LIMIT 10001
        """.trimIndent(),RowCallbackHandler { rs ->
            if(++count>10000)fail(HttpStatus.UNPROCESSABLE_ENTITY,"REPORT_JOURNAL_TOO_LARGE")
            val state=json.readValue(rs.getString("state_after"),InningsState::class.java)
            val number=rs.getInt("innings_number")
            if(rs.getString("kind")=="START")builders[number]=InningsReportBuilder(state,recentLimit)
            else{
                val delivery=json.readValue(rs.getString("request"),RecordDelivery::class.java).delivery
                requireNotNull(builders[number]).delivery(delivery,state)
            }
        },id)
        val summary=card(id,m)
        return MatchReport(id,summary.revision,summary.status,builders.values.map{it.report()},summary.result,summary.finalized,summary)
    }
    @Transactional(readOnly=true)
    fun events(org:UUID,id:UUID,p:SessionPrincipal,after:Long,limit:Int):List<EventView> {
        role(org,p);match(org,id)
        if(after<0 || limit !in 1..100) fail(HttpStatus.BAD_REQUEST,"INVALID_PAGINATION")
        return db.query("SELECT event_id,revision,innings_number,kind,request::text,reverses_event_id FROM scoring_events WHERE match_id=? AND revision>? ORDER BY revision LIMIT ?",
            {rs,_->EventView(rs.getObject("event_id",UUID::class.java),rs.getLong("revision"),rs.getInt("innings_number"),rs.getString("kind"),json.readTree(rs.getString("request")),rs.getObject("reverses_event_id",UUID::class.java))},id,after,limit)
    }
    private fun retry(id:UUID,m:Map<String,Any>,event:UUID,kind:String,body:Any):Receipt? {
        val row=db.queryForList("SELECT revision,kind,request::text AS request FROM scoring_events WHERE match_id=? AND event_id=?",id,event).firstOrNull()?:return null
        if(row["kind"]!=kind)conflict()
        // Older receipts predate the optional fielder and crossing fields.
        val stored=row["request"] as String
        if(body is RecordDelivery){
            if(json.readValue(stored,RecordDelivery::class.java)!=body)conflict()
        }else if(json.readTree(stored)!=json.readTree(json.writeValueAsString(body)))conflict()
        return Receipt(event,(row["revision"] as Number).toLong(),card(id,m))
    }
    private fun checkRevision(m:Map<String,Any>,expected:Long) {
        if((m["revision"] as Number).toLong()!=expected) conflict()
    }
    private fun append(id:UUID,p:SessionPrincipal,m:Map<String,Any>,event:UUID,kind:String,body:Any,state:InningsState,status:String,reverses:UUID?=null,reason:String?=null):Receipt {
        val rev=(m["revision"] as Number).toLong()+1
        val payload=json.writeValueAsString(state)
        db.update("INSERT INTO scoring_events(match_id,event_id,revision,innings_number,kind,request,state_after,actor_id,session_id,reverses_event_id) VALUES (?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),?,?,?)",
            id,event,rev,state.number,kind,json.writeValueAsString(body),payload,p.userId,p.sessionId,reverses)
        db.update("INSERT INTO match_innings(match_id,number,state) VALUES (?,?,CAST(? AS jsonb)) ON CONFLICT(match_id,number) DO UPDATE SET state=excluded.state",id,state.number,payload)
        db.update("UPDATE matches SET status=?,revision=? WHERE id=?",status,rev,id)
        db.update("INSERT INTO score_outbox(id,match_id,revision) VALUES (?,?,?)",UUID.randomUUID(),id,rev)
        if(m["status"]!=status)db.update("INSERT INTO match_status_history(id,match_id,actor_id,old_status,new_status,reason) VALUES (?,?,?,?,?,?)",UUID.randomUUID(),id,p.userId,m["status"],status,reason)
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,?,'MATCH',?)",UUID.randomUUID(),p.userId,"SCORING_"+kind,id)
        val updated=m.toMutableMap();updated["status"]=status;updated["revision"]=rev
        return Receipt(event,rev,card(id,updated))
    }
    private fun players(id:UUID,team:UUID):Set<UUID> = db.query("SELECT player_id FROM match_lineups WHERE match_id=? AND team_id=? AND selection='PLAYING'",
        {rs,_->rs.getObject(1,UUID::class.java)},id,team).toSet()
    private fun <T> validated(block:()->T):T=try{block()}catch(e:InvalidDelivery){fail(HttpStatus.BAD_REQUEST,e.message?:"INVALID_DELIVERY")}
    @Transactional
    fun start(org:UUID,id:UUID,p:SessionPrincipal,b:StartInnings):Receipt {
        val m=lock(org,id,p);retry(id,m,b.eventId,"START",b)?.let{return it};checkRevision(m,b.expectedRevision)
        val current=states(id)
        val number=when(m["status"]){
            "TOSS_COMPLETED"->if(current.isEmpty())1 else conflict()
            "INNINGS_BREAK"->if(current.size==1 && current[0].complete)2 else conflict()
            else->conflict()
        }
        val home=m["home_team_id"] as UUID;val away=m["away_team_id"] as UUID
        val toss=m["toss_winner_id"] as UUID
        val other=if(toss==home)away else home
        val firstBat=if(m["toss_decision"]=="BAT")toss else other
        val batting=if(number==1)firstBat else if(firstBat==home)away else home
        val bowling=if(batting==home)away else home
        val overs=(m["overs"] as Number).toInt()
        val cap=if(m["format"] in setOf("T20","ODI"))overs/5 else (m["max_bowler_overs"] as Int).takeIf{it>0}?:overs
        if(m["rules_version"]!=1)conflict()
        val rules=Rules(overs,(m["team_size"] as Number).toInt(),cap,
            freeHitEnabled=m["free_hit_enabled"] as Boolean,sixOut=m["six_out"] as Boolean,
            wideRun=m["wide_run"] as Boolean,noBallRun=m["no_ball_run"] as Boolean,
            lastBatter=m["last_batter"] as Boolean,consecutiveOvers=m["consecutive_overs"] as Boolean,oneTip=m["one_tip"] as Boolean,retireAt=m["retire_at"] as Int,
            guardRotation=(m["max_bowler_overs"] as Int)>0)
        if(players(id,bowling).size*cap<overs)fail(HttpStatus.BAD_REQUEST,"INSUFFICIENT_BOWLING_CAPACITY")
        val state=validated{ScoringEngine.start(number,batting,bowling,players(id,batting),players(id,bowling),rules,b.striker,b.nonStriker,if(number==2)current[0].runs+1 else null)}
        return append(id,p,m,b.eventId,"START",b,state,"IN_PROGRESS")
    }
    @Transactional
    fun record(org:UUID,id:UUID,p:SessionPrincipal,b:RecordDelivery):Receipt {
        val m=lock(org,id,p);retry(id,m,b.eventId,"DELIVERY",b)?.let{return it};checkRevision(m,b.expectedRevision)
        if(m["status"]!="IN_PROGRESS")conflict()
        val current=states(id).lastOrNull()?:conflict()
        val state=validated{ScoringEngine.apply(current,b.delivery)}
        val status=if(!state.complete)"IN_PROGRESS" else if(state.number==1)"INNINGS_BREAK" else "AWAITING_RESULT_APPROVAL"
        return append(id,p,m,b.eventId,"DELIVERY",b,state,status)
    }
    @Transactional
    fun undo(org:UUID,id:UUID,p:SessionPrincipal,b:UndoDelivery):Receipt {
        val m=lock(org,id,p);retry(id,m,b.eventId,"UNDO",b)?.let{return it};checkRevision(m,b.expectedRevision)
        if(m["status"] !in setOf("IN_PROGRESS","INNINGS_BREAK","AWAITING_RESULT_APPROVAL")) conflict()
        if(b.reason.isBlank() || b.reason.length>500)fail(HttpStatus.BAD_REQUEST,"UNDO_REASON_REQUIRED")
        val current=states(id).lastOrNull()?:conflict()
        val row=db.queryForList("SELECT e.event_id,e.revision FROM scoring_events e WHERE e.match_id=? AND e.innings_number=? AND e.kind='DELIVERY' AND NOT EXISTS(SELECT 1 FROM scoring_events u WHERE u.match_id=e.match_id AND u.reverses_event_id=e.event_id) ORDER BY e.revision DESC LIMIT 1",id,current.number).firstOrNull()?:conflict()
        val before=db.query("SELECT state_after::text FROM scoring_events WHERE match_id=? AND innings_number=? AND revision<? ORDER BY revision DESC LIMIT 1",
            {rs,_->json.readValue(rs.getString(1),InningsState::class.java)},id,current.number,(row["revision"] as Number).toLong()).firstOrNull()?:conflict()
        return append(id,p,m,b.eventId,"UNDO",b,before,"IN_PROGRESS",row["event_id"] as UUID,b.reason)
    }
    @Transactional
    fun approve(org:UUID,id:UUID,p:SessionPrincipal,b:ApproveResult):Receipt {
        val m=lock(org,id,p,true);retry(id,m,b.eventId,"APPROVE",b)?.let{return it};checkRevision(m,b.expectedRevision)
        if(m["status"]!="AWAITING_RESULT_APPROVAL")conflict()
        val list=states(id);if(list.size!=2 || list.any{!it.complete})conflict()
        val r=result(list[0],list[1])
        db.update("INSERT INTO match_results(match_id,outcome,winner_team_id,margin,margin_unit,approved_by) VALUES (?,?,?,?,?,?)",id,r.outcome,r.winnerTeamId,r.margin,r.marginUnit,p.userId)
        return append(id,p,m,b.eventId,"APPROVE",b,list[1],"COMPLETED")
    }
}
