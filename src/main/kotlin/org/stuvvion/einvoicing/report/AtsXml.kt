package org.stuvvion.einvoicing.report

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import javax.xml.XMLConstants
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.SchemaFactory

/** Comprobante propio anulado en el periodo. */
data class Voided(val type: String, val establishment: String, val point: String, val sequential: String, val accessKey: String)

data class Purchase(val voucher: ParsedVoucher, val supportCode: String)

/**
 * Anexo Transaccional Simplificado. Las ventas de este sistema son electrónicas (`tipoEmision` E), así que no suman
 * al talón: `totalVentas` y las ventas por establecimiento van en cero, como indica la ficha del ATS.
 */
object AtsXml {
    private val date = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private val schema by lazy {
        SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI)
            .newSchema(StreamSource(AtsXml::class.java.getResource("/sri/xsd/ats.xsd")!!.toExternalForm()))
    }

    fun build(
        ruc: String, legalName: String, period: YearMonth, establishments: List<String>,
        purchases: List<Purchase>, sales: List<ParsedVoucher>, retentionsIssued: List<ParsedVoucher>,
        retentionsReceived: List<ParsedVoucher>, voided: List<Voided>,
    ): String {
        val x = Xml()
        x.tag("iva") {
            leaf("TipoIDInformante", "R"); leaf("IdInformante", ruc); leaf("razonSocial", plain(legalName))
            leaf("Anio", period.year.toString()); leaf("Mes", "%02d".format(period.monthValue))
            leaf("numEstabRuc", "%03d".format(establishments.size.coerceAtLeast(1)))
            leaf("totalVentas", "0.00"); leaf("codigoOperativo", "IVA")
            if (purchases.isNotEmpty()) tag("compras") { purchases.forEach { purchase(it, purchases, retentionsIssued) } }
            if (sales.isNotEmpty()) tag("ventas") { sales(sales, retentionsReceived) }
            tag("ventasEstablecimiento") {
                establishments.forEach { code -> tag("ventaEst") { leaf("codEstab", code); leaf("ventasEstab", "0.00") } }
            }
            if (voided.isNotEmpty()) tag("anulados") {
                voided.forEach { v ->
                    tag("detalleAnulados") {
                        leaf("tipoComprobante", v.type); leaf("establecimiento", v.establishment); leaf("puntoEmision", v.point)
                        leaf("secuencialInicio", v.sequential.toLong().toString()); leaf("secuencialFin", v.sequential.toLong().toString())
                        leaf("autorizacion", v.accessKey)
                    }
                }
            }
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + x.out
    }

    /** Errores del XSD oficial; vacío si el archivo es válido. */
    fun validate(xml: String): List<String> = try {
        schema.newValidator().validate(StreamSource(xml.byteInputStream()))
        emptyList()
    } catch (e: org.xml.sax.SAXException) {
        listOf(e.message ?: "XML no válido")
    }

    private fun Xml.purchase(p: Purchase, all: List<Purchase>, retentions: List<ParsedVoucher>) = tag("detalleCompras") {
        val v = p.voucher
        // En una liquidación de compra el proveedor es la contraparte, no quien emite el XML.
        val own = v.type == "03"
        val supplierId = if (own) v.buyerId else v.issuerRuc
        val idType = if (!own || v.buyerIdType == "04") "01" else if (v.buyerIdType == "05") "02" else "03"
        val support = (v.establishment + v.point + v.sequential)
        val matches = retentions.filter { it.buyerId == supplierId }
            .flatMap { r -> r.retentions.filter { it.supportNumber == support }.map { r to it } }
        val iva = matches.map { it.second }.filter { it.taxCode == "2" }
        val renta = matches.map { it.second }.filter { it.taxCode == "1" }
        fun ivaAt(percent: Int) = sum(iva.filter { it.percent.compareTo(BigDecimal(percent)) == 0 }.map { it.value })

        leaf("codSustento", p.supportCode); leaf("tpIdProv", idType); leaf("idProv", supplierId); leaf("tipoComprobante", v.type)
        if (idType == "03") { leaf("tipoProv", "01"); leaf("denoProv", plain(v.buyerName)) }
        leaf("parteRel", "NO"); leaf("fechaRegistro", v.issueDate.format(date))
        leaf("establecimiento", v.establishment); leaf("puntoEmision", v.point); leaf("secuencial", v.sequential.toLong().toString())
        leaf("fechaEmision", v.issueDate.format(date)); leaf("autorizacion", v.accessKey)
        leaf("baseNoGraIva", money(base(v, "6"))); leaf("baseImponible", money(base(v, "0"))); leaf("baseImpGrav", money(taxedBase(v)))
        leaf("baseImpExe", money(base(v, "7"))); leaf("montoIce", money(amount(v, "3"))); leaf("montoIva", money(amount(v, "2")))
        leaf("valRetBien10", money(ivaAt(10))); leaf("valRetServ20", money(ivaAt(20))); leaf("valorRetBienes", money(ivaAt(30)))
        leaf("valRetServ50", money(ivaAt(50))); leaf("valorRetServicios", money(ivaAt(70))); leaf("valRetServ100", money(ivaAt(100)))
        leaf("totbasesImpReemb", "0.00")
        tag("pagoExterior") { leaf("pagoLocExt", "01"); leaf("paisEfecPago", "NA"); leaf("aplicConvDobTrib", "NA"); leaf("pagExtSujRetNorLeg", "NA") }
        if (v.payments.isNotEmpty()) tag("formasDePago") { v.payments.distinct().forEach { leaf("formaPago", it) } }
        if (renta.isNotEmpty()) tag("air") {
            renta.forEach { r -> tag("detalleAir") { leaf("codRetAir", r.code); leaf("baseImpAir", money(r.base)); leaf("porcentajeAir", money(r.percent)); leaf("valRetAir", money(r.value)) } }
        }
        matches.firstOrNull()?.first?.let { r ->
            leaf("estabRetencion1", r.establishment); leaf("ptoEmiRetencion1", r.point); leaf("secRetencion1", r.sequential.toLong().toString())
            leaf("autRetencion1", r.accessKey); leaf("fechaEmiRet1", r.issueDate.format(date))
        }
        val modified = v.modifiedNumber?.replace("-", "")
        if (modified != null && modified.length == 15) {
            leaf("docModificado", "01"); leaf("estabModificado", modified.substring(0, 3)); leaf("ptoEmiModificado", modified.substring(3, 6))
            leaf("secModificado", modified.substring(6).toLong().toString())
            all.map { it.voucher }.firstOrNull { it.issuerRuc == v.issuerRuc && it.type == "01" && it.number.replace("-", "") == modified }
                ?.let { leaf("autModificado", it.accessKey) }
        }
    }

    private fun Xml.sales(sales: List<ParsedVoucher>, received: List<ParsedVoucher>) {
        // Una línea por cliente y tipo de comprobante; las retenciones que nos hizo van en sus facturas.
        val groups = sales.groupBy { Triple(it.buyerIdType, it.buyerId, it.type) }
        groups.forEach { (key, docs) ->
            val (idType, id, type) = key
            val withheld = if (type == "01") received.filter { it.issuerRuc.startsWith(id.take(10)) }.flatMap { it.retentions } else emptyList()
            tag("detalleVentas") {
                leaf("tpIdCliente", idType); leaf("idCliente", id)
                if (idType != "07") leaf("parteRelVtas", "NO")
                if (idType == "06") { leaf("tipoCliente", "01"); leaf("denoCli", plain(docs.first().buyerName)) }
                leaf("tipoComprobante", if (type == "01") "18" else type); leaf("tipoEmision", "E")
                leaf("numeroComprobantes", docs.size.toString())
                leaf("baseNoGraIva", money(sum(docs.map { base(it, "6") + base(it, "7") }))); leaf("baseImponible", money(sum(docs.map { base(it, "0") })))
                leaf("baseImpGrav", money(sum(docs.map { taxedBase(it) }))); leaf("montoIva", money(sum(docs.map { amount(it, "2") })))
                leaf("montoIce", money(sum(docs.map { amount(it, "3") })))
                leaf("valorRetIva", money(sum(withheld.filter { it.taxCode == "2" }.map { it.value })))
                leaf("valorRetRenta", money(sum(withheld.filter { it.taxCode == "1" }.map { it.value })))
                if (type != "04") tag("formasDePago") { docs.flatMap { it.payments }.distinct().ifEmpty { listOf("01") }.forEach { leaf("formaPago", it) } }
            }
        }
    }

    fun base(v: ParsedVoucher, percentCode: String) = sum(v.taxes.filter { it.taxCode == "2" && it.percentCode == percentCode }.map { it.base })
    fun taxedBase(v: ParsedVoucher) = sum(v.taxes.filter { it.taxCode == "2" && it.percentCode !in listOf("0", "6", "7") }.map { it.base })
    fun amount(v: ParsedVoucher, taxCode: String) = sum(v.taxes.filter { it.taxCode == taxCode }.map { it.amount })
    fun sum(values: List<BigDecimal>): BigDecimal = values.fold(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP)
    private fun money(v: BigDecimal) = v.setScale(2, RoundingMode.HALF_UP).toPlainString()

    /** El ATS solo admite letras sin tilde, números y espacios en los nombres. */
    fun plain(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^A-Za-z0-9 ]+"), " ").replace(Regex(" +"), " ").trim()

    private class Xml {
        val out = StringBuilder()
        fun tag(name: String, body: Xml.() -> Unit) { out.append('<').append(name).append(">\n"); body(); out.append("</").append(name).append(">\n") }
        fun leaf(name: String, value: String) {
            out.append('<').append(name).append('>').append(value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")).append("</").append(name).append(">\n")
        }
    }
}
