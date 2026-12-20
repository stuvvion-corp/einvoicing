package org.stuvvion.einvoicing.certificate.reveal.adapter

import tools.jackson.databind.JsonNode
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.slf4j.LoggerFactory
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.stuvvion.einvoicing.certificate.reveal.application.Challenge
import org.stuvvion.einvoicing.certificate.reveal.application.ChallengeStore
import org.stuvvion.einvoicing.certificate.reveal.application.CodeMailer
import org.stuvvion.einvoicing.certificate.reveal.application.OwnerEmail
import org.stuvvion.einvoicing.certificate.reveal.application.PasswordSource
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.adapter.output.persistence.CertificateSecrets
import org.stuvvion.einvoicing.shared.ForbiddenException
import org.stuvvion.einvoicing.shared.UpstreamUnavailableException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Component
class R2dbcChallengeStore(private val db: DatabaseClient) : ChallengeStore {
    private fun ts(i: Instant): OffsetDateTime = OffsetDateTime.ofInstant(i, ZoneOffset.UTC)

    override suspend fun recentCount(org: UUID, issuer: UUID, actor: String, since: Instant): Int =
        db.sql("SELECT count(*) AS n FROM einvoicing.password_reveal_challenge WHERE organization_id=:o AND issuer_id=:i AND actor_id=:a AND created_at >= :s")
            .bind("o", org).bind("i", issuer).bind("a", actor).bind("s", ts(since))
            .map { r -> (r.get("n", java.lang.Long::class.java)!!).toInt() }.one().awaitSingle()

    override suspend fun create(c: Challenge, createdAt: Instant) {
        db.sql("INSERT INTO einvoicing.password_reveal_challenge (id, organization_id, issuer_id, actor_id, code_salt, code_hash, expires_at, created_at) VALUES (:id,:o,:i,:a,:s,:h,:e,:c)")
            .bind("id", c.id).bind("o", c.organizationId).bind("i", c.issuerId).bind("a", c.actorId)
            .bind("s", c.salt).bind("h", c.hash).bind("e", ts(c.expiresAt)).bind("c", ts(createdAt))
            .fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun latestOpen(org: UUID, issuer: UUID, actor: String, now: Instant): Challenge? =
        db.sql("SELECT id, code_salt, code_hash, expires_at, attempts FROM einvoicing.password_reveal_challenge WHERE organization_id=:o AND issuer_id=:i AND actor_id=:a AND consumed_at IS NULL AND expires_at > :n ORDER BY created_at DESC LIMIT 1")
            .bind("o", org).bind("i", issuer).bind("a", actor).bind("n", ts(now))
            .map { r ->
                Challenge(r.get("id", UUID::class.java)!!, org, issuer, actor, r.get("code_salt", ByteArray::class.java)!!, r.get("code_hash", ByteArray::class.java)!!,
                    r.get("expires_at", OffsetDateTime::class.java)!!.toInstant(), r.get("attempts", java.lang.Integer::class.java)!!.toInt())
            }.one().awaitSingleOrNull()

    override suspend fun addAttempt(id: UUID): Int =
        db.sql("UPDATE einvoicing.password_reveal_challenge SET attempts = attempts + 1 WHERE id=:id RETURNING attempts")
            .bind("id", id).map { r -> (r.get("attempts", java.lang.Integer::class.java)!!).toInt() }.one().awaitSingle()

    override suspend fun consume(id: UUID, now: Instant): Boolean =
        db.sql("UPDATE einvoicing.password_reveal_challenge SET consumed_at=:n WHERE id=:id AND consumed_at IS NULL")
            .bind("id", id).bind("n", ts(now)).fetch().rowsUpdated().awaitSingle() == 1L
}

/** Correo del usuario según Management (GET /api/v1/tenant/me con SU token). Debe estar verificado. */
@Component
class ManagementOwnerEmail(props: EinvoicingProperties) : OwnerEmail {
    private val http = WebClient.builder().baseUrl(props.management.baseUrl).build()
    override suspend fun verifiedEmail(bearerToken: String): String {
        val node = try {
            http.get().uri("/api/v1/tenant/me").headers { it.setBearerAuth(bearerToken) }
                .retrieve().bodyToMono(JsonNode::class.java).awaitSingle()
        } catch (e: Exception) { throw UpstreamUnavailableException("no se pudo obtener el correo del usuario en Management") }
        if (!node.path("emailVerified").asBoolean(false)) throw ForbiddenException("el correo del usuario no está verificado")
        return node.path("email").asString("").takeIf { it.contains('@') } ?: throw UpstreamUnavailableException("Management no devolvió el correo del usuario")
    }
}

/** Envío por la API de Resend (misma clave que usa Management). Nunca registra el código ni el cuerpo. */
@Component
class ResendCodeMailer(private val props: EinvoicingProperties) : CodeMailer {
    private val log = LoggerFactory.getLogger(javaClass)
    private val http = WebClient.builder().baseUrl(props.mail.apiUrl).build()
    override suspend fun send(to: String, code: String, ttlMinutes: Long) {
        val key = props.mail.resendApiKey
        if (key.isBlank() || props.mail.from.isBlank()) throw UpstreamUnavailableException("el envío de correo no está configurado")
        val html = """<div style="font-family:Arial,sans-serif;max-width:480px;margin:auto;border:1px solid #e5e5e5;border-radius:12px;overflow:hidden">
            <div style="background:#0b0b0c;color:#fff;padding:16px 24px;border-bottom:3px solid #c0804f;font-weight:700;letter-spacing:.1em">STUVVION</div>
            <div style="padding:24px"><p>Usa este código para ver la contraseña de tu firma electrónica:</p>
            <p style="font-size:32px;font-weight:700;letter-spacing:.3em;margin:16px 0">$code</p>
            <p style="color:#555;font-size:13px">Vence en $ttlMinutes minutos y solo sirve una vez. Si no lo pediste, ignora este correo y cambia tu contraseña.</p></div></div>"""
        val text = "Tu código para ver la contraseña de tu firma electrónica es $code. Vence en $ttlMinutes minutos y solo sirve una vez. Si no lo pediste, ignora este correo."
        try {
            http.post().uri("/emails").headers { it.setBearerAuth(key) }
                .bodyValue(mapOf("from" to props.mail.from, "to" to listOf(to), "subject" to "Tu código de verificación", "html" to html, "text" to text))
                .retrieve().toBodilessEntity().awaitFirstOrNull()
        } catch (e: Exception) {
            log.warn("fallo el envío del código por correo: {}", e.javaClass.simpleName)
            throw UpstreamUnavailableException("no se pudo enviar el correo")
        }
    }
}

@Component
class VaultPasswordSource(private val secrets: CertificateSecrets) : PasswordSource {
    override suspend fun password(org: UUID, issuer: UUID): String = secrets.load(org, issuer).second
}
