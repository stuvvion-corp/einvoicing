package org.stuvvion.stuvfact.core.auth

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import org.stuvvion.stuvfact.core.config.EnvironmentConfig
import org.stuvvion.stuvfact.core.http.ApiJson
import org.stuvvion.stuvfact.core.http.toApiError
import org.stuvvion.stuvfact.core.time.nowMillis

@Serializable private class CredentialsBody(val email: String, val password: String)
@Serializable private class RefreshBody(val refreshToken: String)
@Serializable private class EmailBody(val email: String)
@Serializable private class ResetBody(val token: String, val newPassword: String)

/** Customer token answer from Management (`expiresInSeconds`; `expiresIn` accepted for compatibility). */
@Serializable
private class TokenAnswer(
    val accessToken: String,
    val refreshToken: String,
    val expiresIn: Long? = null,
    val expiresInSeconds: Long? = null,
)

/**
 * Client for Management's customer authentication (`/api/v1/tenant/auth/...`), the only identity service.
 * This product never authenticates people itself. Every failure is thrown as [AuthException];
 * Management answers generically on purpose (no user enumeration).
 */
class AuthApi(
    private val config: EnvironmentConfig,
    private val http: HttpClient,
    private val now: () -> Long = ::nowMillis,
) {
    private fun url(suffix: String) = "${config.authBaseUrl}/$AUTH_PATH/$suffix"

    suspend fun login(email: String, password: String): AuthTokens =
        send(url("login"), ApiJson.encodeToString(CredentialsBody.serializer(), CredentialsBody(email.trim(), password))).toTokens()

    suspend fun refresh(refreshToken: String): AuthTokens =
        send(url("refresh"), ApiJson.encodeToString(RefreshBody.serializer(), RefreshBody(refreshToken))).toTokens()

    /** Revokes the server-side session. Best effort: callers clear local credentials regardless. */
    suspend fun logout(accessToken: String) {
        send(url("logout"), "{}", accessToken)
    }

    suspend fun forgotPassword(email: String) {
        send(url("forgot-password"), ApiJson.encodeToString(EmailBody.serializer(), EmailBody(email.trim())))
    }

    suspend fun resetPassword(token: String, newPassword: String) {
        send(url("reset-password"), ApiJson.encodeToString(ResetBody.serializer(), ResetBody(token.trim(), newPassword)))
    }

    private suspend fun HttpResponse.toTokens(): AuthTokens {
        val r = body<TokenAnswer>()
        return AuthTokens(r.accessToken, r.refreshToken, now() + (r.expiresInSeconds ?: r.expiresIn ?: 300) * 1000)
    }

    private suspend fun send(url: String, json: String, bearer: String? = null): HttpResponse {
        val response = try {
            http.post(url) {
                contentType(ContentType.Application.Json)
                if (bearer != null) bearerAuth(bearer)
                setBody(TextContent(json, ContentType.Application.Json))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw AuthException(0, e.toApiError().message)
        }
        if (!response.status.isSuccess()) throw AuthException(response.status.value, response.toApiError().message)
        return response
    }

    companion object {
        const val AUTH_PATH = "api/v1/tenant/auth"
    }
}
