package org.stuvvion.einvoicing.sri.received.adapter.input

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.sri.received.application.SriReceivedCredentialService
import java.time.Instant
import java.util.UUID

data class SriCredentialChallengeRequest(val issuerId: UUID)
data class SriCredentialChallengeResponse(val challenge: String, val expiresAt: Instant)
data class SriCredentialSubmission(
    @field:NotBlank val challenge: String,
    @field:Size(max = 20) val additionalId: String = "",
    @field:NotBlank @field:Size(max = 256) val password: String,
)
data class SriCredentialStatusResponse(
    val configured: Boolean,
    val status: String?,
    val credentialVersion: Long?,
    val lastAuthenticatedAt: Instant?,
    val updatedAt: Instant?,
)

@RestController
@RequestMapping("/api/v1/sri/received-documents/credentials")
class SriReceivedCredentialsController(
    private val credentials: SriReceivedCredentialService,
) {
    /** Solo OWNER puede iniciar/reemplazar credenciales del portal SRI. La clave nunca pasa por el JavaScript de la app. */
    @PostMapping("/challenges")
    suspend fun challenge(
        @AuthenticationPrincipal jwt: Jwt,
        @Valid @RequestBody body: SriCredentialChallengeRequest,
    ): SriCredentialChallengeResponse {
        val actor = Authz.actor(jwt)
        Authz.requireOwner(actor)
        val issued = credentials.createChallenge(actor.organizationId, body.issuerId, actor.actorId)
        return SriCredentialChallengeResponse(issued.first, issued.second)
    }

    /**
     * Endpoint sin Bearer: acepta únicamente el challenge aleatorio, de un uso y de vida corta emitido al OWNER.
     * La extensión envía aquí las credenciales directamente; no las devuelve a la página web.
     */
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun submit(@Valid @RequestBody body: SriCredentialSubmission) {
        credentials.save(body.challenge, body.additionalId, body.password)
    }

    @GetMapping
    suspend fun status(
        @AuthenticationPrincipal jwt: Jwt,
        @RequestParam issuerId: UUID,
    ): SriCredentialStatusResponse {
        val actor = Authz.actor(jwt)
        val s = credentials.status(actor.organizationId, issuerId)
        return SriCredentialStatusResponse(s != null, s?.status, s?.version, s?.lastAuthenticatedAt, s?.updatedAt)
    }
}
