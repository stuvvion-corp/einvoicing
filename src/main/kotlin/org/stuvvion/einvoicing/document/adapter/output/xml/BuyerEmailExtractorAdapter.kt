package org.stuvvion.einvoicing.document.adapter.output.xml

import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.document.application.port.output.BuyerEmailExtractor
import org.w3c.dom.Document

@Component
class BuyerEmailExtractorAdapter : BuyerEmailExtractor {
    private val EMAIL = Regex("^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,190}\\.[A-Za-z]{2,24}$")

        /** Devuelve el primer correo válido de campoAdicional "Email" (admite varios separados por `,` o `;`); rechaza saltos de línea. */
        override fun extract(xml: ByteArray): String? {
            val outer = runCatching { SecureXml.parse(xml) }.getOrNull() ?: return null
            // La respuesta del SRI trae el comprobante como texto (CDATA) dentro de <comprobante>.
            val inner: Document = outer.getElementsByTagName("comprobante").item(0)?.textContent?.trim()?.takeIf { it.startsWith("<") }
                ?.let { runCatching { SecureXml.parse(it.toByteArray(Charsets.UTF_8)) }.getOrNull() } ?: outer
            val fields = inner.getElementsByTagName("campoAdicional")
            for (i in 0 until fields.length) {
                val n = fields.item(i)
                if (n.attributes?.getNamedItem("nombre")?.nodeValue?.trim().equals("Email", true)) {
                    return n.textContent.split(',', ';').map { it.trim() }.firstOrNull { EMAIL.matches(it) }
                }
            }
            return null
        }
}
