package org.stuvvion.einvoicing.observability.adapter.output

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.einvoicing.observability.application.ObservabilityRepository
import org.stuvvion.einvoicing.observability.domain.*
import org.stuvvion.einvoicing.webhook.WebhookDelivery
import org.stuvvion.einvoicing.webhook.WebhookDeliveryLog
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class R2dbcObservabilityRepository(private val db: DatabaseClient) : ObservabilityRepository, WebhookDeliveryLog {
    private val json = JsonMapper.builder().build()

    private fun ts(at: Instant) = at.atOffset(ZoneOffset.UTC)
    private fun Readable.str(n: String) = get(n, String::class.java)
    private fun Readable.uuid(n: String) = get(n, UUID::class.java)!!
    private fun Readable.long(n: String) = (get(n) as? Number)?.toLong()
    private fun Readable.count(n: String) = long(n) ?: 0L
    private fun Readable.at(n: String) = get(n, OffsetDateTime::class.java)!!.toInstant()
    private fun DatabaseClient.GenericExecuteSpec.env(e: Int?) = if (e == null) this else bind("e", e.toShort())
    private fun env(e: Int?) = if (e == null) "" else " AND d.environment = :e"

    private val totals = """count(*) AS total, count(*) FILTER (WHERE d.state = 'AUTHORIZED') AS authorized,
        count(*) FILTER (WHERE d.state IN ('RETURNED','NOT_AUTHORIZED')) AS rejected"""

    /** Un solo parámetro JSON por lote. */
    override suspend fun insertRequests(logs: List<RequestLog>) {
        val rows = logs.map {
            mapOf("organization_id" to it.organizationId.toString(), "request_id" to it.requestId.toString(), "method" to it.method, "route" to it.route,
                "status" to it.status, "duration_ms" to it.durationMs, "error_code" to it.errorCode, "user_agent" to it.userAgent, "created_at" to it.createdAt.toString())
        }
        db.sql("""INSERT INTO einvoicing.api_request_log (organization_id, request_id, method, route, status, duration_ms, error_code, user_agent, created_at)
            SELECT * FROM jsonb_to_recordset(CAST(:rows AS jsonb)) AS r(organization_id uuid, request_id uuid, method text, route text, status smallint,
                duration_ms integer, error_code text, user_agent text, created_at timestamptz)""")
            .bind("rows", json.writeValueAsString(rows)).fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun record(delivery: WebhookDelivery) {
        var s = db.sql("""INSERT INTO einvoicing.webhook_delivery (organization_id, endpoint_id, event_id, event_type, document_id, status, error, duration_ms, created_at)
            VALUES (:o,:ep,:ev,:t,:d,:s,:er,:ms,:c)""")
            .bind("o", delivery.organizationId).bind("ep", delivery.endpointId).bind("ev", delivery.eventId).bind("t", delivery.eventType)
            .bind("d", delivery.documentId).bind("ms", delivery.durationMs).bind("c", ts(delivery.createdAt))
        s = delivery.status?.let { s.bind("s", it.toShort()) } ?: s.bindNull("s", Short::class.javaObjectType)
        s = delivery.error?.let { s.bind("er", it.take(80)) } ?: s.bindNull("er", String::class.java)
        s.fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun documents(org: UUID, from: Instant, to: Instant, environment: Int?): DocumentTotals =
        db.sql("""SELECT $totals, count(*) FILTER (WHERE d.state IN ('FAILED','VALIDATION_FAILED')) AS failed
            FROM einvoicing.fiscal_document d WHERE d.organization_id = :o AND d.created_at >= :f AND d.created_at < :t${env(environment)}""")
            .bind("o", org).bind("f", ts(from)).bind("t", ts(to)).env(environment).map { r ->
                val total = r.count("total"); val ok = r.count("authorized"); val no = r.count("rejected"); val failed = r.count("failed")
                DocumentTotals(total, ok, no, failed, total - ok - no - failed)
            }.one().awaitSingle()

    /** Desde que se emite hasta que se registra la autorización; la fecha que devuelve el SRI viene de otro reloj. */
    override suspend fun authorizationTime(org: UUID, from: Instant, environment: Int?): AuthorizationTime =
        db.sql("""SELECT CAST(percentile_cont(0.5) WITHIN GROUP (ORDER BY s) AS bigint) AS p50, CAST(percentile_cont(0.95) WITHIN GROUP (ORDER BY s) AS bigint) AS p95
            FROM (SELECT extract(epoch FROM v.created_at - d.created_at) AS s FROM einvoicing.fiscal_document d
                  JOIN einvoicing.document_event v ON v.document_id = d.id AND v.event_type = 'AUTHORIZED'
                  WHERE d.organization_id = :o AND d.created_at >= :f${env(environment)}) x""")
            .bind("o", org).bind("f", ts(from)).env(environment).map { r -> AuthorizationTime(r.long("p50"), r.long("p95")) }.one().awaitSingle()

    /** Incluye los tramos sin comprobantes. Los días son los de Ecuador, como en el listado de comprobantes. */
    override suspend fun series(org: UUID, from: Instant, bucket: String, environment: Int?): List<SeriesPoint> =
        db.sql("""WITH hits AS (SELECT date_trunc(:b, d.created_at, '$ZONE') AS t, $totals
                FROM einvoicing.fiscal_document d WHERE d.organization_id = :o AND d.created_at >= :f${env(environment)} GROUP BY 1)
            SELECT g.t, h.total, h.authorized, h.rejected
            FROM generate_series(date_trunc(:b, CAST(:f AS timestamptz), '$ZONE'), now(), CAST('1 ' || :b AS interval)) AS g(t)
            LEFT JOIN hits h ON h.t = g.t ORDER BY g.t""")
            .bind("b", bucket).bind("o", org).bind("f", ts(from)).env(environment)
            .map { r -> SeriesPoint(r.at("t"), r.count("total"), r.count("authorized"), r.count("rejected")) }.all().asFlow().toList()

    /** `last_error` empieza por el código del SRI ("35:ARCHIVO NO CUMPLE…"); se agrupa por él porque el resto del texto varía. */
    override suspend fun rejections(org: UUID, from: Instant, environment: Int?, limit: Int): List<Rejection> =
        db.sql("""SELECT code, min(message) AS message, count(*) AS n FROM (
                SELECT substring(d.last_error FROM '^([0-9]+):') AS code, left(regexp_replace(coalesce(d.last_error, 'Sin detalle'), '^[0-9]+:', ''), 200) AS message
                FROM einvoicing.fiscal_document d
                WHERE d.organization_id = :o AND d.created_at >= :f AND d.state IN ('RETURNED','NOT_AUTHORIZED','FAILED','VALIDATION_FAILED')${env(environment)}) x
            GROUP BY code, CASE WHEN code IS NULL THEN message END ORDER BY n DESC, message LIMIT :l""")
            .bind("o", org).bind("f", ts(from)).bind("l", limit).env(environment)
            .map { r -> Rejection(r.str("code"), r.str("message")!!, r.count("n")) }.all().asFlow().toList()

    override suspend fun certificates(org: UUID, now: Instant): List<CertificateHealth> =
        db.sql("""SELECT i.id, i.legal_name, c.not_after FROM einvoicing.certificate c JOIN einvoicing.issuer i ON i.id = c.issuer_id
            WHERE c.organization_id = :o AND c.active AND i.active ORDER BY c.not_after LIMIT 50""").bind("o", org).map { r ->
            val end = r.at("not_after")
            CertificateHealth(r.uuid("id"), r.str("legal_name")!!, end, Duration.between(now, end).toDays())
        }.all().asFlow().toList()

    override suspend fun api(org: UUID, from: Instant, routes: Int): ApiHealth {
        val where = "FROM einvoicing.api_request_log WHERE organization_id = :o AND created_at >= :f"
        val top = db.sql("""SELECT method, route, count(*) AS n, count(*) FILTER (WHERE status >= 400) AS errors, ${percentile(0.95)} AS p95
            $where GROUP BY method, route ORDER BY n DESC, route LIMIT :l""").bind("o", org).bind("f", ts(from)).bind("l", routes)
            .map { r -> RouteStats(r.str("method")!!, r.str("route")!!, r.count("n"), r.count("errors"), r.count("p95")) }.all().asFlow().toList()
        return db.sql("""SELECT count(*) AS n, count(*) FILTER (WHERE status BETWEEN 400 AND 499) AS e4, count(*) FILTER (WHERE status >= 500) AS e5,
            ${percentile(0.5)} AS p50, ${percentile(0.95)} AS p95 $where""").bind("o", org).bind("f", ts(from))
            .map { r -> ApiHealth(r.count("n"), r.count("e4"), r.count("e5"), r.count("p50"), r.count("p95"), top) }.one().awaitSingle()
    }

    private fun percentile(p: Double) = "CAST(percentile_cont($p) WITHIN GROUP (ORDER BY duration_ms) AS bigint)"
    private val failed = "(w.status IS NULL OR w.status NOT BETWEEN 200 AND 299)"

    override suspend fun webhooks(org: UUID, from: Instant): WebhookHealth =
        db.sql("""SELECT count(*) AS n, count(*) FILTER (WHERE $failed) AS bad, ${percentile(0.95)} AS p95
            FROM einvoicing.webhook_delivery w WHERE w.organization_id = :o AND w.created_at >= :f""").bind("o", org).bind("f", ts(from))
            .map { r -> WebhookHealth(r.count("n"), r.count("bad"), r.count("p95")) }.one().awaitSingle()

    override suspend fun requests(org: UUID, from: Instant, status: StatusRange?, before: Long?, limit: Int): List<RequestView> {
        val sql = StringBuilder("SELECT * FROM einvoicing.api_request_log WHERE organization_id = :o AND created_at >= :f")
        val binds = linkedMapOf<String, Any>("o" to org, "f" to ts(from), "l" to limit)
        status?.let { sql.append(" AND status BETWEEN :s1 AND :s2"); binds["s1"] = it.from; binds["s2"] = it.to }
        before?.let { sql.append(" AND id < :b"); binds["b"] = it }
        return db.sql("$sql ORDER BY id DESC LIMIT :l").bindValues(binds).map { r ->
            RequestView(r.count("id"), r.uuid("request_id"), r.str("method")!!, r.str("route")!!, r.count("status").toInt(), r.count("duration_ms").toInt(),
                r.str("error_code"), r.str("user_agent"), r.at("created_at"))
        }.all().asFlow().toList()
    }

    override suspend fun deliveries(org: UUID, from: Instant, failedOnly: Boolean, before: Long?, limit: Int): List<DeliveryView> {
        val sql = StringBuilder("SELECT w.*, e.url FROM einvoicing.webhook_delivery w LEFT JOIN einvoicing.webhook_endpoint e ON e.id = w.endpoint_id WHERE w.organization_id = :o AND w.created_at >= :f")
        val binds = linkedMapOf<String, Any>("o" to org, "f" to ts(from), "l" to limit)
        if (failedOnly) sql.append(" AND $failed")
        before?.let { sql.append(" AND w.id < :b"); binds["b"] = it }
        return db.sql("$sql ORDER BY w.id DESC LIMIT :l").bindValues(binds).map { r ->
            DeliveryView(r.count("id"), r.uuid("endpoint_id"), r.str("url"), r.str("event_id")!!, r.str("event_type")!!, r.uuid("document_id"),
                r.long("status")?.toInt(), r.str("error"), r.count("duration_ms").toInt(), r.at("created_at"))
        }.all().asFlow().toList()
    }

    override suspend fun prune(before: Instant) {
        for (table in listOf("api_request_log", "webhook_delivery")) do {
            val n = db.sql("DELETE FROM einvoicing.$table WHERE id IN (SELECT id FROM einvoicing.$table WHERE created_at < :b LIMIT $BATCH)")
                .bind("b", ts(before)).fetch().rowsUpdated().awaitSingle()
        } while (n == BATCH)
    }

    private companion object {
        const val ZONE = "America/Guayaquil"
        const val BATCH = 10_000L
    }
}
