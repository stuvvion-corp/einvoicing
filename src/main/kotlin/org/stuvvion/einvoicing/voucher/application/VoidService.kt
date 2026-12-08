package org.stuvvion.einvoicing.voucher.application

import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.application.port.output.DocumentRepository
import org.stuvvion.einvoicing.document.application.port.output.EventRepository
import org.stuvvion.einvoicing.document.domain.model.TaxStatus
import org.stuvvion.einvoicing.shared.*
import org.stuvvion.einvoicing.voucher.domain.VoidDecision
import org.stuvvion.einvoicing.voucher.domain.VoidPolicy
import java.time.Clock
import java.time.Instant
import java.util.UUID

@Service
class VoidService(
    private val documents: DocumentRepository,
    private val events: EventRepository,
    private val clock: Clock,
    private val props: org.stuvvion.einvoicing.config.EinvoicingProperties,
) : VoidUseCase {
    private fun holidays() = props.sri.holidays.map { java.time.LocalDate.parse(it) }.toSet()

    override suspend fun evaluate(ctx: RequestContext, id: UUID): VoidDecision {
        val doc = documents.findById(ctx.organizationId, id) ?: throw NotFoundException("documento no encontrado")
        return VoidPolicy.evaluate(doc, Instant.now(clock), holidays())
    }

    override suspend fun recordVoid(ctx: RequestContext, id: UUID, confirmedInSriPortal: Boolean) {
        if (!confirmedInSriPortal) throw ValidationException(listOf("confirme que ya anuló el comprobante en el portal del SRI (el SRI no ofrece servicio web de anulación)"))
        val doc = documents.findById(ctx.organizationId, id) ?: throw NotFoundException("documento no encontrado")
        val decision = VoidPolicy.evaluate(doc, Instant.now(clock), holidays())
        if (!decision.eligible) throw ConflictException("no se puede registrar la anulación: ${decision.reason}${decision.alternative?.let { " ($it)" } ?: ""}")
        val voided = doc.copy(taxStatus = TaxStatus.VOIDED, version = doc.version + 1)
        check(documents.updateState(voided, doc.version)) { "conflicto de versión al registrar anulación" }
        events.append(ctx.organizationId, doc.id, "VOID_RECORDED", doc.state, doc.state, detail = "actor=${ctx.actorId}", correlationId = ctx.correlationId)
    }
}
