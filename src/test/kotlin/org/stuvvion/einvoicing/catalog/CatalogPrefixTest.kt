package org.stuvvion.einvoicing.catalog

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.catalog.application.catalogPrefix

class CatalogPrefixTest {
    @Test
    fun `el prefijo sale del nombre de la empresa`() {
        assertEquals("STV", catalogPrefix("stuvvion"))
        assertEquals("ZXH", catalogPrefix("ZXHUB S.A.S."))
        assertEquals("EAU", catalogPrefix("Eau"))
        assertEquals("ITM", catalogPrefix("  "))
        assertEquals("ITM", catalogPrefix(null))
    }
}
