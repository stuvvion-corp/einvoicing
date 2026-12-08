package org.stuvvion.einvoicing.document.adapter.output.signing

import eu.europa.esig.dss.enumerations.DigestAlgorithm
import eu.europa.esig.dss.enumerations.SignatureLevel
import eu.europa.esig.dss.enumerations.SignaturePackaging
import eu.europa.esig.dss.model.InMemoryDocument
import eu.europa.esig.dss.model.ToBeSigned
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier
import eu.europa.esig.dss.token.Pkcs12SignatureToken
import eu.europa.esig.dss.xades.XAdESSignatureParameters
import eu.europa.esig.dss.xades.signature.XAdESService
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.adapter.output.persistence.CertificateSecrets
import org.stuvvion.einvoicing.document.application.port.output.XmlSigner
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.util.UUID

/**
 * Firma XAdES-BES envuelta (enveloped) con RSA-SHA1, según la ficha técnica del SRI (v2.32).
 * ESTADO: escrito contra la API de DSS 6.x, NO compilado y NO validado contra celcer.
 * Punto crítico a verificar: que el SRI acepte la política/propiedades firmadas que emite DSS
 * (BASELINE_B ≈ BES). Ver docs/12_XML_SIGNATURE_ARCHITECTURE.md para el plan de prueba.
 * La contraseña y el P12 NO se piden por factura: se leen sellados de la BD (CertificateSecrets) y se descifran en memoria
 * solo durante la firma (docs/12). Se cargan una única vez con PUT /api/v1/issuers/{id}/certificate.
 */
@Component
class XadesSignerAdapter(
    private val secrets: CertificateSecrets,
    props: EinvoicingProperties,
) : XmlSigner {

    private val limiter = Semaphore(props.signing.maxConcurrent)

    override suspend fun sign(org: UUID, issuerId: UUID, xml: ByteArray): ByteArray = limiter.withPermit {
        val (p12, pass) = secrets.load(org, issuerId)
        val password = pass.toCharArray()
        try {
            Pkcs12SignatureToken(ByteArrayInputStream(p12), KeyStore.PasswordProtection(password)).use { token ->
                // Se elige la clave vigente de mayor vencimiento (antes: la primera, que podía estar vencida).
                val now = java.time.Instant.now()
                val key = token.keys.filter { k ->
                    val c = k.certificate.certificate
                    val ku = c.keyUsage
                    (ku == null || ku[0] || ku[1]) && !now.isBefore(c.notBefore.toInstant()) && now.isBefore(c.notAfter.toInstant())
                }.maxByOrNull { it.certificate.certificate.notAfter } ?: error("el P12 no contiene un certificado vigente de firma")
                val params = XAdESSignatureParameters().apply {
                    signatureLevel = SignatureLevel.XAdES_BASELINE_B
                    signaturePackaging = SignaturePackaging.ENVELOPED
                    digestAlgorithm = DigestAlgorithm.SHA1 // exigencia del SRI; riesgo aceptado y documentado (docs/04)
                    signingCertificate = key.certificate
                    certificateChain = key.certificateChain.toList()
                }
                val service = XAdESService(CommonCertificateVerifier())
                val doc = InMemoryDocument(xml)
                val toSign: ToBeSigned = service.getDataToSign(doc, params)
                val value = token.sign(toSign, params.digestAlgorithm, key)
                val signed = service.signDocument(doc, params, value)
                signed.openStream().use { it.readBytes() }
            }
        } finally {
            password.fill('\u0000')
            p12.fill(0)
        }
    }
}
