package org.stuvvion.einvoicing.sri.received.application.port.output

import java.time.LocalDate
import java.time.Instant

/** Contrato de cifrado para secretos SRI; la implementación reutiliza CertificateVault. */
interface SriCredentialVault {
    fun seal(plain: ByteArray, organizationId: java.util.UUID, issuerId: java.util.UUID): ByteArray
    fun open(sealed: ByteArray, organizationId: java.util.UUID, issuerId: java.util.UUID): ByteArray
}

/** Sesión efímera de portal; el adaptador controla cookies y transporte. */
interface SriPortalSession

data class SriReceivedRow(
    val accessKey: String,
    val counterpartId: String,
    val counterpartName: String,
    val issueDateFromKey: String,
)

data class SriReceivedFetchResult(
    val rows: List<SriReceivedRow>,
    val incompleteMonths: Int,
    val session: SriPortalSession,
)

class SriPortalException(val code: String, message: String) : RuntimeException(message)

/** Puerto de salida para consulta mensual y descarga XML fallback del portal SRI. */
interface SriReceivedPortal {
    fun authenticateAndFetch(
        ruc: String,
        additionalId: String,
        password: String,
        dateFrom: LocalDate,
        dateTo: LocalDate,
    ): SriReceivedFetchResult

    /** Inicia sesión y nada más: confirma que la clave sirve. Lanza [SriPortalException] si no. */
    fun verify(ruc: String, additionalId: String, password: String)

    fun downloadReceivedXmlFallback(session: SriPortalSession, accessKey: String): ByteArray?
}
