package org.stuvvion.einvoicing.session.adapter.input

import kotlinx.coroutines.reactor.mono
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.ReactiveSecurityContextHolder
import org.springframework.security.core.context.SecurityContextImpl
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.session.application.AppSession
import org.stuvvion.einvoicing.session.application.SessionService
import reactor.core.publisher.Mono
import java.time.Instant

const val CSRF_HEADER = "X-Stuvfact-Csrf"

/**
 * Autentica por cookie de sesión cuando NO hay `Authorization`. Convierte la sesión (identidad validada por Management) en un
 * principal `Jwt` en memoria con `org_id`, `sub` y `role`, de modo que `Authz.actor(jwt)` funciona igual para clientes API (Bearer) y para la web.
 * No emite ni firma ningún token. Las peticiones que modifican datos exigen la cabecera [CSRF_HEADER] (una cabecera propia no se puede
 * enviar entre orígenes sin preflight CORS, que esta app no concede) además de SameSite en la cookie.
 */
class SessionWebFilter(private val sessions: SessionService, private val props: EinvoicingProperties) : WebFilter {
    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val req = exchange.request
        if (req.headers.getFirst("Authorization") != null) return chain.filter(exchange)
        val cookie = req.cookies.getFirst(props.session.cookieName)?.value ?: return chain.filter(exchange)
        return mono { sessions.resolve(cookie) }.flatMap { s -> authenticate(exchange, chain, s) }.switchIfEmpty(Mono.defer { chain.filter(exchange) })
    }

    private fun authenticate(exchange: ServerWebExchange, chain: WebFilterChain, s: AppSession): Mono<Void> {
        val m = exchange.request.method
        val safe = m == HttpMethod.GET || m == HttpMethod.HEAD
        if (!safe && exchange.request.headers.getFirst(CSRF_HEADER).isNullOrBlank()) {
            exchange.response.statusCode = HttpStatus.FORBIDDEN
            return exchange.response.setComplete()
        }
        val i = s.identity
        val jwt = Jwt.withTokenValue("session").header("alg", "none").subject(i.userId.toString())
            .claim("org_id", i.organizationId.toString()).claim("role", i.role).claim("actor_type", "TENANT_USER")
            .issuedAt(Instant.now()).expiresAt(s.expiresAt).build()
        val auth = JwtAuthenticationToken(jwt, listOf(org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + i.role)))
        return chain.filter(exchange).contextWrite(ReactiveSecurityContextHolder.withSecurityContext(Mono.just(SecurityContextImpl(auth))))
    }
}
