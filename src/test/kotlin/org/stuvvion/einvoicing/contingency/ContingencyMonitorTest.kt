package org.stuvvion.einvoicing.contingency

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.*

class ContingencyMonitorTest {
    private class MutClock(var t: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(z: ZoneId?) = this
        override fun instant() = t
    }
    private val clock = MutClock(Instant.parse("2026-11-30T10:00:00Z"))
    private fun m() = ContingencyMonitor(clock, 3, Duration.ofSeconds(30), Duration.ofSeconds(90))

    @Test fun `abre tras N fallos y entra en contingencia`() {
        val m = m(); repeat(2) { m.onFailure() }
        assertEquals(SriMode.NORMAL, m.mode()); m.onFailure()
        assertEquals(SriMode.CONTINGENCY, m.mode()); assertFalse(m.allow())
    }
    @Test fun `deja pasar una sonda tras el intervalo y cierra con exito notificando`() {
        val m = m(); var rec = 0; m.onRecovery { rec++ }
        repeat(3) { m.onFailure() }
        clock.t = clock.t.plusSeconds(31)
        assertTrue(m.allow()); assertFalse(m.allow()) // solo una sonda en vuelo
        m.onSuccess()
        assertEquals(SriMode.NORMAL, m.mode()); assertEquals(1, rec)
    }
    @Test fun `sonda fallida reabre el circuito`() {
        val m = m(); repeat(3) { m.onFailure() }; clock.t = clock.t.plusSeconds(31)
        assertTrue(m.allow()); m.onFailure(); assertFalse(m.allow())
    }
    @Test fun `una sonda perdida permite otra tras el timeout`() {
        val m = m(); repeat(3) { m.onFailure() }; clock.t = clock.t.plusSeconds(31); assertTrue(m.allow())
        clock.t = clock.t.plusSeconds(91); assertTrue(m.allow())
    }
    @Test fun `el exito en CLOSED no notifica recuperacion`() {
        val m = m(); var rec = 0; m.onRecovery { rec++ }; m.onSuccess(); assertEquals(0, rec)
    }
}
