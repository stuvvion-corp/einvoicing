package org.stuvvion.einvoicing.contingency

import java.time.Clock
import java.time.Duration
import java.time.Instant

enum class SriMode { NORMAL, CONTINGENCY }

/**
 * Circuit breaker del servicio del SRI. Es la base de la CONTINGENCIA operativa:
 * la ficha técnica offline (Tabla 2, v2.34) solo admite tipo de emisión 1; no existe un código de emisión "contingencia".
 * Mientras el SRI no responde, los comprobantes se siguen generando y firmando con su fecha real, se encolan y se
 * transmiten apenas el servicio vuelve (la transmisión debe ser inmediata; ver docs/14_CONTINGENCIA.md).
 *
 * CLOSED --(N fallos de transporte consecutivos)--> OPEN --(pasado probeInterval)--> HALF_OPEN (1 sonda)
 * HALF_OPEN --éxito--> CLOSED ; HALF_OPEN --fallo--> OPEN
 */
class ContingencyMonitor(
    private val clock: Clock,
    private val failureThreshold: Int = 3,
    private val probeInterval: Duration = Duration.ofSeconds(30),
    private val probeTimeout: Duration = Duration.ofSeconds(90),
) {
    private enum class S { CLOSED, OPEN, HALF_OPEN }

    private val lock = Any()
    private var state = S.CLOSED
    private var failures = 0
    private var openedAt: Instant? = null
    private var probeStartedAt: Instant? = null
    private val recoveryListeners = mutableListOf<() -> Unit>()

    fun onRecovery(listener: () -> Unit) = synchronized(lock) { recoveryListeners += listener }

    /** ¿Se puede llamar al SRI ahora? En OPEN solo deja pasar una sonda cada [probeInterval]. */
    fun allow(): Boolean = synchronized(lock) {
        val now = Instant.now(clock)
        when (state) {
            S.CLOSED -> true
            S.OPEN -> if (!now.isBefore(openedAt!!.plus(probeInterval))) { state = S.HALF_OPEN; probeStartedAt = now; true } else false
            // una sonda en vuelo; si se perdió (sin respuesta) se permite otra tras probeTimeout
            S.HALF_OPEN -> if (now.isAfter(probeStartedAt!!.plus(probeTimeout))) { probeStartedAt = now; true } else false
        }
    }

    fun onSuccess() {
        val toNotify: List<() -> Unit>
        synchronized(lock) {
            val recovered = state != S.CLOSED
            state = S.CLOSED; failures = 0; openedAt = null; probeStartedAt = null
            toNotify = if (recovered) recoveryListeners.toList() else emptyList()
        }
        toNotify.forEach { runCatching(it) }
    }

    fun onFailure() = synchronized(lock) {
        val now = Instant.now(clock)
        failures++
        when (state) {
            S.HALF_OPEN -> { state = S.OPEN; openedAt = now; probeStartedAt = null }
            S.CLOSED -> if (failures >= failureThreshold) { state = S.OPEN; openedAt = now }
            S.OPEN -> Unit
        }
    }

    fun mode(): SriMode = synchronized(lock) { if (state == S.CLOSED) SriMode.NORMAL else SriMode.CONTINGENCY }
    fun since(): Instant? = synchronized(lock) { openedAt }
    fun consecutiveFailures(): Int = synchronized(lock) { failures }
}
