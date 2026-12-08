package org.stuvvion.einvoicing.shared

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.shared.crypto.Pkcs12Support
import java.time.Instant

class Pkcs12SupportTest {
    private val p12 = javaClass.getResourceAsStream("/certs/test-signer.p12")!!.readBytes()
    @Test fun `abre, selecciona y prueba firma con la clave correcta`() {
        val ks = Pkcs12Support.load(p12, "changeit".toCharArray())
        val e = Pkcs12Support.select(ks, "changeit".toCharArray(), Instant.now()); Pkcs12Support.selfTest(e)
        assertEquals(64, Pkcs12Support.metadata(e).fingerprintSha256.length)
    }
    @Test fun `contrasena incorrecta da error generico`() {
        val ex = assertThrows(ValidationException::class.java) { Pkcs12Support.load(p12, "mala".toCharArray()) }
        assertFalse(ex.message.orEmpty().contains("mala"))
    }
    @Test fun `certificado vencido se rechaza`() {
        val ks = Pkcs12Support.load(p12, "changeit".toCharArray())
        assertThrows(ValidationException::class.java) { Pkcs12Support.select(ks, "changeit".toCharArray(), Instant.parse("2100-01-01T00:00:00Z")) }
    }
}
