package org.stuvvion.einvoicing.session.adapter.input

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpCookie
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ServerWebExchange
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.session.application.SessionService
import org.stuvvion.einvoicing.shared.ForbiddenException
import java.time.Duration
import java.util.UUID

data class SsoExchangeRequest(@field:NotBlank @field:Size(max = 200) val code: String, @field:Size(max = 200) val state: String? = null)
data class SessionResponse(
    val userId: UUID, val email: String, val displayName: String, val role: String, val organizationId: UUID,
    val organizationName: String, val subscriptionStatus: String, val expiresAt: java.time.Instant,
)

/**
 * NO es un login: no hay usuario ni contraseña. El usuario entra desde Management ("Abrir app"), que redirige aquí con `?code=`;
 * la SPA llama a /exchange y Management confirma la identidad. Plan, pagos y usuarios se administran solo en Management.
 */
@RestController
@RequestMapping("/api/v1/auth")
class SessionController(private val sessions: SessionService, private val props: EinvoicingProperties) {
    private fun cookie(v: String, maxAge: Duration) = ResponseCookie.from(props.session.cookieName, v).httpOnly(true)
        .secure(props.session.secureCookie).sameSite("Lax").path("/").maxAge(maxAge).build()

    @PostMapping("/sso/exchange")
    suspend fun exchange(@Valid @RequestBody r: SsoExchangeRequest): ResponseEntity<SessionResponse> {
        val ns = sessions.exchange(r.code, r.state)
        val i = ns.session.identity
        return ResponseEntity.ok().header("Set-Cookie", cookie(ns.cookieValue, Duration.ofHours(props.session.ttlHours)).toString())
            .body(SessionResponse(i.userId, i.email, i.displayName, i.role, i.organizationId, i.organizationName, i.subscriptionStatus, ns.session.expiresAt))
    }

    @GetMapping("/session")
    suspend fun current(exchange: ServerWebExchange): SessionResponse {
        val s = sessions.resolve(exchange.request.cookies.getFirst(props.session.cookieName)?.value) ?: throw ForbiddenException("sin sesión")
        val i = s.identity
        return SessionResponse(i.userId, i.email, i.displayName, i.role, i.organizationId, i.organizationName, i.subscriptionStatus, s.expiresAt)
    }

    @PostMapping("/logout")
    suspend fun logout(exchange: ServerWebExchange): ResponseEntity<Void> {
        if (exchange.request.headers.getFirst(CSRF_HEADER).isNullOrBlank()) throw ForbiddenException("falta cabecera anti-CSRF")
        sessions.logout(exchange.request.cookies.getFirst(props.session.cookieName)?.value)
        return ResponseEntity.noContent().header("Set-Cookie", cookie("", Duration.ZERO).toString()).build()
    }
}
