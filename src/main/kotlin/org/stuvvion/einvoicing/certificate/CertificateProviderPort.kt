package org.stuvvion.einvoicing.certificate

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.UUID

/**
 * Capa de abstracción de proveedores de certificados/firma remota (Uanataca/Namirial u otros), prompt maestro §7.
 *
 * Estado (2026-12-13): la documentación pública de Uanataca (namirial.atlassian.net, espacio BES) describe la
 * arquitectura de SignBox Optimizer (despliegue Docker, parámetros de apariencia PDF, webhooks `url_out`/`urlback`),
 * pero NO publica el contrato de endpoints (rutas, autenticación, esquemas) de RA, One-Shot, SignBox ni VOL: la
 * referencia está en un visor JS externo no legible y no hay credenciales sandbox. Por regla del proyecto no se
 * inventan endpoints: no existe adaptador HTTP hasta recibir el contrato oficial (ver docs/25_PROVEEDORES_CERTIFICADOS.md).
 *
 * La firma de comprobantes NO depende de este puerto: el SRI exige XAdES-BES con el P12 del emisor, que se firma
 * localmente (XadesSigning). Un proveedor sirve para emisión/renovación del certificado y, si lo soporta, firma remota.
 */
interface CertificateProviderPort {
    val providerId: String
    fun capabilities(): Set<ProviderCapability>
    /** Solicitud de emisión/renovación de un certificado para un emisor. Idempotente por [idempotencyKey]. */
    suspend fun requestCertificate(request: CertificateRequest): ProviderOperation
    suspend fun operationStatus(providerReference: String): ProviderOperation
}

enum class ProviderCapability { ISSUE_CERTIFICATE, RENEW_CERTIFICATE, OPERATION_STATUS, REMOTE_XADES_SIGNATURE }

data class CertificateRequest(
    val organizationId: UUID, val issuerId: UUID, val idempotencyKey: String,
    val holderIdentification: String, val holderType: HolderType, val renewal: Boolean,
)
enum class HolderType { NATURAL_PERSON, LEGAL_ENTITY_MEMBER }

data class ProviderOperation(val providerReference: String, val status: Status, val detail: String? = null) {
    /** PENDING_HUMAN = requiere validación de identidad/RAO u otro paso presencial del proveedor. */
    enum class Status { SUBMITTED, PENDING_HUMAN, ISSUED, REJECTED, FAILED }
}

class ProviderNotAvailableException(message: String) : RuntimeException(message)

/** Implementación por defecto: ningún proveedor configurado. Falla explícitamente; nunca simula éxito. */
class NoCertificateProvider : CertificateProviderPort {
    override val providerId = "none"
    override fun capabilities(): Set<ProviderCapability> = emptySet()
    override suspend fun requestCertificate(request: CertificateRequest): ProviderOperation =
        throw ProviderNotAvailableException("no hay proveedor de certificados integrado: cargue el P12 del emisor (PUT /api/v1/issuers/{id}/certificate)")
    override suspend fun operationStatus(providerReference: String): ProviderOperation =
        throw ProviderNotAvailableException("no hay proveedor de certificados integrado")
}

@Configuration
class CertificateProviderConfig {
    @Bean @ConditionalOnMissingBean(CertificateProviderPort::class)
    fun noCertificateProvider(): CertificateProviderPort = NoCertificateProvider()
}
