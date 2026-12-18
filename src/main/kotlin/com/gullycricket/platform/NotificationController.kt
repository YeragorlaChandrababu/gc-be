package com.gullycricket.platform

import com.gullycricket.identity.SessionPrincipal
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.util.UUID

@RestController
@RequestMapping("/api/v1/users/me")
class NotificationController(private val s:NotificationService) {
    @GetMapping("/notification-preferences")
    fun preferences(@AuthenticationPrincipal p:SessionPrincipal)=s.preferences(p)
    @PutMapping("/notification-preferences")
    fun preferences(@AuthenticationPrincipal p:SessionPrincipal,@RequestBody b:NotificationPreferences)=s.setPreferences(p,b)
    @GetMapping("/notifications")
    fun inbox(@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int,@RequestParam(defaultValue="false") unreadOnly:Boolean)=s.inbox(p,limit,offset,unreadOnly)
    @PostMapping("/notifications/{id}/read") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun read(@AuthenticationPrincipal p:SessionPrincipal,@PathVariable id:UUID)=s.read(p,id)
    @PostMapping("/notifications/read-all") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun readAll(@AuthenticationPrincipal p:SessionPrincipal)=s.readAll(p)
    @GetMapping("/followed-matches")
    fun follows(@AuthenticationPrincipal p:SessionPrincipal,@RequestParam(defaultValue="50") limit:Int,@RequestParam(defaultValue="0") offset:Int)=s.follows(p,limit,offset)
    @PutMapping("/followed-matches/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun follow(@AuthenticationPrincipal p:SessionPrincipal,@PathVariable id:UUID)=s.follow(p,id)
    @DeleteMapping("/followed-matches/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unfollow(@AuthenticationPrincipal p:SessionPrincipal,@PathVariable id:UUID)=s.unfollow(p,id)
}
