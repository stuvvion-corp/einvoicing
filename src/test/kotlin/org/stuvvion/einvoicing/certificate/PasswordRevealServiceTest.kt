package org.stuvvion.einvoicing.certificate

import kotlinx.coroutines.test.runTest
import org.stuvvion.einvoicing.certificate.reveal.application.Challenge
import org.stuvvion.einvoicing.certificate.reveal.application.ChallengeStore
import org.stuvvion.einvoicing.certificate.reveal.application.PasswordRevealService
import org.stuvvion.einvoicing.shared.ForbiddenException
import org.stuvvion.einvoicing.shared.TooManyRequestsException
import org.stuvvion.einvoicing.shared.UpstreamUnavailableException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PasswordRevealServiceTest {
    private class MutableClock(var now: Instant) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant() = now
    }
    private class Store : ChallengeStore {
        val rows = mutableMapOf<UUID, Challenge>(); val created = mutableMapOf<UUID, Instant>(); val consumed = mutableSetOf<UUID>()
        override suspend fun recentCount(org: UUID, issuer: UUID, actor: String, since: Instant) = created.count { (id, at) -> at >= since && rows[id]!!.actorId == actor }
        override suspend fun create(c: Challenge, createdAt: Instant) { rows[c.id] = c; created[c.id] = createdAt }
        override suspend fun latestOpen(org: UUID, issuer: UUID, actor: String, now: Instant) =
            rows.values.filter { it.id !in consumed && it.expiresAt > now && it.actorId == actor }.maxByOrNull { created[it.id]!! }
        override suspend fun addAttempt(id: UUID): Int { val c = rows[id]!!; rows[id] = c.copy(attempts = c.attempts + 1); return c.attempts + 1 }
        override suspend fun consume(id: UUID, now: Instant) = consumed.add(id)
    }

    private val org = UUID.randomUUID(); private val issuer = UUID.randomUUID(); private val actor = "user-1"
    private val clock = MutableClock(Instant.parse("2026-12-20T12:00:00Z"))
    private val store = Store()
    private var sentCode: String? = null; private var sentTo: String? = null; private var mailFails = false
    private val svc = PasswordRevealService(store, { "persona@ejemplo.com" }, { to, code, _ ->
        if (mailFails) throw RuntimeException("smtp down"); sentTo = to; sentCode = code
    }, { _, _ -> "clave-secreta" }, clock)

    @Test fun `el codigo correcto se usa una sola vez y entrega la clave`() = runTest {
        assertEquals("p***@ejemplo.com", svc.challenge(org, issuer, actor, "tok"))
        assertEquals("persona@ejemplo.com", sentTo)
        assertEquals("clave-secreta", svc.reveal(org, issuer, actor, sentCode!!))
        assertFailsWith<ForbiddenException> { svc.reveal(org, issuer, actor, sentCode!!) }
    }

    @Test fun `un codigo incorrecto suma intentos y tras cinco queda invalidado`() = runTest {
        svc.challenge(org, issuer, actor, "tok")
        val good = sentCode!!; val bad = if (good == "000000") "111111" else "000000"
        repeat(5) { assertFailsWith<ForbiddenException> { svc.reveal(org, issuer, actor, bad) } }
        assertFailsWith<ForbiddenException> { svc.reveal(org, issuer, actor, good) }
    }

    @Test fun `un codigo vencido no sirve`() = runTest {
        svc.challenge(org, issuer, actor, "tok")
        clock.now = clock.now.plusSeconds(11 * 60)
        assertFailsWith<ForbiddenException> { svc.reveal(org, issuer, actor, sentCode!!) }
    }

    @Test fun `maximo tres codigos por hora`() = runTest {
        repeat(3) { svc.challenge(org, issuer, actor, "tok") }
        assertFailsWith<TooManyRequestsException> { svc.challenge(org, issuer, actor, "tok") }
        clock.now = clock.now.plusSeconds(3601)
        svc.challenge(org, issuer, actor, "tok")
    }

    @Test fun `si el correo falla no queda un codigo vivo`() = runTest {
        mailFails = true
        assertFailsWith<UpstreamUnavailableException> { svc.challenge(org, issuer, actor, "tok") }
        assertTrue(store.latestOpen(org, issuer, actor, clock.now) == null)
    }

    @Test fun `otro usuario no puede usar el codigo`() = runTest {
        svc.challenge(org, issuer, actor, "tok")
        assertFailsWith<ForbiddenException> { svc.reveal(org, issuer, "otro", sentCode!!) }
    }
}
