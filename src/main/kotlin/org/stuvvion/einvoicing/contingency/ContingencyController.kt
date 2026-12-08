package org.stuvvion.einvoicing.contingency

import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.springframework.http.HttpStatus
import org.stuvvion.einvoicing.document.application.port.input.RetryDocumentUseCase
import org.stuvvion.einvoicing.shared.Authz
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class ContingencyStatusResponse(
    val mode: SriMode,
    val sriUnavailableSince: Instant?,
    val consecutiveFailures: Int,
    val pendingDocuments: Long,
    val pendingByState: Map<String, Long>,
    val oldestPendingAgeSeconds: Long?,
    val maxHoursToAuthorize: Int,
    val note: String,
)

@RestController
@RequestMapping("/api/v1")
class ContingencyController(
    private val monitor: ContingencyMonitor,
    private val repo: ContingencyRepository,
    private val retry: RetryDocumentUseCase,
    private val clock: Clock,
) {
    @GetMapping("/contingency/status")
    suspend fun status(@AuthenticationPrincipal jwt: Jwt): ContingencyStatusResponse {
        val org = Authz.actor(jwt).organizationId
        val s = repo.stats(org)
        return ContingencyStatusResponse(
            monitor.mode(), monitor.since(), monitor.consecutiveFailures(), s.pending, s.byState,
            s.oldestCreatedAt?.let { Duration.between(it, Instant.now(clock)).seconds }, 24,
            "Los comprobantes emitidos mientras el SRI no responde conservan su fecha real, quedan firmados y en cola y se transmiten al restablecerse el servicio. No se reemite ni se cambia la clave de acceso.",
        )
    }

    @PostMapping("/invoices/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    suspend fun retry(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) {
        retry.retry(Authz.actor(jwt).toContext(), id)
    }
}
