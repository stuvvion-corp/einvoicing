package org.stuvvion.einvoicing.document.adapter.input.web

import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.bind.support.WebExchangeBindException
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.server.ServerWebExchange
import org.stuvvion.einvoicing.shared.*

/** Errores como problem+json. Nunca se devuelven trazas, XML, claves ni mensajes internos de SRI/BD. */
@RestControllerAdvice
class ErrorHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(EinvoicingException::class)
    fun business(e: EinvoicingException, exchange: ServerWebExchange): ProblemDetail {
        exchange.attributes[ERROR_CODE_ATTRIBUTE] = e.code
        val status = when (e) {
            is NotFoundException -> HttpStatus.NOT_FOUND
            is ValidationException -> HttpStatus.UNPROCESSABLE_ENTITY
            is ConflictException -> HttpStatus.CONFLICT
            is ForbiddenException -> HttpStatus.FORBIDDEN
            is EntitlementDeniedException -> HttpStatus.PAYMENT_REQUIRED
            is UpstreamUnavailableException -> HttpStatus.SERVICE_UNAVAILABLE
            is TooManyRequestsException -> HttpStatus.TOO_MANY_REQUESTS
        }
        return ProblemDetail.forStatusAndDetail(status, e.message ?: status.reasonPhrase).apply { setProperty("code", e.code) }
    }

    @ExceptionHandler(WebExchangeBindException::class)
    fun binding(e: WebExchangeBindException, exchange: ServerWebExchange): ProblemDetail {
        exchange.attributes[ERROR_CODE_ATTRIBUTE] = "validation_failed"
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, "solicitud inválida").apply {
            setProperty("code", "validation_failed")
            setProperty("errors", e.fieldErrors.map { "${it.field}: ${it.defaultMessage}" })
        }
    }

    /** Rutas o métodos inexistentes (p. ej. GET /) conservan su 404/405 en vez de convertirse en 500. */
    @ExceptionHandler(ResponseStatusException::class)
    fun status(e: ResponseStatusException, exchange: ServerWebExchange): ProblemDetail {
        exchange.attributes[ERROR_CODE_ATTRIBUTE] = "http_${e.statusCode.value()}"
        return ProblemDetail.forStatus(e.statusCode).apply { setProperty("code", "http_${e.statusCode.value()}") }
    }

    @ExceptionHandler(Exception::class)
    fun unexpected(e: Exception, exchange: ServerWebExchange): ProblemDetail {
        exchange.attributes[ERROR_CODE_ATTRIBUTE] = e.javaClass.simpleName
        log.error("error no controlado: {}", e.javaClass.name) // sin mensaje ni traza completa: puede contener datos fiscales
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "error interno").apply { setProperty("code", "internal") }
    }
}
