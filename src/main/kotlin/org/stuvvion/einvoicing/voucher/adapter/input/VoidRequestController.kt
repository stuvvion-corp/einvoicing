package org.stuvvion.einvoicing.voucher.adapter.input

import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.shared.Actor
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.voucher.application.VoidWorkflowUseCase
import org.stuvvion.einvoicing.voucher.domain.VoidRequest
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class VoidRequestBody(val reason: String = "")
data class FiledBody(val sriReference: String? = null)
data class ReceiverDecisionBody(val confirmed: Boolean = false)
data class VoidRequestResponse(
    val id: UUID, val documentId: UUID, val status: String, val reason: String, val deadline: LocalDate,
    val requestedAt: Instant, val sriReference: String?, val decidedAt: Instant?, val nextStep: String,
) {
    companion object {
        fun from(r: VoidRequest) = VoidRequestResponse(r.id, r.documentId, r.status.name, r.reason, r.deadline, r.requestedAt, r.sriReference, r.decidedAt,
            when (r.status.name) {
                "REQUESTED" -> "Presentar la solicitud en SRI en línea (facturación electrónica → producción → anulación) antes de ${r.deadline} y registrarlo con /filed"
                "FILED_IN_SRI" -> "Esperar la confirmación del receptor en el SRI y registrar su decisión con /receiver-decision"
                "CONFIRMED" -> "Comprobante anulado"
                "REJECTED" -> "El receptor rechazó la anulación; si corresponde, emitir nota de crédito"
                "EXPIRED" -> "Venció el plazo: emitir nota de crédito"
                else -> "Solicitud cancelada"
            })
    }
}

/** Seguimiento de la anulación en línea del SRI. Solo OWNER puede solicitar, presentar, decidir o cancelar; cualquier miembro puede consultar. */
@RestController
@RequestMapping("/api/v1")
class VoidRequestController(private val workflow: VoidWorkflowUseCase, private val audit: AuditLog) {

    @PostMapping("/invoices/{id}/void-requests") @ResponseStatus(HttpStatus.CREATED)
    suspend fun request(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @RequestBody b: VoidRequestBody): VoidRequestResponse =
        owner(jwt, "void.request", id.toString()) { a -> VoidRequestResponse.from(workflow.request(a.toContext(), id, b.reason)) }

    @GetMapping("/invoices/{id}/void-requests")
    suspend fun list(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): List<VoidRequestResponse> =
        workflow.list(Authz.actor(jwt).toContext(), id).map { VoidRequestResponse.from(it) }

    @PostMapping("/void-requests/{id}/filed")
    suspend fun filed(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @RequestBody b: FiledBody): VoidRequestResponse =
        owner(jwt, "void.filed", id.toString()) { a -> VoidRequestResponse.from(workflow.markFiled(a.toContext(), id, b.sriReference)) }

    @PostMapping("/void-requests/{id}/receiver-decision")
    suspend fun decision(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @RequestBody b: ReceiverDecisionBody): VoidRequestResponse =
        owner(jwt, "void.decision", id.toString()) { a -> VoidRequestResponse.from(workflow.receiverDecision(a.toContext(), id, b.confirmed)) }

    @PostMapping("/void-requests/{id}/cancel")
    suspend fun cancel(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): VoidRequestResponse =
        owner(jwt, "void.cancel", id.toString()) { a -> VoidRequestResponse.from(workflow.cancel(a.toContext(), id)) }

    private suspend fun <T> owner(jwt: Jwt, action: String, target: String, block: suspend (Actor) -> T): T {
        val a = Authz.actor(jwt)
        if (!a.isOwner) { audit.record(a, action, "void_request", target, Outcome.DENIED); Authz.requireOwner(a) }
        return try { block(a).also { audit.record(a, action, "void_request", target, Outcome.SUCCESS) } }
        catch (e: Exception) { audit.record(a, action, "void_request", target, Outcome.FAILURE, e.javaClass.simpleName); throw e }
    }
}
