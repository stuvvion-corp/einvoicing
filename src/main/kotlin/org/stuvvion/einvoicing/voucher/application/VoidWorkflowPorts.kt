package org.stuvvion.einvoicing.voucher.application

import org.stuvvion.einvoicing.shared.RequestContext
import org.stuvvion.einvoicing.voucher.domain.VoidRequest
import java.time.LocalDate
import java.util.UUID

interface VoidRequestRepository {
    suspend fun insert(r: VoidRequest)
    suspend fun findById(org: UUID, id: UUID): VoidRequest?
    suspend fun listByDocument(org: UUID, documentId: UUID): List<VoidRequest>
    /** Actualización optimista por `version`. false si otro proceso la cambió. */
    suspend fun update(r: VoidRequest, expectedVersion: Int): Boolean
    /** Solicitudes REQUESTED vencidas (global, para el watcher). */
    suspend fun findExpired(today: LocalDate, limit: Int): List<VoidRequest>
    /** Solicitudes REQUESTED cuyo plazo vence en [days] días o menos y aún sin aviso. */
    suspend fun findDueSoon(today: LocalDate, days: Long, limit: Int): List<VoidRequest>
    suspend fun markReminded(id: UUID)
}

interface VoidWorkflowUseCase {
    suspend fun request(ctx: RequestContext, documentId: UUID, reason: String): VoidRequest
    suspend fun markFiled(ctx: RequestContext, requestId: UUID, sriReference: String?): VoidRequest
    suspend fun receiverDecision(ctx: RequestContext, requestId: UUID, confirmed: Boolean): VoidRequest
    suspend fun cancel(ctx: RequestContext, requestId: UUID): VoidRequest
    suspend fun list(ctx: RequestContext, documentId: UUID): List<VoidRequest>
}
