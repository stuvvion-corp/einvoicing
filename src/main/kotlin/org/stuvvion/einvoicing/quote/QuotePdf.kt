package org.stuvvion.einvoicing.quote

import java.io.ByteArrayOutputStream
import java.time.format.DateTimeFormatter
import org.stuvvion.einvoicing.document.domain.model.ExtraTaxes
import org.stuvvion.einvoicing.document.domain.model.InvoiceData
import org.stuvvion.einvoicing.document.domain.model.InvoiceTotals
import org.stuvvion.einvoicing.issuer.branding.IssuerBranding
import org.stuvvion.einvoicing.issuer.domain.model.Issuer

/** Proforma en PDF. Todo texto se escapa: viene de quien la llena. */
object QuotePdf {
    private val date = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    fun html(number: Long, issuer: Issuer, branding: IssuerBranding?, data: InvoiceData, totals: InvoiceTotals, validUntil: java.time.LocalDate): String {
        val sb = StringBuilder(4096)
        sb.append("<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta charset=\"utf-8\"/><style>body{font:12px Helvetica,sans-serif;margin:24px;color:#111}")
            .append("table{border-collapse:collapse;width:100%}td,th{border:1px solid #999;padding:4px;text-align:left}.r{text-align:right}")
            .append(".box{border:1px solid #999;padding:8px;margin-bottom:8px}</style></head><body><div class=\"box\">")
        branding?.logo?.let {
            sb.append("<img alt=\"Logo\" style=\"max-height:70px;max-width:240px\" src=\"data:").append(e(branding.logoType ?: "image/png"))
                .append(";base64,").append(java.util.Base64.getEncoder().encodeToString(it)).append("\"/><br/>")
        }
        sb.append("<b>").append(e(issuer.tradeName?.takeIf { it.isNotBlank() } ?: issuer.legalName)).append("</b><br/>")
            .append(e(issuer.legalName)).append(" · RUC ").append(e(issuer.ruc)).append("<br/>").append(e(issuer.matrixAddress))
        listOfNotNull(branding?.phone, branding?.email, branding?.website).takeIf { it.isNotEmpty() }
            ?.let { sb.append("<br/>").append(it.joinToString(" · ") { v -> e(v) }) }
        sb.append("</div><div class=\"box\"><b>PROFORMA No. ").append(number).append("</b><br/>Fecha: ").append(data.issueDate.format(date))
            .append("<br/>Válida hasta: ").append(validUntil.format(date)).append("<br/>Cliente: ").append(e(data.buyer.name))
            .append(" — ").append(e(data.buyer.id)).append("</div>")
        sb.append("<table><tr><th>Código</th><th>Descripción</th><th class=\"r\">Cant.</th><th class=\"r\">P. Unit.</th><th class=\"r\">Desc.</th><th class=\"r\">Total</th></tr>")
        totals.lines.forEach { l ->
            sb.append("<tr><td>").append(e(l.line.mainCode)).append("</td><td>").append(e(l.line.description))
                .append("</td><td class=\"r\">").append(l.line.quantity.toPlainString()).append("</td><td class=\"r\">").append(l.line.unitPrice.toPlainString())
                .append("</td><td class=\"r\">").append(l.line.discount.toPlainString()).append("</td><td class=\"r\">").append(l.netTotal.toPlainString()).append("</td></tr>")
        }
        sb.append("</table><table style=\"width:50%;margin-left:auto;margin-top:8px\"><tr><td>Subtotal sin impuestos</td><td class=\"r\">")
            .append(totals.subtotalWithoutTaxes.toPlainString()).append("</td></tr>")
        totals.taxTotals.forEach { t ->
            val name = when (t.taxCode) { ExtraTaxes.ICE_CODE -> "ICE"; ExtraTaxes.IRBPNR_CODE -> "IRBPNR"; else -> "IVA ${t.rate.stripTrailingZeros().toPlainString()}%" }
            sb.append("<tr><td>").append(name).append("</td><td class=\"r\">").append(t.amount.toPlainString()).append("</td></tr>")
        }
        sb.append("<tr><td><b>Total</b></td><td class=\"r\"><b>").append(totals.grandTotal.toPlainString())
            .append("</b></td></tr></table><p>Esta proforma no es un comprobante tributario.</p></body></html>")
        return sb.toString()
    }

    fun pdf(html: String): ByteArray = ByteArrayOutputStream().use { out ->
        com.openhtmltopdf.pdfboxout.PdfRendererBuilder().useFastMode().withHtmlContent(html, null).toStream(out).run()
        out.toByteArray()
    }

    private fun e(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .filter { it == '\n' || it == '\t' || !it.isISOControl() }
}
