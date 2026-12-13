package org.stuvvion.stuvfact.core.auth

import kotlinx.serialization.Serializable

/** Tokens held in memory / secure storage. toString hides values to avoid log leaks. */
@Serializable
class AuthTokens(
    val accessToken: String,
    val refreshToken: String?,
    val expiresAtMs: Long,
) {
    fun isExpired(nowMs: Long, skewMs: Long = 30_000): Boolean = nowMs + skewMs >= expiresAtMs
    override fun toString(): String = "AuthTokens(<redacted>)"
}

/** Failure of an authentication call. `status` 0 = network failure. */
class AuthException(val status: Int, message: String) : Exception(message) {
    val isRejected: Boolean get() = status == 400 || status == 401 || status == 403
    val isRateLimited: Boolean get() = status == 429
}

/** Customer identity read from the Management token (presentation only; the backend is authoritative). */
class SessionUser(
    val userId: String,
    val username: String,
    /** Customer organization (tenant) id: claim `org_id`. */
    val organizationId: String?,
    /** Role inside the organization (OWNER, ADMIN, MEMBER…): claim `role`. */
    val organizationRole: String?,
    val scopes: List<String>,
)

sealed class SessionState {
    data object Unknown : SessionState()
    data object SigningIn : SessionState()
    class SignedOut(val message: String? = null) : SessionState()
    class SignedIn(val user: SessionUser) : SessionState()
}
