package org.stuvvion.einvoicing.document.adapter.output.xml

import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.document.application.port.output.InvoiceXmlBuilder
import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.issuer.domain.model.*
import org.stuvvion.einvoicing.provider.ProviderInfo
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.format.DateTimeFormatter

/**
 * Genera el XML de factura con el orden de elementos del XSD (validado en pruebas contra factura_V1.1.0.xsd).
 * Se construye como texto con escape estricto para no depender de un serializador que reordene o agregue prefijos.
 * Factura 1.1.0 con IVA, ICE e IRBPNR, y placa/código auxiliar de transporte (ficha 2.35, Anexo 25).
 */
@Component
class InvoiceXmlBuilderAdapter(private val provider: ProviderInfo) : InvoiceXmlBuilder {

    private val date = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    override fun build(
        issuer: Issuer, establishment: Establishment, point: EmissionPoint,
        doc: FiscalDocument, data: InvoiceData, totals: InvoiceTotals,
    ): ByteArray {
        val sb = StringBuilder(4096)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<factura id=\"comprobante\" version=\"").append(esc(doc.schemaVersion)).append("\">\n")
        sb.append("  <infoTributaria>\n")
        tag(sb, 4, "ambiente", doc.environment.code.toString())
        tag(sb, 4, "tipoEmision", "1")
        tag(sb, 4, "razonSocial", issuer.legalName)
        issuer.tradeName?.takeIf { it.isNotBlank() }?.let { tag(sb, 4, "nombreComercial", it) }
        tag(sb, 4, "ruc", issuer.ruc)
        tag(sb, 4, "claveAcceso", doc.accessKey.value)
        tag(sb, 4, "codDoc", DocumentType.FACTURA.code)
        tag(sb, 4, "estab", establishment.code)
        tag(sb, 4, "ptoEmi", point.code)
        tag(sb, 4, "secuencial", doc.sequential.toString().padStart(9, '0'))
        tag(sb, 4, "dirMatriz", issuer.matrixAddress)
        issuer.rimpeLegend?.takeIf { it.isNotBlank() }?.let { tag(sb, 4, "contribuyenteRimpe", it) }
        sb.append("  </infoTributaria>\n")

        sb.append("  <infoFactura>\n")
        tag(sb, 4, "fechaEmision", data.issueDate.format(date))
        tag(sb, 4, "dirEstablecimiento", establishment.address)
        issuer.specialTaxpayer?.takeIf { it.isNotBlank() }?.let { tag(sb, 4, "contribuyenteEspecial", it) }
        tag(sb, 4, "obligadoContabilidad", if (issuer.accountingRequired) "SI" else "NO")
        tag(sb, 4, "tipoIdentificacionComprador", data.buyer.idType)
        tag(sb, 4, "razonSocialComprador", data.buyer.name)
        tag(sb, 4, "identificacionComprador", data.buyer.id)
        data.buyer.address?.takeIf { it.isNotBlank() }?.let { tag(sb, 4, "direccionComprador", it) }
        tag(sb, 4, "totalSinImpuestos", m2(totals.subtotalWithoutTaxes))
        tag(sb, 4, "totalDescuento", m2(totals.totalDiscount))
        sb.append("    <totalConImpuestos>\n")
        totals.taxTotals.forEach { t ->
            sb.append("      <totalImpuesto>\n")
            tag(sb, 8, "codigo", t.taxCode)
            tag(sb, 8, "codigoPorcentaje", t.percentCode)
            tag(sb, 8, "baseImponible", m2(t.base))
            tag(sb, 8, "tarifa", m2(t.rate))
            tag(sb, 8, "valor", m2(t.amount))
            sb.append("      </totalImpuesto>\n")
        }
        sb.append("    </totalConImpuestos>\n")
        tag(sb, 4, "propina", m2(totals.tip))
        tag(sb, 4, "importeTotal", m2(totals.grandTotal))
        tag(sb, 4, "moneda", data.currency)
        data.plate?.let { tag(sb, 4, "placa", it) }
        sb.append("    <pagos>\n")
        data.payments.forEach { p ->
            sb.append("      <pago>\n")
            tag(sb, 8, "formaPago", p.method)
            tag(sb, 8, "total", m2(p.total))
            p.term?.let { tag(sb, 8, "plazo", it.stripTrailingZeros().toPlainString()) }
            p.termUnit?.let { tag(sb, 8, "unidadTiempo", it) }
            sb.append("      </pago>\n")
        }
        sb.append("    </pagos>\n")
        sb.append("  </infoFactura>\n")

        sb.append("  <detalles>\n")
        totals.lines.forEach { c ->
            val l = c.line
            sb.append("    <detalle>\n")
            tag(sb, 6, "codigoPrincipal", l.mainCode)
            l.auxiliaryCode?.let { tag(sb, 6, "codigoAuxiliar", it) }
            tag(sb, 6, "descripcion", l.description)
            tag(sb, 6, "cantidad", m6(l.quantity))
            tag(sb, 6, "precioUnitario", m6(l.unitPrice))
            tag(sb, 6, "descuento", m2(l.discount))
            tag(sb, 6, "precioTotalSinImpuesto", m2(c.netTotal))
            sb.append("      <impuestos>\n")
            c.taxes.forEach { t ->
                sb.append("        <impuesto>\n")
                tag(sb, 10, "codigo", t.taxCode)
                tag(sb, 10, "codigoPorcentaje", t.percentCode)
                tag(sb, 10, "tarifa", m2(t.rate))
                tag(sb, 10, "baseImponible", m2(t.base))
                tag(sb, 10, "valor", m2(t.amount))
                sb.append("        </impuesto>\n")
            }
            sb.append("      </impuestos>\n")
            sb.append("    </detalle>\n")
        }
        sb.append("  </detalles>\n")

        val extra = buildMap {
            putAll(data.additionalInfo)
            data.buyer.email?.takeIf { it.isNotBlank() }?.let { putIfAbsent("Email", it) }
            // Anexo 26 (ficha v2.34): siempre presente, siempre al final, valor = RUC del proveedor del sistema.
            put(ProviderInfo.FIELD_NAME, provider.ruc)
        }
        run {
            sb.append("  <infoAdicional>\n")
            extra.forEach { (k, v) -> sb.append("    <campoAdicional nombre=\"").append(esc(k)).append("\">").append(esc(v)).append("</campoAdicional>\n") }
            sb.append("  </infoAdicional>\n")
        }
        sb.append("</factura>\n")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun tag(sb: StringBuilder, indent: Int, name: String, value: String) {
        repeat(indent) { sb.append(' ') }
        sb.append('<').append(name).append('>').append(esc(value)).append("</").append(name).append(">\n")
    }

    private fun m2(v: BigDecimal) = v.setScale(2, RoundingMode.HALF_UP).toPlainString()
    private fun m6(v: BigDecimal) = v.setScale(6, RoundingMode.HALF_UP).toPlainString()

    /** Escapa XML y elimina caracteres de control no permitidos por XML 1.0. */
    private fun esc(s: String): String {
        val out = StringBuilder(s.length + 8)
        for (ch in s) {
            when {
                ch == '&' -> out.append("&amp;")
                ch == '<' -> out.append("&lt;")
                ch == '>' -> out.append("&gt;")
                ch == '"' -> out.append("&quot;")
                ch == '\'' -> out.append("&apos;")
                ch.code < 0x20 && ch != '\n' && ch != '\t' && ch != '\r' -> Unit
                else -> out.append(ch)
            }
        }
        return out.toString()
    }
}
