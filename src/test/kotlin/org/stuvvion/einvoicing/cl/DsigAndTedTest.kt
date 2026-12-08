package org.stuvvion.einvoicing.cl

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.cl.adapter.output.*
import org.stuvvion.einvoicing.cl.domain.*
import org.stuvvion.einvoicing.shared.crypto.Pkcs12Support
import java.math.BigDecimal
import java.security.KeyPairGenerator
import java.time.LocalDate
import java.time.LocalDateTime

class DsigAndTedTest {
    private val p12 = javaClass.getResourceAsStream("/certs/test-signer.p12")!!.readBytes()
    private val pw = "changeit".toCharArray()
    private val entry = Pkcs12Support.select(Pkcs12Support.load(p12, pw), pw, java.time.Instant.now())

    private fun caf(): Caf {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        return Caf("76086428-5", 33, 1, 50, "2026-11-01", "100", "<CAF version=\"1.0\"><DA><RE>76086428-5</RE></DA></CAF>", kp.private)
    }
    private val data = DteData(DteType.FACTURA, 1, LocalDate.of(2026, 11, 30),
        ClIssuerData("76086428-5", "EMPRESA DE PRUEBA", "Servicios", 620200, "Calle 1", "Santiago"),
        ClReceiverData("11111111-1", "CLIENTE", null, null, null), listOf(DteLine("Servicio", BigDecimal.ONE, BigDecimal("1000"))))

    @Test fun `DTE firmado con XMLDSig contiene Signature y el TED`() {
        val t = DteCalculator.calculate(data.type, data.lines)
        val dte = DteXmlBuilder.build(data, caf(), t, LocalDateTime.of(2026, 11, 30, 10, 0))
        assertTrue(dte.contains("<TED version=\"1.0\">") && dte.contains("<FRMT algoritmo=\"SHA1withRSA\">"))
        val signed = DsigSigner.sign(dte, "F1T33", "DTE", entry)
        assertTrue(signed.contains("<Signature") && signed.contains("rsa-sha1"))
    }
    @Test fun `folio fuera del CAF falla`() {
        val t = DteCalculator.calculate(data.type, data.lines)
        assertThrows(IllegalArgumentException::class.java) { DteXmlBuilder.build(data.copy(folio = 99), caf(), t, LocalDateTime.now()) }
    }
}
