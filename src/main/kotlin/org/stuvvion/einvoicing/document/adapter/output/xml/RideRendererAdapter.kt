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

    private companion object {
        /** CSS 2.1: el mismo documento lo pintan el navegador y OpenHTMLtoPDF, así que la maquetación va con tablas. */
        const val STYLE = "@page{size:A4;margin:12mm}@media screen{body{max-width:760px;margin:0 auto;padding:24px}}" +
            "body{font:10px Helvetica,Arial,sans-serif;line-height:1.45;color:#1a1f2b;background:#fff;margin:0;word-wrap:break-word}" +
            "table{width:100%;border-collapse:collapse;table-layout:fixed}td,th{vertical-align:top;text-align:left}.r{text-align:right}" +
            ".muted{color:#697083}.label{color:#697083;font-size:8px;text-transform:uppercase;letter-spacing:.4px;margin-top:4px}" +
            ".head>tbody>tr>td{width:50%;padding:0}.issuer{padding-right:14px!important}.voucher{border:1px solid #d9dce3;border-radius:6px;padding:12px!important}" +
            ".logo{max-height:70px;max-width:220px;margin-bottom:8px}.name{font-size:16px;font-weight:bold;margin-bottom:2px}" +
            ".title{font-size:14px;margin:6px 0;padding-bottom:6px;border-bottom:2px solid #1a1f2b}.barcode{display:block;width:100%;height:38px;margin-top:4px}" +
            ".warn{color:#b00020;font-weight:bold;border:1px solid #b00020;padding:5px;margin:4px 0}" +
            ".party{margin-top:12px;border:1px solid #d9dce3;background:#f7f8fa}.party td{padding:4px 10px}.party .wide{width:50%}" +
            ".lines{margin-top:12px;-fs-table-paginate:paginate}.lines th{background:#1a1f2b;color:#fff;padding:6px;font-size:9px}" +
            ".lines td{padding:6px;border-bottom:1px solid #e4e6ec}tr{page-break-inside:avoid}" +
            ".foot{margin-top:12px;page-break-inside:avoid}.notes{width:55%;padding:0 14px 0 0}.sums{width:45%;padding:0}" +
            ".section{font-weight:bold;border-bottom:1px solid #d9dce3;padding-bottom:2px;margin:0 0 4px}.notes .section{margin-top:8px}" +
            ".pay td{padding:2px 0}.totals td{padding:3px 6px;border-bottom:1px solid #e4e6ec}.totals td.r{width:32%}" +
            ".totals .grand td{font-size:13px;background:#f1f2f5;border-bottom:2px solid #1a1f2b;padding:7px 6px}" +
            ".prov{margin-top:18px;padding-top:6px;border-top:1px solid #d9dce3;color:#697083;font-size:8px;page-break-inside:avoid}"

        /** Tabla 24 de la ficha técnica del SRI. */
        val PAYMENT_METHODS = mapOf(
            "01" to "Sin utilización del sistema financiero", "15" to "Compensación de deudas", "16" to "Tarjeta de débito",
            "17" to "Dinero electrónico", "18" to "Tarjeta prepago", "19" to "Tarjeta de crédito",
            "20" to "Otros con utilización del sistema financiero", "21" to "Endoso de títulos",
        )
    }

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
        val settlement = child(root, "infoLiquidacionCompra")
        val guide = child(root, "infoGuiaRemision")
        val info = credit ?: debit ?: retention ?: settlement ?: guide ?: child(root, "infoFactura")
        val title = when {
            credit != null -> "NOTA DE CRÉDITO"; debit != null -> "NOTA DE DÉBITO"; retention != null -> "COMPROBANTE DE RETENCIÓN"
            settlement != null -> "LIQUIDACIÓN DE COMPRA"; guide != null -> "GUÍA DE REMISIÓN"; else -> "FACTURA"
        }
        val number = listOf("estab", "ptoEmi", "secuencial").joinToString("-") { tx(infoT, it) }
        val rucProv = additional(root, ProviderInfo.FIELD_NAME) ?: provider.ruc

        val sb = StringBuilder(8192)
        sb.append("<!DOCTYPE html><html lang=\"es\" xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta charset=\"utf-8\"/><title>RIDE ")
            .append(e(number)).append("</title><style>").append(STYLE).append("</style></head><body>")

        // Cabecera: emisor a la izquierda, datos del comprobante a la derecha (formato RIDE del SRI).
        sb.append("<table class=\"head\"><tr><td class=\"issuer\">")
        branding?.logo?.let {
            sb.append("<img class=\"logo\" alt=\"Logo del emisor\" src=\"data:").append(e(branding.logoType ?: "image/png"))
                .append(";base64,").append(java.util.Base64.getEncoder().encodeToString(it)).append("\"/>")
        }
        val tradeName = tx(infoT, "nombreComercial")
        sb.append("<div class=\"name\">").append(e(tradeName.ifEmpty { tx(infoT, "razonSocial") })).append("</div>")
        if (tradeName.isNotEmpty()) sb.append("<div>").append(e(tx(infoT, "razonSocial"))).append("</div>")
        pair(sb, "Dirección matriz", tx(infoT, "dirMatriz"))
        pair(sb, "Dirección sucursal", tx(info, "dirEstablecimiento"))
        pair(sb, "Contribuyente especial No.", tx(info, "contribuyenteEspecial"))
        pair(sb, "Obligado a llevar contabilidad", tx(info, "obligadoContabilidad"))
        tx(infoT, "contribuyenteRimpe").takeIf { it.isNotEmpty() }?.let { sb.append("<div><b>").append(e(it)).append("</b></div>") }
        listOfNotNull(branding?.phone, branding?.email, branding?.website).takeIf { it.isNotEmpty() }
            ?.let { sb.append("<div class=\"muted\">").append(it.joinToString(" · ") { v -> e(v) }).append("</div>") }
        sb.append("</td><td class=\"voucher\">")
        pair(sb, "RUC", tx(infoT, "ruc"))
        sb.append("<div class=\"title\"><b>").append(title).append("</b> No. ").append(e(number)).append("</div>")
        val authNumber = auth?.let { tx(it, "numeroAutorizacion") }
        if (authNumber != null) {
            block(sb, "Número de autorización", authNumber)
            pair(sb, "Fecha de autorización", dateTime(tx(auth, "fechaAutorizacion")))
        } else sb.append("<div class=\"warn\">COMPROBANTE NO AUTORIZADO TODAVÍA — este RIDE no tiene validez tributaria hasta su autorización</div>")
        pair(sb, "Ambiente", if (tx(infoT, "ambiente") == "2") "PRODUCCIÓN" else "PRUEBAS")
        pair(sb, "Emisión", "NORMAL")
        block(sb, "Clave de acceso", tx(infoT, "claveAcceso"))
        barcode(tx(infoT, "claveAcceso"))?.let { sb.append("<img class=\"barcode\" alt=\"Código de barras de la clave de acceso\" src=\"data:image/png;base64,").append(it).append("\"/>") }
        sb.append("</td></tr></table>")

        if (guide != null) {
            guideBody(sb, root, guide)
        } else {
            val (nameTag, idTag) = when {
                retention != null -> "razonSocialSujetoRetenido" to "identificacionSujetoRetenido"
                settlement != null -> "razonSocialProveedor" to "identificacionProveedor"
                else -> "razonSocialComprador" to "identificacionComprador"
            }
            sb.append("<table class=\"party\"><tr><td class=\"wide\">")
            block(sb, when { retention != null -> "Sujeto retenido"; settlement != null -> "Proveedor"; else -> "Cliente" }, tx(info, nameTag))
            sb.append("</td><td>")
            block(sb, "Identificación", tx(info, idTag))
            sb.append("</td><td>")
            block(sb, "Fecha de emisión", tx(info, "fechaEmision"))
            sb.append("</td></tr>")
            val extra = listOf(
                "Dirección" to tx(info, if (settlement != null) "direccionProveedor" else "direccionComprador"),
                "Guía de remisión" to tx(info, "guiaRemision"), "Placa" to tx(info, "placa"), "Período fiscal" to tx(info, "periodoFiscal"),
                "Comprobante que modifica" to tx(info, "numDocModificado").let { if (it.isEmpty()) "" else "$it del ${tx(info, "fechaEmisionDocSustento")}" },
                "Motivo" to tx(info, "motivo"),
            ).filter { it.second.isNotEmpty() }
            if (extra.isNotEmpty()) {
                sb.append("<tr><td colspan=\"3\">")
                extra.forEach { pair(sb, it.first, it.second) }
                sb.append("</td></tr>")
            }
            sb.append("</table>")
        }
        when {
            retention != null -> retentionLines(sb, root)
            debit != null -> debitLines(sb, root)
            guide == null -> detailLines(sb, root)
        }

        // Pie: información adicional y formas de pago a la izquierda; totales a la derecha.
        val extras = elements(child(root, "infoAdicional"), "campoAdicional").filter { it.getAttribute("nombre") != ProviderInfo.FIELD_NAME }
        val payments = elements(child(info, "pagos"), "pago")
        val hasTotals = retention == null && guide == null
        sb.append("<table class=\"foot\"><tr><td class=\"notes\">")
        if (extras.isNotEmpty()) {
            sb.append("<div class=\"section\">Información adicional</div>")
            extras.forEach { pair(sb, it.getAttribute("nombre"), it.textContent) }
        }
        if (payments.isNotEmpty()) {
            sb.append("<div class=\"section\">Forma de pago</div><table class=\"pay\">")
            payments.forEach { p ->
                val code = tx(p, "formaPago")
                val term = tx(p, "plazo").takeIf { it.isNotEmpty() }?.let { " · plazo $it ${tx(p, "unidadTiempo")}" } ?: ""
                sb.append("<tr><td>").append(e(code)).append(" · ").append(e(PAYMENT_METHODS[code] ?: "Otro")).append(e(term))
                    .append("</td><td class=\"r\">").append(e(tx(p, "total"))).append("</td></tr>")
            }
            sb.append("</table>")
        }
        sb.append("</td><td class=\"sums\">")
        if (hasTotals) {
            sb.append("<table class=\"totals\">")
            if (debit != null) {
                total(sb, "Subtotal sin impuestos", tx(debit, "totalSinImpuestos"))
                elements(child(debit, "impuestos"), "impuesto").forEach { taxRow(sb, it) }
                grandTotal(sb, "Valor total", tx(debit, "valorTotal"))
            } else {
                total(sb, "Subtotal sin impuestos", tx(info, "totalSinImpuestos"))
                total(sb, "Descuento", tx(info, "totalDescuento"))
                elements(child(info, "totalConImpuestos"), "totalImpuesto").forEach { taxRow(sb, it) }
                total(sb, "Propina", tx(info, "propina").takeIf { (it.toBigDecimalOrNull()?.signum() ?: 0) != 0 }.orEmpty())
                grandTotal(sb, if (credit != null) "Valor de la modificación" else "Importe total", tx(info, if (credit != null) "valorModificacion" else "importeTotal"))
            }
            sb.append("</table>")
        }
        sb.append("</td></tr></table>")

        if (ownIssued) {
            // Datos del proveedor del sistema (normativa SRI, Anexo 26)
            sb.append("<div class=\"prov\"><b>Proveedor del sistema de facturación electrónica</b><br/>")
                .append(e(provider.softwareName)).append(" — ").append(e(provider.legalName))
                .append(" · <b>RUC Proveedor:</b> ").append(e(rucProv))
            listOfNotNull(provider.address, provider.email, provider.phone).takeIf { it.isNotEmpty() }
                ?.let { sb.append("<br/>").append(it.joinToString(" · ") { v -> e(v) }) }
            sb.append("</div>")
        }
        sb.append("</body></html>")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    /** Etiqueta y valor en una línea; no escribe nada si el valor está vacío. */
    private fun pair(sb: StringBuilder, label: String, value: String) {
        if (value.isNotEmpty()) sb.append("<div><span class=\"muted\">").append(e(label)).append(":</span> ").append(e(value)).append("</div>")
    }

    private fun block(sb: StringBuilder, label: String, value: String) {
        sb.append("<div class=\"label\">").append(e(label)).append("</div><div>").append(e(value)).append("</div>")
    }

    private fun total(sb: StringBuilder, label: String, value: String) {
        if (value.isNotEmpty()) sb.append("<tr><td>").append(e(label)).append("</td><td class=\"r\">").append(e(value)).append("</td></tr>")
    }

    private fun grandTotal(sb: StringBuilder, label: String, value: String) {
        sb.append("<tr class=\"grand\"><td><b>").append(e(label)).append("</b></td><td class=\"r\"><b>").append(e(value)).append("</b></td></tr>")
    }

    private fun taxRow(sb: StringBuilder, t: Element) {
        // La nota de crédito no lleva la tarifa en los totales, solo en cada detalle.
        val rate = number(tx(t, "tarifa"), 0)
        val name = when (tx(t, "codigo")) { "3" -> "ICE "; "5" -> "IRBPNR "; else -> "IVA " }
        total(sb, name + (if (rate.isEmpty()) "" else "$rate% ") + "(base ${tx(t, "baseImponible")})", tx(t, "valor"))
    }

    /** `2026-12-31T10:15:30-05:00` → `31/12/2026 10:15:30`; cualquier otro formato se muestra tal cual. */
    private fun dateTime(value: String): String = runCatching {
        java.time.OffsetDateTime.parse(value).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss"))
    }.getOrDefault(value)

    /** Quita ceros sobrantes (el XML lleva 6 decimales) conservando al menos [decimals]. */
    private fun number(value: String, decimals: Int): String {
        val n = value.toBigDecimalOrNull() ?: return value
        val short = n.stripTrailingZeros()
        return (if (short.scale() < decimals) short.setScale(decimals) else short).toPlainString()
    }

    private fun detailLines(sb: StringBuilder, root: Element) {
        sb.append("<table class=\"lines\"><thead><tr><th style=\"width:15%\">Código</th><th style=\"width:37%\">Descripción</th><th class=\"r\" style=\"width:10%\">Cant.</th>")
            .append("<th class=\"r\" style=\"width:14%\">P. unit.</th><th class=\"r\" style=\"width:10%\">Desc.</th><th class=\"r\" style=\"width:14%\">Total</th></tr></thead><tbody>")
        elements(child(root, "detalles"), "detalle").forEach { d ->
            sb.append("<tr><td>").append(e(tx(d, "codigoPrincipal").ifEmpty { tx(d, "codigoInterno") })).append("</td><td>").append(e(tx(d, "descripcion")))
            elements(child(d, "detallesAdicionales"), "detAdicional").forEach { x ->
                sb.append("<div class=\"muted\">").append(e(x.getAttribute("nombre"))).append(": ").append(e(x.getAttribute("valor"))).append("</div>")
            }
            sb.append("</td><td class=\"r\">").append(e(number(tx(d, "cantidad"), 0))).append("</td><td class=\"r\">").append(e(number(tx(d, "precioUnitario"), 2)))
                .append("</td><td class=\"r\">").append(e(tx(d, "descuento"))).append("</td><td class=\"r\">").append(e(tx(d, "precioTotalSinImpuesto"))).append("</td></tr>")
        }
        sb.append("</tbody></table>")
    }

    private fun guideBody(sb: StringBuilder, root: Element, info: Element) {
        sb.append("<table class=\"party\"><tr><td>")
        pair(sb, "Transportista", "${tx(info, "razonSocialTransportista")} — ${tx(info, "rucTransportista")}")
        pair(sb, "Placa", tx(info, "placa"))
        pair(sb, "Punto de partida", tx(info, "dirPartida"))
        pair(sb, "Transporte", "del ${tx(info, "fechaIniTransporte")} al ${tx(info, "fechaFinTransporte")}")
        sb.append("</td></tr></table>")
        elements(child(root, "destinatarios"), "destinatario").forEach { d ->
            sb.append("<table class=\"party\"><tr><td>")
            pair(sb, "Destinatario", "${tx(d, "razonSocialDestinatario")} — ${tx(d, "identificacionDestinatario")}")
            pair(sb, "Dirección", tx(d, "dirDestinatario"))
            pair(sb, "Motivo del traslado", tx(d, "motivoTraslado"))
            pair(sb, "Documento sustento", tx(d, "numDocSustento"))
            sb.append("</td></tr></table><table class=\"lines\"><thead><tr><th style=\"width:20%\">Código</th><th style=\"width:65%\">Descripción</th><th class=\"r\" style=\"width:15%\">Cant.</th></tr></thead><tbody>")
            elements(child(d, "detalles"), "detalle").forEach {
                sb.append("<tr><td>").append(e(tx(it, "codigoInterno"))).append("</td><td>").append(e(tx(it, "descripcion")))
                    .append("</td><td class=\"r\">").append(e(number(tx(it, "cantidad"), 0))).append("</td></tr>")
            }
            sb.append("</tbody></table>")
        }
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
        sb.append("<table class=\"lines\"><tr><th>Documento</th><th>Impuesto</th><th>Código</th><th class=\"r\">Base</th><th class=\"r\">%</th><th class=\"r\">Valor retenido</th></tr>")
        lines.forEach { (doc, r) ->
            val tax = when (tx(r, "codigo")) { "1" -> "Renta"; "2" -> "IVA"; "6" -> "ISD"; else -> tx(r, "codigo") }
            sb.append("<tr><td>").append(e(doc)).append("</td><td>").append(e(tax)).append("</td><td>").append(e(tx(r, "codigoRetencion")))
                .append("</td><td class=\"r\">").append(e(tx(r, "baseImponible"))).append("</td><td class=\"r\">").append(e(tx(r, "porcentajeRetener")))
                .append("</td><td class=\"r\">").append(e(tx(r, "valorRetenido"))).append("</td></tr>")
        }
        sb.append("</table>")
    }

    private fun debitLines(sb: StringBuilder, root: Element) {
        sb.append("<table class=\"lines\"><tr><th style=\"width:80%\">Razón</th><th class=\"r\" style=\"width:20%\">Valor</th></tr>")
        elements(child(root, "motivos"), "motivo").forEach {
            sb.append("<tr><td>").append(e(tx(it, "razon"))).append("</td><td class=\"r\">").append(e(tx(it, "valor"))).append("</td></tr>")
        }
        sb.append("</table>")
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
