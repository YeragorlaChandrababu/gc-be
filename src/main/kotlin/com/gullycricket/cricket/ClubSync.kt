package com.gullycricket.cricket

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.gullycricket.competition.*
import com.gullycricket.identity.SessionPrincipal
import com.gullycricket.platform.MediaService
import com.gullycricket.platform.PhotoResource
import com.gullycricket.platform.ImageNormalizer
import com.gullycricket.identity.AuthRateLimiter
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
    private val media:MediaService,private val rate:AuthRateLimiter,
    private val json:ObjectMapper,private val validator:Validator) {
    private fun conflict():Nothing=throw ResponseStatusException(HttpStatus.CONFLICT,"STATE_CONFLICT")
    private fun invalid():Nothing=throw ResponseStatusException(HttpStatus.BAD_REQUEST,"INVALID_REQUEST")
    private fun <T:Any> decode(value:JsonNode,type:Class<T>):T {
        if(!value.isObject)invalid()
        val item=try{json.treeToValue(value,type)}catch(_:com.fasterxml.jackson.core.JsonProcessingException){invalid()}
        if(validator.validate(item).isNotEmpty())invalid()
        return item
    }

    // Share the receipt and optimistic concurrency checks with the original sync route.
    @Transactional
    @PostMapping("/api/v1/organizations/{org}/directory-edits")
    fun editDirectory(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody c:ClubChange):Created {
        if(c.kind !in setOf("players","teams","venues") || c.target==null || c.before?.isObject!=true)invalid()
        return applyChange(org,p,c)
    }

    @Transactional
    @PostMapping("/api/v1/organizations/{org}/changes")
    fun applyChange(@PathVariable org:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestBody c:ClubChange):Created {
        if(db.queryForList("SELECT id FROM organizations WHERE id=? FOR UPDATE",org).isEmpty())invalid()
        val role=db.queryForList("SELECT role FROM organization_memberships WHERE organization_id=? AND user_id=?",org,p.userId)
            .singleOrNull()?.get("role")?:throw ResponseStatusException(HttpStatus.FORBIDDEN)
        // Team managers, coaches and claimants must pass the same domain checks as online callers.
        val scoped=c.kind in setOf("lineup","claim","withdraw","entry","selection","photo")
        if(!scoped && role !in setOf("ADMIN","OWNER"))
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        val hash=java.security.MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(c))
        db.queryForList("SELECT fingerprint,result_id FROM club_change_receipts WHERE organization_id=? AND user_id=? AND command_id=?",org,p.userId,c.commandId).singleOrNull()?.let{
            if(!(it["fingerprint"] as ByteArray).contentEquals(hash))conflict()
            return Created(it["result_id"] as UUID)
        }
        val id=c.target
        val rosterEdit=c.kind=="jersey" || c.kind=="endRoster"
        val competition=c.kind in setOf("clubEdit","editMatch","reschedule","editTournament","editEntry","removeEntry","review","schedule","generate","advance","finish")
        if(id!=null && !scoped && !rosterEdit && !competition){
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
            "clubEdit"->{
                if(id!=org)invalid()
                val old=db.queryForList("SELECT name,kind,description FROM organizations WHERE id=?",org).single()
                if(old.any{(k,v)->c.before?.get(k)?.asText()!=v.toString()})conflict()
                val b=decode(c.body,OrganizationInput::class.java)
                db.update("UPDATE organizations SET name=?,kind=?,description=? WHERE id=?",b.name.trim(),b.kind.name,b.description.trim(),org)
                db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,'ORGANIZATION_EDITED','ORGANIZATION',?)",UUID.randomUUID(),p.userId,org)
                Created(org)
            }
            "editMatch","reschedule"->{
                val match=id?:invalid()
                val version=c.before?.get("revision")?.takeIf{it.isIntegralNumber}?.asLong()?:invalid()
                if(c.kind=="editMatch")matches.editMatch(org,match,p,version,decode(c.body,MatchInput::class.java))
                else matches.reschedule(org,match,p,version,decode(c.body,com.gullycricket.tournament.FixtureSchedule::class.java))
                Created(match)
            }
            "editTournament","editEntry","removeEntry"->{
                val tournament=id?:invalid()
                if(tournaments.detail(org,tournament,p)["progressVersion"]!=c.before?.get("version")?.asText())conflict()
                if(c.kind=="editTournament")tournaments.edit(org,tournament,p,decode(c.body,TournamentInput::class.java))
                else tournaments.reviseEntry(org,tournament,c.team?:invalid(),p,
                    if(c.kind=="removeEntry")null else decode(c.body,com.gullycricket.tournament.EntryInput::class.java))
                Created(tournament)
            }
            "selection"->{
                val squad=id?:invalid()
                val team=c.team?:invalid()
                val before=c.before?.takeIf{it.isArray}?.map{it.asText()}?:invalid()
                if(matches.squadPlayers(org,team,squad,p).map{it["id"].toString()}.sorted()!=before.sorted())conflict()
                matches.replaceSquad(org,team,squad,p,decode(c.body,SquadPlayers::class.java))
                Created(squad)
            }
            "photo"->{
                val resource=id?:invalid()
                val type=try{PhotoResource.valueOf(c.body.path("type").asText())}catch(_:IllegalArgumentException){invalid()}
                if(!rate.allow(p.userId.toString(),"photo-upload",10))throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
                media.optional(org,resource,type,p)
                val stamp=db.queryForList("SELECT updated_at FROM resource_photos WHERE organization_id=? AND "+type.column+"=? FOR UPDATE",org,resource).singleOrNull()?.get("updated_at")
                if(c.before?.get("version")!=json.valueToTree<JsonNode>(stamp))conflict()
                if(c.body.path("delete").asBoolean(false))media.remove(org,resource,type,p)
                else {
                    val raw=c.body.path("image").asText()
                    if(raw.length !in 1..1200000)invalid()
                    val image=try{ImageNormalizer.normalize(java.util.Base64.getDecoder().decode(raw))}catch(_:Exception){invalid()}
                    media.put(org,resource,type,p,image)
                }
                Created(resource)
            }
            "review","schedule","generate","advance","finish"->{
                val tournament=id?:invalid()
                when(c.kind){
                    "review"->tournaments.review(org,tournament,c.team?:invalid(),p,decode(c.body,com.gullycricket.tournament.EntryReview::class.java))
                    "schedule"->{
                        val fixture=c.team?:invalid()
                        val row=db.queryForList("SELECT current_match_id FROM tournament_fixtures WHERE organization_id=? AND tournament_id=? AND id=?",org,tournament,fixture).singleOrNull()?:conflict()
                        if(c.before?.get("attempt")?.asText()!=row["current_match_id"].toString())conflict()
                        tournaments.schedule(org,tournament,fixture,p,decode(c.body,com.gullycricket.tournament.FixtureSchedule::class.java))
                    }
                    else->{
                        if(tournaments.detail(org,tournament,p)["progressVersion"]!=c.before?.get("version")?.asText())conflict()
                        when(c.kind){
                            "generate"->tournaments.generate(org,tournament,p)
                            "advance"->tournaments.advance(org,tournament,p)
                            else->tournaments.finishLeague(org,tournament,p)
                        }
                    }
                }
                Created(tournament)
            }
            "jersey","endRoster"->{
                val membership=id?:invalid()
                val team=c.team?:invalid()
                val prior=c.before?:invalid()
                val row=db.queryForList("SELECT player_id,jersey_number FROM team_memberships WHERE organization_id=? AND team_id=? AND id=? AND left_at IS NULL FOR UPDATE",org,team,membership).singleOrNull()?:conflict()
                if(prior["player_id"]?.asText()!=row["player_id"].toString() ||
                    prior["jersey_number"]?.asText()!=row["jersey_number"].toString())conflict()
                if(c.kind=="endRoster")cricket.removeRoster(org,team,membership,p)
                else cricket.jersey(org,team,membership,p,decode(c.body,RosterInput::class.java))
                Created(membership)
            }
            "claim"->cricket.claim(org,id?:invalid(),p)
            "withdraw"->{
                val request=id?:invalid()
                cricket.withdraw(org,request,p)
                Created(request)
            }
            "entry"->{
                val tournament=id?:invalid()
                tournaments.register(org,tournament,p,decode(c.body,com.gullycricket.tournament.EntryInput::class.java))
                Created(tournament)
            }
            "lineup"->{
                val match=id?:invalid()
                val team=c.team?:invalid()
                val prior=c.before?.takeIf{it.isArray && it.size()<=31}?:invalid()
                val actual=matches.lineups(org,match,p).filter{it["team_id"]==team}
                val previous=prior.map{row->
                    listOf(row.path("player_id").asText(),row.path("selection").asText(),
                        row.path("captain").asText(),row.path("vice_captain").asText())
                }
                val current=actual.map{row->listOf("player_id","selection","captain","vice_captain").map{row[it].toString()}}
                if(previous.sortedBy{it.first()}!=current.sortedBy{it.first()})conflict()
                matches.lineup(org,match,team,p,decode(c.body,LineupInput::class.java))
                Created(match)
            }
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
