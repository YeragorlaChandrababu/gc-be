package com.gullycricket.platform

import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.ResponseEntity
import org.springframework.web.ErrorResponse
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.server.ResponseStatusException
import org.springframework.security.access.AccessDeniedException

private val messages = mapOf(
    "SYNC_CONFLICT" to "Scoring authorization or the match revision changed. Review pending deliveries.",
    "SCORING_STATE_CONFLICT" to "The match changed. Check the scorecard before retrying.",
    "SCORING_PERMISSION_REQUIRED" to "Check your scorer assignment and sign-in session.",
    "MATCH_NOT_FOUND" to "This match is unavailable. Check your organization membership.",
    "INVALID_BATCH" to "The delivery batch is invalid. Review the scoring journal.",
    "HANDOVER_REASON_REQUIRED" to "Enter a reason for changing the scoring device (up to 500 characters).",
    "INSUFFICIENT_BOWLING_CAPACITY" to "Adjust the bowler limit or lineup to cover all overs.",
    "INVALID_CREDENTIALS" to "Check your username or email and password. Verify your email before signing in.",
    "INVALID_SESSION" to "Your session expired. Sign in again.",
    "INVALID_TOKEN" to "This code is invalid or expired. Request a new one.",
    "RATE_LIMITED" to "Too many attempts. Wait a few minutes and try again.",
    "INVALID_CURRENT_PASSWORD" to "Check your current password and try again.",
    "INVALID_IMAGE" to "Choose a supported image and try again.",
    "INVALID_REQUEST" to "Check the details and try again.",
    "INVALID_TOURNAMENT_REQUEST" to "Check the tournament details and try again.",
    "INVALID_STATISTICS_FILTER" to "Check your statistics filters.",
    "RESOURCE_NOT_FOUND" to "This item is no longer available. Refresh the list.",
    "TOURNAMENT_RESOURCE_NOT_FOUND" to "This tournament item is unavailable. Refresh the tournament.",
    "INSUFFICIENT_PERMISSION" to "You do not have permission for this action.",
    "TOURNAMENT_PERMISSION_REQUIRED" to "You need tournament management permission for this action.",
    "STATE_CONFLICT" to "This action conflicts with the current state. Refresh and review the details.",
    "AWARD_STATE_CONFLICT" to "Refresh the awards and check the current selection.",
    "TOURNAMENT_STATE_CONFLICT" to "Refresh the tournament and check its current status.",
    "PAYLOAD_TOO_LARGE" to "The upload is too large. Choose a smaller file.",
    "UNSUPPORTED_FORMAT" to "This format is unsupported.",
    "SERVER_ERROR" to "The server could not complete the request. Try again later.",
    "REQUEST_FAILED" to "The request could not be completed."
)

fun apiProblem(status: Int, reason: String?, response: HttpServletResponse): Map<String, String> {
    val code = reason?.takeIf { messages.containsKey(it) } ?: when(status) {
        400, 422 -> "INVALID_REQUEST"
        401 -> "INVALID_SESSION"
        403 -> "INSUFFICIENT_PERMISSION"
        404 -> "RESOURCE_NOT_FOUND"
        409 -> "STATE_CONFLICT"
        413 -> "PAYLOAD_TOO_LARGE"
        415 -> "UNSUPPORTED_FORMAT"
        429 -> "RATE_LIMITED"
        in 500..599 -> "SERVER_ERROR"
        else -> "REQUEST_FAILED"
    }
    response.setHeader("X-Error-Code", code)
    return mapOf("code" to code, "message" to messages.getValue(code),
        "requestId" to response.getHeader("X-Request-ID").orEmpty())
}

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(Exception::class)
    fun handle(error: Exception, response: HttpServletResponse): ResponseEntity<Map<String, String>> {
        val status = when (error) {
            is ErrorResponse -> error.statusCode.value()
            is AccessDeniedException -> 403
            is org.springframework.http.converter.HttpMessageNotReadableException,
            is org.springframework.beans.TypeMismatchException,
            is jakarta.validation.ConstraintViolationException -> 400
            else -> 500
        }
        if (status >= 500) org.slf4j.LoggerFactory.getLogger(ApiErrors::class.java)
            .error("Request {} failed with {}", response.getHeader("X-Request-ID"), error.javaClass.simpleName)
        val builder = ResponseEntity.status(status)
        if (error is ErrorResponse) builder.headers(error.headers)
        return builder.body(apiProblem(status, (error as? ResponseStatusException)?.reason, response))
    }
}
