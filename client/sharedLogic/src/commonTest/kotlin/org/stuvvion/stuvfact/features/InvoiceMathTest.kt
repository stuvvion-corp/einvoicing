package org.stuvvion.stuvfact.features

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stuvvion.stuvfact.core.money.Decimal
import org.stuvvion.stuvfact.features.invoicing.InvoiceLine
import org.stuvvion.stuvfact.features.invoicing.InvoiceMath
import org.stuvvion.stuvfact.features.invoicing.VatRate
import org.stuvvion.stuvfact.features.invoicing.newIdempotencyKey
import org.stuvvion.stuvfact.features.invoicing.previewInvoiceTotals

class InvoiceMathTest {
    @Test
    fun decimalArithmeticIsExact() {
        assertEquals("0.3", (Decimal.parse("0.1")!! + Decimal.parse("0.2")!!).toString())
        assertEquals("20.010", (Decimal.parse("2")!! * Decimal.parse("10.005")!!).toString())
        assertEquals("0.02", Decimal.parse("0.015")!!.setScale(2).toString())
        assertEquals("-0.02", Decimal.parse("-0.015")!!.setScale(2).toString())
        assertEquals("123456789012345.68", Decimal.parse("123456789012345.675")!!.setScale(2).toString())
        assertNull(Decimal.parse("1e3"))
        assertNull(Decimal.parse("abc"))
        assertTrue(Decimal.parse("1.50")!! == Decimal.parse("1.5")!!)
    }

    @Test
    fun totalsMirrorBackendRules() {
        val t = InvoiceMath.totals(listOf(
            InvoiceLine("A", "a", "2", "10.005", "0", VatRate.FIFTEEN.name),
            InvoiceLine("B", "b", "1", "5", "0.5", VatRate.ZERO.name),
            InvoiceLine("C", "c", "1", "0.10", "0", VatRate.FIFTEEN.name),
        ))!!
        assertEquals(listOf("20.01", "4.50", "0.10"), t.lineNets.map { it.toString() })
        assertEquals("24.61", t.subtotal.toString())
        assertEquals("0.50", t.discount.toString())
        // IVA por línea redondeado y sumado: 3.0015→3.00 y 0.015→0.02
        val vat15 = t.taxes.single { it.rate == VatRate.FIFTEEN }
        assertEquals("20.11", vat15.base.toString())
        assertEquals("3.02", vat15.amount.toString())
        assertEquals("27.63", t.total.toString())
    }

    @Test
    fun invalidInputGivesNull() {
        assertNull(InvoiceMath.totals(listOf(InvoiceLine("A", "a", "x", "1", "0", "FIFTEEN"))))
        assertNull(InvoiceMath.totals(listOf(InvoiceLine("A", "a", "1", "1", "0", "NINE"))))
        assertNull(previewInvoiceTotals("not json", "0"))
    }

    @Test
    fun previewForWebAcceptsNumbersOrText() {
        val out = previewInvoiceTotals("""[{"mainCode":"A","description":"a","quantity":1,"unitPrice":"9.99","discount":"0","vat":"FIFTEEN"}]""", "1")!!
        assertTrue(out.contains("\"total\":\"12.49\""), out)
    }

    @Test
    fun idempotencyKeyIsUuidV4() {
        val k = newIdempotencyKey()
        assertTrue(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$").matches(k), k)
        assertTrue(k != newIdempotencyKey())
    }
}
