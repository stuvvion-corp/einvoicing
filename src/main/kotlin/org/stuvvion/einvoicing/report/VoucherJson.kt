package org.stuvvion.einvoicing.report

import org.stuvvion.einvoicing.document.adapter.output.xml.SecureXml
import org.w3c.dom.Element

/**
 * El comprobante completo como JSON, con los mismos nombres de campo del XML del SRI. Los contenedores repetibles
 * (detalles, pagos, …) siempre son listas, aunque tengan un solo elemento. La firma no se incluye.
 */
object VoucherJson {
    private val LISTS = setOf(
        "detalles", "totalConImpuestos", "impuestos", "pagos", "infoAdicional", "docsSustento", "retenciones",
        "detallesAdicionales", "motivos", "impuestosDocSustento", "reembolsos", "compensaciones",
    )

    fun of(xml: ByteArray): Map<String, Any> {
        val outer = SecureXml.parse(xml).documentElement
        // La respuesta del SRI envuelve el comprobante en <autorizacion><comprobante>.
        val inner = outer.children().firstOrNull { it.tagName == "comprobante" }?.textContent?.trim()?.takeIf { it.startsWith("<") }
        val voucher = inner?.let { SecureXml.parse(it.toByteArray(Charsets.UTF_8)).documentElement } ?: outer
        val authorization = if (inner == null) emptyMap() else outer.children()
            .filter { it.tagName != "comprobante" && it.tagName != "mensajes" }.associate { it.tagName to it.textContent.trim() }
        return buildMap {
            if (authorization.isNotEmpty()) put("autorizacion", authorization)
            put(voucher.tagName, value(voucher))
        }
    }

    private fun value(e: Element): Any {
        val children = e.children().filter { (it.localName ?: it.tagName) != "Signature" }
        val attributes = (0 until e.attributes.length).map { e.attributes.item(it) }
            .filterNot { it.nodeName.startsWith("xmlns") }.associate { "@${it.nodeName}" to it.nodeValue }
        if (e.tagName in LISTS) return children.map(::value)
        if (children.isEmpty()) return if (attributes.isEmpty()) e.textContent.trim() else attributes + ("valor" to e.textContent.trim())
        return attributes + children.groupBy { it.tagName }.mapValues { (_, same) -> if (same.size == 1) value(same[0]) else same.map(::value) }
    }

    private fun Element.children(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
}
