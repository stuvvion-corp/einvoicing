package org.stuvvion.einvoicing.quote

import io.r2dbc.spi.Readable
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository

data class Quote(
    val id: UUID, val organizationId: UUID, val number: Long, val createdBy: String, val buyerName: String, val total: BigDecimal,
    val validUntil: LocalDate, val payload: String, val documentId: UUID?,
)

interface QuoteRepository {
    suspend fun list(org: UUID): List<Quote>
    suspend fun find(org: UUID, id: UUID): Quote?
    /** Asigna el número correlativo de la organización y lo devuelve. */
    suspend fun insert(q: Quote): Long
    suspend fun invoiced(org: UUID, id: UUID, documentId: UUID)
    /** Solo borra proformas que no se han facturado. */
    suspend fun delete(org: UUID, id: UUID): Boolean
}

@Repository
class R2dbcQuoteRepository(private val db: DatabaseClient) : QuoteRepository {
    private val columns = "id, organization_id, number, created_by, buyer_name, total, valid_until, payload::text AS payload, document_id"

    override suspend fun list(org: UUID): List<Quote> =
        db.sql("SELECT $columns FROM einvoicing.quote WHERE organization_id=:o ORDER BY number DESC LIMIT 500")
            .bind("o", org).map { r -> read(r) }.all().asFlow().toList()

    override suspend fun find(org: UUID, id: UUID): Quote? =
        db.sql("SELECT $columns FROM einvoicing.quote WHERE organization_id=:o AND id=:i")
            .bind("o", org).bind("i", id).map { r -> read(r) }.one().awaitSingleOrNull()

    override suspend fun insert(q: Quote): Long {
        val number = db.sql(
            "INSERT INTO einvoicing.quote_sequence (organization_id, last_number) VALUES (:o, 1) " +
                "ON CONFLICT (organization_id) DO UPDATE SET last_number = einvoicing.quote_sequence.last_number + 1 RETURNING last_number",
        ).bind("o", q.organizationId).map { r -> r.get("last_number", Number::class.java)!!.toLong() }.one().awaitSingle()
        db.sql(
            "INSERT INTO einvoicing.quote (id, organization_id, number, created_by, buyer_name, total, valid_until, payload) " +
                "VALUES (:id,:o,:n,:by,:b,:t,:v,CAST(:p AS jsonb))",
        ).bind("id", q.id).bind("o", q.organizationId).bind("n", number).bind("by", q.createdBy).bind("b", q.buyerName)
            .bind("t", q.total).bind("v", q.validUntil).bind("p", q.payload).fetch().rowsUpdated().awaitSingle()
        return number
    }

    override suspend fun invoiced(org: UUID, id: UUID, documentId: UUID) {
        db.sql("UPDATE einvoicing.quote SET document_id=:d WHERE organization_id=:o AND id=:i")
            .bind("d", documentId).bind("o", org).bind("i", id).fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun delete(org: UUID, id: UUID): Boolean =
        db.sql("DELETE FROM einvoicing.quote WHERE organization_id=:o AND id=:i AND document_id IS NULL")
            .bind("o", org).bind("i", id).fetch().rowsUpdated().awaitSingle() > 0

    private fun read(r: Readable) = Quote(
        r.get("id", UUID::class.java)!!, r.get("organization_id", UUID::class.java)!!, r.get("number", Number::class.java)!!.toLong(),
        r.get("created_by", String::class.java)!!, r.get("buyer_name", String::class.java)!!, r.get("total", BigDecimal::class.java)!!,
        r.get("valid_until", LocalDate::class.java)!!, r.get("payload", String::class.java)!!, r.get("document_id", UUID::class.java),
    )
}
