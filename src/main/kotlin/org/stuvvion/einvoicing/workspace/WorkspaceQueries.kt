package org.stuvvion.einvoicing.workspace

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.ValidationException
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

/** Fila del listado de comprobantes (lo que muestra la pantalla "Comprobantes"). */
data class DocumentRow(
    val id: UUID, val documentType: String, val number: String, val accessKey: String, val state: String,
    val authorizationNumber: String?, val authorizedAt: Instant?, val buyerIdType: String, val buyerId: String, val buyerName: String,
    val total: BigDecimal, val environment: Int, val createdAt: Instant,
)
data class DocumentSearchPage(val items: List<DocumentRow>, val total: Long)
data class DocumentFilter(
    val type: String?, val state: String?, val q: String?, val from: LocalDate?, val to: LocalDate?, val environment: Int?,
)
/** Totales por día (hora de Ecuador), tipo, estado y ambiente: el panel los agrupa como necesite. */
data class DocumentStat(val day: LocalDate, val documentType: String, val state: String, val environment: Int, val count: Long, val total: BigDecimal)

data class IssuerRow(val id: UUID, val jurisdiction: String, val taxId: String, val legalName: String, val tradeName: String?, val environment: Int, val hasCertificate: Boolean)
data class EstablishmentRow(val id: UUID, val issuerId: UUID, val code: String, val address: String, val active: Boolean)
data class EmissionPointRow(val id: UUID, val establishmentId: UUID, val establishmentCode: String, val code: String, val active: Boolean)

@Repository
class WorkspaceRepository(private val db: DatabaseClient) {
    private val zone = ZoneId.of("America/Guayaquil")
    private val docCols = "d.id, d.document_type, e.code AS est, p.code AS pto, d.sequential, d.access_key, d.state, d.authorization_number, d.authorized_at, " +
        "d.buyer_id_type, d.buyer_id, d.buyer_name, d.total, d.environment, d.created_at"
    private val join = "FROM einvoicing.fiscal_document d JOIN einvoicing.emission_point p ON p.id = d.emission_point_id " +
        "JOIN einvoicing.establishment e ON e.id = p.establishment_id"

    private fun map(r: io.r2dbc.spi.Readable) = DocumentRow(
        r.get("id", UUID::class.java)!!, r.get("document_type", String::class.java)!!,
        "${r.get("est", String::class.java)}-${r.get("pto", String::class.java)}-${"%09d".format(r.get("sequential", Integer::class.java)!!.toInt())}",
        r.get("access_key", String::class.java)!!, r.get("state", String::class.java)!!, r.get("authorization_number", String::class.java),
        r.get("authorized_at", OffsetDateTime::class.java)?.toInstant(), r.get("buyer_id_type", String::class.java)!!,
        r.get("buyer_id", String::class.java)!!, r.get("buyer_name", String::class.java)!!, r.get("total", BigDecimal::class.java)!!,
        r.get("environment", Integer::class.java)!!.toInt(), r.get("created_at", OffsetDateTime::class.java)!!.toInstant(),
    )

    private fun where(f: DocumentFilter): String {
        val w = StringBuilder("d.organization_id = :o")
        if (f.type != null) w.append(" AND d.document_type = :t")
        if (f.state != null) w.append(" AND d.state = :s")
        if (f.q != null) w.append(" AND (d.buyer_id LIKE :p OR lower(d.buyer_name) LIKE :n OR d.access_key = :k)")
        if (f.from != null) w.append(" AND d.created_at >= :f")
        if (f.to != null) w.append(" AND d.created_at < :u")
        if (f.environment != null) w.append(" AND d.environment = :e")
        return w.toString()
    }

    private fun bind(s: DatabaseClient.GenericExecuteSpec, org: UUID, f: DocumentFilter): DatabaseClient.GenericExecuteSpec {
        var x = s.bind("o", org)
        f.type?.let { x = x.bind("t", it) }
        f.state?.let { x = x.bind("s", it) }
        f.q?.let { x = x.bind("p", it.replace("%", "") + "%").bind("n", "%" + it.lowercase().replace("%", "") + "%").bind("k", it) }
        f.from?.let { x = x.bind("f", it.atStartOfDay(zone).toOffsetDateTime()) }
        f.to?.let { x = x.bind("u", it.plusDays(1).atStartOfDay(zone).toOffsetDateTime()) }
        f.environment?.let { x = x.bind("e", it.toShort()) }
        return x
    }

    suspend fun search(org: UUID, f: DocumentFilter, limit: Int, offset: Int): DocumentSearchPage {
        val w = where(f)
        val total = bind(db.sql("SELECT count(*) AS c $join WHERE $w"), org, f).map { r -> r.get("c", java.lang.Long::class.java)!!.toLong() }.one().awaitSingle()
        val items = bind(db.sql("SELECT $docCols $join WHERE $w ORDER BY d.created_at DESC, d.id DESC LIMIT $limit OFFSET $offset"), org, f)
            .map { r -> map(r) }.all().asFlow().toList()
        return DocumentSearchPage(items, total)
    }

    suspend fun stats(org: UUID, f: DocumentFilter): List<DocumentStat> =
        bind(db.sql("SELECT (d.created_at AT TIME ZONE 'America/Guayaquil')::date AS day, d.document_type, d.state, d.environment, " +
            "count(*) AS c, coalesce(sum(d.total), 0) AS s $join WHERE ${where(f)} GROUP BY 1, 2, 3, 4 ORDER BY 1"), org, f)
            .map { r -> DocumentStat(r.get("day", LocalDate::class.java)!!, r.get("document_type", String::class.java)!!,
                r.get("state", String::class.java)!!, r.get("environment", Integer::class.java)!!.toInt(),
                r.get("c", java.lang.Long::class.java)!!.toLong(), r.get("s", BigDecimal::class.java)!!) }
            .all().asFlow().toList()

    suspend fun export(org: UUID, f: DocumentFilter, max: Int): List<DocumentRow> =
        bind(db.sql("SELECT $docCols $join WHERE ${where(f)} ORDER BY d.created_at DESC, d.id DESC LIMIT $max"), org, f).map { r -> map(r) }.all().asFlow().toList()

    suspend fun byAccessKey(org: UUID, key: String): DocumentRow? =
        db.sql("SELECT $docCols $join WHERE d.organization_id = :o AND d.access_key = :k").bind("o", org).bind("k", key)
            .map { r -> map(r) }.one().awaitSingleOrNull()

    suspend fun issuers(org: UUID): List<IssuerRow> =
        db.sql("SELECT i.id, i.jurisdiction, i.ruc, i.legal_name, i.trade_name, i.environment, " +
            "EXISTS (SELECT 1 FROM einvoicing.certificate c WHERE c.issuer_id = i.id AND c.active AND c.not_after > now()) AS has_cert " +
            "FROM einvoicing.issuer i WHERE i.organization_id = :o ORDER BY i.legal_name").bind("o", org)
            .map { r -> IssuerRow(r.get("id", UUID::class.java)!!, r.get("jurisdiction", String::class.java)!!, r.get("ruc", String::class.java)!!,
                r.get("legal_name", String::class.java)!!, r.get("trade_name", String::class.java), r.get("environment", Integer::class.java)!!.toInt(),
                r.get("has_cert", java.lang.Boolean::class.java)!!.booleanValue()) }.all().asFlow().toList()

    suspend fun establishments(org: UUID, issuerId: UUID): List<EstablishmentRow> =
        db.sql("SELECT id, issuer_id, code, address, active FROM einvoicing.establishment WHERE organization_id=:o AND issuer_id=:i ORDER BY code")
            .bind("o", org).bind("i", issuerId).map { r -> EstablishmentRow(r.get("id", UUID::class.java)!!, r.get("issuer_id", UUID::class.java)!!,
                r.get("code", String::class.java)!!, r.get("address", String::class.java)!!, r.get("active", java.lang.Boolean::class.java)!!.booleanValue()) }
            .all().asFlow().toList()

    suspend fun emissionPoints(org: UUID, issuerId: UUID): List<EmissionPointRow> =
        db.sql("SELECT p.id, p.establishment_id, e.code AS est, p.code, p.active FROM einvoicing.emission_point p " +
            "JOIN einvoicing.establishment e ON e.id = p.establishment_id WHERE p.organization_id=:o AND e.issuer_id=:i ORDER BY e.code, p.code")
            .bind("o", org).bind("i", issuerId).map { r -> EmissionPointRow(r.get("id", UUID::class.java)!!, r.get("establishment_id", UUID::class.java)!!,
                r.get("est", String::class.java)!!, r.get("code", String::class.java)!!, r.get("active", java.lang.Boolean::class.java)!!.booleanValue()) }
            .all().asFlow().toList()
}

@Service
class WorkspaceQueryService(private val repo: WorkspaceRepository) {
    suspend fun search(org: UUID, f: DocumentFilter, limit: Int, offset: Int) = repo.search(org, clean(f), limit.coerceIn(1, 100), offset.coerceAtLeast(0))

    suspend fun stats(org: UUID, f: DocumentFilter) = repo.stats(org, clean(f))

    suspend fun exportCsv(org: UUID, f: DocumentFilter): String {
        val rows = repo.export(org, clean(f), 10_000)
        fun q(s: String?) = "\"" + (s ?: "").replace("\"", "\"\"") + "\""
        val sb = StringBuilder("﻿tipo,numero,fecha,identificacion,cliente,total,estado,autorizacion,clave_acceso\n")
        rows.forEach { sb.append("${it.documentType},${it.number},${it.createdAt},${q(it.buyerId)},${q(it.buyerName)},${it.total.toPlainString()},${it.state},${q(it.authorizationNumber)},${it.accessKey}\n") }
        return sb.toString()
    }

    suspend fun byAccessKey(org: UUID, key: String): DocumentRow {
        if (!key.matches(Regex("^[0-9]{49}$"))) throw ValidationException(listOf("la clave de acceso tiene 49 dígitos"))
        return repo.byAccessKey(org, key) ?: throw NotFoundException("no hay un comprobante con esa clave de acceso en esta organización")
    }

    suspend fun issuers(org: UUID) = repo.issuers(org)
    suspend fun establishments(org: UUID, issuer: UUID) = repo.establishments(org, issuer)
    suspend fun emissionPoints(org: UUID, issuer: UUID) = repo.emissionPoints(org, issuer)

    private fun clean(f: DocumentFilter) = f.copy(
        type = f.type?.takeIf { it.matches(Regex("^[0-9]{2}$")) }, state = f.state?.takeIf { it.matches(Regex("^[A-Z_]{3,30}$")) },
        q = f.q?.trim()?.takeIf { it.isNotEmpty() }?.take(60), environment = f.environment?.takeIf { it == 1 || it == 2 },
    )
}
