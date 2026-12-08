package org.stuvvion.einvoicing.cl.adapter.input

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.cl.application.*
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.shared.NotFoundException
import java.time.Instant
import java.util.UUID

data class CafUploadRequest(val cafXml: String = "")
data class ClDocumentResponse(val id: UUID, val type: Int, val folio: Long, val state: String, val trackId: String?, val siiStatus: String?, val total: Long, val lastError: String?, val createdAt: Instant) {
    companion object { fun from(d: ClDocument) = ClDocumentResponse(d.id, d.type, d.folio, d.state.name, d.trackId, d.siiStatus, d.total, d.lastError, d.createdAt) }
}
data class CafStockResponse(val id: UUID, val documentType: Int, val folioFrom: Long, val folioTo: Long, val remaining: Long, val lowStock: Boolean)

/**
 * Chile (SII). Solo con einvoicing.chile.enabled=true. Cargar CAF: solo OWNER (custodia de folios, A.8.2); emitir/consultar: cualquier miembro.
 * 33/34/56/61/52 por POST /api/v1/cl/dte con Idempotency-Key.
 */
@RestController
@RequestMapping("/api/v1/cl")
@ConditionalOnProperty("einvoicing.chile.enabled", havingValue = "true")
class ClController(private val emit: EmitDteUseCase, private val cafs: UploadCafUseCase, private val repo: ClRepository, private val audit: AuditLog) {

    @PostMapping("/issuers/{issuerId}/cafs") @ResponseStatus(HttpStatus.CREATED)
    suspend fun uploadCaf(@AuthenticationPrincipal jwt: Jwt, @PathVariable issuerId: UUID, @RequestBody b: CafUploadRequest): CafStockResponse {
        val a = Authz.actor(jwt)
        if (!a.isOwner) { audit.record(a, "cl.caf.upload", "issuer", issuerId.toString(), Outcome.DENIED); Authz.requireOwner(a) }
        return try {
            val s = cafs.upload(a.toContext(), issuerId, b.cafXml.toByteArray(Charsets.ISO_8859_1))
            audit.record(a, "cl.caf.upload", "issuer", issuerId.toString(), Outcome.SUCCESS, "tipo=${s.documentType} rango=${s.folioFrom}-${s.folioTo}")
            CafStockResponse(s.id, s.documentType, s.folioFrom, s.folioTo, s.remaining, s.remaining < LOW_STOCK)
        } catch (e: Exception) { audit.record(a, "cl.caf.upload", "issuer", issuerId.toString(), Outcome.FAILURE, e.javaClass.simpleName); throw e }
    }

    @GetMapping("/issuers/{issuerId}/cafs")
    suspend fun stock(@AuthenticationPrincipal jwt: Jwt, @PathVariable issuerId: UUID): List<CafStockResponse> =
        cafs.stock(Authz.actor(jwt).toContext(), issuerId).map { CafStockResponse(it.id, it.documentType, it.folioFrom, it.folioTo, it.remaining, it.remaining < LOW_STOCK) }

    @PostMapping("/issuers/{issuerId}/dte")
    suspend fun emit(@AuthenticationPrincipal jwt: Jwt, @PathVariable issuerId: UUID, @RequestHeader("Idempotency-Key") key: String,
                     @RequestHeader(value = "X-Correlation-Id", required = false) corr: String?, @RequestBody draft: DteDraft): ResponseEntity<ClDocumentResponse> {
        val a = Authz.actor(jwt, corr)
        val doc = emit.emit(a.toContext(), issuerId, key, draft)
        return ResponseEntity.status(HttpStatus.ACCEPTED).header("Location", "/api/v1/cl/dte/${doc.id}").body(ClDocumentResponse.from(doc))
    }

    @GetMapping("/dte/{id}")
    suspend fun get(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): ClDocumentResponse =
        ClDocumentResponse.from(repo.findDocument(Authz.actor(jwt).organizationId, id) ?: throw NotFoundException("DTE no encontrado"))

    @GetMapping("/dte")
    suspend fun list(@AuthenticationPrincipal jwt: Jwt, @RequestParam(defaultValue = "50") limit: Int): List<ClDocumentResponse> =
        repo.list(Authz.actor(jwt).organizationId, limit).map { ClDocumentResponse.from(it) }

    companion object { const val LOW_STOCK = 50L }
}
