package org.stuvvion.einvoicing.document.application.port.input

import org.stuvvion.einvoicing.document.domain.model.FiscalDocument
import org.stuvvion.einvoicing.document.domain.model.InvoiceData
import org.stuvvion.einvoicing.shared.RequestContext
import java.util.UUID

interface EmitInvoiceUseCase {
    /** Idempotente por (organización, idempotencyKey): la misma clave con el mismo cuerpo devuelve el mismo documento. */
    suspend fun emit(ctx: RequestContext, emissionPointId: UUID, idempotencyKey: String, data: InvoiceData): FiscalDocument
}

interface QueryDocumentUseCase {
    suspend fun get(ctx: RequestContext, id: UUID): FiscalDocument
    suspend fun xml(ctx: RequestContext, id: UUID, kind: String): ByteArray
    suspend fun list(ctx: RequestContext, limit: Int, cursor: String?): Pair<List<FiscalDocument>, String?>
}

interface ProcessDocumentUseCase {
    /** Avanza un documento pendiente (envío o conciliación). Lo invoca el worker; es seguro repetirlo. */
    suspend fun process(documentId: UUID, organizationId: UUID)
}

interface RenderRideUseCase {
    suspend fun render(ctx: org.stuvvion.einvoicing.shared.RequestContext, id: UUID): ByteArray
    suspend fun renderPdf(ctx: org.stuvvion.einvoicing.shared.RequestContext, id: UUID): ByteArray
}

interface RetryDocumentUseCase {
    /** Reintento manual: reutiliza el flujo de conciliación (consulta antes de reenviar). Solo del tenant del token. */
    suspend fun retry(ctx: org.stuvvion.einvoicing.shared.RequestContext, id: UUID)
}
