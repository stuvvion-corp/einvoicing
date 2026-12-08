package org.stuvvion.einvoicing.session.application

import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.shared.ForbiddenException
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** Identidad ya validada por Management al canjear el código SSO. Esta app no autentica: solo recuerda lo que Management confirmó. */
data class SsoIdentity(
    val userId: UUID, val email: String, val displayName: String, val role: String, val organizationId: UUID,
    val organizationName: String, val appKey: String, val subscriptionStatus: String,
)
data class AppSession(val identity: SsoIdentity, val expiresAt: Instant)
data class NewSession(val cookieValue: String, val session: AppSession)

interface SsoValidator { suspend fun validate(code: String, state: String?): SsoIdentity }

interface SessionStore {
    suspend fun save(tokenHash: String, i: SsoIdentity, expiresAt: Instant)
    suspend fun find(tokenHash: String, now: Instant): AppSession?
    suspend fun delete(tokenHash: String)
    suspend fun purgeExpired(now: Instant): Long
}

@Service
class SessionService(private val sso: SsoValidator, private val store: SessionStore, private val props: EinvoicingProperties, private val clock: Clock) {
    private val random = SecureRandom()

    /** Canjea el código de un solo uso (60 s) por una sesión local. La cookie lleva un valor aleatorio; en BD solo su SHA-256. */
    suspend fun exchange(code: String, state: String?): NewSession {
        runCatching { purge() }
        val id = sso.validate(code, state)
        if (id.appKey != props.management.appKey) throw ForbiddenException("el código pertenece a otra aplicación")
        if (id.role != "OWNER" && id.role != "MEMBER") throw ForbiddenException("rol no reconocido")
        val raw = ByteArray(32).also(random::nextBytes)
        val cookie = Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        val exp = clock.instant().plus(Duration.ofHours(props.session.ttlHours))
        store.save(hash(cookie), id, exp)
        return NewSession(cookie, AppSession(id, exp))
    }

    suspend fun resolve(cookie: String?): AppSession? =
        if (cookie.isNullOrBlank() || cookie.length > 100) null else store.find(hash(cookie), clock.instant())

    suspend fun logout(cookie: String?) { if (!cookie.isNullOrBlank() && cookie.length <= 100) store.delete(hash(cookie)) }

    suspend fun purge() = store.purgeExpired(clock.instant())

    companion object {
        fun hash(v: String): String = MessageDigest.getInstance("SHA-256").digest(v.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
