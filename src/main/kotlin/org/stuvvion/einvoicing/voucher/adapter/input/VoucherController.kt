package org.stuvvion.einvoicing.voucher.adapter.input

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.document.adapter.input.web.DocumentResponse
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.shared.ValidationException
import org.stuvvion.einvoicing.voucher.application.EmitVoucherUseCase
import org.stuvvion.einvoicing.voucher.application.VoidUseCase
import org.stuvvion.einvoicing.voucher.domain.*
import java.time.LocalDate
import java.util.UUID

data class EmitRequest<T>(val emissionPointId: UUID, val data: T)
data class VoidEligibilityResponse(val eligible: Boolean, val deadline: LocalDate?, val reason: String, val alternative: String?)
data class RecordVoidRequest(val confirmedInSriPortal: Boolean = false)

/**
 * Comprobantes derivados. Todos exigen Idempotency-Key y token de Management con org_id. Los montos se recalculan en servidor.
 * Anulación: el SRI no tiene servicio web; aquí se evalúa la elegibilidad (plazo día 7) y se registra la confirmación de OWNER.
 */
@RestController
@RequestMapping("/api/v1")
class VoucherController(private val emit: EmitVoucherUseCase, private val voids: VoidUseCase, private val audit: AuditLog) {

    @PostMapping("/credit-notes") suspend fun creditNote(@AuthenticationPrincipal jwt: Jwt, @RequestHeader("Idempotency-Key") k: String, @RequestHeader(value = "X-Correlation-Id", required = false) c: String?, @RequestBody b: EmitRequest<CreditNoteData>) = go(jwt, k, c, b.emissionPointId, b.data, "/api/v1/invoices")
    @PostMapping("/debit-notes") suspend fun debitNote(@AuthenticationPrincipal jwt: Jwt, @RequestHeader("Idempotency-Key") k: String, @RequestHeader(value = "X-Correlation-Id", required = false) c: String?, @RequestBody b: EmitRequest<DebitNoteData>) = go(jwt, k, c, b.emissionPointId, b.data, "/api/v1/invoices")
    @PostMapping("/withholdings") suspend fun withholding(@AuthenticationPrincipal jwt: Jwt, @RequestHeader("Idempotency-Key") k: String, @RequestHeader(value = "X-Correlation-Id", required = false) c: String?, @RequestBody b: EmitRequest<WithholdingData>) = go(jwt, k, c, b.emissionPointId, b.data, "/api/v1/invoices")
    @PostMapping("/dispatch-guides") suspend fun guide(@AuthenticationPrincipal jwt: Jwt, @RequestHeader("Idempotency-Key") k: String, @RequestHeader(value = "X-Correlation-Id", required = false) c: String?, @RequestBody b: EmitRequest<DispatchGuideData>) = go(jwt, k, c, b.emissionPointId, b.data, "/api/v1/invoices")
    @PostMapping("/purchase-settlements") suspend fun settlement(@AuthenticationPrincipal jwt: Jwt, @RequestHeader("Idempotency-Key") k: String, @RequestHeader(value = "X-Correlation-Id", required = false) c: String?, @RequestBody b: EmitRequest<PurchaseSettlementData>) = go(jwt, k, c, b.emissionPointId, b.data, "/api/v1/invoices")

    @GetMapping("/invoices/{id}/void-eligibility")
    suspend fun eligibility(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): VoidEligibilityResponse =
        voids.evaluate(Authz.actor(jwt).toContext(), id).let { VoidEligibilityResponse(it.eligible, it.deadline, it.reason, it.alternative) }

    @PostMapping("/invoices/{id}/void")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun recordVoid(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @RequestBody b: RecordVoidRequest) {
        val a = Authz.actor(jwt)
        if (!a.isOwner) { audit.record(a, "document.void", "document", id.toString(), Outcome.DENIED); Authz.requireOwner(a) }
        try { voids.recordVoid(a.toContext(), id, b.confirmedInSriPortal); audit.record(a, "document.void", "document", id.toString(), Outcome.SUCCESS) }
        catch (e: Exception) { audit.record(a, "document.void", "document", id.toString(), Outcome.FAILURE, e.javaClass.simpleName); throw e }
    }

    private suspend fun go(jwt: Jwt, key: String, corr: String?, point: UUID, data: VoucherData, base: String): ResponseEntity<DocumentResponse> {
        val a = Authz.actor(jwt, corr)
        val doc = emit.emit(a.toContext(), point, key, data)
        return ResponseEntity.status(HttpStatus.ACCEPTED).header("Location", "$base/${doc.id}").body(DocumentResponse.from(doc))
    }
}
