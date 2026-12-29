package org.stuvvion.einvoicing.sri.received.application

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.stuvvion.einvoicing.sri.received.application.port.output.SriPortalException
import org.stuvvion.einvoicing.sri.received.application.port.output.SriReceivedPortal
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.stereotype.Service
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import org.stuvvion.einvoicing.sri.received.application.port.output.SriCredentialVault
import org.stuvvion.einvoicing.shared.ConflictException
import org.stuvvion.einvoicing.shared.NotFoundException
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID

class SriCredentialsRequiredException(val errorCode: String) : RuntimeException(errorCode)

data class SriCredentialMaterial(val additionalId: ByteArray, val password: ByteArray)
private data class ChallengeContext(val id: UUID, val organizationId: UUID, val issuerId: UUID, val actorId: String)
private data class ExistingCredential(val id: UUID, val version: Long, val sealedAdditional: ByteArray, val sealedPassword: ByteArray)

data class SriStoredCredentialStatus(
    val status: String,
    val version: Long,
    val lastAuthenticatedAt: Instant?,
    val updatedAt: Instant,
)

@Service
class SriReceivedCredentialService(
    private val db: DatabaseClient,
    private val vault: SriCredentialVault,
    private val tx: TransactionalOperator,
    private val clock: Clock,
    private val portal: SriReceivedPortal,
) {
    private val random = SecureRandom()

    suspend fun createChallenge(org: UUID, issuerId: UUID, actorId: String): Pair<String, Instant> {
        val ownsIssuer = db.sql("SELECT 1 FROM einvoicing.issuer WHERE organization_id=:o AND id=:i")
            .bind("o", org).bind("i", issuerId).map { 1 }.one().awaitSingleOrNull()
        if (ownsIssuer == null) throw NotFoundException("emisor no encontrado")
        val tokenBytes = ByteArray(32).also(random::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
        tokenBytes.fill(0)
        val expires = Instant.now(clock).plus(Duration.ofMinutes(3))
        db.sql(
            "INSERT INTO einvoicing.sri_credential_challenge (id,token_hash,organization_id,issuer_id,actor_id,expires_at) " +
                "VALUES (:id,:hash,:org,:issuer,:actor,:expires)"
        ).bind("id", UUID.randomUUID()).bind("hash", sha256(token)).bind("org", org).bind("issuer", issuerId)
            .bind("actor", actorId).bind("expires", expires.atOffset(ZoneOffset.UTC)).fetch().rowsUpdated().awaitSingle()
        return token to expires
    }

    suspend fun save(challenge: String, additionalId: String, password: String) {
        if (challenge.length !in 40..100 || additionalId.length > 20 || password.isBlank() || password.length > 256) {
            throw ConflictException("challenge o credenciales inválidas")
        }
        val now = Instant.now(clock)
        val passwordBytes = password.toByteArray(Charsets.UTF_8)
        val additionalBytes = additionalId.toByteArray(Charsets.UTF_8)
        try {
            val saved = tx.executeAndAwait {
                val c = db.sql(
                    "SELECT id,organization_id,issuer_id,actor_id FROM einvoicing.sri_credential_challenge " +
                        "WHERE token_hash=:hash AND expires_at>:now AND consumed_at IS NULL"
                ).bind("hash", sha256(challenge)).bind("now", now.atOffset(ZoneOffset.UTC))
                    .map { r -> ChallengeContext(r.get("id", UUID::class.java)!!, r.get("organization_id", UUID::class.java)!!, r.get("issuer_id", UUID::class.java)!!, r.get("actor_id", String::class.java)!!) }
                    .one().awaitSingleOrNull() ?: throw ConflictException("la solicitud de la extensión expiró; vuelve a consultar")
                val consumed = db.sql(
                    "UPDATE einvoicing.sri_credential_challenge SET consumed_at=:now WHERE id=:id AND consumed_at IS NULL AND expires_at>:now"
                ).bind("now", now.atOffset(ZoneOffset.UTC)).bind("id", c.id).fetch().rowsUpdated().awaitSingle()
                if (consumed != 1L) throw ConflictException("la solicitud de la extensión ya fue utilizada")
                val sealedAdditional = vault.seal(additionalBytes, c.organizationId, c.issuerId)
                val sealedPassword = vault.seal(passwordBytes, c.organizationId, c.issuerId)
                val existing = db.sql(
                    "SELECT id,credential_version,sealed_additional_id,sealed_password FROM einvoicing.sri_credential " +
                        "WHERE organization_id=:org AND issuer_id=:issuer"
                ).bind("org", c.organizationId).bind("issuer", c.issuerId)
                    .map { r -> ExistingCredential(r.get("id", UUID::class.java)!!, r.get("credential_version", Number::class.java)!!.toLong(),
                        r.get("sealed_additional_id", ByteArray::class.java)!!, r.get("sealed_password", ByteArray::class.java)!!) }
                    .one().awaitSingleOrNull()
                if (existing == null) {
                    db.sql(
                        "INSERT INTO einvoicing.sri_credential (id,organization_id,issuer_id,sealed_additional_id,sealed_password,status,updated_by) " +
                            "VALUES (:id,:org,:issuer,:additional,:password,'PENDING',:actor)"
                    ).bind("id", UUID.randomUUID()).bind("org", c.organizationId).bind("issuer", c.issuerId)
                        .bind("additional", sealedAdditional).bind("password", sealedPassword).bind("actor", c.actorId)
                        .fetch().rowsUpdated().awaitSingle()
                } else {
                    val oldAdditional = vault.open(existing.sealedAdditional, c.organizationId, c.issuerId)
                    val oldPassword = vault.open(existing.sealedPassword, c.organizationId, c.issuerId)
                    val changed = !MessageDigest.isEqual(oldAdditional, additionalBytes) || !MessageDigest.isEqual(oldPassword, passwordBytes)
                    oldAdditional.fill(0); oldPassword.fill(0)
                    if (changed) {
                        db.sql(
                            "UPDATE einvoicing.sri_credential SET sealed_additional_id=:additional,sealed_password=:password," +
                                "status='PENDING',credential_version=:version,last_error_code=NULL,updated_by=:actor,updated_at=:now " +
                                "WHERE id=:id"
                        ).bind("additional", sealedAdditional).bind("password", sealedPassword)
                            .bind("version", (existing.version) + 1).bind("actor", c.actorId)
                            .bind("now", now.atOffset(ZoneOffset.UTC)).bind("id", existing.id)
                            .fetch().rowsUpdated().awaitSingle()
                    } else {
                        db.sql("UPDATE einvoicing.sri_credential SET status='PENDING',last_error_code=NULL,updated_at=:now WHERE id=:id")
                            .bind("now", now.atOffset(ZoneOffset.UTC)).bind("id", existing.id)
                            .fetch().rowsUpdated().awaitSingle()
                    }
                }
                c
            }
            verify(saved.organizationId, saved.issuerId, additionalId, password)
        } finally {
            passwordBytes.fill(0)
            additionalBytes.fill(0)
        }
    }

    /** Prueba la clave contra el SRI. Si el portal no responde queda PENDING y la comprueba el job. */
    private suspend fun verify(org: UUID, issuerId: UUID, additionalId: String, password: String) {
        val ruc = db.sql("SELECT ruc FROM einvoicing.issuer WHERE organization_id=:o AND id=:i")
            .bind("o", org).bind("i", issuerId).map { r -> r.get("ruc", String::class.java)!!.trim() }
            .one().awaitSingleOrNull() ?: throw NotFoundException("emisor no encontrado")
        try {
            withContext(Dispatchers.IO) { portal.verify(ruc, additionalId, password) }
            markAuthentication(org, issuerId, true)
        } catch (e: SriPortalException) {
            if (e.code != "SRI_CREDENTIALS_REJECTED") return
            markAuthentication(org, issuerId, false, e.code)
            throw ConflictException("El SRI rechazó la clave. Corrígela en la extensión y vuelve a consultar.")
        }
    }

    /** Material descifrado solo para el worker; el llamador debe poner a cero ambos arrays en finally. */
    suspend fun openForSync(org: UUID, issuerId: UUID): SriCredentialMaterial {
        val row = db.sql(
            "SELECT sealed_additional_id,sealed_password,status FROM einvoicing.sri_credential " +
                "WHERE organization_id=:org AND issuer_id=:issuer"
        ).bind("org", org).bind("issuer", issuerId).map { r ->
            Triple(r.get("sealed_additional_id", ByteArray::class.java)!!,
                r.get("sealed_password", ByteArray::class.java)!!, r.get("status", String::class.java)!!.trim())
        }.one().awaitSingleOrNull() ?: throw SriCredentialsRequiredException("SRI_CREDENTIALS_REQUIRED")
        if (row.third == "INVALID" || row.third == "REQUIRES_USER_ACTION") {
            throw SriCredentialsRequiredException("SRI_CREDENTIALS_INVALID")
        }
        return SriCredentialMaterial(vault.open(row.first, org, issuerId), vault.open(row.second, org, issuerId))
    }

    suspend fun markAuthentication(org: UUID, issuerId: UUID, valid: Boolean, errorCode: String? = null) {
        val now = Instant.now(clock).atOffset(ZoneOffset.UTC)
        var spec = db.sql(
            "UPDATE einvoicing.sri_credential SET status=:status,last_authenticated_at=:authenticated," +
                "last_error_code=:error,updated_at=:now WHERE organization_id=:org AND issuer_id=:issuer"
        ).bind("status", if (valid) "VALID" else "INVALID")
            .bind("now", now).bind("org", org).bind("issuer", issuerId)
        spec = if (valid) spec.bind("authenticated", now) else spec.bindNull("authenticated", OffsetDateTime::class.java)
        spec = if (errorCode == null) spec.bindNull("error", String::class.java) else spec.bind("error", errorCode.take(64))
        spec.fetch().rowsUpdated().awaitSingle()
    }

    suspend fun markRequiresUserAction(org: UUID, issuerId: UUID, errorCode: String) {
        db.sql(
            "UPDATE einvoicing.sri_credential SET status='REQUIRES_USER_ACTION',last_error_code=:error,updated_at=:now " +
                "WHERE organization_id=:org AND issuer_id=:issuer"
        ).bind("error", errorCode.take(64)).bind("now", Instant.now(clock).atOffset(ZoneOffset.UTC))
            .bind("org", org).bind("issuer", issuerId).fetch().rowsUpdated().awaitSingle()
    }

    suspend fun status(org: UUID, issuerId: UUID): SriStoredCredentialStatus? =
        db.sql(
            "SELECT status,credential_version,last_authenticated_at,updated_at FROM einvoicing.sri_credential " +
                "WHERE organization_id=:org AND issuer_id=:issuer"
        ).bind("org", org).bind("issuer", issuerId).map { r ->
            SriStoredCredentialStatus(
                r.get("status", String::class.java)!!.trim(),
                r.get("credential_version", Number::class.java)!!.toLong(),
                r.get("last_authenticated_at", OffsetDateTime::class.java)?.toInstant(),
                r.get("updated_at", OffsetDateTime::class.java)!!.toInstant(),
            )
        }.one().awaitSingleOrNull()

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
