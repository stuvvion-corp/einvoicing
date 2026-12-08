package org.stuvvion.einvoicing.contingency

import jakarta.annotation.PreDestroy
import kotlinx.coroutines.*
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Primary
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.application.port.input.EmitInvoiceUseCase
import org.stuvvion.einvoicing.document.application.port.input.ProcessDocumentUseCase
import org.stuvvion.einvoicing.document.application.service.EmitInvoiceService
import org.stuvvion.einvoicing.document.domain.model.FiscalDocument
import org.stuvvion.einvoicing.document.domain.model.InvoiceData
import org.stuvvion.einvoicing.shared.RequestContext
import java.util.UUID

/**
 * Transmisión inmediata: tras confirmar la transacción de emisión se dispara el envío al SRI sin esperar al ciclo del worker.
 * La petición HTTP NO espera al SRI (responde 202). Si el SRI está caído, el circuito abierto convierte esto en un no-op
 * rápido y el documento queda encolado (contingencia). Seguro frente al worker: la transición usa versión optimista.
 */
@Primary
@Service
class ImmediateDispatchEmit(
    private val inner: EmitInvoiceService,
    private val process: ProcessDocumentUseCase,
) : EmitInvoiceUseCase {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override suspend fun emit(ctx: RequestContext, emissionPointId: UUID, idempotencyKey: String, data: InvoiceData): FiscalDocument {
        val doc = inner.emit(ctx, emissionPointId, idempotencyKey, data)
        if (!doc.state.terminal) {
            scope.launch {
                runCatching { process.process(doc.id, doc.organizationId) }
                    .onFailure { log.warn("envío inmediato falló doc={}: {}", doc.id, it.javaClass.simpleName) } // el worker reintenta
            }
        }
        return doc
    }

    @PreDestroy fun stop() { scope.cancel() }
}
