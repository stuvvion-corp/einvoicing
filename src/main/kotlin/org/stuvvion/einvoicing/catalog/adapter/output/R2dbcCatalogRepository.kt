package org.stuvvion.einvoicing.catalog.adapter.output

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.einvoicing.catalog.application.*
import java.math.BigDecimal
import java.util.UUID

@Repository
class R2dbcCatalogRepository(private val db: DatabaseClient) : CatalogRepository {
    private val json = tools.jackson.module.kotlin.jacksonObjectMapper()
    private val cols = "id, code, name, kind, unit_price, vat_rate, active, description, (image IS NOT NULL) AS has_image, updated_at, details::text AS details"
    private fun map(r: io.r2dbc.spi.Readable) = CatalogItem(
        r.get("id", UUID::class.java)!!, r.get("code", String::class.java)!!, r.get("name", String::class.java)!!,
        r.get("kind", String::class.java)!!, r.get("unit_price", BigDecimal::class.java)!!, r.get("vat_rate", String::class.java)!!,
        r.get("active", java.lang.Boolean::class.java)!!.booleanValue(), r.get("description", String::class.java),
        r.get("has_image", java.lang.Boolean::class.java)!!.booleanValue(), r.get("updated_at", java.time.OffsetDateTime::class.java)?.toInstant(),
        json.readValue(r.get("details", String::class.java)!!, CatalogDetails::class.java),
    )

    override suspend fun search(org: UUID, q: String?, status: CatalogStatus, limit: Int, offset: Int): CatalogPage {
        val active = when (status) { CatalogStatus.ACTIVE -> " AND active"; CatalogStatus.ARCHIVED -> " AND NOT active"; CatalogStatus.ALL -> "" }
        val where = "organization_id = :o" + active + if (q != null) " AND (lower(code) LIKE :n OR lower(name) LIKE :n" +
            " OR lower(details->>'barcode') LIKE :n OR lower(details->>'auxiliaryCode') LIKE :n)" else ""
        fun bind(s: DatabaseClient.GenericExecuteSpec) = s.bind("o", org).let { if (q != null) it.bind("n", "%" + q.lowercase().replace("%", "") + "%") else it }
        val total = bind(db.sql("SELECT count(*) AS c FROM einvoicing.catalog_item WHERE $where"))
            .map { r -> r.get("c", java.lang.Long::class.java)!!.toLong() }.one().awaitSingle()
        val items = bind(db.sql("SELECT $cols FROM einvoicing.catalog_item WHERE $where ORDER BY lower(name) LIMIT $limit OFFSET $offset"))
            .map { r -> map(r) }.all().asFlow().toList()
        return CatalogPage(items, total)
    }

    override suspend fun find(org: UUID, id: UUID) =
        db.sql("SELECT $cols FROM einvoicing.catalog_item WHERE organization_id=:o AND id=:i").bind("o", org).bind("i", id)
            .map { r -> map(r) }.one().awaitSingleOrNull()

    override suspend fun image(org: UUID, id: UUID): CatalogImage? =
        db.sql("SELECT image, image_type FROM einvoicing.catalog_item WHERE organization_id=:o AND id=:i AND image IS NOT NULL")
            .bind("o", org).bind("i", id)
            .map { r -> CatalogImage(r.get("image", ByteArray::class.java)!!, r.get("image_type", String::class.java)!!) }
            .one().awaitSingleOrNull()

    override suspend fun lastCodeNumber(org: UUID, prefix: String): Int =
        db.sql("SELECT coalesce(max(substring(code FROM '[0-9]+$')::bigint), 0) AS n FROM einvoicing.catalog_item " +
            "WHERE organization_id=:o AND code ~ :r").bind("o", org).bind("r", "^$prefix-[0-9]{1,9}$")
            .map { r -> r.get("n", Number::class.java)!!.toInt() }.one().awaitSingle()

    override suspend fun findIdByCode(org: UUID, code: String): UUID? =
        db.sql("SELECT id FROM einvoicing.catalog_item WHERE organization_id=:o AND code=:c").bind("o", org).bind("c", code)
            .map { r -> r.get("id", UUID::class.java)!! }.first().awaitSingleOrNull()

    override suspend fun findIdByName(org: UUID, name: String): UUID? =
        db.sql("SELECT id FROM einvoicing.catalog_item WHERE organization_id=:o AND active AND lower(name)=:n ORDER BY code LIMIT 1")
            .bind("o", org).bind("n", name.lowercase()).map { r -> r.get("id", UUID::class.java)!! }.first().awaitSingleOrNull()

    override suspend fun existsCode(org: UUID, code: String, exceptId: UUID?): Boolean {
        var s = db.sql("SELECT 1 AS x FROM einvoicing.catalog_item WHERE organization_id=:o AND code=:c" + if (exceptId != null) " AND id<>:e" else "")
            .bind("o", org).bind("c", code)
        if (exceptId != null) s = s.bind("e", exceptId)
        return s.map { _ -> true }.first().awaitSingleOrNull() != null
    }

    override suspend fun insert(org: UUID, i: CatalogInput): UUID {
        val id = UUID.randomUUID()
        db.sql("INSERT INTO einvoicing.catalog_item (id, organization_id, code, name, kind, unit_price, vat_rate) VALUES (:id,:o,:c,:n,:k,:p,:v)")
            .bind("id", id).bind("o", org).bind("c", i.code).bind("n", i.name).bind("k", i.kind).bind("p", i.unitPrice).bind("v", i.vatRate)
            .fetch().rowsUpdated().awaitSingle()
        if (i.description != null || i.image != null || i.details != null) update(org, id, i)
        return id
    }

    /** No cambia el estado: editar un ítem archivado no lo restaura. */
    override suspend fun update(org: UUID, id: UUID, i: CatalogInput): Boolean {
        val description = if (i.description == null) "" else ", description=nullif(:d, '')"
        val image = if (i.image == null) "" else if (i.image.isEmpty()) ", image=NULL, image_type=NULL" else ", image=:img, image_type=:t"
        val details = if (i.details == null) "" else ", details=CAST(:det AS jsonb)"
        var s = db.sql("UPDATE einvoicing.catalog_item SET code=:c, name=:n, kind=:k, unit_price=:p, vat_rate=:v$description$image$details, updated_at=now(), version=version+1 " +
            "WHERE organization_id=:o AND id=:id").bind("id", id).bind("o", org).bind("c", i.code).bind("n", i.name).bind("k", i.kind)
            .bind("p", i.unitPrice).bind("v", i.vatRate)
        if (i.description != null) s = s.bind("d", i.description)
        if (i.details != null) s = s.bind("det", json.writeValueAsString(i.details))
        if (i.image != null && i.image.isNotEmpty()) s = s.bind("img", i.image).bind("t", i.imageType!!)
        return s.fetch().rowsUpdated().awaitSingle() > 0
    }

    override suspend fun setActive(org: UUID, id: UUID, active: Boolean) =
        db.sql("UPDATE einvoicing.catalog_item SET active=:a, updated_at=now() WHERE organization_id=:o AND id=:i AND active<>:a")
            .bind("a", active).bind("o", org).bind("i", id).fetch().rowsUpdated().awaitSingle() > 0
}
