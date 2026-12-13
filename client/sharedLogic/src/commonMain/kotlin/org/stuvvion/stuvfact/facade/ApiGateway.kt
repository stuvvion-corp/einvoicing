package org.stuvvion.stuvfact.facade

import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlin.js.JsExport
import kotlinx.coroutines.CancellationException
import org.stuvvion.stuvfact.core.http.toApiError
import org.stuvvion.stuvfact.di.AppContainer

/** status 0 = fallo de red/timeout. `errorMessage` viene del problem+json del backend o del cliente. */
@JsExport
class ApiResponse(val status: Int, val body: String, val errorMessage: String?)

/** Núcleo de la pasarela HTTP autenticada (Bearer + refresh + correlation id). Lo envuelven Web (Promise) e iOS (callback). */
internal class ApiGatewayCore(private val container: AppContainer) {
    /** [accept] sustituye `application/json` (p. ej. `text/html`, `application/xml`, `text/csv` para descargas). */
    suspend fun execute(method: String, path: String, body: String?, idempotencyKey: String? = null, accept: String? = null): ApiResponse = try {
        val response = container.apiClient.request(path.trimStart('/')) {
            this.method = HttpMethod.parse(method.uppercase())
            if (idempotencyKey != null) header("Idempotency-Key", idempotencyKey)
            if (accept != null) header(HttpHeaders.Accept, accept)
            if (body != null) setBody(TextContent(body, ContentType.Application.Json))
        }
        if (response.status.isSuccess()) ApiResponse(response.status.value, response.bodyAsText(), null)
        else ApiResponse(response.status.value, "", response.toApiError().message)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        ApiResponse(0, "", e.toApiError().message)
    }
}
