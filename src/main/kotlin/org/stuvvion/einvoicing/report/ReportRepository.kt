package org.stuvvion.einvoicing.report

import kotlinx.coroutines.reactor.awaitSingleOrNull
import io.r2dbc.spi.Readable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository

data class ReceivedRow(
    val id: UUID, val accessKey: String, val type: String, val supplierId: String, val supplierName: String, val number: String,
    val issueDate: LocalDate, val total: BigDecimal, val supportCode: String,
)

@Repository
class ReportRepository(private val db: DatabaseClient) {
    private val columns = "id, access_key, doc_type, supplier_id, supplier_name, number, issue_date, total, support_code"

    /** Devuelve false si ese comprobante ya estaba importado. */
    suspend fun insert(org: UUID, issuerId: UUID, v: ParsedVoucher, xml: ByteArray): Boolean =
        db.sql(
            "INSERT INTO einvoicing.received_document (id, organization_id, issuer_id, access_key, doc_type, supplier_id, supplier_name, number, issue_date, total, xml) " +
                "VALUES (:id,:o,:i,:k,:t,:s,:n,:num,:d,:total,:x) ON CONFLICT (organization_id, access_key) DO NOTHING",
        ).bind("id", UUID.randomUUID()).bind("o", org).bind("i", issuerId).bind("k", v.accessKey).bind("t", v.type)
            .bind("s", v.issuerRuc).bind("n", v.issuerName).bind("num", v.number).bind("d", v.issueDate).bind("total", v.total).bind("x", xml)
            .fetch().rowsUpdated().awaitSingle() > 0

    suspend fun list(org: UUID, issuerId: UUID, period: YearMonth): List<ReceivedRow> =
        db.sql(
            "SELECT $columns FROM einvoicing.received_document WHERE organization_id=:o AND issuer_id=:i AND issue_date BETWEEN :f AND :t " +
                "ORDER BY issue_date, number LIMIT 5000",
        ).bind("o", org).bind("i", issuerId).bind("f", period.atDay(1)).bind("t", period.atEndOfMonth()).map { r -> row(r) }.all().asFlow().toList()

    /** Comprobantes recibidos del periodo con su XML y código de sustento. */
    suspend fun received(org: UUID, issuerId: UUID, period: YearMonth): List<Pair<String, ByteArray>> =
        db.sql(
            "SELECT support_code, xml FROM einvoicing.received_document WHERE organization_id=:o AND issuer_id=:i AND issue_date BETWEEN :f AND :t " +
                "ORDER BY issue_date, number LIMIT 5000",
        ).bind("o", org).bind("i", issuerId).bind("f", period.atDay(1)).bind("t", period.atEndOfMonth())
            .map { r -> r.get("support_code", String::class.java)!! to r.get("xml", ByteArray::class.java)!! }.all().asFlow().toList()

    /** Número y XML de un comprobante recibido de la organización. */
    suspend fun find(org: UUID, id: UUID): Pair<String, ByteArray>? =
        db.sql("SELECT access_key, xml FROM einvoicing.received_document WHERE organization_id=:o AND id=:i")
            .bind("o", org).bind("i", id)
            .map { r -> r.get("access_key", String::class.java)!! to r.get("xml", ByteArray::class.java)!! }.one().awaitSingleOrNull()

    suspend fun setSupportCode(org: UUID, id: UUID, code: String): Boolean =
        db.sql("UPDATE einvoicing.received_document SET support_code=:c WHERE organization_id=:o AND id=:i")
            .bind("c", code).bind("o", org).bind("i", id).fetch().rowsUpdated().awaitSingle() > 0

    suspend fun delete(org: UUID, id: UUID): Boolean =
        db.sql("DELETE FROM einvoicing.received_document WHERE organization_id=:o AND id=:i").bind("o", org).bind("i", id)
            .fetch().rowsUpdated().awaitSingle() > 0

    /**
     * XML autorizado de lo emitido en el periodo, en el ambiente actual del emisor. La fecha de emisión son los primeros
     * ocho dígitos (ddMMaaaa) de la clave de acceso.
     */
    suspend fun issued(org: UUID, issuerId: UUID, environment: Int, period: YearMonth): List<ByteArray> =
        db.sql(
            "SELECT (SELECT a.content FROM einvoicing.document_artifact a WHERE a.document_id=d.id AND a.kind='XML_AUTHORIZED' " +
                "ORDER BY a.created_at DESC LIMIT 1) AS content FROM einvoicing.fiscal_document d " +
                "WHERE d.organization_id=:o AND d.issuer_id=:i AND d.environment=:e AND substr(d.access_key,3,6)=:p " +
                "AND d.state='AUTHORIZED' AND d.tax_status<>'VOIDED' AND d.document_type IN ('01','03','04','05','07') ORDER BY d.access_key LIMIT 20001",
        ).bind("o", org).bind("i", issuerId).bind("e", environment.toShort()).bind("p", key(period))
            .map { r -> java.util.Optional.ofNullable(r.get("content", ByteArray::class.java)) }.all().asFlow().toList().mapNotNull { it.orElse(null) }

    suspend fun voided(org: UUID, issuerId: UUID, environment: Int, period: YearMonth): List<Voided> =
        db.sql(
            "SELECT document_type, access_key FROM einvoicing.fiscal_document WHERE organization_id=:o AND issuer_id=:i AND environment=:e " +
                "AND substr(access_key,3,6)=:p AND tax_status='VOIDED' ORDER BY access_key",
        ).bind("o", org).bind("i", issuerId).bind("e", environment.toShort()).bind("p", key(period)).map { r ->
            val k = r.get("access_key", String::class.java)!!
            // Posiciones de la clave: establecimiento 25-27, punto 28-30, secuencial 31-39.
            Voided(r.get("document_type", String::class.java)!!, k.substring(24, 27), k.substring(27, 30), k.substring(30, 39), k)
        }.all().asFlow().toList()

    private fun key(p: YearMonth) = "%02d%04d".format(p.monthValue, p.year)

    private fun row(r: Readable) = ReceivedRow(
        r.get("id", UUID::class.java)!!, r.get("access_key", String::class.java)!!, r.get("doc_type", String::class.java)!!,
        r.get("supplier_id", String::class.java)!!, r.get("supplier_name", String::class.java)!!, r.get("number", String::class.java)!!,
        r.get("issue_date", LocalDate::class.java)!!, r.get("total", BigDecimal::class.java)!!, r.get("support_code", String::class.java)!!,
    )
}
