package com.gullycricket.cricket

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.gullycricket.competition.*
import com.gullycricket.identity.SessionPrincipal
import com.gullycricket.tournament.TournamentInput
import com.gullycricket.tournament.TournamentService
import jakarta.validation.Validator
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

data class ClubChange(val commandId:UUID,val kind:String,val body:JsonNode,
    val target:UUID?=null,val team:UUID?=null,val before:JsonNode?=null)

@RestController
class ClubSync(private val db:JdbcTemplate,private val cricket:CricketService,
    private val matches:MatchService,private val tournaments:TournamentService,
    private val json:ObjectMapper,private val validator:Validator) {
    private fun conflict():Nothing=throw ResponseStatusException(HttpStatus.CONFLICT,"STATE_CONFLICT")
    private fun invalid():Nothing=throw ResponseStatusException(HttpStatus.BAD_REQUEST,"INVALID_REQUEST")
    private fun <T:Any> decode(value:JsonNode,type:Class<T>):T {
        if(!value.isObject)invalid()
        val item=try{json.treeToValue(value,type)}catch(_:com.fasterxml.jackson.core.JsonProcessingException){invalid()}
        if(validator.validate(item).isNotEmpty())invalid()
        return item
    }

    @Transactional
    @PostMapping("/api/v1/organizations/{org}/changes")
    fun applyChange(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody c:ClubChange):Created {
        if(db.queryForList("SELECT id FROM organizations WHERE id=? FOR UPDATE",org).isEmpty())invalid()
        if(db.queryForList("SELECT 1 FROM organization_memberships WHERE organization_id=? AND user_id=? AND role IN ('ADMIN','OWNER')",org,p.userId).isEmpty())
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        val hash=java.security.MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(c))
        db.queryForList("SELECT fingerprint,result_id FROM club_change_receipts WHERE organization_id=? AND user_id=? AND command_id=?",org,p.userId,c.commandId).singleOrNull()?.let{
            if(!(it["fingerprint"] as ByteArray).contentEquals(hash))conflict()
            return Created(it["result_id"] as UUID)
        }
        val id=c.target
        if(id!=null){
            val fields=when(c.kind){
                "players"->"display_name,batting_style,bowling_style,playing_role"
                "teams"->"name,description"
                "venues"->"name,address,surface"
                else->invalid()
            }
            val prior=c.before?:invalid()
            val actual=db.queryForList("SELECT $fields FROM ${c.kind} WHERE organization_id=? AND id=? FOR UPDATE",org,id).singleOrNull()?:conflict()
            if(actual.any{(key,value)->prior[key]?.asText()!=value.toString()})conflict()
        }
        val result=when(c.kind){
            "players"->decode(c.body,PlayerInput::class.java).let{if(id==null)cricket.createPlayer(org,p,it) else {cricket.updatePlayer(org,id,p,it);Created(id)}}
            "teams"->decode(c.body,TeamInput::class.java).let{if(id==null)cricket.createTeam(org,p,it) else {cricket.updateTeam(org,id,p,it);Created(id)}}
            "venues"->decode(c.body,VenueInput::class.java).let{if(id==null)cricket.createVenue(org,p,it) else {cricket.updateVenue(org,id,p,it);Created(id)}}
            "roster"->cricket.addRoster(org,c.team?:invalid(),p,decode(c.body,RosterInput::class.java))
            "squads"->matches.createSquad(org,c.team?:invalid(),p,decode(c.body,SquadInput::class.java))
            "matches"->matches.schedule(org,p,decode(c.body,MatchInput::class.java))
            "tournaments"->tournaments.create(org,p,decode(c.body,TournamentInput::class.java))
            else->invalid()
        }
        db.update("INSERT INTO club_change_receipts(organization_id,user_id,command_id,fingerprint,result_id) VALUES(?,?,?,?,?)",org,p.userId,c.commandId,hash,result.id)
        return result
    }
}
