package org.stuvvion.stuvfact.features

import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.stuvvion.stuvfact.core.http.ApiError
import org.stuvvion.stuvfact.core.http.ApiResult
import org.stuvvion.stuvfact.core.mockClient
import org.stuvvion.stuvfact.features.invoicing.Buyer
import org.stuvvion.stuvfact.features.invoicing.DocumentFilter
import org.stuvvion.stuvfact.features.invoicing.EmitInvoiceRequest
import org.stuvvion.stuvfact.features.invoicing.InvoiceLine
import org.stuvvion.stuvfact.features.invoicing.InvoicePayment
import org.stuvvion.stuvfact.features.invoicing.InvoicingApi

class InvoicingApiTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val doc = """{"id":"d1","accessKey":"k","documentType":"01","environment":1,"sequential":7,"state":"VALIDATING","taxStatus":"NONE","total":11.50,"createdAt":"2026-01-01T00:00:00Z"}"""

    @Test
    fun emitSendsIdempotencyKeyAndAmountsAsJsonNumbers() = runTest {
        var key: String? = null
        var body = ""
        var method: HttpMethod? = null
        val api = InvoicingApi(mockClient { req ->
            key = req.headers["Idempotency-Key"]; method = req.method; body = req.body.toByteArray().decodeToString()
            respond(doc, HttpStatusCode.Accepted, json)
        })
        val req = EmitInvoiceRequest("p1", "2026-01-01", Buyer("07", "9999999999999", "CONSUMIDOR FINAL"),
            listOf(InvoiceLine("A", "a", "1", "10.00", "0", "FIFTEEN")), listOf(InvoicePayment("01", "11.50")))
        val r = api.emitInvoice(req, "key-1")
        val d = assertIs<ApiResult.Success<*>>(r).value as org.stuvvion.stuvfact.features.invoicing.FiscalDocument
        assertEquals("key-1", key)
        assertEquals(HttpMethod.Post, method)
        assertTrue(body.contains("\"unitPrice\":10.00") && body.contains("\"total\":11.50") && body.contains("\"quantity\":1"), body)
        assertFalse(body.contains("\"unitPrice\":\""), body)
        assertEquals("11.50", d.total)
        assertFalse(d.isFinal)
    }

    @Test
    fun searchSendsOnlyGivenFilters() = runTest {
        var path = ""; var query = ""
        val api = InvoicingApi(mockClient { req ->
            path = req.url.encodedPath; query = req.url.encodedQuery
            respond("""{"items":[],"total":0}""", HttpStatusCode.OK, json)
        })
        api.searchDocuments(DocumentFilter(state = "AUTHORIZED", q = "ana", limit = 10, offset = 20))
        assertEquals("/api/v1/documents/search", path)
        assertTrue(query.contains("state=AUTHORIZED") && query.contains("q=ana") && query.contains("limit=10") && query.contains("offset=20"), query)
        assertFalse(query.contains("type=") || query.contains("from="), query)
    }

    @Test
    fun validationProblemListsFieldErrors() = runTest {
        val api = InvoicingApi(mockClient {
            respond("""{"title":"Validación","status":422,"detail":"Solicitud inválida","errors":["la suma de pagos no coincide con el total"]}""",
                HttpStatusCode.UnprocessableEntity, headersOf(HttpHeaders.ContentType, "application/problem+json"))
        })
        val f = assertIs<ApiResult.Failure>(api.document("d1"))
        assertIs<ApiError.Validation>(f.error)
        assertTrue(f.error.message.contains("la suma de pagos"), f.error.message)
    }

    @Test
    fun pathSegmentsAreEncoded() = runTest {
        var path = ""
        val api = InvoicingApi(mockClient { req -> path = req.url.encodedPath; respond(doc, HttpStatusCode.OK, json) })
        api.document("a/b")
        assertEquals("/api/v1/invoices/a%2Fb", path)
    }

    @Test
    fun certificateUploadIsMultipartAndRejectsEmptyInput() = runTest {
        var contentType = ""
        var method: HttpMethod? = null
        val api = InvoicingApi(mockClient { req ->
            contentType = req.body.contentType?.toString().orEmpty(); method = req.method
            respond("""{"subject":"CN=X","serialHex":"01","notBefore":"2026-01-01T00:00:00Z","notAfter":"2027-01-01T00:00:00Z","keyAlgorithm":"RSA","fingerprintSha256":"ab","daysToExpiry":200,"expiringSoon":false}""", HttpStatusCode.OK, json)
        })
        assertIs<ApiResult.Failure>(api.uploadCertificate("i1", ByteArray(0), "x"))
        val ok = api.uploadCertificate("i1", byteArrayOf(1, 2, 3), "secreto")
        assertIs<ApiResult.Success<*>>(ok)
        assertEquals(HttpMethod.Put, method)
        assertTrue(contentType.startsWith("multipart/form-data"), contentType)
    }
}
