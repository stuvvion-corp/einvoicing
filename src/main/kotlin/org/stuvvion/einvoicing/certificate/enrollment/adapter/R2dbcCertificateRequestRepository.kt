package org.stuvvion.einvoicing.certificate.enrollment.adapter

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.dao.DuplicateKeyException
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.einvoicing.certificate.enrollment.application.CertificateRequest
import org.stuvvion.einvoicing.certificate.enrollment.application.CertificateRequestRepository
import org.stuvvion.einvoicing.certificate.enrollment.application.CertificateRequestStatus
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class R2dbcCertificateRequestRepository(private val db: DatabaseClient) : CertificateRequestRepository {
    private val cols = "id, organization_id, issuer_id, idempotency_key, request_hash, product_id, holder_identification, status, provider_reference, " +
        "provider_status, detail, requested_by, created_at, updated_at"

    private fun map(r: io.r2dbc.spi.Readable) = CertificateRequest(
        id = r.get("id", UUID::class.java)!!, organizationId = r.get("organization_id", UUID::class.java)!!, issuerId = r.get("issuer_id", UUID::class.java)!!,
        idempotencyKey = r.get("idempotency_key", String::class.java)!!, requestHash = r.get("request_hash", String::class.java)!!,
        productId = r.get("product_id", UUID::class.java)!!, holderIdentification = r.get("holder_identification", String::class.java)!!,
        status = CertificateRequestStatus.valueOf(r.get("status", String::class.java)!!), providerReference = r.get("provider_reference", UUID::class.java),
        providerStatus = r.get("provider_status", String::class.java), detail = r.get("detail", String::class.java),
        requestedBy = r.get("requested_by", String::class.java)!!, createdAt = r.get("created_at", OffsetDateTime::class.java)!!.toInstant(),
        updatedAt = r.get("updated_at", OffsetDateTime::class.java)!!.toInstant(),
    )

    override suspend fun findByKey(org: UUID, key: String): CertificateRequest? =
        db.sql("SELECT $cols FROM einvoicing.certificate_request WHERE organization_id = :o AND idempotency_key = :k")
            .bind("o", org).bind("k", key).map { r -> map(r) }.one().awaitSingleOrNull()

    override suspend fun insert(r: CertificateRequest): Boolean = try {
        db.sql("INSERT INTO einvoicing.certificate_request (id, organization_id, issuer_id, idempotency_key, request_hash, product_id, holder_identification, status, requested_by, created_at, updated_at) " +
            "VALUES (:id,:o,:i,:k,:h,:p,:hi,:s,:by,:at,:at)")
            .bind("id", r.id).bind("o", r.organizationId).bind("i", r.issuerId).bind("k", r.idempotencyKey).bind("h", r.requestHash).bind("p", r.productId)
            .bind("hi", r.holderIdentification).bind("s", r.status.name).bind("by", r.requestedBy.take(200)).bind("at", r.createdAt.utc())
            .fetch().rowsUpdated().awaitSingle() == 1L
    } catch (e: DuplicateKeyException) { false }

    override suspend fun list(org: UUID, issuerId: UUID): List<CertificateRequest> =
        db.sql("SELECT $cols FROM einvoicing.certificate_request WHERE organization_id = :o AND issuer_id = :i ORDER BY created_at DESC LIMIT 100")
            .bind("o", org).bind("i", issuerId).map { r -> map(r) }.all().asFlow().toList()

    override suspend fun update(r: CertificateRequest, from: CertificateRequestStatus): Boolean = try {
        var s = db.sql("UPDATE einvoicing.certificate_request SET status = :s, provider_reference = :ref, provider_status = :ps, detail = :d, updated_at = :at WHERE id = :id AND status = :f")
            .bind("s", r.status.name).bind("at", r.updatedAt.utc()).bind("id", r.id).bind("f", from.name)
        s = if (r.providerReference == null) s.bindNull("ref", UUID::class.java) else s.bind("ref", r.providerReference)
        s = if (r.providerStatus == null) s.bindNull("ps", String::class.java) else s.bind("ps", r.providerStatus.take(40))
        s = if (r.detail == null) s.bindNull("d", String::class.java) else s.bind("d", r.detail.take(300))
        s.fetch().rowsUpdated().awaitSingle() == 1L
    } catch (e: DuplicateKeyException) { false }

    override suspend fun isLinked(reference: UUID): Boolean =
        db.sql("SELECT 1 AS x FROM einvoicing.certificate_request WHERE provider_reference = :r").bind("r", reference)
            .map { _ -> true }.one().awaitSingleOrNull() == true

    override suspend fun claimDue(now: Instant, checkedBefore: Instant, staleBefore: Instant, limit: Int): List<CertificateRequest> =
        db.sql("""UPDATE einvoicing.certificate_request SET last_checked_at = :now WHERE id IN (
                SELECT id FROM einvoicing.certificate_request
                WHERE status IN ('SUBMITTING','UNCERTAIN','IN_REVIEW','ACTION_REQUIRED')
                  AND (status <> 'SUBMITTING' OR created_at < :stale)
                  AND (last_checked_at IS NULL OR last_checked_at <= :checked)
                ORDER BY last_checked_at NULLS FIRST LIMIT :l FOR UPDATE SKIP LOCKED) RETURNING $cols""")
            .bind("now", now.utc()).bind("stale", staleBefore.utc()).bind("checked", checkedBefore.utc()).bind("l", limit)
            .map { r -> map(r) }.all().asFlow().toList()

    private fun Instant.utc() = atOffset(ZoneOffset.UTC)
}
