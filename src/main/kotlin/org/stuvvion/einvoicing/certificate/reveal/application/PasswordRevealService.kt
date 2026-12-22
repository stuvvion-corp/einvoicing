package org.stuvvion.einvoicing.certificate.reveal.application

import org.stuvvion.einvoicing.shared.ForbiddenException
import org.stuvvion.einvoicing.shared.TooManyRequestsException
import org.stuvvion.einvoicing.shared.UpstreamUnavailableException
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class Challenge(
    val id: UUID, val organizationId: UUID, val issuerId: UUID, val actorId: String,
    val salt: ByteArray, val hash: ByteArray, val expiresAt: Instant, val attempts: Int,
)

interface ChallengeStore {
    suspend fun recentCount(org: UUID, issuer: UUID, actor: String, since: Instant): Int
    suspend fun create(c: Challenge, createdAt: Instant)
    /** Último desafío no consumido ni vencido de ese actor y emisor. */
    suspend fun latestOpen(org: UUID, issuer: UUID, actor: String, now: Instant): Challenge?
    suspend fun addAttempt(id: UUID): Int
    /** Atómico: devuelve true solo la primera vez (evita doble uso del mismo código). */
    suspend fun consume(id: UUID, now: Instant): Boolean
}

fun interface OwnerEmail { suspend fun verifiedEmail(bearerToken: String): String }
fun interface CodeMailer { suspend fun send(to: String, code: String, ttlMinutes: Long) }
fun interface PasswordSource { suspend fun password(org: UUID, issuer: UUID): String }

/**
 * Ver la contraseña del certificado guardado exige un código de 6 dígitos enviado al correo VERIFICADO del propio usuario
 * (obtenido de Management con su token, nunca del cuerpo de la petición). Código de un solo uso, vence en 10 minutos,
 * máximo 5 intentos y 3 códigos por hora y emisor. La contraseña solo viaja en la respuesta de `reveal`.
 */
class PasswordRevealService(
    private val store: ChallengeStore, private val owner: OwnerEmail, private val mailer: CodeMailer,
    private val source: PasswordSource, private val clock: Clock,
    private val random: SecureRandom = SecureRandom(),
) {
    companion object {
        const val TTL_MINUTES = 10L
        const val MAX_ATTEMPTS = 5
        const val MAX_CODES_PER_HOUR = 3
    }

    /** Envía el código; devuelve el correo enmascarado. */
    suspend fun challenge(org: UUID, issuer: UUID, actor: String, bearer: String): String {
        val now = clock.instant()
        if (store.recentCount(org, issuer, actor, now.minus(Duration.ofHours(1))) >= MAX_CODES_PER_HOUR) {
            throw TooManyRequestsException("demasiados códigos solicitados; espera un momento")
        }
        val email = owner.verifiedEmail(bearer)
        val code = "%06d".format(random.nextInt(1_000_000))
        val salt = ByteArray(16).also(random::nextBytes)
        val c = Challenge(UUID.randomUUID(), org, issuer, actor, salt, hash(salt, code), now.plus(Duration.ofMinutes(TTL_MINUTES)), 0)
        store.create(c, now)
        try {
            mailer.send(email, code, TTL_MINUTES)
        } catch (e: Exception) {
            store.consume(c.id, now) // no deja un código vivo que nadie recibió
            throw if (e is UpstreamUnavailableException) e else UpstreamUnavailableException("no se pudo enviar el correo")
        }
        return mask(email)
    }

    suspend fun reveal(org: UUID, issuer: UUID, actor: String, code: String): String {
        val now = clock.instant()
        val c = store.latestOpen(org, issuer, actor, now) ?: throw ForbiddenException("código inválido o vencido")
        if (c.attempts >= MAX_ATTEMPTS) { store.consume(c.id, now); throw ForbiddenException("código inválido o vencido") }
        if (!MessageDigest.isEqual(hash(c.salt, code.trim()), c.hash)) {
            store.addAttempt(c.id)
            throw ForbiddenException("código inválido o vencido")
        }
        if (!store.consume(c.id, now)) throw ForbiddenException("código inválido o vencido")
        return source.password(org, issuer)
    }

    private fun hash(salt: ByteArray, code: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(salt + code.toByteArray(Charsets.UTF_8))

    private fun mask(email: String): String {
        val at = email.indexOf('@')
        if (at < 2) return "***" + email.substring(maxOf(at, 0))
        return email.substring(0, 1) + "***" + email.substring(at)
    }
}
