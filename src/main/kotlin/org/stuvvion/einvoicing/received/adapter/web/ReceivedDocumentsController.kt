package org.stuvvion.einvoicing.received.adapter.web

import org.stuvvion.einvoicing.received.domain.ReceivedDocument
import org.stuvvion.einvoicing.received.domain.ReceivedSyncStatus
import org.stuvvion.einvoicing.received.service.ReceivedSyncService
import kotlinx.coroutines.flow.toList
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@RestController
@RequestMapping("/api/v1/received-documents")
class ReceivedDocumentsController(
    private val syncService: ReceivedSyncService
) {
    private val ecuadorZone = ZoneId.of("America/Guayaquil")

    @PostMapping("/credentials")
    suspend fun configureCredentials(
        @AuthenticationPrincipal jwt: Jwt,
        @RequestBody request: SriCredentialsRequest
    ): ResponseEntity<SriCredentialsResponse> {
        val orgId = jwt.extractOrgId()
        require(request.ruc.matches(Regex("""^\d{13}$"""))) {
            "El RUC debe contener 13 dígitos numéricos"
        }
        require(request.password.isNotBlank()) { "La clave del portal SRI es obligatoria" }

        val saved = syncService.savePortalCredentials(orgId, request.ruc, request.password)
        return ResponseEntity.ok(
            SriCredentialsResponse(
                orgId = saved.orgId,
                ruc = saved.ruc,
                active = saved.active,
                lastSyncAt = saved.lastSyncAt
            )
        )
    }

    @PostMapping("/sync")
    suspend fun triggerSync(
        @AuthenticationPrincipal jwt: Jwt,
        @RequestBody(required = false) request: TriggerSyncRequest?
    ): ResponseEntity<TriggerSyncResponse> {
        val orgId = jwt.extractOrgId()
        val today = LocalDate.now(ecuadorZone)

        val year = request?.year ?: today.year.toString()
        val month = request?.month ?: today.monthValue.toString()
        val day = request?.day ?: "0" // "0" consulta todo el mes en el portal SRI

        val queuedCount = syncService.triggerKeyCollectionForOrg(orgId, year, month, day)
        return ResponseEntity.accepted().body(
            TriggerSyncResponse(
                orgId = orgId,
                year = year,
                month = month,
                day = day,
                newAccessKeysQueued = queuedCount
            )
        )
    }

    @GetMapping
    suspend fun listReceivedDocuments(
        @AuthenticationPrincipal jwt: Jwt,
        @RequestParam(required = false) status: ReceivedSyncStatus?,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "50") size: Int
    ): ResponseEntity<List<ReceivedDocumentSummaryResponse>> {
        val orgId = jwt.extractOrgId()
        val items = syncService.listDocuments(orgId, status, page, size)
            .toList()
            .map { it.toSummaryResponse() }

        return ResponseEntity.ok(items)
    }

    @GetMapping("/{accessKey}/xml", produces = [MediaType.APPLICATION_XML_VALUE])
    suspend fun downloadCleanXml(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable accessKey: String
    ): ResponseEntity<String> {
        val orgId = jwt.extractOrgId()
        val doc = syncService.getDocument(orgId, accessKey)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Comprobante no encontrado")

        val xml = doc.rawXml
            ?: throw ResponseStatusException(
                HttpStatus.CONFLICT,
                "El XML aún no está disponible (estado actual: ${doc.status})"
            )

        return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_XML)
            .body(xml)
    }

    @PostMapping("/{accessKey}/retry")
    suspend fun retryFailedDocument(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable accessKey: String
    ): ResponseEntity<ReceivedDocumentSummaryResponse> {
        val orgId = jwt.extractOrgId()
        val updated = syncService.retryDocument(orgId, accessKey)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Comprobante no encontrado")

        return ResponseEntity.ok(updated.toSummaryResponse())
    }

    private fun Jwt.extractOrgId(): UUID {
        val rawOrgId = getClaimAsString("org_id")
            ?: throw ResponseStatusException(HttpStatus.FORBIDDEN, "Token sin claim org_id")
        return runCatching { UUID.fromString(rawOrgId) }
            .getOrElse { throw ResponseStatusException(HttpStatus.FORBIDDEN, "Claim org_id inválido") }
    }

    private fun ReceivedDocument.toSummaryResponse() = ReceivedDocumentSummaryResponse(
        accessKey = accessKey,
        status = status,
        authorizationNumber = authorizationNumber,
        authorizationDate = authorizationDate,
        issuerRuc = issuerRuc,
        issuerName = issuerName,
        docCode = docCode,
        totalAmount = totalAmount,
        attempts = attempts,
        errorDetail = errorDetail,
        updatedAt = updatedAt
    )
}

data class SriCredentialsRequest(
    val ruc: String,
    val password: String
)

data class SriCredentialsResponse(
    val orgId: UUID,
    val ruc: String,
    val active: Boolean,
    val lastSyncAt: Instant?
)

data class TriggerSyncRequest(
    val year: String? = null,
    val month: String? = null,
    val day: String? = null
)

data class TriggerSyncResponse(
    val orgId: UUID,
    val year: String,
    val month: String,
    val day: String,
    val newAccessKeysQueued: Int
)

data class ReceivedDocumentSummaryResponse(
    val accessKey: String,
    val status: ReceivedSyncStatus,
    val authorizationNumber: String?,
    val authorizationDate: String?,
    val issuerRuc: String?,
    val issuerName: String?,
    val docCode: String?,
    val totalAmount: BigDecimal?,
    val attempts: Int,
    val errorDetail: String?,
    val updatedAt: Instant
)
