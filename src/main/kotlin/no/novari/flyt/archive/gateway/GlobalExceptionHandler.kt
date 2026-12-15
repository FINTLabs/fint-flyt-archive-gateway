package no.novari.flyt.archive.gateway

import io.github.oshai.kotlinlogging.KotlinLogging
import no.novari.flyt.archive.gateway.resource.sak.InvalidArchiveInstanceIdException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.AuthenticationException
import org.springframework.security.oauth2.core.OAuth2AuthorizationException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.client.RestClientException
import org.springframework.web.context.request.WebRequest
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler
import java.net.http.HttpTimeoutException

/**
 * Spring MVC's own exceptions get their status from the base class, such as 400, 404, 405 with `Allow` and 415.
 * A failing call to FINT gives 502, or 504 on timeout. Every response is a ProblemDetail, and the message of an
 * unexpected exception is never sent to the client.
 */
@RestControllerAdvice
class GlobalExceptionHandler : ResponseEntityExceptionHandler() {
    private val log = KotlinLogging.logger {}

    override fun handleExceptionInternal(
        ex: Exception,
        body: Any?,
        headers: HttpHeaders,
        statusCode: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        // The base class answers some failures in the service itself with 5xx without logging them.
        if (statusCode.is5xxServerError) {
            log.error(ex) { "Request failed with status=$statusCode" }
        }
        return super.handleExceptionInternal(ex, body, headers, statusCode, request)
    }

    @ExceptionHandler(InvalidArchiveInstanceIdException::class)
    fun handleInvalidArchiveInstanceId(ex: InvalidArchiveInstanceIdException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.message)

    // FINT answered with an error, an unreadable or empty body, or could not be reached. Also the token from FINT.
    @ExceptionHandler(RestClientException::class, OAuth2AuthorizationException::class)
    fun handleFintFailure(ex: RuntimeException): ProblemDetail =
        // Anywhere in the chain: a token timeout is wrapped in an OAuth2AuthorizationException.
        if (generateSequence<Throwable>(ex) { it.cause }.any { it is HttpTimeoutException }) {
            log.error(ex) { "FINT did not answer in time" }
            ProblemDetail.forStatusAndDetail(HttpStatus.GATEWAY_TIMEOUT, "FINT did not answer in time")
        } else {
            log.error(ex) { "FINT request failed" }
            ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "FINT request failed")
        }

    // Let Spring Security answer.
    @ExceptionHandler(AccessDeniedException::class, AuthenticationException::class)
    fun rethrowSecurityException(ex: RuntimeException): Nothing = throw ex

    @ExceptionHandler(Exception::class)
    fun handleUnexpected(ex: Exception): ProblemDetail {
        log.error(ex) { "Unhandled exception" }
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred")
    }
}
