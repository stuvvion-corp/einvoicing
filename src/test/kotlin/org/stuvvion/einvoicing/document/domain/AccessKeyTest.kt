package org.stuvvion.einvoicing.document.domain

import org.stuvvion.einvoicing.document.domain.model.*
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Constantes verificadas con una implementación Python independiente del módulo 11 (sesión de generación). */
class AccessKeyTest {
    @Test fun `todo ceros da digito 0`() = assertEquals(0, AccessKey.checkDigit("0".repeat(48)))
    @Test fun `todo unos da digito 4`() = assertEquals(4, AccessKey.checkDigit("1".repeat(48)))

    @Test fun `genera la clave de referencia`() {
        val k = AccessKey.generate(LocalDate.of(2026, 12, 1), DocumentType.FACTURA, "1790012345001", SriEnvironment.TEST, "001", "001", 1, "12345678")
        assertEquals("0112202601179001234500110010010000000011234567811", k.value)
    }

    @Test fun `parse valida longitud y digito`() {
        AccessKey.parse("0112202601179001234500110010010000000011234567811")
        assertFailsWith<IllegalArgumentException> { AccessKey.parse("0112202601179001234500110010010000000011234567812") }
        assertFailsWith<IllegalArgumentException> { AccessKey.parse("123") }
    }

    @Test fun `rechaza secuencial fuera de rango`() {
        assertFailsWith<IllegalArgumentException> {
            AccessKey.generate(LocalDate.of(2026, 12, 1), DocumentType.FACTURA, "1790012345001", SriEnvironment.TEST, "001", "001", 0, "12345678")
        }
    }
}
