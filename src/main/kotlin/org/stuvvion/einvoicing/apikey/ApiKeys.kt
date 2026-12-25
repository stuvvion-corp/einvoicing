package org.stuvvion.einvoicing.apikey

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import org.springframework.http.HttpStatus
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.ValidationException
import reactor.core.publisher.Mono

data class ApiKeyRow(val id: UUID, val name: String, val hint: String, val createdAt: Instant, val lastUsedAt: Instant?)
data class NewApiKey(val id: UUID, val key: String)

/**
 * Una clave opera como MEMBER de su organización (emite y consulta, no administra) y pasa por los mismos controles de
 * plan y cuota. Se envía como `Authorization: Bearer stv_…`.
 */
@Service
class ApiKeyService(private val db: DatabaseClient) {
    private val random = SecureRandom()

    suspend fun list(org: UUID): List<ApiKeyRow> =
        db.sql("SELECT id, name, hint, created_at, last_used_at FROM einvoicing.api_key WHERE organization_id=:o AND revoked_at IS NULL ORDER BY created_at")
            .bind("o", org).map { r ->
                ApiKeyRow(
                    r.get("id", UUID::class.java)!!, r.get("name", String::class.java)!!, r.get("hint", String::class.java)!!,
                    r.get("created_at", OffsetDateTime::class.java)!!.toInstant(), r.get("last_used_at", OffsetDateTime::class.java)?.toInstant(),
                )
            }.all().asFlow().toList()

    suspend fun create(org: UUID, by: String, name: String): NewApiKey {
        if (list(org).size >= MAX_PER_ORGANIZATION) throw ValidationException(listOf("máximo $MAX_PER_ORGANIZATION claves activas"))
        val key = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val id = UUID.randomUUID()
        db.sql("INSERT INTO einvoicing.api_key (id, organization_id, name, hint, key_hash, created_by) VALUES (:id,:o,:n,:h,:k,:by)")
            .bind("id", id).bind("o", org).bind("n", name).bind("h", key.takeLast(6)).bind("k", hash(key)).bind("by", by)
            .fetch().rowsUpdated().awaitSingle()
        return NewApiKey(id, key)
    }

    suspend fun revoke(org: UUID, id: UUID) {
        val rows = db.sql("UPDATE einvoicing.api_key SET revoked_at=now() WHERE organization_id=:o AND id=:i AND revoked_at IS NULL")
            .bind("o", org).bind("i", id).fetch().rowsUpdated().awaitSingle()
        if (rows == 0L) throw NotFoundException("clave no encontrada")
    }

    /** La identidad de la clave, con la misma forma que un token de Management para que el resto no cambie. */
    fun authenticate(token: String): Mono<Jwt> = mono {
        db.sql("UPDATE einvoicing.api_key SET last_used_at=now() WHERE key_hash=:k AND revoked_at IS NULL RETURNING id, organization_id")
            .bind("k", hash(token))
            .map { r -> r.get("id", UUID::class.java)!! to r.get("organization_id", UUID::class.java)!! }.one().awaitSingleOrNull()
            ?.let { (id, org) ->
                Jwt.withTokenValue(token).header("alg", "none").subject("apikey:$id").claim("org_id", org.toString()).claim("role", "MEMBER")
                    .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build()
            } ?: throw BadJwtException("clave de API no válida")
    }

    private fun hash(key: String) = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        const val PREFIX = "stv_"
        const val MAX_PER_ORGANIZATION = 20
    }
}

data class CreateApiKeyRequest(@field:NotBlank @field:Size(max = 80) val name: String)

@RestController
@RequestMapping("/api/v1/api-keys")
class ApiKeyController(private val service: ApiKeyService, private val audit: AuditLog) {

    @GetMapping
    suspend fun list(@AuthenticationPrincipal jwt: Jwt) = service.list(owner(jwt).organizationId)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody body: CreateApiKeyRequest): NewApiKey {
        val a = owner(jwt)
        return service.create(a.organizationId, a.id, body.name.trim()).also { audit.record(a, "api_key.create", "api_key", it.id.toString(), Outcome.SUCCESS) }
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun revoke(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) {
        val a = owner(jwt)
        service.revoke(a.organizationId, id)
        audit.record(a, "api_key.revoke", "api_key", id.toString(), Outcome.SUCCESS)
    }

    private fun owner(jwt: Jwt) = Authz.actor(jwt).also(Authz::requireOwner)
}
