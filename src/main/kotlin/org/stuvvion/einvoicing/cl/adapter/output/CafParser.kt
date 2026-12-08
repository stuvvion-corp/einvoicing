package org.stuvvion.einvoicing.cl.adapter.output

import org.stuvvion.einvoicing.cl.domain.Caf
import org.stuvvion.einvoicing.document.adapter.output.xml.SecureXml
import org.stuvvion.einvoicing.shared.ValidationException
import org.w3c.dom.Element
import java.io.StringReader
import java.nio.charset.Charset
import java.security.KeyFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import java.io.StringWriter

/**
 * Lee el archivo de folios (AUTORIZACION) descargado del SII: <AUTORIZACION><CAF version="1.0"><DA>…</DA><FRMA>…</FRMA></CAF>
 * <RSASK>PEM</RSASK><RSAPUBK>PEM</RSAPUBK></AUTORIZACION>. POR VALIDAR contra un CAF real de certificación.
 */
object CafParser {
    fun parse(bytes: ByteArray): Caf {
        val doc = try { SecureXml.parse(bytes, namespaceAware = false) } catch (e: Exception) { throw ValidationException(listOf("CAF inválido: XML mal formado")) }
        val root = doc.documentElement
        if (root.tagName != "AUTORIZACION") throw ValidationException(listOf("CAF inválido: raíz distinta de AUTORIZACION"))
        val caf = first(root, "CAF") ?: throw ValidationException(listOf("CAF inválido: falta <CAF>"))
        val da = first(caf, "DA") ?: throw ValidationException(listOf("CAF inválido: falta <DA>"))
        val rng = first(da, "RNG") ?: throw ValidationException(listOf("CAF inválido: falta <RNG>"))
        val pem = first(root, "RSASK")?.textContent?.trim() ?: throw ValidationException(listOf("CAF inválido: falta <RSASK>"))
        val key = try {
            val b64 = pem.replace(Regex("-----[A-Z ]+-----"), "").replace(Regex("\\s"), "")
            val der = Base64.getDecoder().decode(b64)
            KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs1ToPkcs8IfNeeded(pem, der)))
        } catch (e: Exception) { throw ValidationException(listOf("CAF inválido: clave privada ilegible")) }
        val tipo = first(da, "TD")?.textContent?.trim()?.toIntOrNull() ?: throw ValidationException(listOf("CAF inválido: falta <TD>"))
        val d = first(rng, "D")?.textContent?.trim()?.toLongOrNull(); val h = first(rng, "H")?.textContent?.trim()?.toLongOrNull()
        if (d == null || h == null || d > h) throw ValidationException(listOf("CAF inválido: rango de folios"))
        return Caf(
            first(da, "RE")?.textContent?.trim() ?: "", tipo, d, h, first(da, "FA")?.textContent?.trim() ?: "",
            first(da, "IDK")?.textContent?.trim() ?: "", serialize(caf), key,
        )
    }

    private fun first(p: Element, n: String): Element? {
        val l = p.getElementsByTagName(n); return if (l.length > 0) l.item(0) as Element else null
    }

    private fun serialize(e: Element): String {
        val t = TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes"); setOutputProperty(OutputKeys.ENCODING, "ISO-8859-1")
        }
        return StringWriter().also { t.transform(DOMSource(e), StreamResult(it)) }.toString()
    }

    /** El SII entrega PKCS#1 ("BEGIN RSA PRIVATE KEY"); se envuelve en PKCS#8 para el JDK. */
    private fun pkcs1ToPkcs8IfNeeded(pem: String, der: ByteArray): ByteArray {
        if (!pem.contains("RSA PRIVATE KEY")) return der
        fun len(n: Int): ByteArray = when {
            n < 128 -> byteArrayOf(n.toByte())
            n < 256 -> byteArrayOf(0x81.toByte(), n.toByte())
            else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
        }
        val algId = byteArrayOf(0x30, 0x0d, 0x06, 0x09, 0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x01, 0x01, 0x05, 0x00)
        val ver = byteArrayOf(0x02, 0x01, 0x00)
        val oct = byteArrayOf(0x04) + len(der.size) + der
        val body = ver + algId + oct
        return byteArrayOf(0x30) + len(body.size) + body
    }
}
