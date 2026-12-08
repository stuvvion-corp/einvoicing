package org.stuvvion.einvoicing.contact.adapter.output

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.einvoicing.contact.application.*
import java.time.OffsetDateTime
import java.util.UUID

@Repository
class R2dbcContactRepository(private val db: DatabaseClient) : ContactRepository {
    private val cols = "id, kind, id_type, identification, legal_name, trade_name, email, phone, address, active, updated_at"

    private fun map(r: io.r2dbc.spi.Readable) = Contact(
        r.get("id", UUID::class.java)!!, r.get("kind", String::class.java)!!, r.get("id_type", String::class.java)!!,
        r.get("identification", String::class.java)!!, r.get("legal_name", String::class.java)!!, r.get("trade_name", String::class.java),
        r.get("email", String::class.java), r.get("phone", String::class.java), r.get("address", String::class.java),
        r.get("active", java.lang.Boolean::class.java)!!.booleanValue(), r.get("updated_at", OffsetDateTime::class.java)!!.toInstant(),
    )

    override suspend fun search(org: UUID, q: String?, kind: String?, limit: Int, offset: Int): ContactPage {
        val where = StringBuilder("organization_id = :o AND active")
        if (q != null) where.append(" AND (identification LIKE :p OR lower(legal_name) LIKE :n OR lower(coalesce(trade_name,'')) LIKE :n)")
        if (kind != null) where.append(" AND (kind = :k OR kind = 'BOTH')")
        fun <T : DatabaseClient.GenericExecuteSpec> bindAll(s: DatabaseClient.GenericExecuteSpec): DatabaseClient.GenericExecuteSpec {
            var x = s.bind("o", org)
            if (q != null) x = x.bind("p", q.replace("%", "") + "%").bind("n", "%" + q.lowercase().replace("%", "") + "%")
            if (kind != null) x = x.bind("k", kind)
            return x
        }
        val total = bindAll<DatabaseClient.GenericExecuteSpec>(db.sql("SELECT count(*) AS c FROM einvoicing.contact WHERE $where"))
            .map { r -> r.get("c", java.lang.Long::class.java)!!.toLong() }.one().awaitSingle()
        val items = bindAll<DatabaseClient.GenericExecuteSpec>(
            db.sql("SELECT $cols FROM einvoicing.contact WHERE $where ORDER BY lower(legal_name) LIMIT $limit OFFSET $offset")
        ).map { r -> map(r) }.all().asFlow().toList()
        return ContactPage(items, total)
    }

    override suspend fun find(org: UUID, id: UUID) =
        db.sql("SELECT $cols FROM einvoicing.contact WHERE organization_id=:o AND id=:i AND active").bind("o", org).bind("i", id)
            .map { r -> map(r) }.one().awaitSingleOrNull()

    override suspend fun findByIdentification(org: UUID, idType: String, identification: String) =
        db.sql("SELECT $cols FROM einvoicing.contact WHERE organization_id=:o AND id_type=:t AND identification=:d")
            .bind("o", org).bind("t", idType).bind("d", identification).map { r -> map(r) }.one().awaitSingleOrNull()

    private fun DatabaseClient.GenericExecuteSpec.opt(n: String, v: String?) = if (v == null) bindNull(n, String::class.java) else bind(n, v)

    override suspend fun insert(org: UUID, c: ContactInput): UUID {
        val id = UUID.randomUUID()
        db.sql("INSERT INTO einvoicing.contact (id, organization_id, kind, id_type, identification, legal_name, trade_name, email, phone, address) " +
            "VALUES (:id,:o,:k,:t,:d,:n,:tn,:e,:p,:a)")
            .bind("id", id).bind("o", org).bind("k", c.kind).bind("t", c.idType).bind("d", c.identification).bind("n", c.legalName)
            .opt("tn", c.tradeName).opt("e", c.email).opt("p", c.phone).opt("a", c.address).fetch().rowsUpdated().awaitSingle()
        return id
    }

    override suspend fun update(org: UUID, id: UUID, c: ContactInput): Boolean =
        db.sql("UPDATE einvoicing.contact SET kind=:k, id_type=:t, identification=:d, legal_name=:n, trade_name=:tn, email=:e, phone=:p, address=:a, " +
            "active=true, updated_at=now(), version=version+1 WHERE organization_id=:o AND id=:id")
            .bind("id", id).bind("o", org).bind("k", c.kind).bind("t", c.idType).bind("d", c.identification).bind("n", c.legalName)
            .opt("tn", c.tradeName).opt("e", c.email).opt("p", c.phone).opt("a", c.address).fetch().rowsUpdated().awaitSingle() > 0

    override suspend fun deactivate(org: UUID, id: UUID): Boolean =
        db.sql("UPDATE einvoicing.contact SET active=false, updated_at=now() WHERE organization_id=:o AND id=:i AND active")
            .bind("o", org).bind("i", id).fetch().rowsUpdated().awaitSingle() > 0
}
