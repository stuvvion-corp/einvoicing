package org.stuvvion.einvoicing.certificate.enrollment

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.certificate.*
import org.stuvvion.einvoicing.certificate.enrollment.adapter.UanatacaPrecompraClient
import org.stuvvion.einvoicing.certificate.enrollment.application.*
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.net.InetSocketAddress
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** Contrato de Precompra v1.1 contra un servidor simulado con los ejemplos de la documentación. No prueba el servicio real. */
class UanatacaPrecompraClientTest {
    private data class Call(val line: String, val auth: String?, val body: String)
    private class Reply(val status: Int, val body: String = "", val location: String? = null, val delayMs: Long = 0)

    private val calls = CopyOnWriteArrayList<Call>()
    private var logins = 0
    private var reply: (Call) -> Reply = { Reply(200, "[]") }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        createContext("/") { ex ->
            val call = Call("${ex.requestMethod} ${ex.requestURI}", ex.requestHeaders.getFirst("Authorization"), ex.requestBody.readBytes().toString(Charsets.UTF_8))
            calls += call
            val r = if (call.line == "POST /piccolos/auth/login") Reply(200, """{"access_token":"jwt${++logins}","token_type":"Bearer","expires_in":305}""") else reply(call)
            if (r.delayMs > 0) Thread.sleep(r.delayMs)
            runCatching {
                r.location?.let { ex.responseHeaders.add("Location", it) }
                ex.responseHeaders.add("Content-Type", "application/json")
                val b = r.body.toByteArray()
                ex.sendResponseHeaders(r.status, if (b.isEmpty()) -1 else b.size.toLong())
                if (b.isNotEmpty()) ex.responseBody.write(b)
            }
            ex.close()
        }
        start()
    }
    private val ref = UUID.fromString("0d963a7a-1b57-4d5e-9f68-a3d5fbd1a9f2")
    private fun client(asArray: Boolean = false, timeoutMs: Long = 3000) =
        UanatacaPrecompraClient(Fixtures.props("http://127.0.0.1:${server.address.port}/piccolos", timeoutMs = timeoutMs, asArray = asArray))
    private fun json(s: String): JsonNode = JsonMapper.builder().build().readTree(s)
    private fun submitted() = calls.last { it.line == "POST /piccolos/certificateRequests" }

    @AfterEach fun stop() = server.stop(0)

    @Test fun `login con JSON, token reutilizado y productos activos sin precio`() = runBlocking {
        reply = { Reply(200, """[{"uuid":"${Fixtures.PRODUCT}","code":"A1","name":"Archivo 1 año","price":18.0,"active":true},{"uuid":"$ref","code":"B","name":"Inactivo","active":false}]""") }
        val c = client()
        assertEquals(listOf(CertificateProduct(Fixtures.PRODUCT, "A1", "Archivo 1 año")), c.products())
        c.products()
        assertEquals(1, logins)
        assertEquals("usuario", json(calls.first().body).path("username").asString(""))
        assertEquals("Bearer jwt1", calls.last().auth)
    }

    @Test fun `crea la solicitud con los campos documentados y toma la referencia de Location`() = runBlocking {
        reply = { Reply(201, location = "https://api-test.uanatacaec.com/piccolos/certificateRequests/$ref") }
        assertEquals(ref, client().submit(Fixtures.application(), null))
        val b = json(submitted().body)
        assertEquals("CÉDULA", b.path("identificationType").asString(""))
        assertEquals("MARIO ANDRÉS", b.path("names").asString(""))
        assertEquals("15/05/1990", b.path("birthDate").asString(""))
        assertEquals("image/jpeg", b.path("selfie").path("type").asString(""))
        assertEquals("/9j/AQ==", b.path("selfie").path("base64").asString(""))
        assertFalse(b.has("ruc")); assertFalse(b.has("lastName2"))
    }

    @Test fun `representante legal envia el RUC del emisor y el arreglo es configurable`() = runBlocking {
        reply = { Reply(201, location = "/certificateRequests/$ref") }
        client(asArray = true).submit(Fixtures.application(Fixtures.data.copy(company = CompanyData("Acme S.A.", "Gerente", "Facturación"))), "1790012345001")
        val b = json(submitted().body).path(0)
        assertEquals("1790012345001", b.path("ruc").asString(""))
        assertEquals("ACME S.A.", b.path("company").asString(""))
    }

    @Test fun `4xx es rechazo, 5xx, corte y 201 sin Location son inciertos y nunca se repite el envio`() {
        fun attempt(r: Reply, timeoutMs: Long = 3000): Throwable? {
            calls.clear(); reply = { r }
            val e = runCatching { runBlocking { client(timeoutMs = timeoutMs).submit(Fixtures.application(), null) } }.exceptionOrNull()
            assertEquals(1, calls.count { it.line.startsWith("POST /piccolos/certificateRequests") })
            return e
        }
        assertEquals("el proveedor rechazó la solicitud: office es requerido", (attempt(Reply(400, """{"message":"office es requerido"}""")) as ProviderRejectedException).message)
        assertTrue(attempt(Reply(500, "Error en el Telefono Celular")) is ProviderUncertainException)
        assertTrue(attempt(Reply(201)) is ProviderUncertainException)
        assertTrue(attempt(Reply(201, location = "/certificateRequests/$ref", delayMs = 1500), timeoutMs = 400) is ProviderUncertainException)
        assertTrue(attempt(Reply(403)) is ProviderNotAvailableException)
    }

    @Test fun `401 renueva el token y repite una sola vez`() {
        reply = { if (it.auth == "Bearer jwt1") Reply(401) else Reply(201, location = "/certificateRequests/$ref") }
        assertEquals(ref, runBlocking { client().submit(Fixtures.application(), null) })
        assertEquals(2, logins)
        reply = { Reply(401) }
        assertThrows(ProviderNotAvailableException::class.java) { runBlocking { client().balance() } }
        assertEquals(4, logins)
    }

    @Test fun `consulta por uuid, busqueda por identificacion y saldo`() = runBlocking {
        val row = """{"uuid":"$ref","identification":"1710034065","productUuid":"${Fixtures.PRODUCT}","status":"IN_VALIDATION","requestDate":"2025-09-24T21:01:20.929+00:00"}"""
        reply = { Reply(200, if ("balance" in it.line) "1250.75" else "[$row]") }
        val c = client()
        assertEquals(ProviderRecord(ref, "1710034065", Fixtures.PRODUCT, Instant.parse("2025-09-24T21:01:20.929Z"), "IN_VALIDATION"), c.find(ref))
        assertEquals("GET /piccolos/certificateRequests?uuid=$ref", calls.last().line)
        assertNull(c.find(UUID.randomUUID()), "no acepta un registro distinto del pedido")
        assertEquals(1, c.findByHolder("1710034065").size)
        assertEquals("GET /piccolos/certificateRequests?q=1710034065", calls.last().line)
        assertEquals(BigDecimal("1250.75"), c.balance())
    }

    @Test fun `exige https y credenciales`() {
        assertThrows(IllegalArgumentException::class.java) { UanatacaPrecompraClient(Fixtures.props("http://api-test.uanatacaec.com")) }
        assertThrows(IllegalArgumentException::class.java) { UanatacaPrecompraClient(Fixtures.props("https://x.ec", password = "")) }
        assertFalse(Fixtures.props("https://x.ec").uanataca.toString().contains("clave"))
    }
}
