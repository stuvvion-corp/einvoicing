package org.stuvvion.einvoicing.report

import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.stuvvion.einvoicing.document.adapter.output.xml.SecureXml
import org.stuvvion.einvoicing.shared.ValidationException
import org.w3c.dom.Element

data class VoucherTax(val taxCode: String, val percentCode: String, val base: BigDecimal, val amount: BigDecimal)

/** Una retención: impuesto 1 = renta, 2 = IVA. [supportNumber] son los 15 dígitos del comprobante retenido. */
data class VoucherRetention(val taxCode: String, val code: String, val base: BigDecimal, val percent: BigDecimal, val value: BigDecimal, val supportNumber: String)

/** Lo que los reportes necesitan de un comprobante, venga de este sistema o de un proveedor. */
data class ParsedVoucher(
    val type: String, val accessKey: String, val issuerRuc: String, val issuerName: String,
    val establishment: String, val point: String, val sequential: String, val issueDate: LocalDate,
    /** En una retención es el sujeto retenido. */
    val buyerIdType: String, val buyerId: String, val buyerName: String,
    val taxes: List<VoucherTax>, val total: BigDecimal, val payments: List<String>,
    val retentions: List<VoucherRetention>, val modifiedNumber: String?,
) {
    val number get() = "$establishment-$point-$sequential"

    companion object {
        private val sriDate = DateTimeFormatter.ofPattern("dd/MM/yyyy")

        /** Acepta el comprobante firmado o la respuesta `<autorizacion>` que lo envuelve. El XML es entrada no confiable. */
        fun parse(xml: ByteArray): ParsedVoucher = try {
            var root = SecureXml.parse(xml).documentElement
            root.descendants("comprobante").firstOrNull()?.textContent?.trim()?.takeIf { it.startsWith("<") }
                ?.let { root = SecureXml.parse(it.toByteArray(Charsets.UTF_8)).documentElement }
            read(root)
        } catch (e: ValidationException) {
            throw e
        } catch (e: Exception) {
            throw ValidationException(listOf("el archivo no es un comprobante electrónico válido"))
        }

        private fun read(root: Element): ParsedVoucher {
            val tax = root.child("infoTributaria") ?: error("sin infoTributaria")
            val info = listOf("infoFactura", "infoNotaCredito", "infoNotaDebito", "infoCompRetencion", "infoLiquidacionCompra")
                .firstNotNullOfOrNull { root.child(it) } ?: throw ValidationException(listOf("tipo de comprobante no admitido en reportes"))
            val type = tax.text("codDoc")
            val prefix = when (info.tagName) { "infoCompRetencion" -> "SujetoRetenido"; "infoLiquidacionCompra" -> "Proveedor"; else -> "Comprador" }
            // Factura y liquidación llevan totalConImpuestos; la nota de débito, impuestos.
            val taxes = (info.child("totalConImpuestos")?.children("totalImpuesto") ?: info.child("impuestos")?.children("impuesto").orEmpty())
                .map { VoucherTax(it.text("codigo"), it.text("codigoPorcentaje"), money(it.text("baseImponible")), money(it.text("valor"))) }
            val total = listOf("importeTotal", "valorModificacion", "valorTotal").firstNotNullOfOrNull { n -> info.text(n).takeIf { it.isNotEmpty() } }
            val payments = info.child("pagos")?.children("pago").orEmpty().map { it.text("formaPago") }
            // Retención 2.0 agrupa por sustento; la 1.0 lista los impuestos sueltos.
            val v2 = root.child("docsSustento")?.children("docSustento").orEmpty().flatMap { support ->
                support.child("retenciones")?.children("retencion").orEmpty().map { retention(it, support.text("numDocSustento")) }
            }
            val v1 = if (type == "07") root.child("impuestos")?.children("impuesto").orEmpty().map { retention(it, it.text("numDocSustento")) } else emptyList()
            val key = tax.text("claveAcceso")
            require(Regex("\\d{49}").matches(key))
            return ParsedVoucher(
                type, key, tax.text("ruc"), tax.text("razonSocial"), tax.text("estab"), tax.text("ptoEmi"), tax.text("secuencial"),
                LocalDate.parse(info.text("fechaEmision"), sriDate),
                info.text("tipoIdentificacion$prefix"), info.text("identificacion$prefix"), info.text("razonSocial$prefix"),
                taxes, money(total ?: "0"), payments, v2 + v1, info.text("numDocModificado").takeIf { it.isNotEmpty() },
            )
        }

        private fun retention(e: Element, support: String) = VoucherRetention(
            e.text("codigo"), e.text("codigoRetencion"), money(e.text("baseImponible")), money(e.text("porcentajeRetener")),
            money(e.text("valorRetenido")), support.replace("-", ""),
        )

        private fun money(s: String) = BigDecimal(s.trim())

        private fun Element.children(name: String): List<Element> =
            (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.tagName == name }
        private fun Element.child(name: String) = children(name).firstOrNull()
        private fun Element.text(name: String) = child(name)?.textContent?.trim() ?: ""
        private fun Element.descendants(name: String): List<Element> {
            val list = getElementsByTagName(name)
            return (0 until list.length).map { list.item(it) as Element } + if (tagName == name) listOf(this) else emptyList()
        }
    }
}
