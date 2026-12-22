package com.gullycricket.platform

import com.gullycricket.identity.SessionPrincipal
import com.gullycricket.identity.AuthRateLimiter
import org.springframework.http.*
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

enum class PhotoResource(val table:String,val column:String) { PLAYER("players","player_id"),TEAM("teams","team_id"),VENUE("venues","venue_id") }
data class PortraitChange(val account:UUID,val commandId:UUID,val expectedRevision:Long,val remove:Boolean,val image:String?=null)
data class PortraitReceipt(val id:UUID,val revision:Long)
data class PhotoInfo(val width:Int,val height:Int)
@Service
class MediaService(private val db:JdbcTemplate) {
    private fun missing():Nothing=throw ResponseStatusException(HttpStatus.NOT_FOUND)
    private fun authorize(org:UUID,id:UUID,type:PhotoResource,p:SessionPrincipal,write:Boolean) {
        if(write && db.query("SELECT id FROM organizations WHERE id=? FOR UPDATE",{rs,_->rs.getObject(1)},org).isEmpty())missing()
        val role=db.query("SELECT role FROM organization_memberships WHERE organization_id=? AND user_id=?",{rs,_->rs.getString(1)},org,p.userId).firstOrNull()?:missing()
        if(db.query("SELECT id FROM "+type.table+" WHERE organization_id=? AND id=?",{rs,_->rs.getObject(1)},org,id).isEmpty())missing()
        if(write && role=="MEMBER") {
            val own=type==PhotoResource.PLAYER && db.query("SELECT id FROM players WHERE organization_id=? AND id=? AND user_id=?",{rs,_->rs.getObject(1)},org,id,p.userId).isNotEmpty()
            if(!own)throw ResponseStatusException(HttpStatus.FORBIDDEN)
        }
    }
    private fun save(org:UUID?,id:UUID,column:String,p:SessionPrincipal,photo:NormalizedPhoto):PhotoInfo {
        db.update("INSERT INTO resource_photos(id,organization_id,$column,image,width,height,uploaded_by) VALUES (?,?,?,?,?,?,?) ON CONFLICT($column) DO UPDATE SET image=excluded.image,width=excluded.width,height=excluded.height,uploaded_by=excluded.uploaded_by,updated_at=now()",
            UUID.randomUUID(),org,id,photo.bytes,photo.width,photo.height,p.userId)
        audit(p,id,"PHOTO_UPDATED")
        return PhotoInfo(photo.width,photo.height)
    }
    private fun audit(p:SessionPrincipal,id:UUID,action:String) {
        db.update("INSERT INTO audit_events(id,actor_id,action,resource_type,resource_id) VALUES (?,?,?,'PHOTO_SUBJECT',?)",UUID.randomUUID(),p.userId,action,id)
    }
    @Transactional
    fun put(org:UUID,id:UUID,type:PhotoResource,p:SessionPrincipal,photo:NormalizedPhoto):PhotoInfo {
        authorize(org,id,type,p,true);return save(org,id,type.column,p,photo)
    }
    @Transactional(readOnly=true)
    fun get(org:UUID,id:UUID,type:PhotoResource,p:SessionPrincipal):ByteArray =
        optional(org,id,type,p)?:missing()
    @Transactional(readOnly=true)
    fun optional(org:UUID,id:UUID,type:PhotoResource,p:SessionPrincipal):ByteArray? {
        authorize(org,id,type,p,false)
        return db.query("SELECT image FROM resource_photos WHERE organization_id=? AND "+type.column+"=?",{rs,_->rs.getBytes(1)},org,id).firstOrNull()
    }
    @Transactional
    fun remove(org:UUID,id:UUID,type:PhotoResource,p:SessionPrincipal) {
        authorize(org,id,type,p,true);delete(type.column,id,p)
    }
    private fun bump(p:SessionPrincipal,command:UUID?=null,fingerprint:ByteArray?=null){
        if(db.update("UPDATE users SET portrait_revision=portrait_revision+1,portrait_command=?,portrait_fingerprint=? WHERE id=? AND status='ACTIVE'",command,fingerprint,p.userId)!=1)missing()
    }
    @Transactional
    fun changeOwn(p:SessionPrincipal,b:PortraitChange):PortraitReceipt {
        if(p.userId!=b.account)throw ResponseStatusException(HttpStatus.FORBIDDEN)
        fun conflict():Nothing=throw ResponseStatusException(HttpStatus.CONFLICT,"PORTRAIT_CHANGED")
        fun invalid():Nothing=throw ResponseStatusException(HttpStatus.BAD_REQUEST,"INVALID_IMAGE")
        if(b.remove!=(b.image==null) || (b.image?.length?:0)>1000000)invalid()
        val digest=java.security.MessageDigest.getInstance("SHA-256")
            .digest(("${b.expectedRevision}:${b.remove}:${b.image.orEmpty()}").toByteArray())
        val row=db.queryForList("SELECT portrait_revision,portrait_command,portrait_fingerprint FROM users WHERE id=? AND status='ACTIVE' FOR UPDATE",p.userId).singleOrNull()?:missing()
        val revision=(row["portrait_revision"] as Number).toLong()
        if(row["portrait_command"]==b.commandId){
            if(!digest.contentEquals(row["portrait_fingerprint"] as ByteArray))conflict()
            return PortraitReceipt(p.userId,revision)
        }
        if(revision!=b.expectedRevision)conflict()
        if(b.remove)delete("user_id",p.userId,p)
        else {
            val photo=try{ImageNormalizer.normalize(java.util.Base64.getDecoder().decode(b.image!!))}catch(_:Exception){invalid()}
            save(null,p.userId,"user_id",p,photo)
        }
        bump(p,b.commandId,digest)
        return PortraitReceipt(p.userId,revision+1)
    }
    @Transactional
    fun putOwn(p:SessionPrincipal,photo:NormalizedPhoto):PhotoInfo {
        bump(p)
        return save(null,p.userId,"user_id",p,photo)
    }
    fun getOwn(p:SessionPrincipal)=read("user_id",p.userId)
    @Transactional
    fun removeOwn(p:SessionPrincipal){bump(p);delete("user_id",p.userId,p)}
    private fun read(column:String,id:UUID):ByteArray=db.query("SELECT image FROM resource_photos WHERE $column=?",{rs,_->rs.getBytes(1)},id).firstOrNull()?:missing()
    private fun delete(column:String,id:UUID,p:SessionPrincipal) {
        if(db.update("DELETE FROM resource_photos WHERE $column=?",id)>0)audit(p,id,"PHOTO_REMOVED")
    }
}
@RestController
@RequestMapping("/api/v1")
class MediaController(private val media:MediaService,private val rate:AuthRateLimiter) {
    @PostMapping("/users/me/photo/changes")
    fun changeOwn(@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:PortraitChange):PortraitReceipt {
        if(!rate.allow(p.userId.toString(),"photo-upload",10))throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
        return media.changeOwn(p,b)
    }
    private fun normalize(file:MultipartFile,p:SessionPrincipal):NormalizedPhoto {
        if(!rate.allow(p.userId.toString(),"photo-upload",10))throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
        if(file.size !in 1L..ImageNormalizer.MAX_UPLOAD.toLong())throw ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE)
        return try{ImageNormalizer.normalize(file.bytes)}catch(_:Exception){throw ResponseStatusException(HttpStatus.BAD_REQUEST,"INVALID_IMAGE")}
    }
    // Read at most one byte beyond the limit, including for chunked requests.
    private fun raw(input:java.io.InputStream,p:SessionPrincipal):NormalizedPhoto {
        if(!rate.allow(p.userId.toString(),"photo-upload",10))throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
        val data=input.readNBytes(ImageNormalizer.MAX_UPLOAD+1)
        if(data.size>ImageNormalizer.MAX_UPLOAD)throw ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE)
        return try{ImageNormalizer.normalize(data)}catch(_:Exception){throw ResponseStatusException(HttpStatus.BAD_REQUEST,"INVALID_IMAGE")}
    }
    @PutMapping("/users/me/photo",consumes=[MediaType.IMAGE_JPEG_VALUE,MediaType.IMAGE_PNG_VALUE])
    fun ownImage(@AuthenticationPrincipal p:SessionPrincipal,input:java.io.InputStream):ResponseEntity<ByteArray> {
        val normalized=raw(input,p)
        media.putOwn(p,normalized)
        return response(normalized.bytes)
    }
    @PutMapping("/organizations/{org}/photos/{type}/{id}",consumes=[MediaType.IMAGE_JPEG_VALUE,MediaType.IMAGE_PNG_VALUE])
    fun resourceImage(@PathVariable org:UUID,@PathVariable type:PhotoResource,@PathVariable id:UUID,
                      @AuthenticationPrincipal p:SessionPrincipal,input:java.io.InputStream):ResponseEntity<ByteArray> {
        val normalized=raw(input,p)
        media.put(org,id,type,p,normalized)
        return response(normalized.bytes)
    }
    private fun response(bytes:ByteArray):ResponseEntity<ByteArray> = ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
        .header("Cache-Control","private, no-store").header("X-Content-Type-Options","nosniff").body(bytes)
    @PutMapping("/users/me/photo",consumes=[MediaType.MULTIPART_FORM_DATA_VALUE])
    fun ownPut(@AuthenticationPrincipal p:SessionPrincipal,@RequestPart("file") file:MultipartFile)=media.putOwn(p,normalize(file,p))
    @GetMapping("/users/me/photo")
    fun ownGet(@AuthenticationPrincipal p:SessionPrincipal)=response(media.getOwn(p))
    @DeleteMapping("/users/me/photo") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun ownDelete(@AuthenticationPrincipal p:SessionPrincipal)=media.removeOwn(p)
    @PutMapping("/organizations/{org}/photos/{type}/{id}",consumes=[MediaType.MULTIPART_FORM_DATA_VALUE])
    fun put(@PathVariable org:UUID,@PathVariable type:PhotoResource,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,@RequestPart("file") file:MultipartFile)=media.put(org,id,type,p,normalize(file,p))
    @GetMapping("/organizations/{org}/venues/{id}/photo")
    fun venuePhoto(@RequestParam(defaultValue="false") preview:Boolean,@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal):ResponseEntity<ByteArray> =
        resourcePhoto(org,id,PhotoResource.VENUE,p,preview)

    @PutMapping("/organizations/{org}/venues/{id}/photo",consumes=[MediaType.IMAGE_JPEG_VALUE,MediaType.IMAGE_PNG_VALUE])
    fun saveVenuePhoto(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal,input:java.io.InputStream)=
        resourceImage(org,PhotoResource.VENUE,id,p,input)

    @DeleteMapping("/organizations/{org}/venues/{id}/photo") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteVenuePhoto(@PathVariable org:UUID,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=
        media.remove(org,id,PhotoResource.VENUE,p)

    // Input has already been normalized and bounded to 1024px on upload.
    private fun thumbnail(data:ByteArray):ByteArray {
        val src=javax.imageio.ImageIO.read(data.inputStream())?:return data
        val ratio=192.0/maxOf(src.width,src.height)
        if(ratio>=1)return data
        val target=java.awt.image.BufferedImage((src.width*ratio).toInt().coerceAtLeast(1),
            (src.height*ratio).toInt().coerceAtLeast(1),java.awt.image.BufferedImage.TYPE_INT_RGB)
        val graphics=target.createGraphics()
        try{
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            graphics.drawImage(src,0,0,target.width,target.height,null)
        }finally{graphics.dispose()}
        val output=java.io.ByteArrayOutputStream()
        check(javax.imageio.ImageIO.write(target,"jpeg",output))
        return output.toByteArray()
    }
    private fun resourcePhoto(org:UUID,id:UUID,type:PhotoResource,p:SessionPrincipal,preview:Boolean):ResponseEntity<ByteArray> =
        media.optional(org,id,type,p)?.let{response(if(preview)thumbnail(it) else it)}
            ?: ResponseEntity.noContent().header("Cache-Control","private, no-store").build()

    @GetMapping("/organizations/{org}/photos/{type}/{id}")
    fun get(@RequestParam(defaultValue="false") preview:Boolean,@PathVariable org:UUID,@PathVariable type:PhotoResource,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=resourcePhoto(org,id,type,p,preview)
    @DeleteMapping("/organizations/{org}/photos/{type}/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun remove(@PathVariable org:UUID,@PathVariable type:PhotoResource,@PathVariable id:UUID,@AuthenticationPrincipal p:SessionPrincipal)=media.remove(org,id,type,p)
}
