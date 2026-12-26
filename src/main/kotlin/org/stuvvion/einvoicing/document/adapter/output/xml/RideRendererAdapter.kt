package org.stuvvion.einvoicing.document.adapter.output.xml

import org.stuvvion.einvoicing.issuer.branding.IssuerBranding
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.document.application.port.output.RideRenderer
import org.stuvvion.einvoicing.provider.ProviderInfo
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * RIDE en HTML (imprimible/convertible a PDF por el cliente). Incluye de forma visible los datos del proveedor
 * del sistema de facturación (Anexo 26, ficha SRI v2.34, ejemplo de formato RIDE). Incluye código de barras Code 128 de la clave de acceso (formato RIDE del SRI) y salida PDF; el HTML es XHTML bien formado.
 * Todo texto proviene del XML y se escapa: el XML es entrada no confiable.
 */
@Component
class RideRendererAdapter(private val provider: ProviderInfo) : RideRenderer {

    override fun renderHtml(xml: ByteArray, branding: IssuerBranding?): ByteArray = html(xml, branding, ownIssued = true)

    private fun html(xml: ByteArray, branding: IssuerBranding?, ownIssued: Boolean): ByteArray {
        val outer = SecureXml.parse(xml)
        // El artefacto autorizado es <autorizacion> con el comprobante firmado dentro de <comprobante>.
        val auth = outer.documentElement.takeIf { it.localName == "autorizacion" || it.tagName == "autorizacion" }
        val inner = auth?.let { tx(it, "comprobante") }?.trim()?.takeIf { it.startsWith("<") }
        val doc: Document = inner?.let { SecureXml.parse(it.toByteArray(Charsets.UTF_8)) } ?: outer
        val root = doc.documentElement
        val infoT = child(root, "infoTributaria")
        val credit = child(root, "infoNotaCredito")
        val debit = child(root, "infoNotaDebito")
        val retention = child(root, "infoCompRetencion")
        val infoF = credit ?: debit ?: retention ?: child(root, "infoFactura")
        val title = when { credit != null -> "NOTA DE CRÉDITO"; debit != null -> "NOTA DE DÉBITO"; retention != null -> "COMPROBANTE DE RETENCIÓN"; else -> "FACTURA" }
        val authNumber = auth?.let { tx(it, "numeroAutorizacion") }
        val authDate = auth?.let { tx(it, "fechaAutorizacion") }
        val rucProv = additional(root, ProviderInfo.FIELD_NAME) ?: provider.ruc

        val sb = StringBuilder(8192)
        sb.append("<!DOCTYPE html><html lang=\"es\" xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta charset=\"utf-8\"/><title>RIDE ")
            .append(e(tx(infoT, "estab"))).append('-').append(e(tx(infoT, "ptoEmi"))).append('-').append(e(tx(infoT, "secuencial")))
            .append("</title><style>body{font:12px Arial,sans-serif;margin:24px;color:#111}table{border-collapse:collapse;width:100%}")
            .append("td,th{border:1px solid #999;padding:4px;text-align:left}.r{text-align:right}.box{border:1px solid #999;padding:8px;margin-bottom:8px}")
            .append(".prov{background:#f3f3f3}.warn{color:#a00;font-weight:bold}</style></head><body>")
        sb.append("<div class=\"box\">")
        branding?.logo?.let {
            sb.append("<img alt=\"Logo del emisor\" style=\"max-height:70px;max-width:240px\" src=\"data:").append(e(branding.logoType ?: "image/png"))
                .append(";base64,").append(java.util.Base64.getEncoder().encodeToString(it)).append("\"/><br/>")
        }
        sb.append("<b>").append(e(tx(infoT, "razonSocial"))).append("</b><br/>RUC: ").append(e(tx(infoT, "ruc")))
            .append("<br/>Dir. Matriz: ").append(e(tx(infoT, "dirMatriz")))
        listOfNotNull(branding?.phone, branding?.email, branding?.website).takeIf { it.isNotEmpty() }
            ?.let { sb.append("<br/>").append(it.joinToString(" · ") { v -> e(v) }) }
        sb.append("</div>")
        sb.append("<div class=\"box\"><b>").append(title).append("</b> No. ").append(e(tx(infoT, "estab"))).append('-').append(e(tx(infoT, "ptoEmi")))
            .append('-').append(e(tx(infoT, "secuencial")))
            .append("<br/>Ambiente: ").append(if (tx(infoT, "ambiente") == "2") "PRODUCCIÓN" else "PRUEBAS")
            .append("<br/>Clave de acceso: ").append(e(tx(infoT, "claveAcceso")))
        barcode(tx(infoT, "claveAcceso"))?.let { sb.append("<br/><img alt=\"Código de barras de la clave de acceso\" style=\"height:40px;width:420px\" src=\"data:image/png;base64,").append(it).append("\"/>") }
        if (authNumber != null) sb.append("<br/>Número de autorización: ").append(e(authNumber)).append("<br/>Fecha de autorización: ").append(e(authDate ?: ""))
        else sb.append("<br/><span class=\"warn\">COMPROBANTE NO AUTORIZADO TODAVÍA — este RIDE no tiene validez tributaria hasta su autorización</span>")
        sb.append("</div>")
        sb.append("<div class=\"box\">Fecha de emisión: ").append(e(tx(infoF, "fechaEmision")))
            .append(if (retention != null) "<br/>Sujeto retenido: " else "<br/>Cliente: ")
            .append(e(tx(infoF, if (retention != null) "razonSocialSujetoRetenido" else "razonSocialComprador"))).append(" — ")
            .append(e(tx(infoF, if (retention != null) "identificacionSujetoRetenido" else "identificacionComprador")))
        tx(infoF, "placa").takeIf { it.isNotEmpty() }?.let { sb.append("<br/>Placa: ").append(e(it)) }
        if (credit != null) sb.append("<br/>Comprobante que modifica: ").append(e(tx(credit, "numDocModificado"))).append(" del ").append(e(tx(credit, "fechaEmisionDocSustento")))
            .append("<br/>Motivo: ").append(e(tx(credit, "motivo")))
        sb.append("</div>")
        when {
            retention != null -> retentionLines(sb, root)
            debit != null -> debitLines(sb, root, debit)
            else -> {
                sb.append("<table><tr><th>Código</th><th>Descripción</th><th class=\"r\">Cant.</th><th class=\"r\">P. Unit.</th><th class=\"r\">Desc.</th><th class=\"r\">Total</th></tr>")
                elements(child(root, "detalles"), "detalle").forEach { d ->
                    sb.append("<tr><td>").append(e(tx(d, "codigoPrincipal").ifEmpty { tx(d, "codigoInterno") })).append("</td><td>").append(e(tx(d, "descripcion")))
                        .append("</td><td class=\"r\">").append(e(tx(d, "cantidad"))).append("</td><td class=\"r\">").append(e(tx(d, "precioUnitario")))
                        .append("</td><td class=\"r\">").append(e(tx(d, "descuento"))).append("</td><td class=\"r\">").append(e(tx(d, "precioTotalSinImpuesto"))).append("</td></tr>")
                }
                sb.append("</table><table style=\"width:50%;margin-left:auto;margin-top:8px\">")
                sb.append("<tr><td>Subtotal sin impuestos</td><td class=\"r\">").append(e(tx(infoF, "totalSinImpuestos"))).append("</td></tr>")
                elements(child(infoF, "totalConImpuestos"), "totalImpuesto").forEach { t ->
                    // La nota de crédito no lleva la tarifa en los totales, solo en cada detalle.
                    val rate = tx(t, "tarifa")
                    val name = when (tx(t, "codigo")) { "3" -> "ICE "; "5" -> "IRBPNR "; else -> "IVA " }
                    sb.append("<tr><td>").append(name).append(if (rate.isEmpty()) "" else e(rate) + "% ").append("(base ").append(e(tx(t, "baseImponible"))).append(")</td><td class=\"r\">").append(e(tx(t, "valor"))).append("</td></tr>")
                }
                sb.append("<tr><td><b>").append(if (credit != null) "Valor de la modificación" else "Importe total").append("</b></td><td class=\"r\"><b>").append(e(tx(infoF, if (credit != null) "valorModificacion" else "importeTotal"))).append("</b></td></tr></table>")
            }
        }
        val extras = elements(child(root, "infoAdicional"), "campoAdicional").filter { it.getAttribute("nombre") != ProviderInfo.FIELD_NAME }
        if (extras.isNotEmpty()) {
            sb.append("<div class=\"box\"><b>Información adicional</b>")
            extras.forEach { sb.append("<br/>").append(e(it.getAttribute("nombre"))).append(": ").append(e(it.textContent)) }
            sb.append("</div>")
        }
        if (ownIssued) {
            // Datos del proveedor del sistema (normativa SRI, Anexo 26)
            sb.append("<div class=\"box prov\"><b>Proveedor del sistema de facturación electrónica</b><br/>")
                .append(e(provider.softwareName)).append(" — ").append(e(provider.legalName))
                .append("<br/><b>RUC Proveedor:</b> ").append(e(rucProv))
            provider.address?.let { sb.append("<br/>").append(e(it)) }
            provider.email?.let { sb.append("<br/>").append(e(it)) }
            provider.phone?.let { sb.append(" · ").append(e(it)) }
            sb.append("</div>")
        }
        sb.append("</body></html>")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    /** PDF del RIDE: mismo XHTML renderizado con OpenHTMLtoPDF. Sin acceso a red ni a archivos: todo el contenido es el documento. */
    override fun renderPdf(xml: ByteArray, branding: IssuerBranding?): ByteArray = pdf(renderHtml(xml, branding))

    override fun renderReceivedPdf(xml: ByteArray): ByteArray = pdf(html(xml, null, ownIssued = false))

    private fun pdf(document: ByteArray): ByteArray {
        val html = String(document, Charsets.UTF_8)
        return java.io.ByteArrayOutputStream().use { out ->
            com.openhtmltopdf.pdfboxout.PdfRendererBuilder().useFastMode().withHtmlContent(html, null).toStream(out).run()
            out.toByteArray()
        }
    }

    private fun retentionLines(sb: StringBuilder, root: Element) {
        // La versión 2.0 agrupa las retenciones por documento de sustento; la 1.0 las lista sueltas.
        val lines = elements(child(root, "docsSustento"), "docSustento").flatMap { doc ->
            elements(child(doc, "retenciones"), "retencion").map { tx(doc, "numDocSustento") to it }
        } + elements(child(root, "impuestos"), "impuesto").map { tx(it, "numDocSustento") to it }
        sb.append("<table><tr><th>Documento</th><th>Impuesto</th><th>Código</th><th class=\"r\">Base</th><th class=\"r\">%</th><th class=\"r\">Valor retenido</th></tr>")
        lines.forEach { (doc, r) ->
            val tax = when (tx(r, "codigo")) { "1" -> "Renta"; "2" -> "IVA"; "6" -> "ISD"; else -> tx(r, "codigo") }
            sb.append("<tr><td>").append(e(doc)).append("</td><td>").append(e(tax)).append("</td><td>").append(e(tx(r, "codigoRetencion")))
                .append("</td><td class=\"r\">").append(e(tx(r, "baseImponible"))).append("</td><td class=\"r\">").append(e(tx(r, "porcentajeRetener")))
                .append("</td><td class=\"r\">").append(e(tx(r, "valorRetenido"))).append("</td></tr>")
        }
        sb.append("</table>")
    }

    private fun debitLines(sb: StringBuilder, root: Element, info: Element) {
        sb.append("<div class=\"box\">Comprobante que modifica: ").append(e(tx(info, "numDocModificado")))
            .append(" del ").append(e(tx(info, "fechaEmisionDocSustento"))).append("</div>")
        sb.append("<table><tr><th>Razón</th><th class=\"r\">Valor</th></tr>")
        elements(child(root, "motivos"), "motivo").forEach {
            sb.append("<tr><td>").append(e(tx(it, "razon"))).append("</td><td class=\"r\">").append(e(tx(it, "valor"))).append("</td></tr>")
        }
        sb.append("<tr><td><b>Valor total</b></td><td class=\"r\"><b>").append(e(tx(info, "valorTotal"))).append("</b></td></tr></table>")
    }

    /** Code 128 de la clave de acceso (49 dígitos). Si la clave no es numérica de 49 dígitos no se dibuja (nunca se codifica texto arbitrario). */
    private fun barcode(key: String): String? {
        if (!Regex("^[0-9]{49}$").matches(key)) return null
        val m = com.google.zxing.oned.Code128Writer().encode(key, com.google.zxing.BarcodeFormat.CODE_128, 0, 1)
        val img = java.awt.image.BufferedImage(m.width * 2, 60, java.awt.image.BufferedImage.TYPE_BYTE_BINARY)
        for (x in 0 until img.width) for (y in 0 until img.height) img.setRGB(x, y, if (m[x / 2, 0]) 0x000000 else 0xFFFFFF)
        return java.io.ByteArrayOutputStream().use { o -> javax.imageio.ImageIO.write(img, "png", o); java.util.Base64.getEncoder().encodeToString(o.toByteArray()) }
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
