package org.stuvvion.einvoicing.voucher.domain

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Anulación en línea del SRI: la solicita el emisor y la confirma el receptor. Estados propios de seguimiento:
 * REQUESTED (creada aquí, aún no presentada) → FILED_IN_SRI (el emisor la presentó en el portal) → CONFIRMED | REJECTED.
 * REQUESTED vence automáticamente al pasar el plazo (EXPIRED): después solo corresponde nota de crédito.
 */
enum class VoidStatus(val terminal: Boolean) {
    REQUESTED(false), FILED_IN_SRI(false), CONFIRMED(true), REJECTED(true), EXPIRED(true), CANCELLED(true);

    fun canMoveTo(next: VoidStatus): Boolean = when (this) {
        REQUESTED -> next in setOf(FILED_IN_SRI, CANCELLED, EXPIRED)
        FILED_IN_SRI -> next in setOf(CONFIRMED, REJECTED, CANCELLED)
        else -> false
    }
}

data class VoidRequest(
    val id: UUID, val organizationId: UUID, val documentId: UUID, val status: VoidStatus, val reason: String,
    val deadline: LocalDate, val requestedBy: String, val requestedAt: Instant,
    val sriReference: String? = null, val decidedAt: Instant? = null, val reminded: Boolean = false, val version: Int = 0,
) {
    /** Devuelve la solicitud en el nuevo estado o lanza IllegalStateException si la transición no es válida. */
    fun moveTo(next: VoidStatus, now: Instant, sriReference: String? = this.sriReference): VoidRequest {
        check(status.canMoveTo(next)) { "transición de anulación no permitida: $status → $next" }
        return copy(status = next, sriReference = sriReference, decidedAt = if (next.terminal) now else decidedAt, version = version + 1)
    }

    /** Solo una solicitud aún no presentada vence por plazo; si ya se presentó en el SRI el trámite sigue su curso. */
    fun isExpiredAt(today: LocalDate): Boolean = status == VoidStatus.REQUESTED && today.isAfter(deadline)

    /** Quedan [days] días o menos para presentarla (aviso preventivo). */
    fun isDueWithin(today: LocalDate, days: Long): Boolean = status == VoidStatus.REQUESTED && !today.isAfter(deadline) && !today.plusDays(days).isBefore(deadline)
}
