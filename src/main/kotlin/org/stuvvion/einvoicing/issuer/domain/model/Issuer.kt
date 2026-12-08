package org.stuvvion.einvoicing.issuer.domain.model

import org.stuvvion.einvoicing.document.domain.model.SriEnvironment
import java.time.Instant
import java.util.UUID

data class Issuer(
    val id: UUID,
    val organizationId: UUID,
    val ruc: String,
    val legalName: String,
    val tradeName: String?,
    val matrixAddress: String,
    val accountingRequired: Boolean,
    val specialTaxpayer: String?,
    val withholdingAgent: String?,
    val rimpeLegend: String?,
    val environment: SriEnvironment,
    val active: Boolean,
)

data class Establishment(val id: UUID, val organizationId: UUID, val issuerId: UUID, val code: String, val address: String, val active: Boolean)

data class EmissionPoint(val id: UUID, val organizationId: UUID, val establishmentId: UUID, val code: String, val active: Boolean)

/** Metadatos del certificado. El material criptográfico nunca sale de la bóveda. */
data class CertificateInfo(
    val id: UUID,
    val organizationId: UUID,
    val issuerId: UUID,
    val subject: String,
    val serialHex: String,
    val notBefore: Instant,
    val notAfter: Instant,
    val active: Boolean,
) {
    fun isValidAt(now: Instant): Boolean = active && !now.isBefore(notBefore) && now.isBefore(notAfter)
}
