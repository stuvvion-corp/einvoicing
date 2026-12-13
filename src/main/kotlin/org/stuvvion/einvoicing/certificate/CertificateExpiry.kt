package org.stuvvion.einvoicing.certificate

import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Certificado activo de firma de un emisor (sin material criptográfico). */
data class ActiveCertificate(val id: UUID, val organizationId: UUID, val issuerId: UUID, val notAfter: Instant)

/**
 * Política de avisos de caducidad. Devuelve el umbral (días) que corresponde avisar o null.
 * 0 = vencido. Un certificado que salta varios umbrales entre ejecuciones solo genera el aviso más cercano.
 */
object CertificateExpiryPolicy {
    fun thresholdFor(notAfter: Instant, now: Instant, thresholdsDays: List<Int>, alreadyAlerted: Set<Int>): Int? {
        if (!notAfter.isAfter(now)) return 0.takeUnless { it in alreadyAlerted }
        val daysLeft = Duration.between(now, notAfter).toDays()
        val due = thresholdsDays.filter { it > 0 && daysLeft < it }.minOrNull() ?: return null
        return due.takeUnless { a -> alreadyAlerted.any { it <= a } }
    }
}

interface CertificateExpiryRepository {
    suspend fun activeExpiringBefore(limit: Instant): List<ActiveCertificate>
    suspend fun alertedThresholds(certificateId: UUID): Set<Int>
    /** Idempotente: false si el aviso ya estaba registrado (otra instancia lo emitió). */
    suspend fun markAlerted(cert: ActiveCertificate, thresholdDays: Int): Boolean
}
