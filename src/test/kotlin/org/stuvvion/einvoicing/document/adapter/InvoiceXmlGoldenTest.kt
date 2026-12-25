package org.stuvvion.einvoicing.document.adapter

import org.stuvvion.einvoicing.document.adapter.output.xml.InvoiceXmlBuilderAdapter
import org.stuvvion.einvoicing.document.adapter.output.xml.XsdValidatorAdapter
import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.document.domain.service.InvoiceCalculator
import org.stuvvion.einvoicing.issuer.domain.model.*
import org.stuvvion.einvoicing.provider.ProviderInfo
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import org.junit.jupiter.api.assertThrows
import org.stuvvion.einvoicing.shared.ValidationException
import org.stuvvion.einvoicing.document.domain.service.InvoiceValidator
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Compara contra el XML dorado (validado con xmllint contra factura_V1.1.0.xsd durante la generación). */
class InvoiceXmlGoldenTest {
    private val org = UUID.randomUUID()
    private val issuer = Issuer(UUID.randomUUID(), org, "1790012345001", "EMISOR DE PRUEBA S.A.", "EMISOR PRUEBA",
        "AV. AMAZONAS N21-147, QUITO", true, null, null, null, SriEnvironment.TEST, true)
    private val est = Establishment(UUID.randomUUID(), org, issuer.id, "001", "AV. AMAZONAS N21-147, QUITO", true)
    private val point = EmissionPoint(UUID.randomUUID(), org, est.id, "001", true)

    private val data = InvoiceData(
        LocalDate.of(2026, 12, 1),
        Buyer("05", "1710034065", "JUAN PEREZ", "QUITO", "cliente@example.com"),
        listOf(InvoiceLine("SERV-001", "Servicio de consultoria", BigDecimal("1"), BigDecimal("100"), vat = IvaRate.FIFTEEN)),
        listOf(Payment("20", BigDecimal("115.00"))),
    )
    private val key = AccessKey.generate(data.issueDate, DocumentType.FACTURA, issuer.ruc, issuer.environment, "001", "001", 1, "12345678")
    private val doc = FiscalDocument(UUID.randomUUID(), org, issuer.id, point.id, DocumentType.FACTURA, SriEnvironment.TEST, 1, key,
        "1.1.0", DocumentState.GENERATED, TaxStatus.NONE, null, null, "05", "1710034065", "JUAN PEREZ", BigDecimal("115.00"),
        0, null, null, null, 0, Instant.EPOCH, Instant.EPOCH)

    private val provider = ProviderInfo("1790000000001", "PROVEEDOR DE PRUEBA S.A.")

    private fun xml() = InvoiceXmlBuilderAdapter(provider).build(issuer, est, point, doc, data, InvoiceCalculator.calculate(data))

    @Test fun `coincide con el xml dorado`() {
        val golden = javaClass.getResourceAsStream("/golden/factura_1.1.0_minimo.xml")!!.readBytes().toString(Charsets.UTF_8)
        assertEquals(golden.trim().replace("\r\n", "\n"), xml().toString(Charsets.UTF_8).trim())
    }

    @Test fun `el xml generado valida contra el xsd oficial`() {
        val errors = XsdValidatorAdapter().validate(xml(), "1.1.0")
        assertTrue(errors.isEmpty(), errors.joinToString("\n"))
    }

    @Test fun `incluye RUC Proveedor al final de infoAdicional (Anexo 26 ficha 2_34)`() {
        val x = xml().toString(Charsets.UTF_8)
        assertTrue(x.contains("""<campoAdicional nombre="RUC Proveedor">1790000000001</campoAdicional>"""))
        assertTrue(x.indexOf("RUC Proveedor") > x.indexOf("Email"))
    }

    @Test fun `el cliente no puede suplantar RUC Proveedor`() {
        val d = data.copy(additionalInfo = mapOf("ruc proveedor" to "9999999999999"))
        assertThrows<ValidationException> {
            InvoiceValidator.validate(d, InvoiceCalculator.calculate(d))
        }
    }

    @Test fun `caracteres especiales se escapan`() {
        val d = data.copy(buyer = data.buyer.copy(name = "A & B <C>"))
        val x = InvoiceXmlBuilderAdapter(provider).build(issuer, est, point, doc, d, InvoiceCalculator.calculate(d)).toString(Charsets.UTF_8)
        assertTrue(x.contains("A &amp; B &lt;C&gt;"))
    }

    @Test fun `ICE, IRBPNR, placa y codigo auxiliar validan contra el xsd`() {
        val line = data.lines.single().copy(auxiliaryCode = "H492001", ice = IceTax("3031", BigDecimal("75")), bottles = BigDecimal("6"))
        val d = data.copy(lines = listOf(line), plate = "PCM4567")
        val bytes = InvoiceXmlBuilderAdapter(provider).build(issuer, est, point, doc, d, InvoiceCalculator.calculate(d))
        val errors = XsdValidatorAdapter().validate(bytes, "1.1.0")
        assertTrue(errors.isEmpty(), errors.joinToString("\n"))
        val x = bytes.toString(Charsets.UTF_8)
        assertTrue(x.contains("<codigoAuxiliar>H492001</codigoAuxiliar>") && x.contains("<placa>PCM4567</placa>") && x.contains("<codigoPorcentaje>3031</codigoPorcentaje>"))
    }
}
