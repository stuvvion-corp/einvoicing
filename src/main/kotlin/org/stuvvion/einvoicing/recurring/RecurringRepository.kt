package org.stuvvion.einvoicing.recurring

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import io.r2dbc.spi.Readable
import org.springframework.stereotype.Repository

data class Recurring(
    val id: UUID, val organizationId: UUID, val createdBy: String, val name: String, val payload: String, val frequency: Frequency,
    val anchorDay: Int, val nextRun: LocalDate, val active: Boolean, val lastDocumentId: UUID?, val lastError: String?,
)

interface RecurringRepository {
    suspend fun list(org: UUID): List<Recurring>
    suspend fun insert(r: Recurring)
    suspend fun setActive(org: UUID, id: UUID, active: Boolean, today: LocalDate): Boolean
    suspend fun delete(org: UUID, id: UUID): Boolean
    suspend fun due(today: LocalDate, now: Instant, limit: Int): List<Recurring>
    suspend fun emitted(id: UUID, documentId: UUID, nextRun: LocalDate)
    suspend fun failed(id: UUID, error: String, retryAfter: Instant)
}

@Repository
class R2dbcRecurringRepository(private val db: DatabaseClient) : RecurringRepository {
    private val columns = "id, organization_id, created_by, name, payload::text AS payload, frequency, anchor_day, next_run, active, last_document_id, last_error"

    override suspend fun list(org: UUID): List<Recurring> =
        db.sql("SELECT $columns FROM einvoicing.recurring_invoice WHERE organization_id=:o ORDER BY created_at DESC LIMIT 500")
            .bind("o", org).map { r -> read(r) }.all().asFlow().toList()

    override suspend fun insert(r: Recurring) {
        db.sql(
            "INSERT INTO einvoicing.recurring_invoice (id, organization_id, created_by, name, payload, frequency, anchor_day, next_run) " +
                "VALUES (:id,:o,:by,:n,CAST(:p AS jsonb),:f,:d,:next)",
        ).bind("id", r.id).bind("o", r.organizationId).bind("by", r.createdBy).bind("n", r.name).bind("p", r.payload)
            .bind("f", r.frequency.name).bind("d", r.anchorDay).bind("next", r.nextRun).fetch().rowsUpdated().awaitSingle()
    }

    /** Al reanudar no se emiten los periodos saltados: la próxima fecha pasa a hoy como mínimo. */
    override suspend fun setActive(org: UUID, id: UUID, active: Boolean, today: LocalDate): Boolean =
        db.sql(
            "UPDATE einvoicing.recurring_invoice SET active=:a, next_run=CASE WHEN :a AND NOT active THEN GREATEST(next_run, :t) ELSE next_run END, " +
                "retry_after=NULL WHERE organization_id=:o AND id=:i",
        ).bind("a", active).bind("t", today).bind("o", org).bind("i", id).fetch().rowsUpdated().awaitSingle() > 0

    override suspend fun delete(org: UUID, id: UUID): Boolean =
        db.sql("DELETE FROM einvoicing.recurring_invoice WHERE organization_id=:o AND id=:i").bind("o", org).bind("i", id)
            .fetch().rowsUpdated().awaitSingle() > 0

    override suspend fun due(today: LocalDate, now: Instant, limit: Int): List<Recurring> =
        db.sql(
            "SELECT $columns FROM einvoicing.recurring_invoice WHERE active AND next_run <= :t AND (retry_after IS NULL OR retry_after <= :now) " +
                "ORDER BY next_run LIMIT :l",
        ).bind("t", today).bind("now", now.atOffset(ZoneOffset.UTC)).bind("l", limit).map { r -> read(r) }.all().asFlow().toList()

    override suspend fun emitted(id: UUID, documentId: UUID, nextRun: LocalDate) {
        db.sql("UPDATE einvoicing.recurring_invoice SET next_run=:n, last_document_id=:d, last_error=NULL, retry_after=NULL WHERE id=:i")
            .bind("n", nextRun).bind("d", documentId).bind("i", id).fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun failed(id: UUID, error: String, retryAfter: Instant) {
        db.sql("UPDATE einvoicing.recurring_invoice SET last_error=:e, retry_after=:r WHERE id=:i")
            .bind("e", error.take(500)).bind("r", retryAfter.atOffset(ZoneOffset.UTC)).bind("i", id).fetch().rowsUpdated().awaitSingle()
    }

    private fun read(r: Readable) = Recurring(
        r.get("id", UUID::class.java)!!, r.get("organization_id", UUID::class.java)!!, r.get("created_by", String::class.java)!!,
        r.get("name", String::class.java)!!, r.get("payload", String::class.java)!!, Frequency.valueOf(r.get("frequency", String::class.java)!!),
        r.get("anchor_day", Number::class.java)!!.toInt(), r.get("next_run", LocalDate::class.java)!!,
        r.get("active", Boolean::class.javaObjectType)!!, r.get("last_document_id", UUID::class.java), r.get("last_error", String::class.java),
    )
}
