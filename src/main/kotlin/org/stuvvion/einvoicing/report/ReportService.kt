package org.stuvvion.einvoicing.report

import org.stuvvion.einvoicing.document.application.port.output.RideRenderer
import java.math.BigDecimal
import java.time.YearMonth
import java.util.UUID
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.application.port.output.IssuerRepository
import org.stuvvion.einvoicing.document.application.port.output.SriAuthorization
import org.stuvvion.einvoicing.document.application.port.output.SriGateway
import org.stuvvion.einvoicing.document.domain.model.AccessKey
import org.stuvvion.einvoicing.issuer.domain.model.Issuer
import org.stuvvion.einvoicing.document.domain.model.SriEnvironment
import org.stuvvion.einvoicing.shared.ConflictException
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.ValidationException
import org.stuvvion.einvoicing.workspace.WorkspaceRepository

data class TaxLine(val percentCode: String, val base: BigDecimal, val vat: BigDecimal)
data class RetentionLine(val taxCode: String, val code: String, val percent: BigDecimal, val base: BigDecimal, val value: BigDecimal)
data class Summary(
    val sales: List<TaxLine>, val purchases: List<TaxLine>,
    val salesVat: BigDecimal, val purchasesVat: BigDecimal,
    /** IVA que los clientes retuvieron al emisor: se descuenta de lo que paga. */
    val vatWithheldFromUs: BigDecimal,
    /** IVA de ventas menos IVA de compras y menos retenciones recibidas. Negativo = crédito a favor. */
    val estimatedVat: BigDecimal,
    /** Retenciones que el emisor hizo y debe declarar. */
    val retentionsIssued: List<RetentionLine>,
    val incomeWithheldFromUs: BigDecimal, val voided: Int,
)
data class Ats(val fileName: String, val xml: String)

@Service
class ReportService(
    private val repo: ReportRepository,
    private val issuers: IssuerRepository,
    private val workspace: WorkspaceRepository,
    private val sri: SriGateway,
    private val ride: RideRenderer,
) {
    private class Month(
        val sales: List<ParsedVoucher>, val purchases: List<Purchase>,
        val retentionsIssued: List<ParsedVoucher>, val retentionsReceived: List<ParsedVoucher>, val voided: List<Voided>,
    )

    private suspend fun issuer(org: UUID, id: UUID): Issuer = issuers.findIssuer(org, id) ?: throw NotFoundException("emisor no encontrado")

    private suspend fun month(org: UUID, issuer: Issuer, period: YearMonth): Month {
        val environment = issuer.environment.code.toInt()
        val own = repo.issued(org, issuer.id, environment, period)
        if (own.size > 20000) throw ConflictException("el periodo supera los 20 000 comprobantes")
        val issued = own.map(ParsedVoucher::parse)
        val received = repo.received(org, issuer.id, period).map { (support, xml) -> Purchase(ParsedVoucher.parse(xml), support) }
        return Month(
            sales = issued.filter { it.type in listOf("01", "04", "05") },
            purchases = received.filter { it.voucher.type in listOf("01", "04", "05") } + issued.filter { it.type == "03" }.map { Purchase(it, "01") },
            retentionsIssued = issued.filter { it.type == "07" },
            retentionsReceived = received.map { it.voucher }.filter { it.type == "07" },
            voided = repo.voided(org, issuer.id, environment, period),
        )
    }

    suspend fun summary(org: UUID, issuerId: UUID, period: YearMonth): Summary {
        val m = month(org, issuer(org, issuerId), period)
        // Las notas de crédito restan.
        fun lines(docs: List<ParsedVoucher>) = docs
            .flatMap { d -> d.taxes.filter { it.taxCode == "2" }.map { it.percentCode to if (d.type == "04") it.copy(base = -it.base, amount = -it.amount) else it } }
            .groupBy({ it.first }, { it.second })
            .map { (code, taxes) -> TaxLine(code, AtsXml.sum(taxes.map { it.base }), AtsXml.sum(taxes.map { it.amount })) }
            .sortedBy { it.percentCode }
        val sales = lines(m.sales)
        val purchases = lines(m.purchases.map { it.voucher })
        val withheld = m.retentionsReceived.flatMap { it.retentions }
        val salesVat = AtsXml.sum(sales.map { it.vat })
        val purchasesVat = AtsXml.sum(purchases.map { it.vat })
        val vatWithheld = AtsXml.sum(withheld.filter { it.taxCode == "2" }.map { it.value })
        val issued = m.retentionsIssued.flatMap { it.retentions }.groupBy { Triple(it.taxCode, it.code, it.percent.stripTrailingZeros()) }
            .map { (k, r) -> RetentionLine(k.first, k.second, k.third, AtsXml.sum(r.map { it.base }), AtsXml.sum(r.map { it.value })) }
            .sortedWith(compareBy({ it.taxCode }, { it.code }))
        return Summary(
            sales, purchases, salesVat, purchasesVat, vatWithheld, salesVat - purchasesVat - vatWithheld, issued,
            AtsXml.sum(withheld.filter { it.taxCode == "1" }.map { it.value }), m.voided.size,
        )
    }

    /** XML del ATS del mes, validado contra el XSD oficial antes de entregarlo. */
    suspend fun ats(org: UUID, issuerId: UUID, period: YearMonth): Ats {
        val issuer = issuer(org, issuerId)
        val m = month(org, issuer, period)
        val establishments = workspace.establishments(org, issuerId).map { it.code }.sorted()
        val xml = AtsXml.build(
            issuer.ruc, issuer.legalName, period, establishments, m.purchases, m.sales, m.retentionsIssued, m.retentionsReceived, m.voided,
        )
        val errors = AtsXml.validate(xml)
        if (errors.isNotEmpty()) throw ValidationException(errors.map { "el ATS no cumple el formato del SRI: $it" })
        return Ats("AT-%02d%04d.xml".format(period.monthValue, period.year), xml)
    }

    /** XML guardado de un recibido; el primer valor es su clave de acceso, que da nombre a las descargas. */
    suspend fun xml(org: UUID, id: UUID): Pair<String, ByteArray> = repo.find(org, id) ?: throw NotFoundException("comprobante no encontrado")

    suspend fun pdf(org: UUID, id: UUID): Pair<String, ByteArray> = xml(org, id).let { (key, xml) -> key to ride.renderReceivedPdf(xml) }

    suspend fun json(org: UUID, id: UUID): Pair<String, Map<String, Any>> = xml(org, id).let { (key, xml) -> key to VoucherJson.of(xml) }

    /** Guarda un comprobante recibido. Devuelve null si ya estaba. */
    suspend fun import(org: UUID, issuerId: UUID, xml: ByteArray): ParsedVoucher? {
        val issuer = issuer(org, issuerId)
        val v = ParsedVoucher.parse(xml)
        if (v.type !in listOf("01", "04", "05", "07")) throw ValidationException(listOf("solo se importan facturas, notas y retenciones"))
        // La factura a persona natural suele llevar la cédula, que son los diez primeros dígitos de su RUC.
        if (v.buyerId != issuer.ruc && v.buyerId != issuer.ruc.take(10)) {
            throw ValidationException(listOf("el comprobante es para ${v.buyerId}, no para el emisor ${issuer.ruc}"))
        }
        return if (repo.insert(org, issuerId, v, xml)) v else null
    }

    /** Descarga del SRI el comprobante con esa clave de acceso y lo importa. */
    suspend fun importByKey(org: UUID, issuerId: UUID, accessKey: String): ParsedVoucher? {
        if (!Regex("\\d{49}").matches(accessKey)) throw ValidationException(listOf("la clave de acceso tiene 49 dígitos"))
        val key = runCatching { AccessKey.parse(accessKey) }.getOrElse { throw ValidationException(listOf("la clave de acceso no es válida")) }
        val environment = if (accessKey[23] == '2') SriEnvironment.PRODUCTION else SriEnvironment.TEST
        return when (val result = sri.authorize(environment, key)) {
            is SriAuthorization.Authorized -> import(org, issuerId, result.xml)
            is SriAuthorization.Uncertain -> throw ConflictException("el SRI no respondió; intente de nuevo")
            else -> throw NotFoundException("el SRI no tiene un comprobante autorizado con esa clave")
        }
    }

    suspend fun received(org: UUID, issuerId: UUID, period: YearMonth) = repo.list(org, issuerId, period)

    suspend fun setSupportCode(org: UUID, id: UUID, code: String) {
        if (!repo.setSupportCode(org, id, code)) throw NotFoundException("comprobante no encontrado")
    }

    suspend fun delete(org: UUID, id: UUID) {
        if (!repo.delete(org, id)) throw NotFoundException("comprobante no encontrado")
    }
}
