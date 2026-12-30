package org.stuvvion.einvoicing.document.adapter.sri

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.adapter.output.sri.SriGatewayAdapter
import org.stuvvion.einvoicing.document.application.port.output.SriAuthorization
import org.stuvvion.einvoicing.document.application.port.output.SriReception
import org.stuvvion.einvoicing.document.domain.model.AccessKey
import org.stuvvion.einvoicing.document.domain.model.SriEnvironment
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

/** Contrato SOAP de los WS offline del SRI simulado con un servidor HTTP local (formato de la ficha técnica). */
class SriGatewayAdapterTest {
    private var status = 200
    private var body = ""
    private var charset = Charsets.UTF_8
    private val lastRequest = AtomicReference<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            lastRequest.set(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            val b = body.toByteArray(charset)
            ex.responseHeaders.add("Content-Type", "text/xml;charset=UTF-8")
            ex.sendResponseHeaders(status, if (b.isEmpty()) -1 else b.size.toLong())
            if (b.isNotEmpty()) ex.responseBody.use { it.write(b) } else ex.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"

    private val gateway = SriGatewayAdapter(EinvoicingProperties(
        security = EinvoicingProperties.Security("aud", listOf("iss")),
        management = EinvoicingProperties.Management("http://m", "http://m/t", "c", "s", "stuvfact"),
        vault = EinvoicingProperties.Vault("x"),
        sri = EinvoicingProperties.Sri("$base/rec", "$base/aut", "$base/rec", "$base/aut", connectTimeoutMs = 1000, readTimeoutMs = 2000),
        signing = EinvoicingProperties.Signing(), outbox = EinvoicingProperties.Outbox(),
        provider = EinvoicingProperties.Provider("1790000000001", "X"),
    ))
    private val key = "301020260117900123450011001001000000001123456781".let { AccessKey.parse(it + AccessKey.checkDigit(it)) }

    @AfterEach fun stop() = server.stop(0)

    private fun env(inner: String) = """<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body>$inner</soap:Body></soap:Envelope>"""

    @Test fun `RECIBIDA`() = runTest {
        body = env("""<ns2:validarComprobanteResponse xmlns:ns2="http://ec.gob.sri.ws.recepcion"><RespuestaRecepcionComprobante><estado>RECIBIDA</estado><comprobantes/></RespuestaRecepcionComprobante></ns2:validarComprobanteResponse>""")
        assertEquals(SriReception.Received, gateway.receive(SriEnvironment.TEST, "<factura/>".toByteArray()))
        val req = lastRequest.get()
        assertTrue(req.contains("validarComprobante") && req.contains("<xml>PGZhY3R1cmEvPg==</xml>"), "el XML viaja en base64")
    }

    @Test fun `DEVUELTA con mensajes`() = runTest {
        body = env("""<ns2:validarComprobanteResponse xmlns:ns2="http://ec.gob.sri.ws.recepcion"><RespuestaRecepcionComprobante><estado>DEVUELTA</estado><comprobantes><comprobante><claveAcceso>${key.value}</claveAcceso><mensajes><mensaje><identificador>43</identificador><mensaje>CLAVE ACCESO REGISTRADA</mensaje><tipo>ERROR</tipo></mensaje></mensajes></comprobante></comprobantes></RespuestaRecepcionComprobante></ns2:validarComprobanteResponse>""")
        val r = gateway.receive(SriEnvironment.TEST, "<factura/>".toByteArray())
        assertTrue(r is SriReception.Returned)
        assertEquals("43", (r as SriReception.Returned).messages.single().id)
    }

    @Test fun `5xx o SOAP Fault es incierto, nunca rechazo`() = runTest {
        status = 500; body = env("<soap:Fault><faultstring>error</faultstring></soap:Fault>")
        assertTrue(gateway.receive(SriEnvironment.TEST, "<factura/>".toByteArray()) is SriReception.Uncertain)
        assertTrue(gateway.authorize(SriEnvironment.TEST, key) is SriAuthorization.Uncertain)
    }

    @Test fun `respuesta ilegible es incierta`() = runTest {
        body = "no es xml"
        assertTrue(gateway.receive(SriEnvironment.TEST, "<factura/>".toByteArray()) is SriReception.Uncertain)
    }

    @Test fun `AUTORIZADO conserva numero, fecha y comprobante`() = runTest {
        body = env("""<ns2:autorizacionComprobanteResponse xmlns:ns2="http://ec.gob.sri.ws.autorizacion"><RespuestaAutorizacionComprobante><claveAccesoConsultada>${key.value}</claveAccesoConsultada><numeroComprobantes>1</numeroComprobantes><autorizaciones><autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>${key.value}</numeroAutorizacion><fechaAutorizacion>2026-12-01T10:15:30-05:00</fechaAutorizacion><ambiente>PRUEBAS</ambiente><comprobante><![CDATA[<factura id="comprobante"/>]]></comprobante><mensajes/></autorizacion></autorizaciones></RespuestaAutorizacionComprobante></ns2:autorizacionComprobanteResponse>""")
        val r = gateway.authorize(SriEnvironment.TEST, key)
        assertTrue(r is SriAuthorization.Authorized, r.toString())
        r as SriAuthorization.Authorized
        assertEquals(key.value, r.number)
        assertEquals(java.time.Instant.parse("2026-12-01T15:15:30Z"), r.at)
        assertTrue(r.xml.toString(Charsets.UTF_8).contains("comprobante"))
        assertTrue(lastRequest.get().contains("<claveAccesoComprobante>${key.value}</claveAccesoComprobante>"))
    }

    @Test fun `AUTORIZADO en ISO-8859-1 conserva tildes y enes`() = runTest {
        charset = Charsets.ISO_8859_1
        body = env("""<RespuestaAutorizacionComprobante><numeroComprobantes>1</numeroComprobantes><autorizaciones><autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>${key.value}</numeroAutorizacion><comprobante><![CDATA[<factura><razonSocial>COMPAÑÍA</razonSocial></factura>]]></comprobante></autorizacion></autorizaciones></RespuestaAutorizacionComprobante>""")
        val r = gateway.authorize(SriEnvironment.TEST, key)
        assertTrue(r is SriAuthorization.Authorized, r.toString())
        assertTrue((r as SriAuthorization.Authorized).xml.toString(Charsets.UTF_8).contains("COMPAÑÍA"))
    }

    @Test fun `NO AUTORIZADO con mensajes`() = runTest {
        body = env("""<ns2:autorizacionComprobanteResponse xmlns:ns2="http://ec.gob.sri.ws.autorizacion"><RespuestaAutorizacionComprobante><numeroComprobantes>1</numeroComprobantes><autorizaciones><autorizacion><estado>NO AUTORIZADO</estado><mensajes><mensaje><identificador>39</identificador><mensaje>FIRMA INVALIDA</mensaje><tipo>ERROR</tipo></mensaje></mensajes></autorizacion></autorizaciones></RespuestaAutorizacionComprobante></ns2:autorizacionComprobanteResponse>""")
        val r = gateway.authorize(SriEnvironment.TEST, key)
        assertTrue(r is SriAuthorization.NotAuthorized)
        assertEquals("FIRMA INVALIDA", (r as SriAuthorization.NotAuthorized).messages.single().message)
    }

    @Test fun `sin comprobantes es NotFound`() = runTest {
        body = env("""<ns2:autorizacionComprobanteResponse xmlns:ns2="http://ec.gob.sri.ws.autorizacion"><RespuestaAutorizacionComprobante><numeroComprobantes>0</numeroComprobantes><autorizaciones/></RespuestaAutorizacionComprobante></ns2:autorizacionComprobanteResponse>""")
        assertEquals(SriAuthorization.NotFound, gateway.authorize(SriEnvironment.TEST, key))
    }

    @Test fun `EN PROCESO`() = runTest {
        body = env("""<ns2:autorizacionComprobanteResponse xmlns:ns2="http://ec.gob.sri.ws.autorizacion"><RespuestaAutorizacionComprobante><numeroComprobantes>1</numeroComprobantes><autorizaciones><autorizacion><estado>EN PROCESO</estado></autorizacion></autorizaciones></RespuestaAutorizacionComprobante></ns2:autorizacionComprobanteResponse>""")
        assertEquals(SriAuthorization.InProcess, gateway.authorize(SriEnvironment.TEST, key))
    }
}
