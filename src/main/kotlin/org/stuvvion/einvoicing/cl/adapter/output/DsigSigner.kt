package org.stuvvion.einvoicing.cl.adapter.output

import org.stuvvion.einvoicing.shared.crypto.SigningEntry
import org.w3c.dom.Document
import java.io.ByteArrayInputStream
import java.io.StringWriter
import java.security.cert.X509Certificate
import java.util.Collections
import javax.xml.XMLConstants
import javax.xml.crypto.dsig.*
import javax.xml.crypto.dsig.dom.DOMSignContext
import javax.xml.crypto.dsig.keyinfo.KeyInfoFactory
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/** XMLDSig enveloped RSA-SHA1/SHA1 con C14N 1.0 (requisito SII). Probado con JDK puro; aceptación del SII POR VALIDAR. */
object DsigSigner {
    /** Firma el elemento con atributo ID `refId` y añade <Signature> como hijo del padre indicado. */
    fun sign(xml: String, refId: String, parentTag: String, entry: SigningEntry): String {
        val dbf = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val doc: Document = dbf.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.ISO_8859_1)))
        val target = doc.getElementsByTagName(parentTag).item(0).let { it as org.w3c.dom.Element }
        val idEl = findById(doc, refId) ?: error("no existe elemento con ID=$refId")
        idEl.setIdAttribute("ID", true)
        val f = XMLSignatureFactory.getInstance("DOM")
        val ref = f.newReference("#$refId", f.newDigestMethod(DigestMethod.SHA1, null),
            Collections.singletonList(f.newTransform(Transform.ENVELOPED, null as javax.xml.crypto.dsig.spec.TransformParameterSpec?)), null, null)
        val si = f.newSignedInfo(f.newCanonicalizationMethod(CanonicalizationMethod.INCLUSIVE, null as C14NMethodParameterSpec?),
            f.newSignatureMethod(SignatureMethod.RSA_SHA1, null), Collections.singletonList(ref))
        val kif: KeyInfoFactory = f.keyInfoFactory
        val chainCert: X509Certificate = entry.certificate
        val ki = kif.newKeyInfo(listOf(
            kif.newKeyValue(chainCert.publicKey),
            kif.newX509Data(Collections.singletonList(chainCert)),
        ))
        f.newXMLSignature(si, ki).sign(DOMSignContext(entry.privateKey, target))
        return StringWriter().also { w ->
            TransformerFactory.newInstance().newTransformer().apply {
                setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes")
            }.transform(DOMSource(doc), StreamResult(w))
        }.toString()
    }

    /** Firma el documento completo (Reference URI="") con enveloped; se usa para la semilla del token del SII. */
    fun signWhole(xml: String, entry: SigningEntry): String {
        val dbf = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val doc: Document = dbf.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        val f = XMLSignatureFactory.getInstance("DOM")
        val ref = f.newReference("", f.newDigestMethod(DigestMethod.SHA1, null),
            Collections.singletonList(f.newTransform(Transform.ENVELOPED, null as javax.xml.crypto.dsig.spec.TransformParameterSpec?)), null, null)
        val si = f.newSignedInfo(f.newCanonicalizationMethod(CanonicalizationMethod.INCLUSIVE, null as C14NMethodParameterSpec?),
            f.newSignatureMethod(SignatureMethod.RSA_SHA1, null), Collections.singletonList(ref))
        val kif = f.keyInfoFactory
        val ki = kif.newKeyInfo(listOf(kif.newKeyValue(entry.certificate.publicKey), kif.newX509Data(Collections.singletonList(entry.certificate))))
        f.newXMLSignature(si, ki).sign(DOMSignContext(entry.privateKey, doc.documentElement))
        return StringWriter().also { w ->
            TransformerFactory.newInstance().newTransformer().apply { setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes") }.transform(DOMSource(doc), StreamResult(w))
        }.toString()
    }

    private fun findById(n: org.w3c.dom.Node, id: String): org.w3c.dom.Element? {
        if (n is org.w3c.dom.Element && n.getAttribute("ID") == id) return n
        val c = n.childNodes
        for (i in 0 until c.length) findById(c.item(i), id)?.let { return it }
        return null
    }
}
