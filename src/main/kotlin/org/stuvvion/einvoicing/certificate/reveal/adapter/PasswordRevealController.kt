package org.stuvvion.einvoicing.certificate.reveal.adapter

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.certificate.reveal.application.ChallengeStore
import org.stuvvion.einvoicing.certificate.reveal.application.CodeMailer
import org.stuvvion.einvoicing.certificate.reveal.application.OwnerEmail
import org.stuvvion.einvoicing.certificate.reveal.application.PasswordRevealService
import org.stuvvion.einvoicing.certificate.reveal.application.PasswordSource
import org.stuvvion.einvoicing.shared.Actor
import org.stuvvion.einvoicing.shared.Authz
import java.time.Clock
import java.util.UUID

data class ChallengeResponse(val sentTo: String, val expiresInMinutes: Long)
data class RevealRequest(@field:jakarta.validation.constraints.Pattern(regexp = "^[0-9]{6}$") val code: String)
data class RevealResponse(val password: String)

@Configuration
class PasswordRevealConfig {
    @Bean
    fun passwordRevealService(store: ChallengeStore, owner: OwnerEmail, mailer: CodeMailer, source: PasswordSource, clock: Clock) =
        PasswordRevealService(store, owner, mailer, source, clock)
}

/** Solo OWNER. Cada paso queda en la auditoría (sin código ni contraseña). */
@RestController
@RequestMapping("/api/v1/issuers/{id}/certificate")
class PasswordRevealController(private val svc: PasswordRevealService, private val audit: AuditLog) {

    @PostMapping("/password-challenge")
    @ResponseStatus(HttpStatus.ACCEPTED)
    suspend fun challenge(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): ChallengeResponse {
        val a = owner(jwt, "certificate.password.challenge")
        return audited(a, "certificate.password.challenge", id) {
            ChallengeResponse(svc.challenge(a.organizationId, id, a.id, jwt.tokenValue), PasswordRevealService.TTL_MINUTES)
        }
    }

    @PostMapping("/password-reveal")
    suspend fun reveal(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @jakarta.validation.Valid @RequestBody b: RevealRequest): ResponseEntity<RevealResponse> {
        val a = owner(jwt, "certificate.password.reveal")
        val password = audited(a, "certificate.password.reveal", id) { svc.reveal(a.organizationId, id, a.id, b.code) }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(RevealResponse(password))
    }

    private suspend fun owner(jwt: Jwt, action: String): Actor {
        val a = Authz.actor(jwt)
        if (!a.isOwner) { audit.record(a, action, null, null, Outcome.DENIED, "rol=${a.role ?: "ninguno"}"); Authz.requireOwner(a) }
        return a
    }

    private suspend fun <T> audited(a: Actor, action: String, issuer: UUID, block: suspend () -> T): T = try {
        block().also { audit.record(a, action, "issuer", issuer.toString(), Outcome.SUCCESS) }
    } catch (e: Exception) {
        audit.record(a, action, "issuer", issuer.toString(), Outcome.FAILURE, e.javaClass.simpleName)
        throw e
    }
}
