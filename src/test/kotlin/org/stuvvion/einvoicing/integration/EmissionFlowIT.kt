package org.stuvvion.einvoicing.integration

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.http.client.MultipartBodyBuilder
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockJwt
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.web.reactive.function.BodyInserters
import org.stuvvion.einvoicing.certificate.CertificateExpiryWatcher
import org.stuvvion.einvoicing.document.adapter.output.signing.XadesSigning
import org.stuvvion.einvoicing.testsupport.TestCertificates
import org.testcontainers.postgresql.PostgreSQLContainer
import java.net.InetSocketAddress
import java.time.Duration
import java.time.LocalDate
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Flujo real de punta a punta contra PostgreSQL (Testcontainers) con SRI y Management simulados por HTTP:
 * alta de emisor/establecimiento/punto, carga del P12, emisión idempotente, firma XAdES, RECIBIDA → AUTORIZADO,
 * aislamiento multitenant, RBAC y avisos de caducidad. Ejecutar con `./gradlew integrationTest` (requiere Docker).
 */
@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EmissionFlowIT {

    companion object {
        private val pg = PostgreSQLContainer("postgres:17-alpine").apply { start() }
        val received = ConcurrentLinkedQueue<ByteArray>()
        private val NOT_SUBSCRIBED: UUID = UUID.randomUUID()
        private val CANCELED: UUID = UUID.randomUUID()

        /** SRI offline simulado: recepción RECIBIDA; autorización AUTORIZADO devolviendo la clave consultada. */
        private val sri = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/rec") { ex ->
                val req = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                received += Base64.getDecoder().decode(Regex("<xml>(.*)</xml>").find(req)!!.groupValues[1])
                reply(ex, """<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body><ns2:validarComprobanteResponse xmlns:ns2="http://ec.gob.sri.ws.recepcion"><RespuestaRecepcionComprobante><estado>RECIBIDA</estado><comprobantes/></RespuestaRecepcionComprobante></ns2:validarComprobanteResponse></soap:Body></soap:Envelope>""")
            }
            createContext("/aut") { ex ->
                val key = Regex("<claveAccesoComprobante>(\\d{49})</claveAccesoComprobante>").find(ex.requestBody.readBytes().toString(Charsets.UTF_8))!!.groupValues[1]
                reply(ex, """<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body><ns2:autorizacionComprobanteResponse xmlns:ns2="http://ec.gob.sri.ws.autorizacion"><RespuestaAutorizacionComprobante><claveAccesoConsultada>$key</claveAccesoConsultada><numeroComprobantes>1</numeroComprobantes><autorizaciones><autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>$key</numeroAutorizacion><fechaAutorizacion>2026-12-01T10:15:30-05:00</fechaAutorizacion><ambiente>PRUEBAS</ambiente><comprobante><![CDATA[<factura/>]]></comprobante><mensajes/></autorizacion></autorizaciones></RespuestaAutorizacionComprobante></ns2:autorizacionComprobanteResponse></soap:Body></soap:Envelope>""")
            }
            start()
        }

        /** Management simulado: token de servicio, entitlements con module.einvoicing y eventos de uso. */
        private val management = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/token") { reply(it, """{"access_token":"svc","expires_in":300}""", "application/json") }
            createContext("/api/v1/organizations") {
                // Organizaciones marcadas por la prueba como "sin el producto" o "canceladas".
                val path = it.requestURI.path
                if (path.contains(NOT_SUBSCRIBED.toString())) { it.sendResponseHeaders(404, -1); it.close(); return@createContext }
                if (path.contains(CANCELED.toString())) { reply(it, """{"status":"CANCELED","grants":[]}""", "application/json"); return@createContext }
                reply(it, """{"status":"ACTIVE","grants":[{"key":"module.einvoicing","boolValue":true},{"key":"einvoicing.issuers.max","intValue":1},{"key":"einvoicing.emission_points.max","intValue":1}]}""", "application/json")
            }
            createContext("/api/v1/usage/events") { reply(it, "{}", "application/json") }
            start()
        }

        private fun reply(ex: com.sun.net.httpserver.HttpExchange, body: String, type: String = "text/xml;charset=UTF-8") {
            ex.requestBody.readAllBytes()
            val b = body.toByteArray()
            ex.responseHeaders.add("Content-Type", type)
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }

        @JvmStatic @DynamicPropertySource
        fun props(r: DynamicPropertyRegistry) {
            val host = "${pg.host}:${pg.firstMappedPort}/${pg.databaseName}"
            r.add("DB_R2DBC_URL") { "r2dbc:postgresql://$host" }
            r.add("DB_JDBC_URL") { "jdbc:postgresql://$host" }
            r.add("DB_USER") { pg.username }; r.add("DB_PASSWORD") { pg.password }
            r.add("MANAGEMENT_JWKS_URI") { "http://127.0.0.1:1/jwks" } // no se usa: los tests inyectan el JWT con mockJwt()
            val m = "http://127.0.0.1:${management.address.port}"
            r.add("MANAGEMENT_BASE_URL") { m }; r.add("MANAGEMENT_TOKEN_URL") { "$m/token" }; r.add("MANAGEMENT_CLIENT_SECRET") { "s" }
            r.add("VAULT_MASTER_KEY") { Base64.getEncoder().encodeToString(ByteArray(32) { 7 }) }
            val s = "http://127.0.0.1:${sri.address.port}"
            r.add("SRI_RECEPCION_TEST") { "$s/rec" }; r.add("SRI_AUTORIZACION_TEST") { "$s/aut" }
            r.add("SRI_RECEPCION_PROD") { "$s/rec" }; r.add("SRI_AUTORIZACION_PROD") { "$s/aut" }
            r.add("PROVIDER_RUC") { "1790000000001" }; r.add("PROVIDER_LEGAL_NAME") { "PROVEEDOR DE PRUEBA S.A." }
            r.add("einvoicing.outbox.poll-interval-ms") { "200" }
            r.add("einvoicing.certificates.watch-interval-minutes") { "0" }
        }

        @JvmStatic @AfterAll fun shutdown() { sri.stop(0); management.stop(0) }
    }

    @Autowired lateinit var ctx: org.springframework.context.ApplicationContext
    private val web: WebTestClient by lazy {
        WebTestClient.bindToApplicationContext(ctx).apply(org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.springSecurity()).configureClient().build()
    }
    @Autowired lateinit var db: DatabaseClient
    @Autowired lateinit var expiry: CertificateExpiryWatcher

    private val orgA = UUID.randomUUID()
    private fun client(org: UUID, role: String) = web.mutateWith(mockJwt().jwt { it.subject("user-$role").claim("org_id", org.toString()).claim("role", role) })
        .mutate().responseTimeout(Duration.ofSeconds(30)).build()

    private fun id(c: WebTestClient, uri: String, body: Any): UUID =
        UUID.fromString(c.post().uri(uri).contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange()
            .expectStatus().isCreated.expectBody(Map::class.java).returnResult().responseBody!!["id"] as String)

    @Test
    fun `tener cuenta no basta - sin contratar el producto no se usa la API y cancelado solo consulta`() {
        val stranger = client(NOT_SUBSCRIBED, "OWNER")
        val body = mapOf("taxId" to "1790012345001", "legalName" to "SIN PLAN", "matrixAddress" to "QUITO", "environment" to 1)
        stranger.get().uri("/api/v1/issuers").exchange().expectStatus().isEqualTo(402)
        stranger.post().uri("/api/v1/issuers").contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange().expectStatus().isEqualTo(402)
        stranger.get().uri("/api/v1/access").exchange().expectStatus().isOk.expectBody().jsonPath("$.level").isEqualTo("NONE")

        val lapsed = client(CANCELED, "OWNER")
        lapsed.get().uri("/api/v1/issuers").exchange().expectStatus().isOk
        lapsed.post().uri("/api/v1/issuers").contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange().expectStatus().isEqualTo(402)
        lapsed.get().uri("/api/v1/access").exchange().expectStatus().isOk.expectBody().jsonPath("$.level").isEqualTo("READ_ONLY")

        client(orgA, "OWNER").get().uri("/api/v1/no-existe").exchange().expectStatus().isNotFound
    }

    @Test
    fun `emision completa hasta AUTORIZADO con firma verificable, idempotencia, RBAC y aislamiento`() {
        val owner = client(orgA, "OWNER")
        val issuer = id(owner, "/api/v1/issuers", mapOf("taxId" to "1790012345001", "legalName" to "EMISOR DE PRUEBA S.A.",
            "matrixAddress" to "AV. AMAZONAS N21-147, QUITO", "environment" to 1))
        val est = id(owner, "/api/v1/issuers/$issuer/establishments", mapOf("code" to "001", "address" to "AV. AMAZONAS N21-147, QUITO"))
        val point = id(owner, "/api/v1/issuers/$issuer/establishments/$est/emission-points", mapOf("code" to "001"))
        // El plan simulado permite un emisor y un punto de emisión: el segundo se rechaza.
        owner.post().uri("/api/v1/issuers").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(mapOf("taxId" to "1790012345001", "legalName" to "OTRO", "matrixAddress" to "QUITO", "environment" to 1)).exchange().expectStatus().isEqualTo(402)
        owner.post().uri("/api/v1/issuers/$issuer/establishments/$est/emission-points").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(mapOf("code" to "002")).exchange().expectStatus().isEqualTo(402)

        // RBAC: un MEMBER no puede cargar el certificado.
        val parts = MultipartBodyBuilder().apply {
            part("p12", object : org.springframework.core.io.ByteArrayResource(TestCertificates.signerP12) { override fun getFilename() = "firma.p12" })
            part("password", TestCertificates.PASSWORD)
        }.build()
        client(orgA, "MEMBER").put().uri("/api/v1/issuers/$issuer/certificate").contentType(MediaType.MULTIPART_FORM_DATA)
            .body(BodyInserters.fromMultipartData(parts)).exchange().expectStatus().isForbidden
        owner.put().uri("/api/v1/issuers/$issuer/certificate").contentType(MediaType.MULTIPART_FORM_DATA)
            .body(BodyInserters.fromMultipartData(parts)).exchange().expectStatus().isOk

        val invoice = mapOf(
            "emissionPointId" to point, "issueDate" to LocalDate.now(java.time.ZoneId.of("America/Guayaquil")).toString(),
            "buyer" to mapOf("idType" to "05", "id" to "1710034065", "name" to "JUAN PEREZ", "email" to "cliente@example.com"),
            "lines" to listOf(mapOf("mainCode" to "SERV-001", "description" to "Consultoria", "quantity" to 1, "unitPrice" to 100, "vat" to "FIFTEEN")),
            "payments" to listOf(mapOf("method" to "20", "total" to 115.00)),
        )
        val member = client(orgA, "MEMBER")
        fun emit() = member.post().uri("/api/v1/invoices").header("Idempotency-Key", "fac-0001").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(invoice).exchange().expectStatus().is2xxSuccessful.expectBody(Map::class.java).returnResult().responseBody!!
        val first = emit()
        val docId = first["id"] as String
        assertEquals(docId, emit()["id"], "misma Idempotency-Key => mismo comprobante")

        // El worker procesa: firma -> recepción -> autorización.
        var state = ""
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            state = member.get().uri("/api/v1/invoices/$docId").exchange().expectStatus().isOk
                .expectBody(Map::class.java).returnResult().responseBody!!["state"] as String
            if (state == "AUTHORIZED") break
            Thread.sleep(300)
        }
        assertEquals("AUTHORIZED", state)

        // Lo que llegó al SRI es un XAdES válido criptográficamente y es un único envío.
        assertEquals(1, received.size)
        val v = XadesSigning.verify(received.first())
        assertTrue(v.valid, v.reason)
        assertTrue(received.first().toString(Charsets.UTF_8).contains("<importeTotal>115.00</importeTotal>"))

        // Aislamiento: otra organización no ve el documento ni el emisor.
        val other = client(UUID.randomUUID(), "OWNER")
        other.get().uri("/api/v1/invoices/$docId").exchange().expectStatus().isNotFound
        other.get().uri("/api/v1/issuers/$issuer/certificate").exchange().expectStatus().isNotFound

        // Avisos de caducidad persistidos e idempotentes.
        db.sql("UPDATE einvoicing.certificate SET not_after = now() + interval '3 days' WHERE issuer_id = :i").bind("i", UUID.fromString(issuer.toString()))
            .fetch().rowsUpdated().block()
        kotlinx.coroutines.runBlocking {
            assertEquals(1, expiry.check())
            assertEquals(0, expiry.check())
        }
        val audits = db.sql("SELECT count(*) c FROM einvoicing.audit_log WHERE organization_id = :o AND action = 'CERTIFICATE_EXPIRING'")
            .bind("o", orgA).map { r -> r.get("c", java.lang.Long::class.java)!!.toLong() }.one().block()
        assertEquals(1L, audits)

        observability(owner, member, other, docId)
    }

    @Suppress("UNCHECKED_CAST")
    private fun json(c: WebTestClient, uri: String) =
        c.get().uri(uri).exchange().expectStatus().isOk.expectBody(Map::class.java).returnResult().responseBody!! as Map<String, Any?>

    /** Lo que el flujo anterior dejó registrado, visto por su organización y solo por ella. */
    @Suppress("UNCHECKED_CAST")
    private fun observability(owner: WebTestClient, member: WebTestClient, other: WebTestClient, docId: String) {
        val base = "/api/v1/observability"
        member.get().uri("$base/overview").exchange().expectStatus().isForbidden
        owner.get().uri("$base/overview?period=1y").exchange().expectStatus().isEqualTo(422)

        // Un rechazo del SRI con texto variable, y una entrega de webhook fallida.
        fun sql(q: String) = db.sql(q).fetch().rowsUpdated().block()
        sql("""INSERT INTO einvoicing.fiscal_document SELECT (jsonb_populate_record(d, jsonb_build_object('id', gen_random_uuid(), 'state', 'RETURNED', 'sequential', 900 + n,
            'access_key', lpad(n::text, 49, '0'), 'idempotency_key', 'x' || n, 'last_error', '35:ARCHIVO NO CUMPLE ESTRUCTURA linea ' || n))).*
            FROM einvoicing.fiscal_document d, generate_series(1, 2) n WHERE d.id = '$docId'""")
        sql("""INSERT INTO einvoicing.webhook_delivery (organization_id, endpoint_id, event_id, event_type, document_id, status, duration_ms, created_at)
            VALUES ('$orgA', gen_random_uuid(), 'evt_1', 'document.authorized', '$docId', 500, 120, now())""")

        var overview = emptyMap<String, Any?>()
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            overview = json(owner, "$base/overview?period=24h")
            if (((overview["api"] as Map<String, Any?>)["requests"] as Int) > 7) break
            Thread.sleep(300)
        }
        val documents = overview["documents"] as Map<String, Any?>
        assertEquals(listOf(3, 1, 2), listOf(documents["total"], documents["authorized"], documents["rejected"]))
        assertEquals(33.3, documents["authorizationRate"])
        assertNotNull((overview["authorizationTime"] as Map<String, Any?>)["p50Seconds"])
        assertEquals(3, (overview["series"] as List<Map<String, Any?>>).sumOf { it["total"] as Int })
        val rejection = (overview["rejections"] as List<Map<String, Any?>>).single()
        assertEquals("35" to 2, rejection["code"] to rejection["count"])
        assertEquals(2, (overview["certificates"] as List<Map<String, Any?>>).single()["daysLeft"])
        assertEquals(1, (overview["webhooks"] as Map<String, Any?>)["failed"])
        assertEquals(3, (json(owner, "$base/overview?period=30d&environment=1")["documents"] as Map<String, Any?>)["total"])
        assertEquals(0, (json(owner, "$base/overview?period=7d&environment=2")["documents"] as Map<String, Any?>)["total"])

        // El 403 del MEMBER al subir el certificado queda con su código; la ruta es el patrón, sin identificadores.
        val denied = (json(owner, "$base/requests?status=403")["items"] as List<Map<String, Any?>>)
        assertTrue(denied.any { it["route"] == "/api/v1/issuers/{id}/certificate" && it["errorCode"] == "forbidden" }, denied.toString())
        val first = json(owner, "$base/requests?limit=2")
        assertEquals(2, (first["items"] as List<*>).size)
        val next = json(owner, "$base/requests?limit=2&before=${first["nextBefore"]}")["items"] as List<Map<String, Any?>>
        assertTrue(next.all { (it["id"] as Int) < (first["nextBefore"] as Int) })
        assertEquals(1, (json(owner, "$base/webhook-deliveries?failed=true")["items"] as List<*>).size)

        // Otra organización solo ve lo suyo: sus dos 404 (y sus propias consultas de observabilidad). El registro se guarda
        // en segundo plano cada 2 s, así que se espera a que aparezcan antes de comprobarlo.
        fun requestsOfOther(query: String) = json(other, "$base/requests$query")["items"] as List<Map<String, Any?>>
        val flushed = System.currentTimeMillis() + 15_000
        while (requestsOfOther("?status=404").size < 2 && System.currentTimeMillis() < flushed) Thread.sleep(300)
        assertEquals(2, requestsOfOther("?status=404").size)
        val seenByOther = requestsOfOther("")
        assertTrue(seenByOther.all { it["status"] == 404 || it["route"].toString().startsWith(base) }, seenByOther.toString())
        assertEquals(0, (json(other, "$base/overview")["documents"] as Map<String, Any?>)["total"])
        assertEquals(0, (json(other, "$base/webhook-deliveries")["items"] as List<*>).size)

        kotlinx.coroutines.runBlocking { retention.prune(java.time.Instant.now().plusSeconds(60)) }
        assertEquals(0, (json(owner, "$base/webhook-deliveries")["items"] as List<*>).size)
    }

    @Autowired lateinit var retention: org.stuvvion.einvoicing.observability.application.ObservabilityRepository
}
