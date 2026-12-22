package org.stuvvion.einvoicing.observability.adapter.input

import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.security.core.context.ReactiveSecurityContextHolder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.stereotype.Component
import org.springframework.web.reactive.HandlerMapping
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import org.springframework.web.util.pattern.PathPattern
import org.stuvvion.einvoicing.observability.application.RequestLogBuffer
import org.stuvvion.einvoicing.observability.domain.RequestLog
import org.stuvvion.einvoicing.shared.ERROR_CODE_ATTRIBUTE
import reactor.core.publisher.Mono
import java.time.Clock
import java.util.Optional
import java.util.UUID

/**
 * Registra las peticiones de cada organización y devuelve `X-Request-Id`. Va después de la seguridad, que es quien identifica a la
 * organización: un 401 no pertenece a ninguna. Consultar la propia observabilidad no cuenta como tráfico.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
class RequestLogFilter(private val buffer: RequestLogBuffer, private val clock: Clock) : WebFilter {

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val path = exchange.request.path.value()
        if (!path.startsWith("/api/") || path.startsWith("/api/v1/observability")) return chain.filter(exchange)
        return ReactiveSecurityContextHolder.getContext()
            .map { Optional.ofNullable(organization(it.authentication as? JwtAuthenticationToken)) }.defaultIfEmpty(Optional.empty())
            .flatMap { org -> if (org.isEmpty) chain.filter(exchange) else recorded(exchange, chain, org.get()) }
    }

    private fun organization(auth: JwtAuthenticationToken?): UUID? =
        auth?.token?.getClaimAsString("org_id")?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private fun recorded(exchange: ServerWebExchange, chain: WebFilterChain, org: UUID): Mono<Void> {
        val requestId = UUID.randomUUID()
        val start = System.nanoTime()
        exchange.response.headers.set("X-Request-Id", requestId.toString())
        var failure: Throwable? = null
        return chain.filter(exchange).doOnError { failure = it }.doFinally {
            runCatching { buffer.record(entry(exchange, org, requestId, start, failure)) }
        }
    }

    private fun entry(ex: ServerWebExchange, org: UUID, requestId: UUID, start: Long, failure: Throwable?) = RequestLog(
        org, requestId, ex.request.method.name().take(8),
        (ex.getAttribute<PathPattern>(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)?.patternString ?: "(sin ruta)").take(200),
        when (failure) {
            null -> ex.response.statusCode?.value() ?: 200
            is org.springframework.web.ErrorResponse -> failure.statusCode.value()
            else -> 500
        },
        ((System.nanoTime() - start) / 1_000_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        (ex.getAttribute<String>(ERROR_CODE_ATTRIBUTE) ?: failure?.javaClass?.simpleName)?.take(80),
        ex.request.headers.getFirst("User-Agent")?.replace("\u0000", "")?.take(255), clock.instant(),
    )
}
