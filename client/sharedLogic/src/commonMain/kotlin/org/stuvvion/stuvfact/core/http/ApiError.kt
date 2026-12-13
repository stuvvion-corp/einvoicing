package org.stuvvion.stuvfact.core.http

import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** application/problem+json del backend. */
@Serializable
class Problem(
    val type: String? = null,
    val title: String? = null,
    val status: Int? = null,
    val detail: String? = null,
    val instance: String? = null,
    /** Errores de validación por campo (`errors` en el ProblemDetail del backend). */
    val errors: List<String>? = null,
)

sealed class ApiError {
    abstract val message: String

    data class Network(override val message: String) : ApiError()
    data object Timeout : ApiError() { override val message: String = "Tiempo de espera agotado" }
    data class Unauthorized(override val message: String) : ApiError()
    data class Forbidden(override val message: String) : ApiError()
    data class NotFound(override val message: String) : ApiError()
    /** 409: `expectedVersion` desactualizada u otro conflicto. */
    data class Conflict(override val message: String) : ApiError()
    data class RateLimited(val retryAfterSeconds: Int?, override val message: String) : ApiError()
    data class Validation(override val message: String) : ApiError()
    data class Server(val status: Int, override val message: String) : ApiError()
    data class Unknown(val status: Int?, override val message: String) : ApiError()
}

sealed class ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>()
    data class Failure(val error: ApiError) : ApiResult<Nothing>()

    fun getOrNull(): T? = (this as? Success)?.value
}

val ApiJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
    coerceInputValues = true // enums desconocidos del backend caen al valor por defecto (UNKNOWN)
}

suspend fun HttpResponse.toApiError(): ApiError {
    val problem = runCatching { ApiJson.decodeFromString<Problem>(bodyAsText()) }.getOrNull()
    val code = status.value
    val base = problem?.detail ?: problem?.title ?: "HTTP $code"
    val msg = problem?.errors?.takeIf { it.isNotEmpty() }?.let { "$base: ${it.joinToString("; ")}" } ?: base
    return when {
        code == 401 -> ApiError.Unauthorized(msg)
        code == 403 -> ApiError.Forbidden(msg)
        code == 404 -> ApiError.NotFound(msg)
        code == 409 -> ApiError.Conflict(msg)
        code == 429 -> ApiError.RateLimited(headers[HttpHeaders.RetryAfter]?.toIntOrNull(), msg)
        code == 400 || code == 422 -> ApiError.Validation(msg)
        code in 500..599 -> ApiError.Server(code, msg)
        else -> ApiError.Unknown(code, msg)
    }
}

fun Throwable.toApiError(): ApiError = when (this) {
    is HttpRequestTimeoutException -> ApiError.Timeout
    else -> ApiError.Network(message ?: "Error de red")
}

/** Mensaje para la persona usuaria. Conflict y Validation conservan el detalle del backend (409 de versión, reglas de negocio). */
fun ApiError.userMessage(): String = when (this) {
    is ApiError.Network -> "Sin conexión con el servidor"
    ApiError.Timeout -> "El servidor tardó demasiado en responder"
    is ApiError.Unauthorized -> "Sesión no válida. Inicia sesión nuevamente"
    is ApiError.Forbidden -> "No tienes permisos para esta operación"
    is ApiError.NotFound -> "Recurso no encontrado"
    is ApiError.Conflict -> if (message.startsWith("HTTP ")) "El registro cambió. Recarga e inténtalo de nuevo" else message
    is ApiError.RateLimited -> "Demasiadas solicitudes" + (retryAfterSeconds?.let { ". Reintenta en $it s" } ?: "")
    is ApiError.Validation -> message
    is ApiError.Server -> "Error del servidor ($status)"
    is ApiError.Unknown -> message
}
