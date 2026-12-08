package org.stuvvion.einvoicing.contingency

import java.time.Instant
import java.util.UUID

data class QueueStats(val pending: Long, val oldestCreatedAt: Instant?, val byState: Map<String, Long>)

interface ContingencyRepository {
    /** Cola de documentos aún no autorizados de UNA organización. */
    suspend fun stats(org: UUID): QueueStats
    /** Cola global (para alertas internas; no se expone a tenants). */
    suspend fun globalOldestPending(): Instant?
    /** Documentos pendientes de todas las organizaciones (SRI y SII), para métricas. */
    suspend fun globalPendingCount(): Long
    /** Al recuperarse el SRI adelanta el próximo intento de todos los pendientes. Devuelve cuántos. */
    suspend fun pullForward(now: Instant): Int
}
