package org.stuvvion.stuvfact.core.http

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.call.body
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.plugins.auth.providers.bearer
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import org.stuvvion.stuvfact.core.auth.SessionManager
import org.stuvvion.stuvfact.core.auth.b64url
import org.stuvvion.stuvfact.core.config.EnvironmentConfig
import org.stuvvion.stuvfact.core.platform.secureRandomBytes

private val CorrelationId = createClientPlugin("CorrelationId") {
    onRequest { request, _ ->
        // Formato válido para el backend: [A-Za-z0-9._-]{1,64}
        request.headers.append("X-Correlation-Id", b64url(secureRandomBytes(12)))
    }
}

private fun HttpClientConfig<*>.configureCommon(config: EnvironmentConfig) {
    expectSuccess = false
    install(ContentNegotiation) { json(ApiJson) }
    install(HttpTimeout) {
        connectTimeoutMillis = 10_000
        requestTimeoutMillis = 30_000
    }
    if (!config.isProd) {
        // Solo URL/estado; nunca cuerpos ni Authorization (los cuerpos del endpoint de token contienen secretos).
        install(Logging) {
            logger = object : Logger { override fun log(message: String) { println("[http] $message") } }
            level = LogLevel.INFO
            sanitizeHeader { it.equals(HttpHeaders.Authorization, ignoreCase = true) }
        }
    }
}

/** Client without Bearer: public authentication endpoints (login, refresh, recovery). */
fun createAuthHttpClient(config: EnvironmentConfig): HttpClient = HttpClient { configureCommon(config) }

/** Cliente de la API del producto: base URL por ambiente, Bearer (token de Management) con refresh automático ante 401. */
fun createApiHttpClient(config: EnvironmentConfig, session: SessionManager): HttpClient = HttpClient {
    configureCommon(config)
    install(DefaultRequest) {
        url(config.apiBaseUrl + "/")
        headers.append(HttpHeaders.Accept, "application/json")
    }
    install(CorrelationId)
    install(Auth) {
        bearer {
            loadTokens { session.currentTokens()?.let { BearerTokens(it.accessToken, it.refreshToken) } }
            refreshTokens {
                session.refreshAfterUnauthorized(oldTokens?.accessToken)
                    ?.let { BearerTokens(it.accessToken, it.refreshToken) }
            }
            sendWithoutRequest { true }
        }
    }
}

suspend fun <T> safeApiCall(decode: suspend (HttpResponse) -> T, request: suspend () -> HttpResponse): ApiResult<T> =
    try {
        val response = request()
        if (response.status.isSuccess()) ApiResult.Success(decode(response)) else ApiResult.Failure(response.toApiError())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        ApiResult.Failure(e.toApiError())
    }

/** Uso: `client.callApi<OrganizationPage> { get("api/v1/organizations") }` (rutas relativas, sin "/" inicial). */
suspend inline fun <reified T> HttpClient.callApi(crossinline request: suspend HttpClient.() -> HttpResponse): ApiResult<T> =
    safeApiCall({ it.body<T>() }) { request() }
