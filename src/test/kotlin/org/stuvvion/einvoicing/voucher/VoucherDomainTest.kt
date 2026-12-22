package org.stuvvion.einvoicing.voucher

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.document.adapter.output.xml.XsdValidatorAdapter
import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.shared.ValidationException
import org.stuvvion.einvoicing.voucher.domain.*
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class VoucherDomainTest {
    private val xsd = XsdValidatorAdapter()
    private fun golden(n: String) = javaClass.getResourceAsStream("/golden/$n")!!.readBytes()

    @Test fun `los XML de ejemplo validan contra los XSD oficiales empaquetados`() {
        mapOf(
            "notaCredito_1.1.0_minimo.xml" to DocumentType.NOTA_CREDITO, "notaDebito_1.0.0_minimo.xml" to DocumentType.NOTA_DEBITO,
            "comprobanteRetencion_2.0.0_minimo.xml" to DocumentType.COMPROBANTE_RETENCION, "guiaRemision_1.1.0_minimo.xml" to DocumentType.GUIA_REMISION,
            "liquidacionCompra_1.1.0_minimo.xml" to DocumentType.LIQUIDACION_COMPRA,
        ).forEach { (f, t) -> assertEquals(emptyList<String>(), xsd.validate(golden(f), VoucherSchemas.versionOf(t), t), f) }
    }

    private val buyer = Buyer("05", "1710034065", "JUAN PEREZ")
    private val line = InvoiceLine("P1", "Producto", BigDecimal.ONE, BigDecimal("100"), vat = IvaRate.FIFTEEN)

    @Test fun `nota de credito suma IVA en valorModificacion`() {
        val d = CreditNoteData(LocalDate.of(2026, 11, 30), buyer, SupportDoc("01", "001-001-000000001", LocalDate.of(2026, 11, 15)), "DEVOLUCION", listOf(line))
        assertEquals(0, BigDecimal("115.00").compareTo(VoucherMath.creditNote(d).grandTotal))
        VoucherValidator.validate(d)
    }
    @Test fun `no se corrige con nota de credito una factura a consumidor final`() {
        val d = CreditNoteData(LocalDate.of(2026, 11, 30), Buyer("07", "9999999999999", "CONSUMIDOR FINAL"), SupportDoc("01", "001-001-000000001", LocalDate.of(2026, 11, 15)), "X", listOf(line))
        assertThrows(ValidationException::class.java) { VoucherValidator.validate(d) }
    }
    @Test fun `nota de debito exige pagos que igualen el total`() {
        val ok = DebitNoteData(LocalDate.of(2026, 11, 30), buyer, SupportDoc("01", "001-001-000000001", LocalDate.of(2026, 11, 15)), listOf(DebitReason("MORA", BigDecimal("10"))), IvaRate.FIFTEEN, listOf(Payment("01", BigDecimal("11.50"))))
        VoucherValidator.validate(ok)
        assertThrows(ValidationException::class.java) { VoucherValidator.validate(ok.copy(payments = listOf(Payment("01", BigDecimal("11.00"))))) }
    }
    @Test fun `retencion calcula valor retenido y neto`() {
        val s = WithholdingSupport("01", "01", "001001000000123", LocalDate.of(2026, 11, 20), "01", BigDecimal("100"), BigDecimal("115"),
            listOf(SupportTax("2", "4", BigDecimal("100"), BigDecimal("15"), BigDecimal("15"))), listOf(WithholdingLine("1", "312", BigDecimal("100"), BigDecimal("1.75"))))
        assertEquals(0, BigDecimal("1.75").compareTo(VoucherMath.totalWithheld(s)))
        assertEquals(0, BigDecimal("113.25").compareTo(VoucherMath.netPayable(s)))
    }
    @Test fun `guia exige placa y fechas coherentes`() {
        val g = DispatchGuideData(LocalDate.of(2026, 11, 30), "BODEGA", "TRANSP", "04", "1790011674001", LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30), "",
            "1710034065", "JUAN", "GYE", "VENTA", null, listOf(DispatchItem("P1", "Producto", BigDecimal.ONE)))
        assertThrows(ValidationException::class.java) { VoucherValidator.validate(g) }
        VoucherValidator.validate(g.copy(plate = "PBA1234"))
    }
    @Test fun `el cliente no puede enviar RUC Proveedor en ningun comprobante`() {
        val g = DispatchGuideData(LocalDate.of(2026, 11, 30), "B", "T", "04", "1790011674001", LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30), "PBA1234",
            "1", "J", "G", "VENTA", null, listOf(DispatchItem("P", "P", BigDecimal.ONE)), mapOf("RUC proveedor" to "1"))
        assertThrows(ValidationException::class.java) { VoucherValidator.validate(g) }
    }

    private fun doc(buyerIdType: String = "05", authorized: String = "2026-11-10T15:00:00Z", st: DocumentState = DocumentState.AUTHORIZED) = FiscalDocument(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), DocumentType.FACTURA, SriEnvironment.TEST, 1,
        "301020260117900123450011001001000000001123456781".let { AccessKey.parse(it + AccessKey.checkDigit(it)) }, "1.1.0", st, TaxStatus.AUTHORIZED, "A", Instant.parse(authorized),
        buyerIdType, "1710034065", "X", BigDecimal.TEN, 0, null, null, null, 0, Instant.parse(authorized), Instant.parse(authorized),
    )

    @Test fun `anulacion permitida hasta el dia 7 del mes siguiente (o siguiente dia habil)`() {
        val d = doc()
        assertTrue(VoidPolicy.evaluate(d, Instant.parse("2026-12-07T12:00:00Z")).eligible)
        assertFalse(VoidPolicy.evaluate(d, Instant.parse("2026-12-09T12:00:00Z")).eligible)
        // 2026-12-07 es lunes; si el día 7 es sábado (p. ej. emisión en octubre -> 7 nov 2026) el plazo pasa al lunes 9
        assertEquals(LocalDate.of(2026, 11, 9), VoidPolicy.deadlineFor(LocalDate.of(2026, 10, 15), emptySet()))
    }
    @Test fun `consumidor final y no autorizados no se anulan`() {
        assertFalse(VoidPolicy.evaluate(doc("07"), Instant.parse("2026-11-12T12:00:00Z")).eligible)
        assertFalse(VoidPolicy.evaluate(doc(st = DocumentState.SIGNED), Instant.parse("2026-11-12T12:00:00Z")).eligible)
    }
}
