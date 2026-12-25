package org.stuvvion.einvoicing.voucher.adapter.output

import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.issuer.domain.model.*
import org.stuvvion.einvoicing.provider.ProviderInfo
import org.stuvvion.einvoicing.voucher.application.VoucherXmlBuilder
import org.stuvvion.einvoicing.voucher.domain.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * XML de notas, retención, guía y liquidación con el orden de los XSD del SRI. Cada estructura se verificó con xmllint contra los
 * XSD empaquetados (src/test/resources/golden/<tipo>_minimo.xml) y además se valida en la emisión (XsdValidator). Sin ICE/IRBPNR.
 */
@Component
class VoucherXmlBuilderAdapter(private val provider: ProviderInfo) : VoucherXmlBuilder {
    private val fmt = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private fun d(x: LocalDate) = x.format(fmt)

    override fun build(issuer: Issuer, establishment: Establishment, point: EmissionPoint, doc: FiscalDocument, data: VoucherData): ByteArray {
        val w = Xml()
        val root = when (data) {
            is CreditNoteData -> "notaCredito"; is DebitNoteData -> "notaDebito"; is WithholdingData -> "comprobanteRetencion"
            is DispatchGuideData -> "guiaRemision"; is PurchaseSettlementData -> "liquidacionCompra"
        }
        w.raw("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        w.open(root, "id=\"comprobante\" version=\"${doc.schemaVersion}\"")
        tributaria(w, issuer, establishment, point, doc)
        when (data) {
            is CreditNoteData -> credit(w, issuer, establishment, data)
            is DebitNoteData -> debit(w, issuer, establishment, data)
            is WithholdingData -> withholding(w, issuer, establishment, data)
            is DispatchGuideData -> guide(w, issuer, establishment, data)
            is PurchaseSettlementData -> settlement(w, issuer, establishment, data)
        }
        // Anexo 26 (ficha v2.34): RUC Proveedor siempre al final de infoAdicional.
        val extra = LinkedHashMap(data.additionalInfo); extra[ProviderInfo.FIELD_NAME] = provider.ruc
        w.open("infoAdicional")
        extra.forEach { (k, v) -> w.raw("<campoAdicional nombre=\"${Xml.esc(k)}\">${Xml.esc(v)}</campoAdicional>") }
        w.close("infoAdicional")
        w.close(root)
        return w.toString().toByteArray(Charsets.UTF_8)
    }

    private fun tributaria(w: Xml, i: Issuer, e: Establishment, p: EmissionPoint, doc: FiscalDocument) {
        w.open("infoTributaria")
        w.t("ambiente", doc.environment.code.toString()); w.t("tipoEmision", "1"); w.t("razonSocial", i.legalName)
        i.tradeName?.takeIf { it.isNotBlank() }?.let { w.t("nombreComercial", it) }
        w.t("ruc", i.ruc); w.t("claveAcceso", doc.accessKey.value); w.t("codDoc", doc.type.code)
        w.t("estab", e.code); w.t("ptoEmi", p.code); w.t("secuencial", doc.sequential.toString().padStart(9, '0')); w.t("dirMatriz", i.matrixAddress)
        i.rimpeLegend?.takeIf { it.isNotBlank() }?.let { w.t("contribuyenteRimpe", it) }
        w.close("infoTributaria")
    }

    private fun common(w: Xml, i: Issuer, e: Establishment) {
        w.t("dirEstablecimiento", e.address)
        i.specialTaxpayer?.takeIf { it.isNotBlank() }?.let { w.t("contribuyenteEspecial", it) }
        w.t("obligadoContabilidad", if (i.accountingRequired) "SI" else "NO")
    }

    private fun credit(w: Xml, i: Issuer, e: Establishment, c: CreditNoteData) {
        val t = VoucherMath.creditNote(c)
        w.open("infoNotaCredito"); w.t("fechaEmision", d(c.issueDate)); w.t("dirEstablecimiento", e.address)
        w.t("tipoIdentificacionComprador", c.buyer.idType); w.t("razonSocialComprador", c.buyer.name); w.t("identificacionComprador", c.buyer.id)
        i.specialTaxpayer?.takeIf { it.isNotBlank() }?.let { w.t("contribuyenteEspecial", it) }
        w.t("obligadoContabilidad", if (i.accountingRequired) "SI" else "NO")
        w.t("codDocModificado", c.support.docCode); w.t("numDocModificado", c.support.number); w.t("fechaEmisionDocSustento", d(c.support.issueDate))
        w.t("totalSinImpuestos", m2(t.subtotalWithoutTaxes)); w.t("valorModificacion", m2(t.grandTotal)); w.t("moneda", c.currency)
        w.open("totalConImpuestos")
        t.taxTotals.forEach { x -> w.open("totalImpuesto"); w.t("codigo", x.taxCode); w.t("codigoPorcentaje", x.percentCode); w.t("baseImponible", m2(x.base)); w.t("valor", m2(x.amount)); w.close("totalImpuesto") }
        w.close("totalConImpuestos"); w.t("motivo", c.reason); w.close("infoNotaCredito")
        w.open("detalles")
        t.lines.forEach { l ->
            w.open("detalle"); w.t("codigoInterno", l.line.mainCode); w.t("descripcion", l.line.description)
            w.t("cantidad", m6(l.line.quantity)); w.t("precioUnitario", m6(l.line.unitPrice)); w.t("descuento", m2(l.line.discount)); w.t("precioTotalSinImpuesto", m2(l.netTotal))
            w.open("impuestos")
            l.taxes.forEach { x -> w.open("impuesto"); w.t("codigo", x.taxCode); w.t("codigoPorcentaje", x.percentCode); w.t("tarifa", m2(x.rate)); w.t("baseImponible", m2(x.base)); w.t("valor", m2(x.amount)); w.close("impuesto") }
            w.close("impuestos"); w.close("detalle")
        }
        w.close("detalles")
    }

    private fun debit(w: Xml, i: Issuer, e: Establishment, n: DebitNoteData) {
        val t = VoucherMath.debitNote(n)
        w.open("infoNotaDebito"); w.t("fechaEmision", d(n.issueDate)); w.t("dirEstablecimiento", e.address)
        w.t("tipoIdentificacionComprador", n.buyer.idType); w.t("razonSocialComprador", n.buyer.name); w.t("identificacionComprador", n.buyer.id)
        i.specialTaxpayer?.takeIf { it.isNotBlank() }?.let { w.t("contribuyenteEspecial", it) }
        w.t("obligadoContabilidad", if (i.accountingRequired) "SI" else "NO")
        w.t("codDocModificado", n.support.docCode); w.t("numDocModificado", n.support.number); w.t("fechaEmisionDocSustento", d(n.support.issueDate))
        w.t("totalSinImpuestos", m2(t.base))
        w.open("impuestos"); w.open("impuesto"); w.t("codigo", IvaRate.IVA_TAX_CODE); w.t("codigoPorcentaje", n.vat.percentCode); w.t("tarifa", m2(t.rate)); w.t("baseImponible", m2(t.base)); w.t("valor", m2(t.tax))
        w.close("impuesto"); w.close("impuestos"); w.t("valorTotal", m2(t.total))
        w.open("pagos")
        n.payments.forEach { p -> w.open("pago"); w.t("formaPago", p.method); w.t("total", m2(p.total)); p.term?.let { w.t("plazo", it.stripTrailingZeros().toPlainString()) }; p.termUnit?.let { w.t("unidadTiempo", it) }; w.close("pago") }
        w.close("pagos"); w.close("infoNotaDebito")
        w.open("motivos"); n.reasons.forEach { r -> w.open("motivo"); w.t("razon", r.reason); w.t("valor", m2(r.amount)); w.close("motivo") }; w.close("motivos")
    }

    private fun withholding(w: Xml, i: Issuer, e: Establishment, r: WithholdingData) {
        w.open("infoCompRetencion"); w.t("fechaEmision", d(r.issueDate)); common(w, i, e)
        w.t("tipoIdentificacionSujetoRetenido", r.subjectIdType); w.t("parteRel", if (r.relatedParty) "SI" else "NO")
        w.t("razonSocialSujetoRetenido", r.subjectName); w.t("identificacionSujetoRetenido", r.subjectId); w.t("periodoFiscal", r.fiscalPeriod); w.close("infoCompRetencion")
        w.open("docsSustento")
        r.supports.forEach { s ->
            w.open("docSustento"); w.t("codSustento", s.supportCode); w.t("codDocSustento", s.docCode); w.t("numDocSustento", s.docNumber)
            w.t("fechaEmisionDocSustento", d(s.issueDate)); w.t("pagoLocExt", s.localOrForeign)
            w.t("totalSinImpuestos", m2(s.totalWithoutTaxes)); w.t("importeTotal", m2(s.total))
            w.open("impuestosDocSustento")
            s.taxes.forEach { x -> w.open("impuestoDocSustento"); w.t("codImpuestoDocSustento", x.taxCode); w.t("codigoPorcentaje", x.percentCode); w.t("baseImponible", m2(x.base)); w.t("tarifa", m2(x.rate)); w.t("valorImpuesto", m2(x.amount)); w.close("impuestoDocSustento") }
            w.close("impuestosDocSustento")
            w.open("retenciones")
            VoucherMath.withholdingAmounts(s).forEach { a ->
                w.open("retencion"); w.t("codigo", a.line.taxCode); w.t("codigoRetencion", a.line.withholdingCode); w.t("baseImponible", m2(a.line.base))
                w.t("porcentajeRetener", m2(a.line.percent)); w.t("valorRetenido", m2(a.value)); w.close("retencion")
            }
            w.close("retenciones")
            w.open("pagos"); w.open("pago"); w.t("formaPago", s.paymentMethod); w.t("total", m2(VoucherMath.netPayable(s))); w.close("pago"); w.close("pagos")
            w.close("docSustento")
        }
        w.close("docsSustento")
    }

    private fun guide(w: Xml, i: Issuer, e: Establishment, g: DispatchGuideData) {
        w.open("infoGuiaRemision"); w.t("dirEstablecimiento", e.address); w.t("dirPartida", g.originAddress)
        w.t("razonSocialTransportista", g.carrierName); w.t("tipoIdentificacionTransportista", g.carrierIdType); w.t("rucTransportista", g.carrierId)
        w.t("obligadoContabilidad", if (i.accountingRequired) "SI" else "NO")
        i.specialTaxpayer?.takeIf { it.isNotBlank() }?.let { w.t("contribuyenteEspecial", it) }
        w.t("fechaIniTransporte", d(g.startDate)); w.t("fechaFinTransporte", d(g.endDate)); w.t("placa", g.plate); w.close("infoGuiaRemision")
        w.open("destinatarios"); w.open("destinatario")
        w.t("identificacionDestinatario", g.recipientId); w.t("razonSocialDestinatario", g.recipientName); w.t("dirDestinatario", g.recipientAddress); w.t("motivoTraslado", g.transferReason)
        g.support?.let { s -> w.t("codDocSustento", s.docCode); w.t("numDocSustento", s.number); w.t("fechaEmisionDocSustento", d(s.issueDate)) }
        w.open("detalles")
        g.items.forEach { it -> w.open("detalle"); w.t("codigoInterno", it.code); w.t("descripcion", it.description); w.t("cantidad", m6(it.quantity)); w.close("detalle") }
        w.close("detalles"); w.close("destinatario"); w.close("destinatarios")
    }

    private fun settlement(w: Xml, i: Issuer, e: Establishment, s: PurchaseSettlementData) {
        val t = VoucherMath.settlement(s)
        w.open("infoLiquidacionCompra"); w.t("fechaEmision", d(s.issueDate)); common(w, i, e)
        w.t("tipoIdentificacionProveedor", s.supplier.idType); w.t("razonSocialProveedor", s.supplier.name); w.t("identificacionProveedor", s.supplier.id)
        s.supplier.address?.takeIf { it.isNotBlank() }?.let { w.t("direccionProveedor", it) }
        w.t("totalSinImpuestos", m2(t.subtotalWithoutTaxes)); w.t("totalDescuento", m2(t.totalDiscount))
        w.open("totalConImpuestos")
        t.taxTotals.forEach { x -> w.open("totalImpuesto"); w.t("codigo", x.taxCode); w.t("codigoPorcentaje", x.percentCode); w.t("baseImponible", m2(x.base)); w.t("tarifa", m2(x.rate)); w.t("valor", m2(x.amount)); w.close("totalImpuesto") }
        w.close("totalConImpuestos"); w.t("importeTotal", m2(t.grandTotal)); w.t("moneda", s.currency)
        w.open("pagos"); s.payments.forEach { p -> w.open("pago"); w.t("formaPago", p.method); w.t("total", m2(p.total)); p.term?.let { w.t("plazo", it.stripTrailingZeros().toPlainString()) }; p.termUnit?.let { w.t("unidadTiempo", it) }; w.close("pago") }
        w.close("pagos"); w.close("infoLiquidacionCompra")
        w.open("detalles")
        t.lines.forEach { l ->
            w.open("detalle"); w.t("codigoPrincipal", l.line.mainCode); w.t("descripcion", l.line.description); w.t("cantidad", m6(l.line.quantity)); w.t("precioUnitario", m6(l.line.unitPrice))
            w.t("descuento", m2(l.line.discount)); w.t("precioTotalSinImpuesto", m2(l.netTotal))
            w.open("impuestos")
            l.taxes.forEach { x -> w.open("impuesto"); w.t("codigo", x.taxCode); w.t("codigoPorcentaje", x.percentCode); w.t("tarifa", m2(x.rate)); w.t("baseImponible", m2(x.base)); w.t("valor", m2(x.amount)); w.close("impuesto") }
            w.close("impuestos"); w.close("detalle")
        }
        w.close("detalles")
    }

    private fun m2(v: BigDecimal) = v.setScale(2, RoundingMode.HALF_UP).toPlainString()
    private fun m6(v: BigDecimal) = v.setScale(6, RoundingMode.HALF_UP).toPlainString()

    private class Xml {
        private val sb = StringBuilder(4096)
        fun raw(s: String) { sb.append(s) }
        fun open(n: String, attrs: String = "") { sb.append('<').append(n); if (attrs.isNotEmpty()) sb.append(' ').append(attrs); sb.append('>') }
        fun close(n: String) { sb.append("</").append(n).append(">\n") }
        fun t(n: String, v: String) { sb.append('<').append(n).append('>').append(esc(v)).append("</").append(n).append('>') }
        override fun toString() = sb.toString()
        companion object {
            fun esc(s: String): String = buildString(s.length + 8) {
                for (ch in s) when {
                    ch == '&' -> append("&amp;"); ch == '<' -> append("&lt;"); ch == '>' -> append("&gt;"); ch == '"' -> append("&quot;"); ch == '\'' -> append("&apos;")
                    ch.code < 0x20 && ch != '\n' && ch != '\t' && ch != '\r' -> Unit
                    else -> append(ch)
                }
            }
        }
    }
}
