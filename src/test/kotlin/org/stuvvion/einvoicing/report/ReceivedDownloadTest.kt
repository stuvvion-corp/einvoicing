package org.stuvvion.einvoicing.report

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.document.adapter.output.xml.RideRendererAdapter
import org.stuvvion.einvoicing.provider.ProviderInfo

class ReceivedDownloadTest {
    private val key = "1".repeat(49)
    private val retention = """<comprobanteRetencion id="comprobante" version="2.0.0"><infoTributaria><claveAcceso>$key</claveAcceso>
        <razonSocial>PROVEEDOR</razonSocial><codDoc>07</codDoc></infoTributaria><infoCompRetencion><razonSocialSujetoRetenido>CLIENTE</razonSocialSujetoRetenido></infoCompRetencion>
        <docsSustento><docSustento><numDocSustento>001001000000001</numDocSustento><retenciones><retencion><codigo>1</codigo><valorRetenido>2.75</valorRetenido></retencion></retenciones></docSustento></docsSustento></comprobanteRetencion>"""
    private val wrapped = "<autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>$key</numeroAutorizacion><comprobante><![CDATA[$retention]]></comprobante></autorizacion>".toByteArray()

    @Test fun `json conserva listas de un solo elemento y la autorizacion`() {
        val json = VoucherJson.of(wrapped)
        assertEquals("AUTORIZADO", (json["autorizacion"] as Map<*, *>)["estado"])
        val docs = (json["comprobanteRetencion"] as Map<*, *>)["docsSustento"] as List<*>
        assertEquals(1, (((docs.single() as Map<*, *>)["retenciones"]) as List<*>).size)
    }

    @Test fun `el ride de un recibido no se atribuye nuestro proveedor y titula la retencion`() {
        val renderer = RideRendererAdapter(ProviderInfo(softwareName = "Sistema", legalName = "NUESTRO PROVEEDOR", ruc = "1790000001001", address = null, email = null, phone = null))
        val own = String(renderer.renderHtml(wrapped, null))
        assertTrue("COMPROBANTE DE RETENCIÓN" in own && "2.75" in own && "NUESTRO PROVEEDOR" in own)
        val pdf = renderer.renderReceivedPdf(wrapped)
        assertEquals("%PDF", String(pdf.copyOfRange(0, 4)))
        val text = org.apache.pdfbox.pdmodel.PDDocument.load(pdf).use { org.apache.pdfbox.text.PDFTextStripper().getText(it) }
        assertTrue("RETENCIÓN" in text)
        assertFalse("NUESTRO PROVEEDOR" in text)
    }
}
