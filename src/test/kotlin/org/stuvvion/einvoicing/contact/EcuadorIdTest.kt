package org.stuvvion.einvoicing.contact

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.contact.application.CsvLine
import org.stuvvion.einvoicing.contact.domain.EcuadorId

class EcuadorIdTest {
    @Test fun `cedula valida y dv incorrecto`() {
        assertTrue(EcuadorId.isValidCedula("1710034065"))
        assertFalse(EcuadorId.isValidCedula("1710034066"))
        assertFalse(EcuadorId.isValidCedula("9910034065")) // provincia inexistente
        assertFalse(EcuadorId.isValidCedula("171003406"))  // 9 dígitos
    }

    @Test fun `ruc persona natural sociedad y publico`() {
        assertTrue(EcuadorId.isValidRuc("1710034065001"))
        assertTrue(EcuadorId.isValidRuc("1790000001001"))
        assertTrue(EcuadorId.isValidRuc("1760000150001"))
        assertFalse(EcuadorId.isValidRuc("1710034065000")) // establecimiento 000
        assertTrue(EcuadorId.isValidRuc("1790000002001"))  // sociedad sin módulo 11: el SRI las emite
        assertFalse(EcuadorId.isValidRuc("9990000002001")) // provincia inexistente
        assertFalse(EcuadorId.isValidRuc("1790000002000")) // establecimiento 000
        assertFalse(EcuadorId.isValidRuc("1710034066001")) // persona natural con cédula inválida
        assertFalse(EcuadorId.isValidRuc("17100340650"))   // longitud
    }

    @Test fun `deteccion de tipo y consumidor final`() {
        assertEquals("04", EcuadorId.detectType("1710034065001"))
        assertEquals("05", EcuadorId.detectType("1710034065"))
        assertEquals("07", EcuadorId.detectType("9999999999999"))
        assertNull(EcuadorId.detectType("ABC"))
        assertTrue(EcuadorId.validate("07", "9999999999999").isEmpty())
        assertFalse(EcuadorId.validate("07", "1").isEmpty())
        assertFalse(EcuadorId.validate("06", "A").isEmpty())
        assertTrue(EcuadorId.validate("06", "P1234567").isEmpty())
        assertFalse(EcuadorId.validate("99", "123").isEmpty())
    }

    @Test fun `csv con comillas y punto y coma`() {
        assertEquals(listOf("04", "1790000001001", "ACME, S.A.", "x"), CsvLine.parse("04,1790000001001,\"ACME, S.A.\",x"))
        assertEquals(listOf("a", "b\"c", "d"), CsvLine.parse("a;\"b\"\"c\";d"))
    }
}
