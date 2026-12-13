package org.stuvvion.stuvfact.core

import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import org.stuvvion.stuvfact.core.http.ApiError
import org.stuvvion.stuvfact.core.http.ApiResult
import org.stuvvion.stuvfact.core.http.callApi

@Serializable
class Pong(val ok: Boolean)

class ApiErrorTest {
    private val problem = headersOf(HttpHeaders.ContentType, "application/problem+json")

    @Test
    fun successDecodes() = runTest {
        val c = mockClient { respond("""{"ok":true,"extra":1}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }
        val r = c.callApi<Pong> { get("x") }
        assertEquals(true, assertIs<ApiResult.Success<Pong>>(r).value.ok)
    }

    @Test
    fun conflictMapsProblemDetail() = runTest {
        val c = mockClient { respond("""{"title":"Conflict","status":409,"detail":"version"}""", HttpStatusCode.Conflict, problem) }
        val e = assertIs<ApiResult.Failure>(c.callApi<Pong> { get("x") }).error
        assertEquals("version", assertIs<ApiError.Conflict>(e).message)
    }

    @Test
    fun rateLimitedReadsRetryAfter() = runTest {
        val c = mockClient { respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "7")) }
        val e = assertIs<ApiResult.Failure>(c.callApi<Pong> { get("x") }).error
        assertEquals(7, assertIs<ApiError.RateLimited>(e).retryAfterSeconds)
    }

    @Test
    fun serverErrorMaps() = runTest {
        val c = mockClient { respond("", HttpStatusCode.BadGateway) }
        assertIs<ApiError.Server>(assertIs<ApiResult.Failure>(c.callApi<Pong> { get("x") }).error)
    }

    @Test
    fun validationIncludesFieldErrors() = runTest {
        val c = mockClient {
            respond("""{"status":422,"detail":"solicitud inválida","errors":["buyer.id: no debe estar vacío"]}""", HttpStatusCode.UnprocessableEntity, problem)
        }
        val r = c.callApi<Pong> { get("x") }
        val e = assertIs<ApiError.Validation>(assertIs<ApiResult.Failure>(r).error)
        assertEquals("solicitud inválida: buyer.id: no debe estar vacío", e.message)
    }
}
