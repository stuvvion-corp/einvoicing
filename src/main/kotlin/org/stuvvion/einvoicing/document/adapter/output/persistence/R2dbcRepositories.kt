package org.stuvvion.einvoicing.document.adapter.output.persistence

import io.r2dbc.spi.Readable
import io.r2dbc.spi.Row
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.stereotype.Repository
import org.stuvvion.einvoicing.document.application.port.output.*
import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.issuer.domain.model.*
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

private fun Readable.instant(c: String): Instant? = get(c, OffsetDateTime::class.java)?.toInstant()
private fun odt(i: Instant?): OffsetDateTime? = i?.atOffset(ZoneOffset.UTC)

@Repository
class R2dbcDocumentRepository(private val db: DatabaseClient) : DocumentRepository {

    private val cols = "id, organization_id, issuer_id, emission_point_id, document_type, environment, sequential, access_key, " +
        "schema_version, state, tax_status, authorization_number, authorized_at, buyer_id_type, buyer_id, buyer_name, total, " +
        "attempts, next_attempt_at, deadline_at, last_error, version, created_at, updated_at, request_hash"

    private fun map(r: Readable) = FiscalDocument(
        id = r.get("id", UUID::class.java)!!,
        organizationId = r.get("organization_id", UUID::class.java)!!,
        issuerId = r.get("issuer_id", UUID::class.java)!!,
        emissionPointId = r.get("emission_point_id", UUID::class.java)!!,
        type = DocumentType.fromCode(r.get("document_type", String::class.java)!!.trim()),
        environment = SriEnvironment.fromCode(r.get("environment", Number::class.java)!!.toInt()),
        sequential = r.get("sequential", Number::class.java)!!.toInt(),
        accessKey = AccessKey.parse(r.get("access_key", String::class.java)!!.trim()),
        schemaVersion = r.get("schema_version", String::class.java)!!,
        state = DocumentState.valueOf(r.get("state", String::class.java)!!),
        taxStatus = TaxStatus.valueOf(r.get("tax_status", String::class.java)!!),
        authorizationNumber = r.get("authorization_number", String::class.java),
        authorizedAt = r.instant("authorized_at"),
        buyerIdType = r.get("buyer_id_type", String::class.java)!!,
        buyerId = r.get("buyer_id", String::class.java)!!,
        buyerName = r.get("buyer_name", String::class.java)!!,
        total = r.get("total", BigDecimal::class.java)!!,
        attempts = r.get("attempts", Number::class.java)!!.toInt(),
        nextAttemptAt = r.instant("next_attempt_at"),
        deadlineAt = r.instant("deadline_at"),
        lastError = r.get("last_error", String::class.java),
        version = r.get("version", Number::class.java)!!.toInt(),
        createdAt = r.instant("created_at")!!,
        updatedAt = r.instant("updated_at")!!,
    )

    override suspend fun findById(org: UUID, id: UUID): FiscalDocument? =
        db.sql("SELECT $cols FROM einvoicing.fiscal_document WHERE organization_id = :o AND id = :id")
            .bind("o", org).bind("id", id).map { r -> map(r) }.one().awaitSingleOrNull()

    override suspend fun findByIdempotencyKey(org: UUID, key: String): Pair<FiscalDocument, String>? =
        db.sql("SELECT $cols FROM einvoicing.fiscal_document WHERE organization_id = :o AND idempotency_key = :k")
            .bind("o", org).bind("k", key).map { r -> map(r) to r.get("request_hash", String::class.java)!!.trim() }
            .one().awaitSingleOrNull()

    override suspend fun insert(doc: FiscalDocument, requestJson: String, requestHash: String, idempotencyKey: String) {
        db.sql(
            "INSERT INTO einvoicing.fiscal_document (id, organization_id, issuer_id, emission_point_id, document_type, environment, " +
                "sequential, access_key, schema_version, state, tax_status, buyer_id_type, buyer_id, buyer_name, total, request_json, " +
                "request_hash, idempotency_key, attempts, version, created_at, updated_at) VALUES " +
                "(:id,:org,:iss,:ep,:dt,:env,:seq,:key,:sv,:st,:ts,:bit,:bid,:bn,:tot,CAST(:rj AS jsonb),:rh,:ik,0,0,:ca,:ua)"
        ).bind("id", doc.id).bind("org", doc.organizationId).bind("iss", doc.issuerId).bind("ep", doc.emissionPointId)
            .bind("dt", doc.type.code).bind("env", doc.environment.code.toShort()).bind("seq", doc.sequential)
            .bind("key", doc.accessKey.value).bind("sv", doc.schemaVersion).bind("st", doc.state.name).bind("ts", doc.taxStatus.name)
            .bind("bit", doc.buyerIdType).bind("bid", doc.buyerId).bind("bn", doc.buyerName).bind("tot", doc.total)
            .bind("rj", requestJson).bind("rh", requestHash).bind("ik", idempotencyKey)
            .bind("ca", odt(doc.createdAt)!!).bind("ua", odt(doc.updatedAt)!!)
            .fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun updateState(doc: FiscalDocument, expectedVersion: Int): Boolean {
        var spec = db.sql(
            "UPDATE einvoicing.fiscal_document SET state=:st, tax_status=:ts, authorization_number=:an, authorized_at=:aa, " +
                "attempts=:at, next_attempt_at=:na, deadline_at=:dl, last_error=:le, version=:nv, updated_at=:ua " +
                "WHERE id=:id AND organization_id=:org AND version=:ev"
        ).bind("st", doc.state.name).bind("ts", doc.taxStatus.name).bind("at", doc.attempts).bind("nv", doc.version)
            .bind("ua", odt(doc.updatedAt)!!).bind("id", doc.id).bind("org", doc.organizationId).bind("ev", expectedVersion)
        spec = bindNullable(spec, "an", doc.authorizationNumber, String::class.java)
        spec = bindNullable(spec, "aa", odt(doc.authorizedAt), OffsetDateTime::class.java)
        spec = bindNullable(spec, "na", odt(doc.nextAttemptAt), OffsetDateTime::class.java)
        spec = bindNullable(spec, "dl", odt(doc.deadlineAt), OffsetDateTime::class.java)
        spec = bindNullable(spec, "le", doc.lastError, String::class.java)
        return spec.fetch().rowsUpdated().awaitSingle() == 1L
    }

    override suspend fun list(org: UUID, limit: Int, cursor: Pair<Instant, UUID>?): List<FiscalDocument> {
        val sql = "SELECT $cols FROM einvoicing.fiscal_document WHERE organization_id = :o " +
            (if (cursor != null) "AND (created_at, id) < (:ct, :ci) " else "") +
            "ORDER BY created_at DESC, id DESC LIMIT :l"
        var s = db.sql(sql).bind("o", org).bind("l", limit)
        if (cursor != null) s = s.bind("ct", odt(cursor.first)!!).bind("ci", cursor.second)
        return s.map { r -> map(r) }.all().asFlow().toList()
    }

    /** Toma documentos vencidos con un arrendamiento (lease) de 2 min; varios workers no se pisan (SKIP LOCKED). */
    override suspend fun claimDue(now: Instant, limit: Int): List<FiscalDocument> =
        db.sql(
            "UPDATE einvoicing.fiscal_document d SET next_attempt_at = :lease FROM (" +
                "SELECT id FROM einvoicing.fiscal_document WHERE next_attempt_at <= :now " +
                "AND state IN ('SIGNED','SUBMITTING','SUBMISSION_UNCERTAIN','SUBMITTED','PROCESSING') " +
                "ORDER BY next_attempt_at LIMIT :l FOR UPDATE SKIP LOCKED) s WHERE d.id = s.id RETURNING " +
                cols.split(", ").joinToString(", ") { "d.$it" }
        ).bind("lease", odt(now.plus(Duration.ofMinutes(2)))!!).bind("now", odt(now)!!).bind("l", limit)
            .map { r -> map(r) }.all().asFlow().toList()

    override suspend fun nextSequential(org: UUID, emissionPointId: UUID, type: DocumentType, env: SriEnvironment): Int =
        db.sql(
            "INSERT INTO einvoicing.document_sequence (emission_point_id, organization_id, document_type, environment, last_value) " +
                "VALUES (:ep, :org, :dt, :env, 1) ON CONFLICT (emission_point_id, document_type, environment) " +
                "DO UPDATE SET last_value = einvoicing.document_sequence.last_value + 1, updated_at = now() RETURNING last_value"
        ).bind("ep", emissionPointId).bind("org", org).bind("dt", type.code).bind("env", env.code.toShort())
            .map { r -> r.get("last_value", Number::class.java)!!.toInt() }.one().awaitSingle()

    private fun <T : Any> bindNullable(s: DatabaseClient.GenericExecuteSpec, n: String, v: T?, t: Class<T>) =
        if (v == null) s.bindNull(n, t) else s.bind(n, v)
}

@Repository
class R2dbcArtifactRepository(private val db: DatabaseClient) : ArtifactRepository {
    override suspend fun save(org: UUID, documentId: UUID, kind: String, content: ByteArray) {
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        db.sql("INSERT INTO einvoicing.document_artifact (id, organization_id, document_id, kind, content, sha256) VALUES (:id,:o,:d,:k,:c,:h)")
            .bind("id", UUID.randomUUID()).bind("o", org).bind("d", documentId).bind("k", kind)
            .bind("c", java.nio.ByteBuffer.wrap(content)).bind("h", sha).fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun latest(org: UUID, documentId: UUID, kind: String): ByteArray? =
        db.sql("SELECT content FROM einvoicing.document_artifact WHERE organization_id=:o AND document_id=:d AND kind=:k ORDER BY created_at DESC LIMIT 1")
            .bind("o", org).bind("d", documentId).bind("k", kind)
            .map { r -> r.get("content", ByteArray::class.java)!! }.one().awaitSingleOrNull()
}

@Repository
class R2dbcEventRepository(private val db: DatabaseClient) : EventRepository {
    override suspend fun append(org: UUID, documentId: UUID, type: String, from: DocumentState?, to: DocumentState?, detail: String?, correlationId: String?) {
        var s = db.sql(
            "INSERT INTO einvoicing.document_event (organization_id, document_id, event_type, from_state, to_state, detail, correlation_id) " +
                "VALUES (:o,:d,:t,:f,:to, CASE WHEN CAST(:det AS text) IS NULL THEN NULL ELSE to_jsonb(CAST(:det AS text)) END, :c)"
        ).bind("o", org).bind("d", documentId).bind("t", type)
        s = if (from == null) s.bindNull("f", String::class.java) else s.bind("f", from.name)
        s = if (to == null) s.bindNull("to", String::class.java) else s.bind("to", to.name)
        s = if (detail == null) s.bindNull("det", String::class.java) else s.bind("det", detail.take(4000))
        s = if (correlationId == null) s.bindNull("c", String::class.java) else s.bind("c", correlationId.take(64))
        s.fetch().rowsUpdated().awaitSingle()
    }
}

@Repository
class R2dbcIssuerRepository(private val db: DatabaseClient) : IssuerRepository {
    override suspend fun findIssuer(org: UUID, id: UUID): Issuer? =
        db.sql("SELECT * FROM einvoicing.issuer WHERE organization_id=:o AND id=:id").bind("o", org).bind("id", id)
            .map { r -> issuer(r) }.one().awaitSingleOrNull()

    override suspend fun findEmissionPoint(org: UUID, id: UUID): Triple<EmissionPoint, Establishment, Issuer>? =
        db.sql(
            "SELECT p.id p_id, p.code p_code, p.active p_active, e.id e_id, e.code e_code, e.address e_address, e.active e_active, " +
                "i.* FROM einvoicing.emission_point p JOIN einvoicing.establishment e ON e.id = p.establishment_id " +
                "JOIN einvoicing.issuer i ON i.id = e.issuer_id " +
                "WHERE p.organization_id=:o AND e.organization_id=:o AND i.organization_id=:o AND p.id=:id"
        ).bind("o", org).bind("id", id).map { r ->
            val i = issuer(r)
            Triple(
                EmissionPoint(r.get("p_id", UUID::class.java)!!, org, r.get("e_id", UUID::class.java)!!, r.get("p_code", String::class.java)!!.trim(), r.get("p_active", Boolean::class.javaObjectType)!!),
                Establishment(r.get("e_id", UUID::class.java)!!, org, i.id, r.get("e_code", String::class.java)!!.trim(), r.get("e_address", String::class.java)!!, r.get("e_active", Boolean::class.javaObjectType)!!),
                i,
            )
        }.one().awaitSingleOrNull()

    override suspend fun activeCertificate(org: UUID, issuerId: UUID): CertificateInfo? =
        db.sql("SELECT id, subject, serial_hex, not_before, not_after, active FROM einvoicing.certificate WHERE organization_id=:o AND issuer_id=:i AND active")
            .bind("o", org).bind("i", issuerId).map { r ->
                CertificateInfo(r.get("id", UUID::class.java)!!, org, issuerId, r.get("subject", String::class.java)!!,
                    r.get("serial_hex", String::class.java)!!, r.instant("not_before")!!, r.instant("not_after")!!, true)
            }.one().awaitSingleOrNull()

    private fun issuer(r: Readable) = Issuer(
        id = r.get("id", UUID::class.java)!!, organizationId = r.get("organization_id", UUID::class.java)!!,
        ruc = r.get("ruc", String::class.java)!!, legalName = r.get("legal_name", String::class.java)!!,
        tradeName = r.get("trade_name", String::class.java), matrixAddress = r.get("matrix_address", String::class.java)!!,
        accountingRequired = r.get("accounting_required", Boolean::class.javaObjectType)!!,
        specialTaxpayer = r.get("special_taxpayer", String::class.java), withholdingAgent = r.get("withholding_agent", String::class.java),
        rimpeLegend = r.get("rimpe_legend", String::class.java),
        environment = SriEnvironment.fromCode(r.get("environment", Number::class.java)!!.toInt()),
        active = r.get("active", Boolean::class.javaObjectType)!!,
    )
}

@Repository
class R2dbcOutboxRepository(private val db: DatabaseClient) : OutboxRepository {
    override suspend fun enqueue(org: UUID, topic: String, aggregateId: UUID, availableAt: Instant) {
        db.sql("INSERT INTO einvoicing.outbox (organization_id, topic, aggregate_id, available_at) VALUES (:o,:t,:a,:av)")
            .bind("o", org).bind("t", topic).bind("a", aggregateId).bind("av", odt(availableAt)!!).fetch().rowsUpdated().awaitSingle()
    }

    /** Arrienda ítems 2 min corriendo available_at; si el worker muere, reaparecen. */
    override suspend fun claim(limit: Int, now: Instant): List<OutboxItem> =
        db.sql(
            "UPDATE einvoicing.outbox o SET available_at = :lease, attempts = o.attempts + 1 FROM (" +
                "SELECT id FROM einvoicing.outbox WHERE processed_at IS NULL AND available_at <= :now " +
                "ORDER BY available_at LIMIT :l FOR UPDATE SKIP LOCKED) s WHERE o.id = s.id " +
                "RETURNING o.id, o.organization_id, o.topic, o.aggregate_id, o.attempts"
        ).bind("lease", odt(now.plus(Duration.ofMinutes(2)))!!).bind("now", odt(now)!!).bind("l", limit)
            .map { r -> OutboxItem(r.get("id", Number::class.java)!!.toLong(), r.get("organization_id", UUID::class.java)!!,
                r.get("topic", String::class.java)!!, r.get("aggregate_id", UUID::class.java)!!, r.get("attempts", Number::class.java)!!.toInt()) }
            .all().asFlow().toList()

    override suspend fun markDone(id: Long) {
        db.sql("UPDATE einvoicing.outbox SET processed_at = now(), last_error = NULL WHERE id = :id").bind("id", id).fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun markFailed(id: Long, error: String, retryAt: Instant) {
        db.sql("UPDATE einvoicing.outbox SET last_error = :e, available_at = :r WHERE id = :id")
            .bind("e", error.take(500)).bind("r", odt(retryAt)!!).bind("id", id).fetch().rowsUpdated().awaitSingle()
    }
}
