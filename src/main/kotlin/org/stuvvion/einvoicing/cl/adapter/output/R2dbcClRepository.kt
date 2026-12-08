package org.stuvvion.einvoicing.cl.adapter.output

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.einvoicing.cl.application.*
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
@ConditionalOnProperty("einvoicing.chile.enabled", havingValue = "true")
class R2dbcClRepository(private val db: DatabaseClient) : ClRepository {

    private fun bytes(b: ByteBuffer): ByteArray = ByteArray(b.remaining()).also { b.get(it) }
    private val docCols = "id, organization_id, issuer_id, caf_id, document_type, environment, folio, state, sii_track_id, sii_status, receiver_rut, receiver_name, net_amount, vat_amount, total, attempts, last_error, version, created_at"

    private fun doc(r: io.r2dbc.spi.Readable) = ClDocument(
        r.get("id", UUID::class.java)!!, r.get("organization_id", UUID::class.java)!!, r.get("issuer_id", UUID::class.java)!!, r.get("caf_id", UUID::class.java)!!,
        r.get("document_type", Number::class.java)!!.toInt(), r.get("environment", Number::class.java)!!.toInt(), r.get("folio", Number::class.java)!!.toLong(),
        ClState.valueOf(r.get("state", String::class.java)!!), r.get("sii_track_id", String::class.java), r.get("sii_status", String::class.java),
        r.get("receiver_rut", String::class.java)!!, r.get("receiver_name", String::class.java)!!, r.get("net_amount", Number::class.java)!!.toLong(),
        r.get("vat_amount", Number::class.java)!!.toLong(), r.get("total", Number::class.java)!!.toLong(), r.get("attempts", Number::class.java)!!.toInt(),
        r.get("last_error", String::class.java), r.get("version", Number::class.java)!!.toInt(), r.get("created_at", OffsetDateTime::class.java)!!.toInstant(),
    )

    override suspend fun findIssuer(org: UUID, id: UUID): ClIssuerInfo? =
        db.sql("SELECT id, organization_id, ruc, legal_name, cl_giro, cl_acteco, matrix_address, cl_comuna, environment, cl_resolution_number, cl_resolution_date, active " +
            "FROM einvoicing.issuer WHERE organization_id = :o AND id = :id AND jurisdiction = 'CL'").bind("o", org).bind("id", id)
            .map { r ->
                ClIssuerInfo(r.get("id", UUID::class.java)!!, r.get("organization_id", UUID::class.java)!!, r.get("ruc", String::class.java)!!, r.get("legal_name", String::class.java)!!,
                    r.get("cl_giro", String::class.java) ?: "", r.get("cl_acteco", Number::class.java)?.toInt() ?: 0, r.get("matrix_address", String::class.java)!!,
                    r.get("cl_comuna", String::class.java) ?: "", r.get("environment", Number::class.java)!!.toInt(), r.get("cl_resolution_number", Number::class.java)?.toInt() ?: 0,
                    r.get("cl_resolution_date", LocalDate::class.java) ?: LocalDate.of(2014, 8, 22), r.get("active", Boolean::class.javaObjectType) == true)
            }.one().awaitSingleOrNull()

    override suspend fun insertCaf(org: UUID, issuerId: UUID, type: Int, from: Long, to: Long, authorizedOn: LocalDate, env: Int, sealedCaf: ByteArray, sealedKey: ByteArray): UUID {
        val id = UUID.randomUUID()
        db.sql("INSERT INTO einvoicing.cl_caf (id, organization_id, issuer_id, document_type, folio_from, folio_to, next_folio, authorized_on, environment, caf_xml_sealed, private_key_sealed) " +
            "VALUES (:id,:o,:i,:t,:f,:to,:f,:a,:e,:c,:k)").bind("id", id).bind("o", org).bind("i", issuerId).bind("t", type.toShort()).bind("f", from).bind("to", to)
            .bind("a", authorizedOn).bind("e", env.toShort()).bind("c", ByteBuffer.wrap(sealedCaf)).bind("k", ByteBuffer.wrap(sealedKey)).fetch().rowsUpdated().awaitSingle()
        return id
    }

    override suspend fun cafOverlaps(issuerId: UUID, type: Int, env: Int, from: Long, to: Long): Boolean =
        db.sql("SELECT 1 FROM einvoicing.cl_caf WHERE issuer_id = :i AND document_type = :t AND environment = :e AND folio_from <= :to AND folio_to >= :f LIMIT 1")
            .bind("i", issuerId).bind("t", type.toShort()).bind("e", env.toShort()).bind("f", from).bind("to", to).map { _ -> 1 }.one().awaitSingleOrNull() != null

    override suspend fun listCafs(org: UUID, issuerId: UUID): List<CafSummary> =
        db.sql("SELECT id, document_type, folio_from, folio_to, next_folio, environment, active FROM einvoicing.cl_caf WHERE organization_id = :o AND issuer_id = :i ORDER BY document_type, folio_from")
            .bind("o", org).bind("i", issuerId).map { r ->
                CafSummary(r.get("id", UUID::class.java)!!, r.get("document_type", Number::class.java)!!.toInt(), r.get("folio_from", Number::class.java)!!.toLong(),
                    r.get("folio_to", Number::class.java)!!.toLong(), r.get("next_folio", Number::class.java)!!.toLong(), r.get("environment", Number::class.java)!!.toInt(),
                    r.get("active", Boolean::class.javaObjectType) == true)
            }.all().asFlow().toList()

    /** FOR UPDATE espera (sin SKIP LOCKED): si dos solicitudes compiten por el único CAF, la segunda toma el folio siguiente en vez de fallar. */
    override suspend fun assignFolio(org: UUID, issuerId: UUID, type: Int, env: Int): AssignedFolio? =
        db.sql("UPDATE einvoicing.cl_caf c SET next_folio = c.next_folio + 1 WHERE c.id = (" +
            "SELECT id FROM einvoicing.cl_caf WHERE organization_id = :o AND issuer_id = :i AND document_type = :t AND environment = :e AND active AND next_folio <= folio_to " +
            "ORDER BY folio_from LIMIT 1 FOR UPDATE) RETURNING c.id, c.next_folio - 1 AS folio, c.folio_to - c.next_folio + 1 AS remaining, c.caf_xml_sealed")
            .bind("o", org).bind("i", issuerId).bind("t", type.toShort()).bind("e", env.toShort())
            .map { r -> AssignedFolio(r.get("id", UUID::class.java)!!, r.get("folio", Number::class.java)!!.toLong(), r.get("remaining", Number::class.java)!!.toLong(), bytes(r.get("caf_xml_sealed", ByteBuffer::class.java)!!), issuerId) }
            .one().awaitSingleOrNull()

    override suspend fun findByIdempotencyKey(org: UUID, key: String): Pair<ClDocument, String>? =
        db.sql("SELECT $docCols, request_hash FROM einvoicing.cl_document WHERE organization_id = :o AND idempotency_key = :k").bind("o", org).bind("k", key)
            .map { r -> doc(r) to r.get("request_hash", String::class.java)!! }.one().awaitSingleOrNull()

    override suspend fun insertDocument(doc: ClDocument, requestHash: String, idempotencyKey: String) {
        db.sql("INSERT INTO einvoicing.cl_document (id, organization_id, issuer_id, caf_id, document_type, environment, folio, state, receiver_rut, receiver_name, net_amount, vat_amount, total, request_hash, idempotency_key, next_attempt_at, created_at) " +
            "VALUES (:id,:o,:i,:caf,:t,:e,:f,:s,:rr,:rn,:n,:v,:tot,:h,:k,now(),:ca)")
            .bind("id", doc.id).bind("o", doc.organizationId).bind("i", doc.issuerId).bind("caf", doc.cafId).bind("t", doc.type.toShort()).bind("e", doc.environment.toShort())
            .bind("f", doc.folio).bind("s", doc.state.name).bind("rr", doc.receiverRut).bind("rn", doc.receiverName).bind("n", doc.net).bind("v", doc.vat).bind("tot", doc.total)
            .bind("h", requestHash).bind("k", idempotencyKey.take(100)).bind("ca", doc.createdAt.atOffset(ZoneOffset.UTC)).fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun findDocument(org: UUID, id: UUID): ClDocument? =
        db.sql("SELECT $docCols FROM einvoicing.cl_document WHERE organization_id = :o AND id = :id").bind("o", org).bind("id", id).map { r -> doc(r) }.one().awaitSingleOrNull()

    override suspend fun updateDocument(doc: ClDocument, expectedVersion: Int, nextAttemptAt: Instant?): Boolean {
        var s = db.sql("UPDATE einvoicing.cl_document SET state = :s, sii_track_id = :tr, sii_status = :st, attempts = :a, last_error = :le, version = :nv, next_attempt_at = :na, updated_at = now() " +
            "WHERE id = :id AND organization_id = :o AND version = :ev")
            .bind("s", doc.state.name).bind("a", doc.attempts).bind("nv", doc.version).bind("id", doc.id).bind("o", doc.organizationId).bind("ev", expectedVersion)
        s = if (doc.trackId == null) s.bindNull("tr", String::class.java) else s.bind("tr", doc.trackId)
        s = if (doc.siiStatus == null) s.bindNull("st", String::class.java) else s.bind("st", doc.siiStatus)
        s = if (doc.lastError == null) s.bindNull("le", String::class.java) else s.bind("le", doc.lastError)
        s = if (nextAttemptAt == null) s.bindNull("na", OffsetDateTime::class.java) else s.bind("na", nextAttemptAt.atOffset(ZoneOffset.UTC))
        return s.fetch().rowsUpdated().awaitSingle() == 1L
    }

    override suspend fun saveArtifact(org: UUID, documentId: UUID, kind: String, content: ByteArray) {
        val sha = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        db.sql("INSERT INTO einvoicing.cl_document_artifact (id, organization_id, document_id, kind, content, sha256) VALUES (:id,:o,:d,:k,:c,:h)")
            .bind("id", UUID.randomUUID()).bind("o", org).bind("d", documentId).bind("k", kind).bind("c", ByteBuffer.wrap(content)).bind("h", sha).fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun latestArtifact(org: UUID, documentId: UUID, kind: String): ByteArray? =
        db.sql("SELECT content FROM einvoicing.cl_document_artifact WHERE organization_id = :o AND document_id = :d AND kind = :k ORDER BY created_at DESC LIMIT 1")
            .bind("o", org).bind("d", documentId).bind("k", kind).map { r -> bytes(r.get("content", ByteBuffer::class.java)!!) }.one().awaitSingleOrNull()

    override suspend fun claimDue(now: Instant, limit: Int): List<ClDocument> =
        db.sql("UPDATE einvoicing.cl_document SET next_attempt_at = :lease WHERE id IN (" +
            "SELECT id FROM einvoicing.cl_document WHERE state IN ('SIGNED','SUBMITTING','SUBMISSION_UNCERTAIN','SUBMITTED','PROCESSING') " +
            "AND (next_attempt_at IS NULL OR next_attempt_at <= :now) ORDER BY next_attempt_at NULLS FIRST LIMIT :l FOR UPDATE SKIP LOCKED) RETURNING $docCols")
            .bind("lease", now.plusSeconds(300).atOffset(ZoneOffset.UTC)).bind("now", now.atOffset(ZoneOffset.UTC)).bind("l", limit).map { r -> doc(r) }.all().asFlow().toList()

    override suspend fun list(org: UUID, limit: Int): List<ClDocument> =
        db.sql("SELECT $docCols FROM einvoicing.cl_document WHERE organization_id = :o ORDER BY created_at DESC, id DESC LIMIT :l").bind("o", org).bind("l", limit.coerceIn(1, 200))
            .map { r -> doc(r) }.all().asFlow().toList()
}
