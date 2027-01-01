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
                reply(ex, """<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body><ns2:autorizacionComprobanteResponse xmlns:ns2="http://ec.gob.sri.ws.autorizacion"><RespuestaAutorizacionComprobante><claveAccesoConsultada>$key</claveAccesoConsultada><numeroComprobantes>1</numeroComprobantes><autorizaciones><autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>$key</numeroAutorizacion><fechaAutorizacion>2026-12-01T10:15:30-05:00</fechaAutorizacion><ambiente>PRUEBAS</ambiente><comprobante><![CDATA[${received.map { String(it, Charsets.UTF_8) }.firstOrNull { key in it }?.substringAfter("?>") ?: "<factura/>"}]]></comprobante><mensajes/></autorizacion></autorizaciones></RespuestaAutorizacionComprobante></ns2:autorizacionComprobanteResponse></soap:Body></soap:Envelope>""")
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

        private val CERT_ORG: UUID = UUID.randomUUID()
        private const val PRODUCT = "893c2379-3206-478d-8810-6b5b0a54c0e1"
        private const val REQUEST_REF = "0d963a7a-1b57-4d5e-9f68-a3d5fbd1a9f2"
        val certificateSubmissions = java.util.concurrent.atomic.AtomicInteger()

        /** Uanataca Precompra simulado según su documentación v1.1. */
        private val uanataca = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/auth/login") { reply(it, """{"access_token":"jwt","token_type":"Bearer","expires_in":305}""", "application/json") }
            createContext("/uanacredits/balance") { reply(it, "1250.75", "application/json") }
            createContext("/products") { reply(it, """[{"uuid":"$PRODUCT","code":"PN001","name":"Persona Natural Archivo 1 año","price":10.0,"active":true}]""", "application/json") }
            createContext("/certificateRequests") {
                if (it.requestMethod == "POST") {
                    it.requestBody.readAllBytes(); certificateSubmissions.incrementAndGet()
                    it.responseHeaders.add("Location", "/certificateRequests/$REQUEST_REF"); it.sendResponseHeaders(201, -1); it.close()
                } else reply(it, """[{"uuid":"$REQUEST_REF","identification":"1710034065","productUuid":"$PRODUCT","status":"ISSUED","requestDate":"2026-12-26T10:00:00.000+00:00"}]""", "application/json")
            }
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
            r.add("UANATACA_ENABLED") { "true" }; r.add("UANATACA_BASE_URL") { "http://127.0.0.1:${uanataca.address.port}" }
            r.add("UANATACA_USERNAME") { "u" }; r.add("UANATACA_PASSWORD") { "p" }; r.add("UANATACA_ALLOWED_ORGANIZATIONS") { "$CERT_ORG" }
            r.add("einvoicing.outbox.poll-interval-ms") { "200" }
            r.add("einvoicing.certificates.watch-interval-minutes") { "0" }
        }

        @JvmStatic @AfterAll fun shutdown() { sri.stop(0); management.stop(0); uanataca.stop(0) }
    }

    @Autowired lateinit var ctx: org.springframework.context.ApplicationContext
    private val web: WebTestClient by lazy {
        WebTestClient.bindToApplicationContext(ctx).apply(org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.springSecurity()).configureClient().build()
    }
    @Autowired lateinit var db: DatabaseClient
    @Autowired lateinit var expiry: CertificateExpiryWatcher
    @Autowired lateinit var recurringService: org.stuvvion.einvoicing.recurring.RecurringService

    private val orgA = UUID.randomUUID()
    private fun client(org: UUID, role: String) = web.mutateWith(mockJwt().jwt { it.subject("user-$role").claim("org_id", org.toString()).claim("role", role) })
        .mutate().responseTimeout(Duration.ofSeconds(30)).build()

    private fun id(c: WebTestClient, uri: String, body: Any): UUID =
        UUID.fromString(c.post().uri(uri).contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange()
            .expectStatus().isCreated.expectBody(Map::class.java).returnResult().responseBody!!["id"] as String)

    @Autowired lateinit var certificateRequests: org.stuvvion.einvoicing.certificate.enrollment.application.CertificateRequestService

    @Test
    fun `solicitud de certificado a Uanataca - idempotente, una abierta por emisor, seguimiento hasta ISSUED y aislamiento`() {
        val owner = client(CERT_ORG, "OWNER")
        val issuer = id(owner, "/api/v1/issuers", mapOf("taxId" to "1710034065001", "legalName" to "TITULAR", "matrixAddress" to "QUITO", "environment" to 1))
        val uri = "/api/v1/issuers/$issuer/certificate-requests"
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1)
        fun form(city: String = "Quito") = MultipartBodyBuilder().apply {
            part("data", """{"productId":"$PRODUCT","idType":"CEDULA","identification":"1710034065","fingerprintCode":"V1234","names":"Ana","lastName1":"Paz","birthDate":"1990-05-15",
                "nationality":"Ecuatoriana","sex":"MUJER","phone":"0984123456","email":"ana@example.com","province":"Pichincha","city":"$city","address":"Colón","dataConsent":true}""", MediaType.APPLICATION_JSON)
            listOf("frontIdentification", "backIdentification", "selfie").forEach { n ->
                part(n, object : org.springframework.core.io.ByteArrayResource(jpeg) { override fun getFilename() = "$n.jpg" })
            }
        }.build()
        fun submit(c: WebTestClient, key: String, city: String = "Quito") = c.post().uri(uri).header("Idempotency-Key", key)
            .contentType(MediaType.MULTIPART_FORM_DATA).body(BodyInserters.fromMultipartData(form(city))).exchange()

        owner.get().uri("/api/v1/certificate-products").exchange().expectStatus().isOk.expectBody().jsonPath("$[0].id").isEqualTo(PRODUCT).jsonPath("$[0].price").doesNotExist()
        submit(client(CERT_ORG, "MEMBER"), "k1").expectStatus().isForbidden
        submit(client(orgA, "OWNER"), "k1").expectStatus().isForbidden
        repeat(2) { submit(owner, "k1").expectStatus().isAccepted.expectBody().jsonPath("$.status").isEqualTo("IN_REVIEW").jsonPath("$.providerReference").isEqualTo(REQUEST_REF) }
        submit(owner, "k1", "Loja").expectStatus().isEqualTo(409)
        submit(owner, "k2").expectStatus().isEqualTo(409)
        assertEquals(1, certificateSubmissions.get(), "una sola compra")

        assertEquals(1, kotlinx.coroutines.runBlocking { certificateRequests.poll() })
        assertEquals(0, kotlinx.coroutines.runBlocking { certificateRequests.poll() })
        owner.get().uri(uri).exchange().expectStatus().isOk.expectBody().jsonPath("$[0].status").isEqualTo("ISSUED")
        client(orgA, "OWNER").get().uri(uri).exchange().expectStatus().isNotFound
    }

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
        // Códigos automáticos de catálogo con el nombre de la empresa, y numeración que ya venía de otro sistema.
        fun product(name: String) = id(owner, "/api/v1/catalog", mapOf("name" to name, "unitPrice" to 1, "companyName" to "stuvvion"))
        product("A"); product("B")
        owner.get().uri("/api/v1/catalog").exchange().expectStatus().isOk.expectBody()
            .jsonPath("$.items[0].code").isEqualTo("STV-0001").jsonPath("$.items[1].code").isEqualTo("STV-0002")
        // Carga masiva desde Excel: crea con código automático y, al repetirla, actualiza por nombre sin duplicar.
        fun importItems(price: String) = owner.post().uri("/api/v1/catalog/import/file?companyName=stuvvion").contentType(MediaType.APPLICATION_OCTET_STREAM)
            .bodyValue(org.stuvvion.einvoicing.shared.Spreadsheet.write(listOf(
                listOf("codigo", "nombre", "tipo", "precio", "iva"), listOf("", "Cargado", "SERVICIO", price, "0.15"), listOf("", "Malo", "", "x", ""),
            ))).exchange().expectStatus().isOk.expectBody()
        importItems("10,50").jsonPath("$.created").isEqualTo(1).jsonPath("$.errors.length()").isEqualTo(1)
        importItems("12").jsonPath("$.created").isEqualTo(0).jsonPath("$.updated").isEqualTo(1)
        owner.get().uri("/api/v1/catalog?q=Cargado").exchange().expectStatus().isOk.expectBody()
            .jsonPath("$.total").isEqualTo(1).jsonPath("$.items[0].code").isEqualTo("STV-0003").jsonPath("$.items[0].vatRate").isEqualTo("FIFTEEN")
        // Ficha con descripción e imagen; archivar, filtrar y restaurar.
        val png = java.io.ByteArrayOutputStream().also {
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", it)
        }.toByteArray()
        val full = id(owner, "/api/v1/catalog", mapOf("code" to "FICHA", "name" to "Ficha", "unitPrice" to 2, "description" to " Detalle ", "image" to Base64.getEncoder().encodeToString(png)))
        owner.get().uri("/api/v1/catalog/$full").exchange().expectStatus().isOk.expectBody()
            .jsonPath("$.description").isEqualTo("Detalle").jsonPath("$.hasImage").isEqualTo(true)
        owner.get().uri("/api/v1/catalog/$full/image").exchange().expectStatus().isOk.expectBody()
            .jsonPath("$.type").isEqualTo("image/png").jsonPath("$.image").isEqualTo(Base64.getEncoder().encodeToString(png))
        // Un cliente antiguo que no envía los campos nuevos no los borra; vacío sí.
        fun put(extra: Map<String, Any>) = owner.put().uri("/api/v1/catalog/$full").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(mapOf("code" to "FICHA", "name" to "Ficha 2", "unitPrice" to 2) + extra).exchange().expectStatus().isOk.expectBody()
        put(emptyMap()).jsonPath("$.description").isEqualTo("Detalle").jsonPath("$.hasImage").isEqualTo(true)
        put(mapOf("description" to "", "image" to "")).jsonPath("$.description").isEmpty.jsonPath("$.hasImage").isEqualTo(false)
        owner.put().uri("/api/v1/catalog/$full").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(mapOf("code" to "FICHA", "name" to "X", "image" to Base64.getEncoder().encodeToString("no soy imagen".toByteArray())))
            .exchange().expectStatus().isEqualTo(422)
        owner.delete().uri("/api/v1/catalog/$full").exchange().expectStatus().isNoContent
        owner.get().uri("/api/v1/catalog?q=FICHA").exchange().expectBody().jsonPath("$.total").isEqualTo(0)
        owner.get().uri("/api/v1/catalog?q=FICHA&status=ARCHIVED").exchange().expectBody().jsonPath("$.total").isEqualTo(1)
        put(emptyMap()).jsonPath("$.active").isEqualTo(false)
        owner.post().uri("/api/v1/catalog/$full/restore").exchange().expectStatus().isNoContent
        owner.get().uri("/api/v1/catalog?q=FICHA").exchange().expectBody().jsonPath("$.total").isEqualTo(1)
        // Ficha comercial: se guarda normalizada, se busca por código de barras, sin enviarla no se borra y se valida.
        put(mapOf("details" to mapOf("barcode" to " 7861234567890 ", "category" to "Bebidas", "unit" to "caja", "priceLists" to listOf(mapOf("name" to "Mayorista", "price" to 1.5)))))
            .jsonPath("$.details.barcode").isEqualTo("7861234567890").jsonPath("$.details.unit").isEqualTo("CAJA").jsonPath("$.details.priceLists[0].price").isEqualTo(1.5)
        put(emptyMap()).jsonPath("$.details.category").isEqualTo("Bebidas")
        owner.get().uri("/api/v1/catalog?q=7861234567890").exchange().expectBody().jsonPath("$.total").isEqualTo(1)
        owner.put().uri("/api/v1/catalog/$full").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(mapOf("code" to "FICHA", "name" to "X", "details" to mapOf("maxDiscountPct" to 120))).exchange().expectStatus().isEqualTo(422)
        // Excel con las columnas nuevas; una celda vacía conserva lo guardado.
        fun importSheet(vararg cells: String) = owner.post().uri("/api/v1/catalog/import/file").contentType(MediaType.APPLICATION_OCTET_STREAM)
            .bodyValue(org.stuvvion.einvoicing.shared.Spreadsheet.write(listOf(org.stuvvion.einvoicing.catalog.application.TEMPLATE_HEADER, cells.toList())))
            .exchange().expectStatus().isOk.expectBody().jsonPath("$.errors.length()").isEqualTo(0)
        importSheet("FICHA", "Ficha 2", "PRODUCTO", "2", "15", "PROV-1", "", "Marca X", "Texto", "", "", "", "a, b", "", "", "", "0", "0,50", "", "NO", "", "")
        owner.get().uri("/api/v1/catalog/$full").exchange().expectBody().jsonPath("$.details.category").isEqualTo("Bebidas")
            .jsonPath("$.details.brand").isEqualTo("Marca X").jsonPath("$.details.tags.length()").isEqualTo(2).jsonPath("$.details.allowDiscount").isEqualTo(false)
            .jsonPath("$.details.standardCost").isEqualTo(0.5).jsonPath("$.details.quantityDecimals").isEqualTo(0).jsonPath("$.description").isEqualTo("Texto")
        val sequences = "/api/v1/issuers/$issuer/emission-points/$point/sequences"
        for (last in listOf(150, 3)) owner.put().uri(sequences).contentType(MediaType.APPLICATION_JSON)
            .bodyValue(mapOf("last" to mapOf("01" to last))).exchange().expectStatus().isNoContent
        owner.get().uri(sequences).exchange().expectStatus().isOk.expectBody().jsonPath("$.last['01']").isEqualTo(150)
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

        // Pruebas y producción: solo OWNER; producción exige certificado vigente (aquí ya cargado).
        fun env(role: String, value: Int) = client(orgA, role).put().uri("/api/v1/issuers/$issuer/environment")
            .contentType(MediaType.APPLICATION_JSON).bodyValue(mapOf("environment" to value)).exchange()
        env("MEMBER", 2).expectStatus().isForbidden
        env("OWNER", 3).expectStatus().isEqualTo(422)
        env("OWNER", 2).expectStatus().isNoContent
        env("OWNER", 1).expectStatus().isNoContent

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
        // El comprador queda guardado en Contactos sin registrarlo a mano.
        member.get().uri("/api/v1/contacts?q=1710034065").exchange().expectStatus().isOk.expectBody()
            .jsonPath("$.total").isEqualTo(1).jsonPath("$.items[0].legalName").isEqualTo("JUAN PEREZ")
            .jsonPath("$.items[0].email").isEqualTo("cliente@example.com")
        val docId = first["id"] as String
        assertEquals(docId, emit()["id"], "misma Idempotency-Key => mismo comprobante")
        member.get().uri("/api/v1/documents/stats?from=${LocalDate.now(java.time.ZoneId.of("America/Guayaquil"))}").exchange().expectStatus().isOk
            .expectBody().jsonPath("$[0].documentType").isEqualTo("01").jsonPath("$[0].count").isEqualTo(1)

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

        // Marca del emisor y factura recurrente: SQL real y emisión por el programador.
        val issuerId = db.sql("SELECT issuer_id FROM einvoicing.fiscal_document WHERE id = :i").bind("i", UUID.fromString(docId.toString()))
            .map { r -> r.get("issuer_id", UUID::class.java)!! }.one().block()!!
        client(orgA, "OWNER").put().uri("/api/v1/issuers/$issuerId/branding").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(mapOf("email" to "ventas@tienda.ec", "phone" to "099")).exchange().expectStatus().isOk
        member.get().uri("/api/v1/issuers/$issuerId/branding").exchange().expectStatus().isOk.expectBody().jsonPath("$.email").isEqualTo("ventas@tienda.ec")
        val today = LocalDate.now(java.time.ZoneId.of("America/Guayaquil")).toString()
        val recurring = mapOf("name" to "Mensualidad", "frequency" to "MONTHLY", "start" to today, "invoice" to mapOf(
            "emissionPointId" to point, "issueDate" to today, "buyer" to mapOf("idType" to "07", "id" to "9999999999999", "name" to "CONSUMIDOR FINAL"),
            "lines" to listOf(mapOf("mainCode" to "A", "description" to "Servicio", "quantity" to 1, "unitPrice" to 10, "vat" to "FIFTEEN")),
            "payments" to listOf(mapOf("method" to "01", "total" to 11.50)),
        ))
        id(member, "/api/v1/recurring-invoices", recurring)
        kotlinx.coroutines.runBlocking { recurringService.runDue(); recurringService.runDue() }
        member.get().uri("/api/v1/recurring-invoices").exchange().expectStatus().isOk.expectBody()
            .jsonPath("$[0].lastDocumentId").isNotEmpty.jsonPath("$[0].lastError").isEmpty
            .jsonPath("$[0].nextRun").isEqualTo(LocalDate.parse(today).plusMonths(1).toString())

        // Proforma: numerada, en PDF y convertible una sola vez.
        val quoteId = id(member, "/api/v1/quotes", mapOf("validUntil" to today, "invoice" to recurring["invoice"]))
        val pdf = member.get().uri("/api/v1/quotes/$quoteId/pdf").exchange().expectStatus().isOk.expectBody().returnResult().responseBody!!
        assertEquals("%PDF", String(pdf.copyOf(4)))
        fun convert() = member.post().uri("/api/v1/quotes/$quoteId/invoice").exchange().expectStatus().isOk
            .expectBody(Map::class.java).returnResult().responseBody!!["documentId"]
        assertEquals(convert(), convert())
        member.delete().uri("/api/v1/quotes/$quoteId").exchange().expectStatus().isNotFound

        // Compras importadas, resumen de impuestos y ATS válido contra el XSD del SRI.
        val month = today.substring(0, 7)
        fun report(path: String) = member.get().uri("/api/v1/$path?issuerId=$issuerId&month=$month").exchange().expectStatus().isOk
        val own = received.map { String(it, Charsets.UTF_8) }.first()
        val ruc = Regex("<ruc>(\\d{13})</ruc>").find(own)!!.groupValues[1]
        // Una factura de proveedor dirigida al emisor.
        val bought = own.substringAfter("?>").replace("<ruc>$ruc</ruc>", "<ruc>0990000000001</ruc>")
            .replace(Regex("<identificacionComprador>[^<]*</identificacionComprador>"), "<identificacionComprador>$ruc</identificacionComprador>")
        fun importPurchase() = member.post().uri("/api/v1/purchases").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(mapOf("issuerId" to issuerId, "xml" to bought)).exchange().expectStatus().isOk
            .expectBody(Map::class.java).returnResult().responseBody!!["imported"]
        assertEquals(true, importPurchase())
        assertEquals(false, importPurchase())
        report("purchases").expectBody().jsonPath("$.length()").isEqualTo(1)
        report("reports/summary").expectBody().jsonPath("$.purchasesVat").isNotEmpty.jsonPath("$.salesVat").isNotEmpty
        val ats = String(report("reports/ats").expectBody().returnResult().responseBody!!)
        assert("<detalleCompras>" in ats && "<detalleVentas>" in ats) { ats }

        // Claves de API: opera como MEMBER con el decodificador real; revocada deja de servir.
        member.post().uri("/api/v1/api-keys").contentType(MediaType.APPLICATION_JSON).bodyValue(mapOf("name" to "tienda")).exchange().expectStatus().isForbidden
        val created = owner.post().uri("/api/v1/api-keys").contentType(MediaType.APPLICATION_JSON).bodyValue(mapOf("name" to "tienda"))
            .exchange().expectStatus().isCreated.expectBody(Map::class.java).returnResult().responseBody!!
        val plain = WebTestClient.bindToApplicationContext(ctx).apply(org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.springSecurity()).configureClient().build()
        fun withKey() = plain.get().uri("/api/v1/invoices/$docId").header("Authorization", "Bearer ${created["key"]}").exchange()
        withKey().expectStatus().isOk
        plain.get().uri("/api/v1/api-keys").header("Authorization", "Bearer ${created["key"]}").exchange().expectStatus().isForbidden
        owner.delete().uri("/api/v1/api-keys/${created["id"]}").exchange().expectStatus().isNoContent
        withKey().expectStatus().isUnauthorized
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
    }
}
