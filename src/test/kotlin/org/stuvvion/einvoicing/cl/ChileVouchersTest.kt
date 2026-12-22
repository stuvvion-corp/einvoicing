package org.stuvvion.einvoicing.cl

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.cl.adapter.output.DsigSigner
import org.stuvvion.einvoicing.cl.adapter.output.DteXmlBuilder
import org.stuvvion.einvoicing.cl.domain.*
import org.stuvvion.einvoicing.shared.crypto.Pkcs12Support
import java.math.BigDecimal
import java.security.KeyPairGenerator
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import javax.xml.parsers.DocumentBuilderFactory

class ChileVouchersTest {
    private val day = LocalDate.of(2026, 12, 3)
    private val issuer = ClIssuerData("76086428-5", "EMPRESA DE PRUEBA", "Servicios", 620200, "Calle 1", "Santiago")
    private val receiver = ClReceiverData("11111111-1", "CLIENTE SA", "Comercio", "Av. 2", "Providencia")
    private val lines = listOf(DteLine("Servicio", BigDecimal.ONE, BigDecimal("1000")))
    private val ref = DteReference(33, "123", day.minusDays(2), 1, "Anula factura por error de monto")
    private val transport = ClTransport(1, "ABCD12", "11111111-1", "JUAN PEREZ", "Calle Destino 5", "Maipú")
    private fun data(t: DteType, refs: List<DteReference> = emptyList(), tr: ClTransport? = null) = DteData(t, 1, day, issuer, receiver, lines, refs, tr)

    private fun caf(type: Int) = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().let {
        Caf("76086428-5", type, 1, 50, "2026-12-01", "100", "<CAF version=\"1.0\"><DA><RE>76086428-5</RE></DA></CAF>", it.private)
    }
    private fun xml(d: DteData) = DteXmlBuilder.build(d, caf(d.type.code), DteCalculator.calculate(d.type, d.lines), LocalDateTime.of(2026, 12, 3, 10, 0))
    private fun parses(s: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(("<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>" + s).byteInputStream(Charsets.ISO_8859_1))

    @Test fun `nota de credito sin referencia es invalida`() {
        val e = DteValidator.validate(data(DteType.NOTA_CREDITO))
        assertTrue(e.any { it.contains("Referencia") }, e.toString())
    }

    @Test fun `nota de credito y debito exigen CodRef 1 a 3 y razon`() {
        val e = DteValidator.validate(data(DteType.NOTA_DEBITO, listOf(ref.copy(codRef = 9, razonRef = null))))
        assertTrue(e.any { it.contains("CodRef") } && e.any { it.contains("razón") }, e.toString())
    }

    @Test fun `nota de credito valida no tiene errores`() {
        assertEquals(emptyList<String>(), DteValidator.validate(data(DteType.NOTA_CREDITO, listOf(ref))))
    }

    @Test fun `guia exige traslado completo y las demas no lo admiten`() {
        assertTrue(DteValidator.validate(data(DteType.GUIA_DESPACHO)).any { it.contains("traslado") })
        assertTrue(DteValidator.validate(data(DteType.GUIA_DESPACHO, tr = transport.copy(patente = null, rutChofer = "1-8"))).size >= 2)
        assertEquals(emptyList<String>(), DteValidator.validate(data(DteType.GUIA_DESPACHO, tr = transport)))
        assertTrue(DteValidator.validate(data(DteType.FACTURA, tr = transport)).any { it.contains("solo la guía") })
    }

    @Test fun `referencia posterior a la fecha del documento se rechaza`() {
        val e = DteValidator.validate(data(DteType.NOTA_CREDITO, listOf(ref.copy(fchRef = day.plusDays(1)))))
        assertTrue(e.any { it.contains("posterior") }, e.toString())
    }

    @Test fun `la nota de credito lleva Referencia entre Detalle y TED con namespace del SII`() {
        val x = xml(data(DteType.NOTA_CREDITO, listOf(ref)))
        parses(x)
        assertTrue(x.startsWith("<DTE xmlns=\"http://www.sii.cl/SiiDte\""))
        val iDet = x.indexOf("</Detalle>"); val iRef = x.indexOf("<Referencia>"); val iTed = x.indexOf("<TED ")
        assertTrue(iDet in 0 until iRef && iRef < iTed, "orden: Detalle < Referencia < TED")
        assertTrue(x.contains("<TpoDocRef>33</TpoDocRef><FolioRef>123</FolioRef>") && x.contains("<CodRef>1</CodRef>"))
        assertTrue(x.contains("<TipoDTE>61</TipoDTE>"))
    }

    @Test fun `la guia lleva IndTraslado en IdDoc y Transporte antes de Totales`() {
        val x = xml(data(DteType.GUIA_DESPACHO, tr = transport))
        parses(x)
        assertTrue(x.indexOf("<IndTraslado>1</IndTraslado>") in x.indexOf("<FchEmis>") until x.indexOf("</IdDoc>"))
        assertTrue(x.indexOf("<Transporte>") in x.indexOf("</Receptor>") until x.indexOf("<Totales>"))
        assertTrue(x.contains("<Patente>ABCD12</Patente>") && x.contains("<RUTChofer>11111111-1</RUTChofer>"))
    }

    @Test fun `un DTE de nota de debito firmado contiene Signature`() {
        val p12 = javaClass.getResourceAsStream("/certs/test-signer.p12")!!.readBytes()
        val pw = "changeit".toCharArray()
        val entry = Pkcs12Support.select(Pkcs12Support.load(p12, pw), pw, Instant.now())
        val signed = DsigSigner.sign(xml(data(DteType.NOTA_DEBITO, listOf(ref.copy(codRef = 3)))), "F1T56", "DTE", entry)
        assertTrue(signed.contains("<Signature"))
    }

    @Test fun `la semilla se firma en documento completo`() {
        val p12 = javaClass.getResourceAsStream("/certs/test-signer.p12")!!.readBytes()
        val pw = "changeit".toCharArray()
        val entry = Pkcs12Support.select(Pkcs12Support.load(p12, pw), pw, Instant.now())
        val s = DsigSigner.signWhole("<getToken><item><Semilla>123</Semilla></item></getToken>", entry)
        assertTrue(s.contains("<Signature") && s.contains("URI=\"\""))
    }
}
