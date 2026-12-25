package org.stuvvion.einvoicing.report

import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AtsXmlTest {
    private val date = LocalDate.of(2026, 12, 3)
    private val key = "0".repeat(49)
    private fun d(v: String) = BigDecimal(v)

    private fun voucher(type: String, issuer: String, buyerType: String, buyer: String, retentions: List<VoucherRetention> = emptyList(), modified: String? = null) =
        ParsedVoucher(
            type, key, issuer, "Compañía S.A.", "001", "002", "000000007", date, buyerType, buyer, "Cliente Núñez, Cía.",
            listOf(VoucherTax("2", "4", d("100.00"), d("15.00")), VoucherTax("3", "3011", d("10.00"), d("1.50"))),
            d("115.00"), listOf("20"), retentions, modified,
        )

    @Test
    fun `el ATS con compras, retenciones, notas de credito y anulados cumple el XSD del SRI`() {
        val me = "1790000000001"
        val supplier = "0990000000001"
        val retention = voucher("07", me, "04", supplier, listOf(
            VoucherRetention("1", "312", d("100.00"), d("1.75"), d("1.75"), "001002000000007"),
            VoucherRetention("2", "1", d("15.00"), d("30"), d("4.50"), "001002000000007"),
        ))
        val xml = AtsXml.build(
            me, "Mi Empresa Cía. Ltda.", YearMonth.of(2026, 12), listOf("001"),
            listOf(Purchase(voucher("01", supplier, "04", me), "01"), Purchase(voucher("04", supplier, "04", me, modified = "001-002-000000007"), "01")),
            listOf(voucher("01", me, "07", "9999999999999"), voucher("01", me, "06", "AB123456"), voucher("04", me, "05", "1710034065")),
            listOf(retention), emptyList(), listOf(Voided("01", "001", "002", "000000008", key)),
        )
        assertEquals(emptyList(), AtsXml.validate(xml), xml)
        assertTrue("<valorRetBienes>4.50</valorRetBienes>" in xml)
        assertTrue("<valRetAir>1.75</valRetAir>" in xml)
        assertTrue("<razonSocial>Mi Empresa Cia Ltda</razonSocial>" in xml)
    }
}
