package org.stuvvion.einvoicing.sri.received.adapter.input

import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.sri.received.application.SriReceivedSyncRequest
import org.stuvvion.einvoicing.sri.received.application.SriReceivedSyncService
import java.time.LocalDate
import java.util.UUID

data class StartSriReceivedSyncRequest(
    @field:NotNull val issuerId: UUID,
    @field:NotNull val dateFrom: LocalDate,
    @field:NotNull val dateTo: LocalDate,
)

@RestController
@RequestMapping("/api/v1/sri/received-documents")
class SriReceivedSyncController(private val sync: SriReceivedSyncService) {
    /** Encola consulta; la sesión del portal se crea en el worker y queda aislada por ejecución. */
    @PostMapping("/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    suspend fun start(
        @AuthenticationPrincipal jwt: Jwt,
        @Valid @RequestBody body: StartSriReceivedSyncRequest,
    ) = Authz.actor(jwt).let { actor ->
        sync.request(actor.organizationId, actor.id, SriReceivedSyncRequest(body.issuerId, body.dateFrom, body.dateTo))
    }

    @GetMapping("/sync/{id}")
    suspend fun status(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) =
        sync.status(Authz.actor(jwt).organizationId, id)
}
