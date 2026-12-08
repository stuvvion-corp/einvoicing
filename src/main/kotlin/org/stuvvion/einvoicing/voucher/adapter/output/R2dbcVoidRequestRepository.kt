package org.stuvvion.einvoicing.voucher.adapter.output

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.einvoicing.voucher.application.VoidRequestRepository
import org.stuvvion.einvoicing.voucher.domain.VoidRequest
import org.stuvvion.einvoicing.voucher.domain.VoidStatus
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class R2dbcVoidRequestRepository(private val db: DatabaseClient) : VoidRequestRepository {
    private val cols = "id, organization_id, document_id, status, reason, deadline, requested_by, requested_at, sri_reference, decided_at, reminded, version"

    private fun map(r: io.r2dbc.spi.Readable) = VoidRequest(
        id = r.get("id", UUID::class.java)!!, organizationId = r.get("organization_id", UUID::class.java)!!,
        documentId = r.get("document_id", UUID::class.java)!!, status = VoidStatus.valueOf(r.get("status", String::class.java)!!),
        reason = r.get("reason", String::class.java)!!, deadline = r.get("deadline", LocalDate::class.java)!!,
        requestedBy = r.get("requested_by", String::class.java)!!, requestedAt = r.get("requested_at", OffsetDateTime::class.java)!!.toInstant(),
        sriReference = r.get("sri_reference", String::class.java), decidedAt = r.get("decided_at", OffsetDateTime::class.java)?.toInstant(),
        reminded = r.get("reminded", Boolean::class.javaObjectType) == true, version = r.get("version", Number::class.java)!!.toInt(),
    )

    override suspend fun insert(r: VoidRequest) {
        db.sql("INSERT INTO einvoicing.void_request (id, organization_id, document_id, status, reason, deadline, requested_by, requested_at, version) VALUES (:id,:o,:d,:s,:r,:dl,:by,:at,0)")
            .bind("id", r.id).bind("o", r.organizationId).bind("d", r.documentId).bind("s", r.status.name).bind("r", r.reason)
            .bind("dl", r.deadline).bind("by", r.requestedBy.take(200)).bind("at", r.requestedAt.atOffset(ZoneOffset.UTC))
            .fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun findById(org: UUID, id: UUID): VoidRequest? =
        db.sql("SELECT $cols FROM einvoicing.void_request WHERE organization_id = :o AND id = :id").bind("o", org).bind("id", id)
            .map { r -> map(r) }.one().awaitSingleOrNull()

    override suspend fun listByDocument(org: UUID, documentId: UUID): List<VoidRequest> =
        db.sql("SELECT $cols FROM einvoicing.void_request WHERE organization_id = :o AND document_id = :d ORDER BY requested_at DESC")
            .bind("o", org).bind("d", documentId).map { r -> map(r) }.all().asFlow().toList()

    override suspend fun update(r: VoidRequest, expectedVersion: Int): Boolean {
        var s = db.sql("UPDATE einvoicing.void_request SET status = :s, decided_at = :da, version = :nv WHERE id = :id AND organization_id = :o AND version = :ev")
            .bind("s", r.status.name).bind("nv", r.version).bind("id", r.id).bind("o", r.organizationId).bind("ev", expectedVersion)
        s = if (r.decidedAt == null) s.bindNull("da", OffsetDateTime::class.java) else s.bind("da", r.decidedAt.atOffset(ZoneOffset.UTC))
        val n = s.fetch().rowsUpdated().awaitSingle()
        if (r.sriReference != null) db.sql("UPDATE einvoicing.void_request SET sri_reference = :ref WHERE id = :id AND organization_id = :o")
            .bind("ref", r.sriReference).bind("id", r.id).bind("o", r.organizationId).fetch().rowsUpdated().awaitSingle()
        return n == 1L
    }

    override suspend fun findExpired(today: LocalDate, limit: Int): List<VoidRequest> =
        db.sql("SELECT $cols FROM einvoicing.void_request WHERE status = 'REQUESTED' AND deadline < :t ORDER BY deadline LIMIT :l")
            .bind("t", today).bind("l", limit).map { r -> map(r) }.all().asFlow().toList()

    override suspend fun findDueSoon(today: LocalDate, days: Long, limit: Int): List<VoidRequest> =
        db.sql("SELECT $cols FROM einvoicing.void_request WHERE status = 'REQUESTED' AND reminded = false AND deadline >= :t AND deadline <= :t2 ORDER BY deadline LIMIT :l")
            .bind("t", today).bind("t2", today.plusDays(days)).bind("l", limit).map { r -> map(r) }.all().asFlow().toList()

    override suspend fun markReminded(id: UUID) {
        db.sql("UPDATE einvoicing.void_request SET reminded = true WHERE id = :id").bind("id", id).fetch().rowsUpdated().awaitSingle()
    }
}
