package com.gullycricket.scoring

import com.fasterxml.jackson.databind.ObjectMapper
import com.gullycricket.identity.AuthService
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.web.socket.*
import org.springframework.web.socket.config.annotation.EnableWebSocket
import org.springframework.web.socket.config.annotation.WebSocketConfigurer
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry
import org.springframework.web.socket.handler.TextWebSocketHandler
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Configuration
@EnableWebSocket
class LiveScoreConfiguration(private val handler:LiveScoreHandler,private val publicFeed:PublicScoreFeed):WebSocketConfigurer {
    override fun registerWebSocketHandlers(registry:WebSocketHandlerRegistry) {
        registry.addHandler(handler,"/ws/scores/*/*")
        registry.addHandler(publicFeed,"/ws/public/live","/ws/public/matches/*")
    }
}

@Component
class LiveScoreHandler(private val auth:AuthService,private val scoring:ScoringService,
    private val json:ObjectMapper):TextWebSocketHandler() {
    private data class Connection(val socket:WebSocketSession,val org:UUID,val match:UUID,val token:String,var revision:Long=-1)
    private val connections=ConcurrentHashMap<String,Connection>()
    override fun afterConnectionEstablished(session:WebSocketSession) {
        val parts=session.uri?.path?.trim('/')?.split('/')?:emptyList()
        val header=session.handshakeHeaders.getFirst("Authorization")
        if(parts.size!=4 || header==null || !header.startsWith("Bearer ",ignoreCase=true)) {session.close(CloseStatus.POLICY_VIOLATION);return}
        val ids=try{UUID.fromString(parts[2]) to UUID.fromString(parts[3])}catch(_:IllegalArgumentException){session.close(CloseStatus.POLICY_VIOLATION);return}
        if(connections.size>=1000){session.close(CloseStatus(1013,"Overloaded"));return}
        val c=Connection(ConcurrentWebSocketSessionDecorator(session,5000,256*1024),ids.first,ids.second,header.substring(7))
        // Publish the first authorized snapshot before subsequent revision updates.
        if(send(c,true))connections[session.id]=c
    }
    private fun close(c:Connection,status:CloseStatus) {
        connections.remove(c.socket.id,c)
        try{if(c.socket.isOpen)c.socket.close(status)}catch(_:Exception){}
    }
    private fun send(c:Connection,force:Boolean):Boolean = synchronized(c) {
        try {
            if(!c.socket.isOpen){close(c,CloseStatus.NORMAL);return@synchronized false}
            val principal=auth.authenticate(c.token)
            if(principal==null){close(c,CloseStatus.POLICY_VIOLATION);return@synchronized false}
            val card=scoring.scorecard(c.org,c.match,principal)
            if(force || card.revision>c.revision) {
                c.socket.sendMessage(TextMessage(json.writeValueAsString(mapOf("type" to "scorecard","scorecard" to card))))
                c.revision=card.revision
            }
            true
        } catch(_:org.springframework.web.server.ResponseStatusException) {
            close(c,CloseStatus.POLICY_VIOLATION);false
        } catch(_:Exception) {
            close(c,CloseStatus.SERVER_ERROR);false
        }
    }
    fun publish(match:UUID) {connections.values.filter{it.match==match}.forEach{send(it,false)}}
    // Revalidate access even when no events arrive; catch up after a missed dispatch.
    @Scheduled(fixedDelay=15000)
    fun revalidate(){connections.values.forEach{send(it,false)}}
    override fun handleTextMessage(session:WebSocketSession,message:TextMessage) {
        // Read-only stream; no client commands or scoring over this channel.
        connections[session.id]?.let{close(it,CloseStatus.POLICY_VIOLATION)}
    }
    override fun afterConnectionClosed(session:WebSocketSession,status:CloseStatus){connections.remove(session.id)}
    override fun handleTransportError(session:WebSocketSession,exception:Throwable){connections[session.id]?.let{close(it,CloseStatus.SERVER_ERROR)}}
}

@Component
class ScoreOutboxDispatcher(private val db:JdbcTemplate,private val handler:LiveScoreHandler) {
    @Scheduled(fixedDelay=1000)
    fun dispatch() {
        val rows=db.query("SELECT id,match_id FROM score_outbox WHERE dispatched_at IS NULL ORDER BY created_at,id LIMIT 100",
            {rs,_->rs.getObject("id",UUID::class.java) to rs.getObject("match_id",UUID::class.java)})
        rows.map{it.second}.distinct().forEach(handler::publish)
        rows.forEach{(id,_)->db.update("UPDATE score_outbox SET dispatched_at=now() WHERE id=? AND dispatched_at IS NULL",id)}
    }
    @Scheduled(fixedDelay=3600000)
    fun cleanup(){db.update("DELETE FROM score_outbox WHERE dispatched_at<now()-interval '7 days'")}
}

// Shared, read-only public feed. Never use a member snapshot or send internal outbox IDs.
// One revision query per tick regardless of the number of spectators.
@Component
class PublicScoreFeed(private val db:JdbcTemplate,private val scores:PublicScores,private val json:ObjectMapper):TextWebSocketHandler(){
    private data class Viewer(val socket:WebSocketSession,val match:UUID?,var sent:String?=null)
    private val viewers=ConcurrentHashMap<String,Viewer>()
    override fun afterConnectionEstablished(session:WebSocketSession){
        val path=session.uri?.path.orEmpty()
        val id=if(path=="/ws/public/live")null else {
            val raw=path.removePrefix("/ws/public/matches/")
            val parsed=runCatching{UUID.fromString(raw)}.getOrNull()
            if(parsed==null || !parsed.toString().equals(raw,true)){
                session.close(CloseStatus.POLICY_VIOLATION)
                return
            }
            parsed
        }
        if(viewers.size>=500){session.close(CloseStatus(1013,"Busy"));return}
        session.setTextMessageSizeLimit(512)
        viewers[session.id]=Viewer(ConcurrentWebSocketSessionDecorator(session,3000,128*1024),id)
    }
    private fun drop(s:WebSocketSession,status:CloseStatus){
        viewers.remove(s.id)
        runCatching{s.close(status)}
    }
    override fun afterConnectionClosed(session:WebSocketSession,status:CloseStatus){viewers.remove(session.id)}
    override fun handleTransportError(session:WebSocketSession,exception:Throwable)=drop(session,CloseStatus.SERVER_ERROR)
    override fun handleTextMessage(session:WebSocketSession,message:TextMessage)=drop(session,CloseStatus.POLICY_VIOLATION)

    @Scheduled(fixedDelay=1000)
    fun tick(){
        if(viewers.isEmpty())return
        val audience=viewers.values.toList()
        val ids=audience.mapNotNull{it.match}.distinct()
        val live=audience.filter{it.match==null}
        val revisions=if(ids.isEmpty())emptyMap() else db.query(
            "SELECT id,revision FROM matches WHERE visibility='PUBLIC' AND id IN ("+ids.joinToString(","){"?"}+")",
            {rs,_->rs.getObject(1,UUID::class.java) to rs.getLong(2)},*ids.toTypedArray()).toMap()
        for(viewer in audience){
            val id=viewer.match ?: continue
            val revision=revisions[id]
            if(revision==null){drop(viewer.socket,CloseStatus(4004,"Unavailable"));continue}
            val key=revision.toString()
            // A compact hint lets the client coalesce revisions and fetch only the latest report.
            if(viewer.sent!=key)send(viewer,key,TextMessage("""{"revision":$revision}"""))
        }
        if(live.isEmpty())return
        val key=db.query("""SELECT id,revision,status FROM matches WHERE visibility='PUBLIC'
            AND status IN ('IN_PROGRESS','INNINGS_BREAK','SUSPENDED','AWAITING_RESULT_APPROVAL')
            ORDER BY scheduled_start DESC,id LIMIT 50""",
            {rs,_->rs.getString(1)+":"+rs.getLong(2)+":"+rs.getString(3)}).joinToString(",")
        val changed=live.filter{it.sent!=key}
        if(changed.isNotEmpty()){
            val payload=TextMessage(json.writeValueAsString(scores.list(50,0,"LIVE")))
            changed.forEach{send(it,key,payload)}
        }
    }
    private fun send(viewer:Viewer,key:String,data:TextMessage){
        try{
            viewer.socket.sendMessage(data)
            viewer.sent=key
        }catch(_:Exception){drop(viewer.socket,CloseStatus.SERVER_ERROR)}
    }
}
