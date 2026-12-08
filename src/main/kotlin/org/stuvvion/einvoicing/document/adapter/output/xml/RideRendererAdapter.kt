package org.stuvvion.einvoicing.document.adapter.output.xml

import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.document.application.port.output.RideRenderer
import org.stuvvion.einvoicing.provider.ProviderInfo
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * RIDE en HTML (imprimible/convertible a PDF por el cliente). Incluye de forma visible los datos del proveedor
 * del sistema de facturación (Anexo 26, ficha SRI v2.34, ejemplo de formato RIDE). Sin código de barras todavía (PENDIENTE).
 * Todo texto proviene del XML y se escapa: el XML es entrada no confiable.
 */
@Component
class RideRendererAdapter(private val provider: ProviderInfo) : RideRenderer {

    override fun renderHtml(xml: ByteArray): ByteArray {
        val outer = SecureXml.parse(xml)
        // El artefacto autorizado es <autorizacion> con el comprobante firmado dentro de <comprobante>.
        val auth = outer.documentElement.takeIf { it.localName == "autorizacion" || it.tagName == "autorizacion" }
        val inner = auth?.let { tx(it, "comprobante") }?.trim()?.takeIf { it.startsWith("<") }
        val doc: Document = inner?.let { SecureXml.parse(it.toByteArray(Charsets.UTF_8)) } ?: outer
        val root = doc.documentElement
        val infoT = child(root, "infoTributaria")
        val infoF = child(root, "infoFactura")
        val authNumber = auth?.let { tx(it, "numeroAutorizacion") }
        val authDate = auth?.let { tx(it, "fechaAutorizacion") }
        val rucProv = additional(root, ProviderInfo.FIELD_NAME) ?: provider.ruc

        val sb = StringBuilder(8192)
        sb.append("<!DOCTYPE html><html lang=\"es\"><head><meta charset=\"utf-8\"><title>RIDE ")
            .append(e(tx(infoT, "estab"))).append('-').append(e(tx(infoT, "ptoEmi"))).append('-').append(e(tx(infoT, "secuencial")))
            .append("</title><style>body{font:12px Arial,sans-serif;margin:24px;color:#111}table{border-collapse:collapse;width:100%}")
            .append("td,th{border:1px solid #999;padding:4px;text-align:left}.r{text-align:right}.box{border:1px solid #999;padding:8px;margin-bottom:8px}")
            .append(".prov{background:#f3f3f3}.warn{color:#a00;font-weight:bold}</style></head><body>")
        sb.append("<div class=\"box\"><b>").append(e(tx(infoT, "razonSocial"))).append("</b><br>RUC: ").append(e(tx(infoT, "ruc")))
            .append("<br>Dir. Matriz: ").append(e(tx(infoT, "dirMatriz"))).append("</div>")
        sb.append("<div class=\"box\"><b>FACTURA</b> No. ").append(e(tx(infoT, "estab"))).append('-').append(e(tx(infoT, "ptoEmi")))
            .append('-').append(e(tx(infoT, "secuencial")))
            .append("<br>Ambiente: ").append(if (tx(infoT, "ambiente") == "2") "PRODUCCIÓN" else "PRUEBAS")
            .append("<br>Clave de acceso: ").append(e(tx(infoT, "claveAcceso")))
        if (authNumber != null) sb.append("<br>Número de autorización: ").append(e(authNumber)).append("<br>Fecha de autorización: ").append(e(authDate ?: ""))
        else sb.append("<br><span class=\"warn\">COMPROBANTE NO AUTORIZADO TODAVÍA — este RIDE no tiene validez tributaria hasta su autorización</span>")
        sb.append("</div>")
        sb.append("<div class=\"box\">Fecha de emisión: ").append(e(tx(infoF, "fechaEmision")))
            .append("<br>Cliente: ").append(e(tx(infoF, "razonSocialComprador"))).append(" — ").append(e(tx(infoF, "identificacionComprador"))).append("</div>")
        sb.append("<table><tr><th>Código</th><th>Descripción</th><th class=\"r\">Cant.</th><th class=\"r\">P. Unit.</th><th class=\"r\">Desc.</th><th class=\"r\">Total</th></tr>")
        elements(child(root, "detalles"), "detalle").forEach { d ->
            sb.append("<tr><td>").append(e(tx(d, "codigoPrincipal"))).append("</td><td>").append(e(tx(d, "descripcion")))
                .append("</td><td class=\"r\">").append(e(tx(d, "cantidad"))).append("</td><td class=\"r\">").append(e(tx(d, "precioUnitario")))
                .append("</td><td class=\"r\">").append(e(tx(d, "descuento"))).append("</td><td class=\"r\">").append(e(tx(d, "precioTotalSinImpuesto"))).append("</td></tr>")
        }
        sb.append("</table><table style=\"width:50%;margin-left:auto;margin-top:8px\">")
        sb.append("<tr><td>Subtotal sin impuestos</td><td class=\"r\">").append(e(tx(infoF, "totalSinImpuestos"))).append("</td></tr>")
        elements(child(infoF, "totalConImpuestos"), "totalImpuesto").forEach { t ->
            sb.append("<tr><td>IVA ").append(e(tx(t, "tarifa"))).append("% (base ").append(e(tx(t, "baseImponible"))).append(")</td><td class=\"r\">").append(e(tx(t, "valor"))).append("</td></tr>")
        }
        sb.append("<tr><td><b>Importe total</b></td><td class=\"r\"><b>").append(e(tx(infoF, "importeTotal"))).append("</b></td></tr></table>")
        val extras = elements(child(root, "infoAdicional"), "campoAdicional").filter { it.getAttribute("nombre") != ProviderInfo.FIELD_NAME }
        if (extras.isNotEmpty()) {
            sb.append("<div class=\"box\"><b>Información adicional</b>")
            extras.forEach { sb.append("<br>").append(e(it.getAttribute("nombre"))).append(": ").append(e(it.textContent)) }
            sb.append("</div>")
        }
        // Datos del proveedor del sistema (normativa SRI, Anexo 26)
        sb.append("<div class=\"box prov\"><b>Proveedor del sistema de facturación electrónica</b><br>")
            .append(e(provider.softwareName)).append(" — ").append(e(provider.legalName))
            .append("<br><b>RUC Proveedor:</b> ").append(e(rucProv))
        provider.address?.let { sb.append("<br>").append(e(it)) }
        provider.email?.let { sb.append("<br>").append(e(it)) }
        provider.phone?.let { sb.append(" · ").append(e(it)) }
        sb.append("</div></body></html>")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun child(p: Element?, name: String): Element? {
        if (p == null) return null
        val n = p.childNodes
        for (i in 0 until n.length) (n.item(i) as? Element)?.let { if (it.localName == name || it.tagName == name) return it }
        return null
    }
    private fun elements(p: Element?, name: String): List<Element> {
        if (p == null) return emptyList()
        val n = p.childNodes
        return (0 until n.length).mapNotNull { n.item(it) as? Element }.filter { it.localName == name || it.tagName == name }
    }
    private fun tx(p: Element?, name: String): String = child(p, name)?.textContent ?: ""
    private fun additional(root: Element, field: String): String? =
        elements(child(root, "infoAdicional"), "campoAdicional").firstOrNull { it.getAttribute("nombre") == field }?.textContent?.trim()

    private fun e(s: String): String = buildString(s.length + 8) {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> append("&quot;"); '\'' -> append("&#39;")
            else -> append(c)
        }
    }
}
