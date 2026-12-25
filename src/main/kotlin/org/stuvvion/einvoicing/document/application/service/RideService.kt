package org.stuvvion.einvoicing.document.application.service

import org.stuvvion.einvoicing.issuer.branding.IssuerBrandingRepository
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.application.port.input.QueryDocumentUseCase
import org.stuvvion.einvoicing.document.application.port.input.RenderRideUseCase
import org.stuvvion.einvoicing.document.application.port.output.RideRenderer
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.RequestContext
import java.util.UUID

@Service
class RideService(
    private val query: QueryDocumentUseCase,
    private val renderer: RideRenderer,
    private val brandings: IssuerBrandingRepository,
) : RenderRideUseCase {
    /** Prefiere el XML autorizado; si aún no existe, el firmado (el RIDE indicará que no está autorizado). */
    override suspend fun render(ctx: RequestContext, id: UUID): ByteArray = renderer.renderHtml(xml(ctx, id), branding(ctx, id))
    override suspend fun renderPdf(ctx: RequestContext, id: UUID): ByteArray = renderer.renderPdf(xml(ctx, id), branding(ctx, id))

    private suspend fun branding(ctx: RequestContext, id: UUID) = brandings.find(ctx.organizationId, query.get(ctx, id).issuerId)

    private suspend fun xml(ctx: RequestContext, id: UUID): ByteArray =
        runCatching { query.xml(ctx, id, "XML_AUTHORIZED") }.getOrNull()
            ?: runCatching { query.xml(ctx, id, "XML_SIGNED") }.getOrNull()
            ?: throw NotFoundException("el documento aún no tiene XML")
}
