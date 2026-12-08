package org.stuvvion.einvoicing.contingency

import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.application.port.input.ProcessDocumentUseCase
import org.stuvvion.einvoicing.document.application.port.input.QueryDocumentUseCase
import org.stuvvion.einvoicing.document.application.port.input.RetryDocumentUseCase
import org.stuvvion.einvoicing.shared.ConflictException
import org.stuvvion.einvoicing.shared.RequestContext
import java.util.UUID

@Service
class RetryDocumentService(private val query: QueryDocumentUseCase, private val process: ProcessDocumentUseCase) : RetryDocumentUseCase {
    override suspend fun retry(ctx: RequestContext, id: UUID) {
        val doc = query.get(ctx, id) // lanza NotFound si no es de este tenant
        if (doc.state.terminal) throw ConflictException("el documento está en estado final (${doc.state})")
        process.process(doc.id, ctx.organizationId) // conciliar-antes-de-reenviar: nunca duplica envíos
    }
}

@Service
class RetryDocumentService(private val query: QueryDocumentUseCase, private val process: ProcessDocumentUseCase) : RetryDocumentUseCase {
    override suspend fun retry(ctx: RequestContext, id: UUID) {
        val doc = query.get(ctx, id) // lanza NotFound si no es de este tenant
        if (doc.state.terminal) throw ConflictException("el documento está en estado final (${doc.state})")
        process.process(doc.id, ctx.organizationId) // conciliar-antes-de-reenviar: nunca duplica envíos
    }
}