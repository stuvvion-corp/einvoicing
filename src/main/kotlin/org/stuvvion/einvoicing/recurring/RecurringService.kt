package org.stuvvion.einvoicing.recurring

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.adapter.input.web.EmitInvoiceRequest
import org.stuvvion.einvoicing.document.application.port.input.EmitInvoiceUseCase
import org.stuvvion.einvoicing.document.application.port.output.DocumentRepository
import org.stuvvion.einvoicing.document.application.port.output.IssuerRepository
import org.stuvvion.einvoicing.document.domain.service.InvoiceCalculator
import org.stuvvion.einvoicing.document.domain.service.InvoiceValidator
import org.stuvvion.einvoicing.shared.EinvoicingException
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.RequestContext
import org.stuvvion.einvoicing.shared.ValidationException

@Service
class RecurringService(
    private val repo: RecurringRepository,
    private val emit: EmitInvoiceUseCase,
    private val documents: DocumentRepository,
    private val issuers: IssuerRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val json = tools.jackson.module.kotlin.jacksonObjectMapper()

    fun today(): LocalDate = LocalDate.now(clock.withZone(ZoneId.of("America/Guayaquil")))

    suspend fun list(org: UUID) = repo.list(org)

    /** Valida la factura como si se emitiera hoy, para no descubrir el error semanas después. */
    suspend fun create(org: UUID, by: String, name: String, frequency: Frequency, start: LocalDate, request: EmitInvoiceRequest): UUID {
        if (start.isBefore(today())) throw ValidationException(listOf("la primera fecha no puede ser pasada"))
        issuers.findEmissionPoint(org, request.emissionPointId) ?: throw NotFoundException("punto de emisión no encontrado")
        val data = request.toDomain()
        InvoiceValidator.validate(data, InvoiceCalculator.calculate(data))
        val id = UUID.randomUUID()
        repo.insert(Recurring(id, org, by, name, json.writeValueAsString(request), frequency, start.dayOfMonth, start, true, null, null))
        return id
    }

    suspend fun setActive(org: UUID, id: UUID, active: Boolean) {
        if (!repo.setActive(org, id, active, today())) throw NotFoundException("factura recurrente no encontrada")
    }

    suspend fun delete(org: UUID, id: UUID) {
        if (!repo.delete(org, id)) throw NotFoundException("factura recurrente no encontrada")
    }

    /** Emite las vencidas. La clave de idempotencia es (recurrente, periodo): repetir tras un corte no duplica. */
    suspend fun runDue() {
        val today = today()
        val now = Instant.now(clock)
        repo.due(today, now, 50).forEach { r ->
            try {
                val key = "recurring-${r.id}-${r.nextRun}"
                val document = documents.findByIdempotencyKey(r.organizationId, key)?.first ?: run {
                    val request = json.readValue(r.payload, EmitInvoiceRequest::class.java).copy(issueDate = today)
                    emit.emit(RequestContext(r.organizationId, r.createdBy, key.take(64)), request.emissionPointId, key, request.toDomain())
                }
                repo.emitted(r.id, document.id, r.frequency.next(r.nextRun, r.anchorDay))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("factura recurrente {} no emitida: {}", r.id, e.javaClass.simpleName)
                val reason = if (e is EinvoicingException) e.message ?: "no se pudo emitir" else "error interno, se reintentará"
                repo.failed(r.id, reason, now.plusSeconds(6 * 3600))
            }
        }
    }
}
