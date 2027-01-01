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

    @Test fun `la factura muestra descuento, formas de pago y datos del emisor que exige el RIDE`() {
        val full = String(xml()).replace("<dirMatriz>Quito</dirMatriz>", "<dirMatriz>Quito</dirMatriz><contribuyenteRimpe>CONTRIBUYENTE RÉGIMEN RIMPE</contribuyenteRimpe>")
            .replace("<fechaEmision>22/12/2026</fechaEmision>", "<fechaEmision>22/12/2026</fechaEmision><dirEstablecimiento>Av. Sucursal</dirEstablecimiento><obligadoContabilidad>SI</obligadoContabilidad><direccionComprador>Calle Cliente</direccionComprador>")
            .replace("<importeTotal>", "<totalDescuento>0.75</totalDescuento><pagos><pago><formaPago>19</formaPago><total>11.50</total><plazo>30</plazo><unidadTiempo>dias</unidadTiempo></pago></pagos><importeTotal>")
            .replace("<cantidad>1</cantidad><precioUnitario>10.00</precioUnitario>", "<cantidad>2.000000</cantidad><precioUnitario>5.000000</precioUnitario>")
        val html = String(r.renderHtml(full.toByteArray()))
        for (text in listOf("RIMPE", "Av. Sucursal", "Calle Cliente", ">0.75<", "19 · Tarjeta de crédito · plazo 30 dias", "<td class=\"r\">2</td>", "<td class=\"r\">5.00</td>", "IVA 15% (base 10.00)"))
            assertTrue(html.contains(text), text)
        assertEquals("%PDF-", String(r.renderPdf(full.toByteArray()).copyOf(5)))
    }

    @Test fun `la liquidacion de compra y la guia de remision no salen como factura`() {
        val settlement = String(r.renderHtml("""<liquidacionCompra><infoTributaria><estab>001</estab></infoTributaria><infoLiquidacionCompra><fechaEmision>23/12/2026</fechaEmision>
<razonSocialProveedor>Proveedor Uno</razonSocialProveedor><identificacionProveedor>1710034065</identificacionProveedor><importeTotal>5.00</importeTotal></infoLiquidacionCompra></liquidacionCompra>""".toByteArray()))
        for (text in listOf("<b>LIQUIDACIÓN DE COMPRA</b>", "Proveedor Uno", "1710034065", "<b>5.00</b>")) assertTrue(settlement.contains(text), text)
        val guide = String(r.renderHtml("""<guiaRemision><infoTributaria><estab>001</estab></infoTributaria><infoGuiaRemision><razonSocialTransportista>Carga SA</razonSocialTransportista><placa>ABC1234</placa></infoGuiaRemision>
<destinatarios><destinatario><razonSocialDestinatario>Destino</razonSocialDestinatario><detalles><detalle><codigoInterno>K1</codigoInterno><descripcion>Caja</descripcion><cantidad>3.000000</cantidad></detalle></detalles></destinatario></destinatarios></guiaRemision>""".toByteArray()))
        for (text in listOf("<b>GUÍA DE REMISIÓN</b>", "Carga SA", "ABC1234", "Destino", "Caja", ">3<")) assertTrue(guide.contains(text), text)
        assertFalse(guide.contains("Importe total"))
    }

    @Test fun `la nota de credito se titula como tal y dice que factura modifica`() {
        val html = String(r.renderHtml("""<notaCredito><infoTributaria><estab>001</estab><ptoEmi>002</ptoEmi><secuencial>000000009</secuencial></infoTributaria>
<infoNotaCredito><fechaEmision>23/12/2026</fechaEmision><razonSocialComprador>Luz Paz</razonSocialComprador><identificacionComprador>1710034065</identificacionComprador>
<numDocModificado>001-002-000000004</numDocModificado><fechaEmisionDocSustento>22/12/2026</fechaEmisionDocSustento><totalSinImpuestos>100.00</totalSinImpuestos><valorModificacion>115.00</valorModificacion>
<totalConImpuestos><totalImpuesto><baseImponible>100.00</baseImponible><valor>15.00</valor></totalImpuesto></totalConImpuestos><motivo>Devolución del pago</motivo></infoNotaCredito>
<detalles><detalle><codigoInterno>PEN-1</codigoInterno><descripcion>Pensión</descripcion></detalle></detalles></notaCredito>""".toByteArray()))
        for (text in listOf("<b>NOTA DE CRÉDITO</b> No. 001-002-000000009", "Luz Paz", "001-002-000000004 del 22/12/2026", "Devolución del pago", "PEN-1", "IVA (base 100.00)", "<b>115.00</b>")) assertTrue(html.contains(text), text)
        assertFalse(html.contains("FACTURA<"))
        assertTrue(String(r.renderHtml(xml())).contains("<b>FACTURA</b> No."))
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

    @Test fun `el PDF admite logo y contacto del emisor`() {
        val png = java.io.ByteArrayOutputStream().also {
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(20, 10, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", it)
        }.toByteArray()
        val b = org.stuvvion.einvoicing.issuer.branding.IssuerBranding(png, org.stuvvion.einvoicing.issuer.branding.IssuerBranding.logoType(png), "a@b.ec", "099", null)
        val html = String(r.renderHtml(xml(), b))
        assertTrue(html.contains("data:image/png;base64,") && html.contains("a@b.ec"))
        assertTrue(String(r.renderPdf(xml(), b).copyOf(5)) == "%PDF-")
    }

    @Test fun `el cuerpo web con ICE se interpreta`() {
        val body = """{"emissionPointId":"00000000-0000-0000-0000-000000000001","issueDate":"2026-12-25","buyer":{"idType":"07","id":"9999999999999","name":"CF"},
            "lines":[{"mainCode":"A","description":"a","quantity":1,"unitPrice":10,"discount":0,"vat":"FIFTEEN","ice":{"code":"3031","rate":75},"bottles":2}],
            "payments":[{"method":"01","total":20.17}],"plate":null}"""
        val request = tools.jackson.module.kotlin.jacksonObjectMapper()
            .readValue(body, org.stuvvion.einvoicing.document.adapter.input.web.EmitInvoiceRequest::class.java)
        assertTrue(request.toDomain().lines.single().ice!!.code == "3031")
    }
}
