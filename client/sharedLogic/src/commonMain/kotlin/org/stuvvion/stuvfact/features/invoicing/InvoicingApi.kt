package org.stuvvion.stuvfact.features.invoicing

import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import org.stuvvion.stuvfact.core.http.ApiResult
import org.stuvvion.stuvfact.core.http.callApi
import org.stuvvion.stuvfact.core.http.safeApiCall

/**
 * API de facturación electrónica (`/api/v1`). El tenant sale del claim `org_id` del token; el cliente nunca lo envía.
 * Emisión: requiere `Idempotency-Key` (reintentar con la misma clave no duplica el comprobante); responde 202 y el envío
 * al SRI es asíncrono, por lo que el estado se consulta con [document].
 */
class InvoicingApi(private val http: HttpClient) {

    // ---- Emisores ------------------------------------------------------------------------------
    suspend fun issuers(): ApiResult<List<Issuer>> = http.callApi { get("$BASE/issuers") }
    suspend fun establishments(issuerId: String): ApiResult<List<Establishment>> = http.callApi { get("$BASE/issuers/${issuerId.seg()}/establishments") }
    suspend fun emissionPoints(issuerId: String): ApiResult<List<EmissionPoint>> = http.callApi { get("$BASE/issuers/${issuerId.seg()}/emission-points") }
    suspend fun certificate(issuerId: String): ApiResult<CertificateStatus> = http.callApi { get("$BASE/issuers/${issuerId.seg()}/certificate") }

    /**
     * Carga el certificado de firma (.p12) del emisor: multipart con partes `p12` y `password`. Solo OWNER. La contraseña
     * viaja una sola vez por TLS; el cliente no la guarda ni la registra.
     */
    suspend fun uploadCertificate(issuerId: String, p12: ByteArray, password: String): ApiResult<CertificateStatus> {
        if (p12.isEmpty() || password.isEmpty()) return ApiResult.Failure(org.stuvvion.stuvfact.core.http.ApiError.Validation("Seleccione el archivo .p12 e ingrese su contraseña"))
        return http.callApi {
            put("$BASE/issuers/${issuerId.seg()}/certificate") {
                setBody(MultiPartFormDataContent(formData {
                    append("p12", p12, Headers.build {
                        append(HttpHeaders.ContentType, "application/x-pkcs12")
                        append(HttpHeaders.ContentDisposition, "filename=\"certificado.p12\"")
                    })
                    append("password", password)
                }))
            }
        }
    }

    /** Solo OWNER (el backend responde 403 a otros roles). */
    suspend fun createIssuer(r: CreateIssuerRequest): ApiResult<IdResponse> = http.callApi { postJson("$BASE/issuers", r) }
    suspend fun createEstablishment(issuerId: String, r: CreateEstablishmentRequest): ApiResult<IdResponse> =
        http.callApi { postJson("$BASE/issuers/${issuerId.seg()}/establishments", r) }
    suspend fun createEmissionPoint(issuerId: String, establishmentId: String, r: CreateEmissionPointRequest): ApiResult<IdResponse> =
        http.callApi { postJson("$BASE/issuers/${issuerId.seg()}/establishments/${establishmentId.seg()}/emission-points", r) }

    // ---- Comprobantes --------------------------------------------------------------------------
    suspend fun searchDocuments(f: DocumentFilter = DocumentFilter()): ApiResult<DocumentSearchPage> = http.callApi {
        get("$BASE/documents/search") {
            parameter("type", f.type); parameter("state", f.state); parameter("q", f.q?.takeIf { it.isNotBlank() })
            parameter("from", f.from); parameter("to", f.to); parameter("environment", f.environment)
            parameter("limit", f.limit); parameter("offset", f.offset)
        }
    }

    suspend fun documentByAccessKey(accessKey: String): ApiResult<DocumentRow> = http.callApi { get("$BASE/documents/by-access-key/${accessKey.seg()}") }

    suspend fun emitInvoice(request: EmitInvoiceRequest, idempotencyKey: String): ApiResult<FiscalDocument> = http.callApi {
        post("$BASE/invoices") {
            header("Idempotency-Key", idempotencyKey)
            contentType(ContentType.Application.Json)
            setBody(request)
        }
    }

    suspend fun document(id: String): ApiResult<FiscalDocument> = http.callApi { get("$BASE/invoices/${id.seg()}") }

    /** Reintenta el envío de un comprobante pendiente (cola de contingencia). */
    suspend fun retry(id: String): ApiResult<Unit> = safeApiCall({ }) { http.post("$BASE/invoices/${id.seg()}/retry") }

    /** RIDE en HTML (representación impresa). */
    suspend fun rideHtml(id: String): ApiResult<String> =
        safeApiCall({ it.bodyAsText() }) { http.get("$BASE/invoices/${id.seg()}/ride") { header(HttpHeaders.Accept, "text/html") } }

    /** XML autorizado (`kind` = XML_AUTHORIZED por defecto). */
    suspend fun xml(id: String, kind: String = "XML_AUTHORIZED"): ApiResult<String> = safeApiCall({ it.bodyAsText() }) {
        http.get("$BASE/invoices/${id.seg()}/xml") { parameter("kind", kind); header(HttpHeaders.Accept, "application/xml") }
    }

    // ---- Anulación -----------------------------------------------------------------------------
    suspend fun voidEligibility(id: String): ApiResult<VoidEligibility> = http.callApi { get("$BASE/invoices/${id.seg()}/void-eligibility") }
    suspend fun voidRequests(id: String): ApiResult<List<VoidRequest>> = http.callApi { get("$BASE/invoices/${id.seg()}/void-requests") }
    suspend fun requestVoid(id: String, reason: String): ApiResult<VoidRequest> =
        http.callApi { postJson("$BASE/invoices/${id.seg()}/void-requests", VoidRequestBody(reason)) }
    suspend fun markVoidFiled(requestId: String, sriReference: String?): ApiResult<VoidRequest> =
        http.callApi { postJson("$BASE/void-requests/${requestId.seg()}/filed", FiledBody(sriReference)) }
    suspend fun voidReceiverDecision(requestId: String, confirmed: Boolean): ApiResult<VoidRequest> =
        http.callApi { postJson("$BASE/void-requests/${requestId.seg()}/receiver-decision", ReceiverDecisionBody(confirmed)) }
    suspend fun cancelVoid(requestId: String): ApiResult<VoidRequest> = http.callApi { post("$BASE/void-requests/${requestId.seg()}/cancel") }

    // ---- Contactos y catálogo ------------------------------------------------------------------
    suspend fun contacts(q: String? = null, limit: Int = 25, offset: Int = 0): ApiResult<ContactPage> =
        http.callApi { get("$BASE/contacts") { parameter("q", q?.takeIf { it.isNotBlank() }); parameter("limit", limit); parameter("offset", offset) } }
    suspend fun createContact(r: ContactRequest): ApiResult<IdResponse> = http.callApi { postJson("$BASE/contacts", r) }
    suspend fun updateContact(id: String, r: ContactRequest): ApiResult<Contact> = http.callApi { putJson("$BASE/contacts/${id.seg()}", r) }
    suspend fun deleteContact(id: String): ApiResult<Unit> = safeApiCall({ }) { http.delete("$BASE/contacts/${id.seg()}") }

    suspend fun catalog(q: String? = null, limit: Int = 25, offset: Int = 0): ApiResult<CatalogPage> =
        http.callApi { get("$BASE/catalog") { parameter("q", q?.takeIf { it.isNotBlank() }); parameter("limit", limit); parameter("offset", offset) } }
    suspend fun createCatalogItem(r: CatalogRequest): ApiResult<IdResponse> = http.callApi { postJson("$BASE/catalog", r) }
    suspend fun updateCatalogItem(id: String, r: CatalogRequest): ApiResult<CatalogItem> = http.callApi { putJson("$BASE/catalog/${id.seg()}", r) }
    suspend fun deleteCatalogItem(id: String): ApiResult<Unit> = safeApiCall({ }) { http.delete("$BASE/catalog/${id.seg()}") }

    // ---- Operación -----------------------------------------------------------------------------
    suspend fun contingency(): ApiResult<ContingencyStatus> = http.callApi { get("$BASE/contingency/status") }

    private suspend inline fun <reified B> HttpClient.postJson(path: String, body: B) = post(path) { contentType(ContentType.Application.Json); setBody(body) }
    private suspend inline fun <reified B> HttpClient.putJson(path: String, body: B) = put(path) { contentType(ContentType.Application.Json); setBody(body) }
    private fun String.seg() = encodeURLPathPart()

    private companion object { const val BASE = "api/v1" }
}
