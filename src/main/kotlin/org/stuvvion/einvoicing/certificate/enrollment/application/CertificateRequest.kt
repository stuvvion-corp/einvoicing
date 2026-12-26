package org.stuvvion.einvoicing.certificate.enrollment.application

import java.time.Instant
import java.util.UUID

enum class CertificateRequestStatus(val open: Boolean) {
    /** Guardada antes de llamar al proveedor; si persiste, el proceso murió a mitad de envío. */
    SUBMITTING(true),
    /** No se sabe si el proveedor la registró: se concilia, nunca se reenvía. */
    UNCERTAIN(true),
    IN_REVIEW(true), ACTION_REQUIRED(true), ISSUED(false), REJECTED(false), CANCELED(false), FAILED(false);

    companion object {
        /** Estados documentados por Uanataca. Uno desconocido (el ejemplo oficial usa APPROVED, fuera de su lista) sigue en revisión. */
        fun fromProvider(raw: String) = when (raw) {
            "UPDATE_REQUESTED" -> ACTION_REQUIRED
            "ISSUED" -> ISSUED
            "REJECTED" -> REJECTED
            "CANCELED" -> CANCELED
            else -> IN_REVIEW
        }
    }
}

data class CertificateRequest(
    val id: UUID, val organizationId: UUID, val issuerId: UUID, val idempotencyKey: String, val requestHash: String,
    val productId: UUID, val holderIdentification: String, val status: CertificateRequestStatus,
    val providerReference: UUID?, val providerStatus: String?, val detail: String?,
    val requestedBy: String, val createdAt: Instant, val updatedAt: Instant,
)

interface CertificateRequestRepository {
    suspend fun findByKey(org: UUID, key: String): CertificateRequest?
    /** False si ya existe la clave o el emisor tiene otra solicitud abierta. */
    suspend fun insert(r: CertificateRequest): Boolean
    suspend fun list(org: UUID, issuerId: UUID): List<CertificateRequest>
    /** Solo cambia si sigue en [from]. False si otro proceso se adelantó o la referencia ya pertenece a otra solicitud. */
    suspend fun update(r: CertificateRequest, from: CertificateRequestStatus): Boolean
    suspend fun isLinked(reference: UUID): Boolean
    /** Reserva las abiertas no consultadas desde [checkedBefore] (seguro con varias instancias). SUBMITTING solo si es anterior a [staleBefore]. */
    suspend fun claimDue(now: Instant, checkedBefore: Instant, staleBefore: Instant, limit: Int): List<CertificateRequest>
}
