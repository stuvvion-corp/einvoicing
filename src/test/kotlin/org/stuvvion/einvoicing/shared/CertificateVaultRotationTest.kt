package org.stuvvion.einvoicing.shared

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.adapter.output.vault.CertificateVault
import java.util.Base64
import java.util.UUID

class CertificateVaultRotationTest {
    private fun key(b: Int) = Base64.getEncoder().encodeToString(ByteArray(32) { b.toByte() })
    private fun vault(current: Int, cur: String, prev: Map<String, String> = emptyMap()) =
        CertificateVault(props(EinvoicingProperties.Vault(cur, current, prev)))
    private fun props(v: EinvoicingProperties.Vault) = EinvoicingProperties(
        security = EinvoicingProperties.Security("aud", listOf("iss")),
        management = EinvoicingProperties.Management("http://m", "http://m/t", "c", "s", "stuvfact"),
        vault = v, sri = EinvoicingProperties.Sri("a", "b", "c", "d"), signing = EinvoicingProperties.Signing(), outbox = EinvoicingProperties.Outbox(),
        provider = EinvoicingProperties.Provider("1790000000001", "X"),
    )

    private val org = UUID.randomUUID(); private val iss = UUID.randomUUID()

    @Test fun `sella y abre; el AAD liga org y emisor`() {
        val v = vault(1, key(1)); val s = v.seal("secreto".toByteArray(), org, iss)
        assertEquals("secreto", String(v.open(s, org, iss)))
        assertThrows(Exception::class.java) { v.open(s, UUID.randomUUID(), iss) }
    }
    @Test fun `tras rotar se abre lo viejo con previous-keys y se re-sella con la vigente`() {
        val old = vault(1, key(1)).seal("x".toByteArray(), org, iss)
        val rotated = vault(2, key(2), mapOf("1" to key(1)))
        assertFalse(rotated.isCurrent(old))
        val re = rotated.reseal(old, org, iss)
        assertTrue(rotated.isCurrent(re)); assertEquals("x", String(rotated.open(re, org, iss)))
        // sin la clave anterior ya no se abre lo viejo, pero sí lo re-sellado
        val only = vault(2, key(2)); assertEquals("x", String(only.open(re, org, iss))); assertThrows(Exception::class.java) { only.open(old, org, iss) }
    }
}
