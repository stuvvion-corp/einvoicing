package org.stuvvion.einvoicing.certificate

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.stuvvion.einvoicing.certificate.enrollment.application.CertificateApplication
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/**
 * Proveedor que EMITE certificados de firma (prompt maestro §7). Adaptador disponible: Uanataca Ecuador, API de Precompra
 * (`UanatacaPrecompraClient`, docs/25_PROVEEDORES_CERTIFICADOS.md).
 *
 * La firma de comprobantes NO depende de este puerto: el SRI exige XAdES-BES con el P12 del emisor, que se firma
 * localmente (XadesSigning).
 */
interface CertificateProviderPort {
    val providerId: String
    fun capabilities(): Set<ProviderCapability>
    suspend fun products(): List<CertificateProduct>

    /**
     * Envía la solicitud y devuelve la referencia del proveedor. CONSUME SALDO. El proveedor no ofrece idempotencia, así que:
     * - [ProviderRejectedException]: con certeza no se creó.
     * - [ProviderUncertainException]: pudo crearse; no se reintenta, se concilia con [findByHolder].
     */
    suspend fun submit(application: CertificateApplication, companyRuc: String?): UUID
    suspend fun find(reference: UUID): ProviderRecord?
    suspend fun findByHolder(identification: String): List<ProviderRecord>
    suspend fun balance(): BigDecimal
}

enum class ProviderCapability { ISSUE_CERTIFICATE, OPERATION_STATUS }

/** Sin precio: el del proveedor es el costo de STUVVION, no la tarifa del cliente. */
data class CertificateProduct(val id: UUID, val code: String, val name: String)

data class ProviderRecord(
    val reference: UUID, val identification: String, val productId: UUID?, val requestedAt: Instant?,
    /** Estado tal como lo informa el proveedor. */
    val rawStatus: String,
)

class ProviderNotAvailableException(message: String) : RuntimeException(message)
class ProviderRejectedException(message: String) : RuntimeException(message)
class ProviderUncertainException(message: String) : RuntimeException(message)

/** Implementación por defecto: ningún proveedor configurado. Falla explícitamente; nunca simula éxito. */
class NoCertificateProvider : CertificateProviderPort {
    override val providerId = "none"
    override fun capabilities(): Set<ProviderCapability> = emptySet()
    override suspend fun products() = unavailable()
    override suspend fun submit(application: CertificateApplication, companyRuc: String?) = unavailable()
    override suspend fun find(reference: UUID) = unavailable()
    override suspend fun findByHolder(identification: String) = unavailable()
    override suspend fun balance() = unavailable()
    private fun unavailable(): Nothing =
        throw ProviderNotAvailableException("no hay proveedor de certificados integrado: cargue el P12 del emisor (PUT /api/v1/issuers/{id}/certificate)")
}

@Configuration
class CertificateProviderConfig {
    @Bean @ConditionalOnMissingBean(CertificateProviderPort::class)
    fun noCertificateProvider(): CertificateProviderPort = NoCertificateProvider()
}
