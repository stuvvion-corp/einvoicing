package org.stuvvion.einvoicing.draft

import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.http.HttpStatus
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Repository
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.ValidationException
import java.math.BigDecimal
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

/** Borrador de factura: guarda el formulario tal cual (JSON) sin validarlo contra el SRI; se valida al emitir. */
data class DraftInput(@field:Size(max = 300) val buyerName: String? = null, val total: BigDecimal = BigDecimal.ZERO, val emissionPointId: UUID? = null, val payload: String)
data class DraftSummary(val id: UUID, val buyerName: String?, val total: BigDecimal, val updatedAt: Instant)
data class DraftFull(val id: UUID, val buyerName: String?, val total: BigDecimal, val emissionPointId: UUID?, val payload: String, val updatedAt: Instant)
data class DraftId(val id: UUID)

@Repository
class DraftRepository(private val db: DatabaseClient) {
    suspend fun list(org: UUID, by: String): List<DraftSummary> =
        db.sql("SELECT id, buyer_name, total, updated_at FROM einvoicing.invoice_draft WHERE organization_id=:o AND created_by=:b ORDER BY updated_at DESC LIMIT 200")
            .bind("o", org).bind("b", by).map { r -> DraftSummary(r.get("id", UUID::class.java)!!, r.get("buyer_name", String::class.java),
                r.get("total", BigDecimal::class.java)!!, r.get("updated_at", OffsetDateTime::class.java)!!.toInstant()) }.all().asFlow().toList()

    suspend fun get(org: UUID, by: String, id: UUID): DraftFull? =
        db.sql("SELECT id, buyer_name, total, emission_point_id, payload::text AS payload, updated_at FROM einvoicing.invoice_draft WHERE organization_id=:o AND created_by=:b AND id=:i")
            .bind("o", org).bind("b", by).bind("i", id).map { r -> DraftFull(r.get("id", UUID::class.java)!!, r.get("buyer_name", String::class.java),
                r.get("total", BigDecimal::class.java)!!, r.get("emission_point_id", UUID::class.java), r.get("payload", String::class.java)!!,
                r.get("updated_at", OffsetDateTime::class.java)!!.toInstant()) }.one().awaitSingleOrNull()

    private fun DatabaseClient.GenericExecuteSpec.common(d: DraftInput) = bind("p", d.payload).bind("t", d.total)
        .let { if (d.buyerName == null) it.bindNull("n", String::class.java) else it.bind("n", d.buyerName) }
        .let { if (d.emissionPointId == null) it.bindNull("e", UUID::class.java) else it.bind("e", d.emissionPointId) }

    suspend fun insert(org: UUID, by: String, d: DraftInput): UUID {
        val id = UUID.randomUUID()
        db.sql("INSERT INTO einvoicing.invoice_draft (id, organization_id, created_by, emission_point_id, buyer_name, total, payload) VALUES (:id,:o,:b,:e,:n,:t,CAST(:p AS jsonb))")
            .bind("id", id).bind("o", org).bind("b", by).common(d).fetch().rowsUpdated().awaitSingle()
        return id
    }

    suspend fun update(org: UUID, by: String, id: UUID, d: DraftInput) =
        db.sql("UPDATE einvoicing.invoice_draft SET emission_point_id=:e, buyer_name=:n, total=:t, payload=CAST(:p AS jsonb), updated_at=now() WHERE organization_id=:o AND created_by=:b AND id=:id")
            .bind("id", id).bind("o", org).bind("b", by).common(d).fetch().rowsUpdated().awaitSingle() > 0

    suspend fun delete(org: UUID, by: String, id: UUID) =
        db.sql("DELETE FROM einvoicing.invoice_draft WHERE organization_id=:o AND created_by=:b AND id=:i").bind("o", org).bind("b", by).bind("i", id)
            .fetch().rowsUpdated().awaitSingle() > 0
}

@RestController
@RequestMapping("/api/v1/drafts")
class DraftController(private val repo: DraftRepository) {
    private val json = tools.jackson.databind.json.JsonMapper.builder().build()
    private fun validJson(s: String) { runCatching { json.readTree(s) }.getOrNull()?.takeIf { it.isObject } ?: throw ValidationException(listOf("payload debe ser un objeto JSON")) }

    @GetMapping
    suspend fun list(@AuthenticationPrincipal jwt: Jwt) = Authz.actor(jwt).let { repo.list(it.organizationId, it.id) }

    @GetMapping("/{id}")
    suspend fun get(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) =
        Authz.actor(jwt).let { repo.get(it.organizationId, it.id, id) } ?: throw NotFoundException("borrador no encontrado")

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody d: DraftInput): DraftId {
        validJson(d.payload); val a = Authz.actor(jwt); return DraftId(repo.insert(a.organizationId, a.id, d))
    }

    @PutMapping("/{id}")
    suspend fun update(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @Valid @RequestBody d: DraftInput): DraftId {
        validJson(d.payload); val a = Authz.actor(jwt)
        if (!repo.update(a.organizationId, a.id, id, d)) throw NotFoundException("borrador no encontrado")
        return DraftId(id)
    }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) {
        val a = Authz.actor(jwt); if (!repo.delete(a.organizationId, a.id, id)) throw NotFoundException("borrador no encontrado")
    }
}
