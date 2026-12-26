package org.stuvvion.einvoicing.issuer.application

import org.stuvvion.einvoicing.issuer.domain.model.*
import org.stuvvion.einvoicing.shared.crypto.CertificateMetadata
import java.util.UUID

data class NewIssuer(
    val jurisdiction: String, val taxId: String, val legalName: String, val tradeName: String?, val matrixAddress: String,
    val accountingRequired: Boolean, val specialTaxpayer: String?, val withholdingAgent: String?, val rimpeLegend: String?,
    val environment: Int, val clGiro: String? = null, val clActeco: Int? = null, val clComuna: String? = null,
)

interface IssuerAdminRepository {
    suspend fun createIssuer(org: UUID, n: NewIssuer): UUID
    suspend fun updateEnvironment(org: UUID, issuerId: UUID, environment: Int)
    suspend fun jurisdictionOf(org: UUID, issuerId: UUID): String?
    suspend fun createEstablishment(org: UUID, issuerId: UUID, code: String, address: String): UUID
    suspend fun createEmissionPoint(org: UUID, issuerId: UUID, establishmentId: UUID, code: String?): UUID
    /** Último secuencial de producción emitido por el punto, por código de tipo de comprobante. */
    suspend fun sequences(org: UUID, issuerId: UUID, pointId: UUID): Map<String, Long>
    /** Solo sube la numeración de producción: nunca la baja, para no repetir secuenciales. */
    suspend fun raiseSequences(org: UUID, issuerId: UUID, pointId: UUID, last: Map<String, Long>)
    suspend fun certificateMetadata(org: UUID, issuerId: UUID): CertificateMetadata?
}

/** Valida el P12 recibido, lo sella y reemplaza el activo en una sola transacción. La contraseña no se devuelve ni se registra. */
interface CertificateStore {
    suspend fun replaceActive(org: UUID, issuerId: UUID, p12: ByteArray, password: CharArray, uploadedBy: String): CertificateMetadata
}
