package org.stuvvion.einvoicing.document.adapter.output.signing

import eu.europa.esig.dss.enumerations.DigestAlgorithm
import eu.europa.esig.dss.enumerations.MimeTypeEnum
import eu.europa.esig.dss.enumerations.SignatureLevel
import eu.europa.esig.dss.enumerations.SignaturePackaging
import eu.europa.esig.dss.model.InMemoryDocument
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier
import eu.europa.esig.dss.token.Pkcs12SignatureToken
import eu.europa.esig.dss.xades.XAdESSignatureParameters
import eu.europa.esig.dss.xades.reference.DSSReference
import eu.europa.esig.dss.xades.reference.EnvelopedSignatureTransform
import eu.europa.esig.dss.xades.signature.XAdESService
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.time.Instant
import javax.xml.XMLConstants
import javax.xml.crypto.dsig.XMLSignature
import javax.xml.crypto.dsig.XMLSignatureFactory
import javax.xml.crypto.dsig.dom.DOMValidateContext
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Núcleo puro de firma XAdES-BES envuelta (ficha técnica SRI: enveloped, RSA-SHA1, certificado en KeyInfo)
 * y verificación criptográfica independiente (JSR-105) del resultado. Sin Spring ni E/S: probado en unidad.
 */
object XadesSigning {

    private const val DSIG_NS = "http://www.w3.org/2000/09/xmldsig#"
    private const val XADES_NS = "http://uri.etsi.org/01903/v1.3.2#"
    private const val C14N = "http://www.w3.org/TR/2001/REC-xml-c14n-20010315"
    /** Atributo id del elemento raíz de todo comprobante SRI (`<factura id="comprobante" ...>`). */
    private const val ROOT_ID = "comprobante"

    fun sign(p12: ByteArray, password: CharArray, xml: ByteArray, now: Instant = Instant.now()): ByteArray =
        Pkcs12SignatureToken(ByteArrayInputStream(p12), KeyStore.PasswordProtection(password)).use { token ->
            // Clave vigente apta para firma (digitalSignature o nonRepudiation) de mayor vencimiento.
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
                bLevel().signingDate = java.util.Date.from(now)
                // Perfil de la ficha técnica SRI (XAdES-BES 1.3.2): SigningCertificate v1 con SHA1, C14N inclusiva,
                // KeyInfo firmado y referencia "#comprobante" con transformada enveloped-signature.
                isEn319132 = false
                signingCertificateDigestMethod = DigestAlgorithm.SHA1
                signedInfoCanonicalizationMethod = C14N
                signedPropertiesCanonicalizationMethod = C14N
                keyInfoCanonicalizationMethod = C14N
                isSignKeyInfo = true
            }
            val doc = InMemoryDocument(xml, "comprobante.xml", MimeTypeEnum.XML)
            params.references = listOf(DSSReference().apply {
                id = "Reference-comprobante"
                uri = "#$ROOT_ID"
                contents = doc
                digestMethodAlgorithm = DigestAlgorithm.SHA1
                transforms = listOf(EnvelopedSignatureTransform())
            })
            val service = XAdESService(CommonCertificateVerifier())
            val value = token.sign(service.getDataToSign(doc, params), params.digestAlgorithm, key)
            service.signDocument(doc, params, value).openStream().use { it.readBytes() }
        }

    /**
     * Verifica que el XML contenga exactamente una ds:Signature XAdES y que su validación criptográfica (referencias +
     * valor de firma con la clave pública del certificado embebido) sea correcta. "La API respondió" no basta.
     */
    fun verify(signedXml: ByteArray): Verification {
        val dbf = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isXIncludeAware = false
            isExpandEntityReferences = false
        }
        val doc = dbf.newDocumentBuilder().parse(ByteArrayInputStream(signedXml))
        val sigs = doc.getElementsByTagNameNS(DSIG_NS, "Signature")
        if (sigs.length != 1) return Verification(false, "se esperaba 1 firma, hay ${sigs.length}")
        if (doc.getElementsByTagNameNS(XADES_NS, "SignedProperties").length != 1) return Verification(false, "faltan propiedades XAdES firmadas")
        val sigEl = sigs.item(0) as Element
        val certB64 = sigEl.getElementsByTagNameNS(DSIG_NS, "X509Certificate").item(0)?.textContent
            ?: return Verification(false, "la firma no incluye el certificado")
        val cert = java.security.cert.CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(java.util.Base64.getMimeDecoder().decode(certB64))) as java.security.cert.X509Certificate
        // Los Id de XAdES (SignedProperties) deben registrarse para resolver referencias internas.
        val all = doc.getElementsByTagNameNS("*", "*")
        for (i in 0 until all.length) (all.item(i) as Element).let { e ->
            if (e.hasAttribute("Id")) e.setIdAttribute("Id", true)
            if (e.hasAttribute("id")) e.setIdAttribute("id", true)
        }
        val ctx = DOMValidateContext(cert.publicKey, sigEl).apply {
            // SHA1 es obligatorio en la ficha SRI; la validación segura de JSR-105 lo prohíbe por defecto.
            setProperty("org.jcp.xml.dsig.secureValidation", false)
        }
        val signature: XMLSignature = XMLSignatureFactory.getInstance("DOM").unmarshalXMLSignature(ctx)
        val ok = signature.validate(ctx)
        return Verification(ok, if (ok) null else "firma criptográficamente inválida", cert.subjectX500Principal.name)
    }

    data class Verification(val valid: Boolean, val reason: String? = null, val signerSubject: String? = null)
}
