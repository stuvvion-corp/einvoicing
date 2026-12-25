package org.stuvvion.einvoicing.document.domain

import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.document.domain.service.InvoiceCalculator
import org.stuvvion.einvoicing.document.domain.service.InvoiceValidator
import org.stuvvion.einvoicing.shared.ValidationException
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class InvoiceCalculatorTest {
    private fun data(price: String, qty: String = "1", vat: IvaRate = IvaRate.FIFTEEN, pay: String = "115.00") = InvoiceData(
        LocalDate.of(2026, 12, 1), Buyer("05", "1710034065", "JUAN PEREZ"),
        listOf(InvoiceLine("A", "item", BigDecimal(qty), BigDecimal(price), vat = vat)),
        listOf(Payment("20", BigDecimal(pay))),
    )

    @Test fun `100 al 15 por ciento da 115`() {
        val t = InvoiceCalculator.calculate(data("100"))
        assertEquals(BigDecimal("100.00"), t.subtotalWithoutTaxes)
        assertEquals(BigDecimal("15.00"), t.taxTotals.single().amount)
        assertEquals(BigDecimal("115.00"), t.grandTotal)
    }

    @Test fun `el impuesto del grupo es la suma del de las lineas`() {
        val d = data("0.33", "3").copy(lines = List(3) { InvoiceLine("A$it", "x", BigDecimal("1"), BigDecimal("0.33"), vat = IvaRate.FIFTEEN) })
        val t = InvoiceCalculator.calculate(d)
        assertEquals(t.lines.fold(BigDecimal.ZERO) { a, l -> a + l.tax.amount }, t.taxTotals.single().amount)
    }

    @Test fun `iva cero no suma impuesto`() {
        val t = InvoiceCalculator.calculate(data("100", vat = IvaRate.ZERO, pay = "100.00"))
        assertEquals(BigDecimal("100.00"), t.grandTotal)
    }

    @Test fun `pagos distintos del total se rechazan`() {
        val d = data("100", pay = "100.00")
        assertFailsWith<ValidationException> { InvoiceValidator.validate(d, InvoiceCalculator.calculate(d)) }
    }

    @Test fun `consumidor final exige identificacion de nueves`() {
        val d = data("100").copy(buyer = Buyer("07", "1234567890", "CONSUMIDOR FINAL"))
        assertFailsWith<ValidationException> { InvoiceValidator.validate(d, InvoiceCalculator.calculate(d)) }
    }

    @Test fun `el ICE forma parte de la base del IVA y el IRBPNR no`() {
        val line = InvoiceLine("L1", "Licor", BigDecimal("10"), BigDecimal("10"), BigDecimal.ZERO, IvaRate.FIFTEEN,
            ice = IceTax("3031", BigDecimal("75")), bottles = BigDecimal("10"))
        val t = InvoiceCalculator.calculate(InvoiceData(java.time.LocalDate.of(2026, 12, 25), Buyer("07", "9999999999999", "CF"), listOf(line), emptyList()))
        assertEquals(listOf("2", "3", "5"), t.taxTotals.map { it.taxCode })
        assertEquals(listOf(BigDecimal("26.25"), BigDecimal("75.00"), BigDecimal("0.20")), t.taxTotals.map { it.amount })
        assertEquals(BigDecimal("175.00"), t.taxTotals.first().base)
        assertEquals(BigDecimal("201.45"), t.grandTotal)
    }

    @Test fun `el ICE especifico se calcula por unidad`() {
        val line = InvoiceLine("F1", "Funda", BigDecimal("3"), BigDecimal.ZERO, BigDecimal.ZERO, IvaRate.ZERO, ice = IceTax("3680", BigDecimal("0.10"), specific = true))
        val t = InvoiceCalculator.calculate(InvoiceData(java.time.LocalDate.of(2026, 12, 25), Buyer("07", "9999999999999", "CF"), listOf(line), emptyList()))
        assertEquals(BigDecimal("0.30"), t.grandTotal)
    }
}
