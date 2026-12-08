package org.stuvvion.einvoicing.cl

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.cl.domain.*
import java.math.BigDecimal

class RutTest {
    @Test fun `ruts validos`() { assertTrue(Rut.isValid("76.086.428-5")); assertTrue(Rut.isValid("11.111.111-1")); assertTrue(Rut.isValid("12345678-5")) }
    @Test fun `dv incorrecto o formato invalido`() { assertFalse(Rut.isValid("12345678-9")); assertFalse(Rut.isValid("abc")); assertFalse(Rut.isValid("0-0")) }
    @Test fun `normaliza`() { assertEquals("12345678-5", Rut.normalize("12.345.678-5")); assertEquals("12345678-5", Rut.normalize("123456785")) }
    @Test fun `iva 19 sobre neto redondeado`() {
        val t = DteCalculator.calculate(DteType.FACTURA, listOf(DteLine("a", BigDecimal("3"), BigDecimal("1000")), DteLine("b", BigDecimal("1"), BigDecimal("500"), exempt = true)))
        assertEquals(3000, t.net); assertEquals(500, t.exempt); assertEquals(570, t.vat); assertEquals(4070, t.total)
    }
}
