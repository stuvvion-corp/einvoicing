package org.stuvvion.einvoicing.voucher.application

import org.stuvvion.einvoicing.document.domain.model.FiscalDocument
import org.stuvvion.einvoicing.issuer.domain.model.*
import org.stuvvion.einvoicing.shared.RequestContext
import org.stuvvion.einvoicing.voucher.domain.*
import java.util.UUID

interface EmitVoucherUseCase {
    suspend fun emit(ctx: RequestContext, emissionPointId: UUID, idempotencyKey: String, data: VoucherData): FiscalDocument
}

interface VoucherXmlBuilder {
    fun build(issuer: Issuer, establishment: Establishment, point: EmissionPoint, doc: FiscalDocument, data: VoucherData): ByteArray
}

interface VoidUseCase {
    suspend fun evaluate(ctx: RequestContext, id: UUID): VoidDecision
    /** Registra que el usuario ya anuló el comprobante en el portal del SRI. Exige confirmación explícita y elegibilidad. */
    suspend fun recordVoid(ctx: RequestContext, id: UUID, confirmedInSriPortal: Boolean)
}
