package org.stuvvion.einvoicing.taxpayer

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.shared.*
import org.stuvvion.einvoicing.taxpayer.application.TaxpayerLookupService
import org.stuvvion.einvoicing.taxpayer.application.TaxpayerRegistryPort
import org.stuvvion.einvoicing.taxpayer.domain.Taxpayer
import java.util.UUID

class TaxpayerLookupServiceTest {
    private val org = UUID.randomUUID()
    private fun tp(id: String, src: String) = Taxpayer(id, "04", "EMPRESA SA", null, "Av 1", "ACTIVO", null, null, null, null, null, null, null, emptyList(), src)

    private class Fake(override val name: String, val answer: (String) -> Taxpayer?) : TaxpayerRegistryPort {
        var calls = 0
        override suspend fun find(ruc: String): Taxpayer? { calls++; return answer(ruc) }
    }

    @Test fun `cedula se consulta como ruc 001 y se cachea`() = runBlocking {
        val f = Fake("a") { tp(it, "a") }
        val s = TaxpayerLookupService(listOf(f), 30)
        assertEquals("1710034065001", s.lookup(org, "1710034065").identification)
        s.lookup(org, "1710034065")
        assertEquals(1, f.calls)
    }

    @Test fun `numero invalido no llama a terceros`() = runBlocking {
        val f = Fake("a") { tp(it, "a") }
        val s = TaxpayerLookupService(listOf(f), 30)
        assertThrows(ValidationException::class.java) { runBlocking { s.lookup(org, "1710034066") } }
        assertThrows(ValidationException::class.java) { runBlocking { s.lookup(org, "9999999999999") } }
        assertEquals(0, f.calls)
    }

    @Test fun `si la primera fuente cae usa la segunda`() = runBlocking {
        val a = Fake("a") { throw UpstreamUnavailableException("down") }
        val b = Fake("b") { tp(it, "b") }
        assertEquals("b", TaxpayerLookupService(listOf(a, b), 30).lookup(org, "1790000001001").source)
    }

    @Test fun `todas caidas es 503 y no existe es 404 con cache negativa`() {
        val down = Fake("a") { throw UpstreamUnavailableException("down") }
        assertThrows(UpstreamUnavailableException::class.java) { runBlocking { TaxpayerLookupService(listOf(down), 30).lookup(org, "1790000001001") } }
        val none = Fake("a") { null }
        val s = TaxpayerLookupService(listOf(none), 30)
        assertThrows(NotFoundException::class.java) { runBlocking { s.lookup(org, "1790000001001") } }
        assertThrows(NotFoundException::class.java) { runBlocking { s.lookup(org, "1790000001001") } }
        assertEquals(1, none.calls)
    }

    @Test fun `sin proveedores configurados es 503 y limite por minuto es 429`() {
        assertThrows(UpstreamUnavailableException::class.java) { runBlocking { TaxpayerLookupService(emptyList(), 30).lookup(org, "1790000001001") } }
        val f = Fake("a") { throw UpstreamUnavailableException("x") }
        val s = TaxpayerLookupService(listOf(f), 2)
        repeat(2) { assertThrows(UpstreamUnavailableException::class.java) { runBlocking { s.lookup(org, "1790000001001") } } }
        assertThrows(TooManyRequestsException::class.java) { runBlocking { s.lookup(org, "1790000001001") } }
    }
}
