package org.stuvvion.einvoicing.document.adapter.output.signing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withPermit
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.adapter.output.persistence.CertificateSecrets
import org.stuvvion.einvoicing.document.application.port.output.XmlSigner
import java.util.UUID

/**
 * Firma XAdES-BES envuelta (enveloped) con RSA-SHA1, según la ficha técnica del SRI (v2.32).
 * ESTADO: compilado y probado en unidad (firma + verificación JSR-105 + XSD). NO validado aún contra celcer.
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
        withContext(Dispatchers.Default) { signBlocking(org, issuerId, xml) }
    }

    private suspend fun signBlocking(org: UUID, issuerId: UUID, xml: ByteArray): ByteArray {
        val (p12, pass) = secrets.load(org, issuerId)
        val password = pass.toCharArray()
        try {
            val signed = XadesSigning.sign(p12, password, xml)
            // Verificación criptográfica independiente antes de enviar al SRI (docs/12).
            val v = XadesSigning.verify(signed)
            check(v.valid) { "la firma generada no superó la verificación: ${v.reason}" }
            return signed
        } finally {
            password.fill('\u0000')
            p12.fill(0)
        }
    }
}
