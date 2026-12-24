package org.stuvvion.einvoicing.access

import kotlinx.coroutines.reactor.mono
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import org.stuvvion.einvoicing.document.application.port.output.AccessLevel
import org.stuvvion.einvoicing.document.application.port.output.EntitlementsPort
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.shared.UpstreamUnavailableException
import reactor.core.publisher.Mono

/**
 * La cuenta de STUVVION es única para todos los productos: tener sesión no implica haber contratado facturación.
 * Sin el producto no se puede usar ningún recurso de la API (402). Con la suscripción suspendida o cancelada solo se consulta
 * (y se puede recuperar la contraseña de la propia firma). Corre después de la cadena de seguridad.
 */
@Component
class PlanAccessFilter(private val entitlements: EntitlementsPort) : WebFilter {
    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val path = exchange.request.path.pathWithinApplication().value()
        if (!gated(path)) return chain.filter(exchange)
        // thenReturn evita que un Mono<Void> vacío dispare el switchIfEmpty y ejecute la cadena dos veces.
        return exchange.getPrincipal<java.security.Principal>()
            .flatMap { p -> mono { (p as? JwtAuthenticationToken)?.let { denial(exchange.request.method, path, it.token) } } }
            .flatMap { d -> reject(exchange, d.first, d.second, d.third).thenReturn(true) }
            .switchIfEmpty(Mono.defer { chain.filter(exchange).thenReturn(false) })
            .then()
    }

    private fun gated(path: String) = path.startsWith("/api/v1/") && !path.startsWith("/api/v1/auth/") && path != "/api/v1/access"

    /** Null = puede pasar. */
    private suspend fun denial(method: HttpMethod, path: String, jwt: Jwt): Triple<HttpStatus, String, String>? {
        // Sin organización no hay plan que consultar: el controlador lo rechaza con su propio 403.
        val org = runCatching { Authz.actor(jwt).organizationId }.getOrNull() ?: return null
        val access = try {
            entitlements.access(org)
        } catch (e: UpstreamUnavailableException) {
            return Triple(HttpStatus.SERVICE_UNAVAILABLE, e.code, e.message ?: "no se pudo verificar el plan")
        }
        val reading = method == HttpMethod.GET || method == HttpMethod.HEAD || path.endsWith("/certificate/password-challenge") ||
            path.endsWith("/certificate/password-reveal")
        return when {
            access.level == AccessLevel.FULL || (access.level == AccessLevel.READ_ONLY && reading) -> null
            else -> Triple(HttpStatus.PAYMENT_REQUIRED, "entitlement_denied", access.reason ?: "su plan no incluye facturación electrónica")
        }
    }

    private fun reject(exchange: ServerWebExchange, status: HttpStatus, code: String, detail: String): Mono<Void> {
        val res = exchange.response
        res.statusCode = status
        res.headers.contentType = MediaType.APPLICATION_PROBLEM_JSON
        val safe = detail.replace("\\", "").replace("\"", "'")
        val body = """{"status":${status.value()},"title":"${status.reasonPhrase}","detail":"$safe","code":"$code"}"""
        return res.writeWith(Mono.just(res.bufferFactory().wrap(body.toByteArray())))
    }
}
