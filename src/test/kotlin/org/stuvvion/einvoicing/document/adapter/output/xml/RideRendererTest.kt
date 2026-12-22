package org.stuvvion.einvoicing.document.adapter.output.xml

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.provider.ProviderInfo

class RideRendererTest {
    private val r = RideRendererAdapter(ProviderInfo(ruc = "1790000000001", legalName = "STUVVION S.A."))
    private val key = "2212202601179000000000110010010000000011234567811"

    private fun xml(claveAcceso: String = key, razon: String = "ACME") = """<?xml version="1.0" encoding="UTF-8"?>
<factura id="comprobante" version="1.1.0"><infoTributaria><ambiente>1</ambiente><razonSocial>$razon</razonSocial><ruc>1790000000001</ruc>
<claveAcceso>$claveAcceso</claveAcceso><estab>001</estab><ptoEmi>001</ptoEmi><secuencial>000000001</secuencial><dirMatriz>Quito</dirMatriz></infoTributaria>
<infoFactura><fechaEmision>22/12/2026</fechaEmision><razonSocialComprador>Cliente</razonSocialComprador><identificacionComprador>0999999999</identificacionComprador>
<totalSinImpuestos>10.00</totalSinImpuestos><importeTotal>11.50</importeTotal><totalConImpuestos><totalImpuesto><tarifa>15</tarifa><baseImponible>10.00</baseImponible><valor>1.50</valor></totalImpuesto></totalConImpuestos></infoFactura>
<detalles><detalle><codigoPrincipal>A1</codigoPrincipal><descripcion>Item</descripcion><cantidad>1</cantidad><precioUnitario>10.00</precioUnitario><descuento>0</descuento><precioTotalSinImpuesto>10.00</precioTotalSinImpuesto></detalle></detalles></factura>""".toByteArray()

    @Test fun `el RIDE incluye el codigo de barras Code128 de la clave de acceso`() {
        val html = String(r.renderHtml(xml()))
        assertTrue(html.contains("data:image/png;base64,"))
        assertTrue(html.contains(key))
        // el código dibujado se decodifica de vuelta a la clave exacta (lo que leería un escáner)
        val b64 = Regex("data:image/png;base64,([A-Za-z0-9+/=]+)").find(html)!!.groupValues[1]
        val img = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(java.util.Base64.getDecoder().decode(b64)))
        val px = IntArray(img.width * img.height).also { img.getRGB(0, 0, img.width, img.height, it, 0, img.width) }
        val bmp = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(img.width, img.height, px)))
        assertEquals(key, com.google.zxing.oned.Code128Reader().decode(bmp).text)
    }

    @Test fun `una clave no numerica de 49 digitos no genera codigo de barras`() {
        assertFalse(String(r.renderHtml(xml(claveAcceso = "ABC"))).contains("data:image"))
    }

    @Test fun `el PDF es un PDF valido y el contenido hostil del XML queda escapado`() {
        val pdf = r.renderPdf(xml(razon = "&lt;script&gt;alert(1)&lt;/script&gt; &amp; Cía"))
        assertEquals("%PDF-", String(pdf.copyOfRange(0, 5)))
        assertTrue(pdf.size > 1500)
        assertTrue(String(r.renderHtml(xml(razon = "&lt;script&gt;x&lt;/script&gt;"))).contains("&lt;script&gt;"))
    }
}
