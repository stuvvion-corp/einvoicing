package org.stuvvion.einvoicing.document.application.service

import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.application.port.input.QueryDocumentUseCase
import org.stuvvion.einvoicing.document.application.port.input.RenderRideUseCase
import org.stuvvion.einvoicing.document.application.port.output.RideRenderer
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.RequestContext
import java.util.UUID

@Service
class RideService(private val query: QueryDocumentUseCase, private val renderer: RideRenderer) : RenderRideUseCase {
    /** Prefiere el XML autorizado; si aún no existe, el firmado (el RIDE indicará que no está autorizado). */
    override suspend fun render(ctx: RequestContext, id: UUID): ByteArray = renderer.renderHtml(xml(ctx, id))
    override suspend fun renderPdf(ctx: RequestContext, id: UUID): ByteArray = renderer.renderPdf(xml(ctx, id))

    private suspend fun xml(ctx: RequestContext, id: UUID): ByteArray =
        runCatching { query.xml(ctx, id, "XML_AUTHORIZED") }.getOrNull()
            ?: runCatching { query.xml(ctx, id, "XML_SIGNED") }.getOrNull()
            ?: throw NotFoundException("el documento aún no tiene XML")
}
