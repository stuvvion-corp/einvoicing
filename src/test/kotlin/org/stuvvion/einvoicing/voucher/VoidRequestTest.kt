package org.stuvvion.einvoicing.voucher

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.voucher.domain.VoidRequest
import org.stuvvion.einvoicing.voucher.domain.VoidStatus
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class VoidRequestTest {
    private val now = Instant.parse("2026-12-03T12:00:00Z")
    private fun req(status: VoidStatus = VoidStatus.REQUESTED, deadline: LocalDate = LocalDate.of(2026, 12, 7)) =
        VoidRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), status, "error de digitación", deadline, "u1", now)

    @Test fun `flujo feliz REQUESTED a FILED a CONFIRMED incrementa version`() {
        val filed = req().moveTo(VoidStatus.FILED_IN_SRI, now, "REF-1")
        assertEquals("REF-1", filed.sriReference); assertEquals(1, filed.version); assertNull(filed.decidedAt)
        val done = filed.moveTo(VoidStatus.CONFIRMED, now)
        assertEquals(VoidStatus.CONFIRMED, done.status); assertEquals(now, done.decidedAt); assertEquals("REF-1", done.sriReference)
    }

    @Test fun `transiciones invalidas lanzan excepcion`() {
        assertThrows(IllegalStateException::class.java) { req().moveTo(VoidStatus.CONFIRMED, now) }
        assertThrows(IllegalStateException::class.java) { req(VoidStatus.CONFIRMED).moveTo(VoidStatus.CANCELLED, now) }
        assertThrows(IllegalStateException::class.java) { req(VoidStatus.FILED_IN_SRI).moveTo(VoidStatus.EXPIRED, now) }
    }

    @Test fun `solo REQUESTED vence por plazo`() {
        val after = LocalDate.of(2026, 12, 8)
        assertTrue(req().isExpiredAt(after)); assertFalse(req().isExpiredAt(LocalDate.of(2026, 12, 7)))
        assertFalse(req(VoidStatus.FILED_IN_SRI).isExpiredAt(after))
    }

    @Test fun `aviso preventivo dentro de la ventana`() {
        assertTrue(req().isDueWithin(LocalDate.of(2026, 12, 5), 2)); assertFalse(req().isDueWithin(LocalDate.of(2026, 12, 3), 2))
        assertFalse(req().isDueWithin(LocalDate.of(2026, 12, 8), 2))
    }
}
