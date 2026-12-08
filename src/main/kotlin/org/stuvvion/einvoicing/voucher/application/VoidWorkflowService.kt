package org.stuvvion.einvoicing.voucher.application

import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.application.port.output.DocumentRepository
import org.stuvvion.einvoicing.document.application.port.output.EventRepository
import org.stuvvion.einvoicing.document.domain.model.TaxStatus
import org.stuvvion.einvoicing.shared.*
import org.stuvvion.einvoicing.voucher.domain.*
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@Service
class VoidWorkflowService(
    private val documents: DocumentRepository,
    private val requests: VoidRequestRepository,
    private val events: EventRepository,
    private val clock: Clock,
    private val props: EinvoicingProperties,
) : VoidWorkflowUseCase {
    private fun holidays() = props.sri.holidays.map { LocalDate.parse(it) }.toSet()

    override suspend fun request(ctx: RequestContext, documentId: UUID, reason: String): VoidRequest {
        val r = reason.trim()
        if (r.length < 5 || r.length > 300) throw ValidationException(listOf("el motivo debe tener entre 5 y 300 caracteres"))
        val doc = documents.findById(ctx.organizationId, documentId) ?: throw NotFoundException("documento no encontrado")
        val now = Instant.now(clock)
        val decision = VoidPolicy.evaluate(doc, now, holidays())
        if (!decision.eligible) throw ConflictException("no se puede solicitar la anulación: ${decision.reason}${decision.alternative?.let { " ($it)" } ?: ""}")
        if (requests.listByDocument(ctx.organizationId, documentId).any { !it.status.terminal })
            throw ConflictException("ya existe una solicitud de anulación abierta para este documento")
        val req = VoidRequest(UUID.randomUUID(), ctx.organizationId, documentId, VoidStatus.REQUESTED, r, decision.deadline!!, ctx.actorId, now)
        requests.insert(req)
        events.append(ctx.organizationId, documentId, "VOID_REQUESTED", doc.state, doc.state, detail = "actor=${ctx.actorId} plazo=${req.deadline}", correlationId = ctx.correlationId)
        return req
    }

    override suspend fun markFiled(ctx: RequestContext, requestId: UUID, sriReference: String?): VoidRequest =
        transition(ctx, requestId, VoidStatus.FILED_IN_SRI, "VOID_FILED", sriReference?.trim()?.takeIf { it.isNotEmpty() }?.take(100))

    override suspend fun receiverDecision(ctx: RequestContext, requestId: UUID, confirmed: Boolean): VoidRequest {
        val updated = transition(ctx, requestId, if (confirmed) VoidStatus.CONFIRMED else VoidStatus.REJECTED, if (confirmed) "VOID_CONFIRMED" else "VOID_REJECTED", null)
        if (confirmed) {
            val doc = documents.findById(ctx.organizationId, updated.documentId) ?: throw NotFoundException("documento no encontrado")
            val voided = doc.copy(taxStatus = TaxStatus.VOIDED, version = doc.version + 1)
            check(documents.updateState(voided, doc.version)) { "conflicto de versión al marcar el documento como anulado" }
        }
        return updated
    }

    override suspend fun cancel(ctx: RequestContext, requestId: UUID): VoidRequest = transition(ctx, requestId, VoidStatus.CANCELLED, "VOID_CANCELLED", null)

    override suspend fun list(ctx: RequestContext, documentId: UUID): List<VoidRequest> = requests.listByDocument(ctx.organizationId, documentId)

    private suspend fun transition(ctx: RequestContext, id: UUID, to: VoidStatus, event: String, sriRef: String?): VoidRequest {
        val cur = requests.findById(ctx.organizationId, id) ?: throw NotFoundException("solicitud de anulación no encontrada")
        if (!cur.status.canMoveTo(to)) throw ConflictException("la solicitud está en ${cur.status} y no puede pasar a $to")
        val next = cur.moveTo(to, Instant.now(clock), sriRef ?: cur.sriReference)
        if (!requests.update(next, cur.version)) throw ConflictException("la solicitud cambió mientras se procesaba; reintente")
        val doc = documents.findById(ctx.organizationId, cur.documentId)
        events.append(ctx.organizationId, cur.documentId, event, doc?.state, doc?.state, detail = "actor=${ctx.actorId} ref=${sriRef ?: "-"}", correlationId = ctx.correlationId)
        return next
    }
}
