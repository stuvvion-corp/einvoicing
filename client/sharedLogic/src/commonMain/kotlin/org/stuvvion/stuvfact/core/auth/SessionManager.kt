package org.stuvvion.stuvfact.core.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.stuvvion.stuvfact.core.time.nowMillis

/**
 * Single source of truth for the session on Android, iOS and Web.
 * People sign in with email + password against Management (customer realm); the product backend only validates the token.
 */
class SessionManager(
    private val auth: AuthApi,
    private val tokenStore: TokenStore,
    private val now: () -> Long = ::nowMillis,
) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Unknown)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val mutex = Mutex()
    private var cached: AuthTokens? = null

    /** Startup: restores the stored session if there is one. */
    suspend fun start() = restore()

    suspend fun restore() {
        mutex.withLock {
            val tokens = tokenStore.load()
            if (tokens == null) { _state.value = SessionState.SignedOut(); return }
            if (!tokens.isExpired(now())) { cached = tokens; _state.value = signedIn(tokens); return }
            try {
                val refreshed = refreshLocked(tokens)
                _state.value = if (refreshed != null) signedIn(refreshed) else SessionState.SignedOut("La sesión expiró")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Transient failure (network): tokens are kept so a retry can succeed.
                _state.value = SessionState.SignedOut("No se pudo restaurar la sesión")
            }
        }
    }

    suspend fun signIn(email: String, password: String) {
        if (email.isBlank() || password.isEmpty()) { _state.value = SessionState.SignedOut("Ingresa tu correo y contraseña"); return }
        _state.value = SessionState.SigningIn
        try {
            store(auth.login(email, password))
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthException) {
            _state.value = SessionState.SignedOut(messageFor(e))
        } catch (e: Exception) {
            _state.value = SessionState.SignedOut("No se pudo iniciar sesión. Inténtalo de nuevo.")
        }
    }

    /** Adopts tokens obtained elsewhere (web shared sign-in with Management). */
    suspend fun adopt(tokens: AuthTokens) = store(tokens)

    /** Access token valid for Ktor; renews proactively when about to expire. */
    suspend fun currentTokens(): AuthTokens? {
        val tokens = cached ?: tokenStore.load()?.also { cached = it } ?: return null
        return if (tokens.isExpired(now())) refreshAfterUnauthorized(tokens.accessToken) else tokens
    }

    /** On 401: renews once even with concurrent requests. */
    suspend fun refreshAfterUnauthorized(staleAccessToken: String?): AuthTokens? = mutex.withLock {
        val current = cached ?: tokenStore.load() ?: return@withLock null
        if (staleAccessToken != null && current.accessToken != staleAccessToken) return@withLock current
        try {
            val refreshed = refreshLocked(current)
            if (refreshed == null) _state.value = SessionState.SignedOut("La sesión expiró")
            refreshed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null // transient failure: the session is kept
        }
    }

    suspend fun signOut() {
        val access = mutex.withLock {
            val t = cached ?: tokenStore.load()
            cached = null
            tokenStore.clear()
            _state.value = SessionState.SignedOut()
            t?.accessToken
        }
        if (access != null) {
            // Best effort: the local session is already gone; the server session also expires by itself.
            try { auth.logout(access) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    /** Must be called with the mutex held. Returns null when the refresh token is no longer valid. */
    private suspend fun refreshLocked(current: AuthTokens): AuthTokens? {
        val rt = current.refreshToken ?: run { clearLocked(); return null }
        return try {
            val tokens = auth.refresh(rt)
            tokenStore.save(tokens)
            cached = tokens
            tokens
        } catch (e: AuthException) {
            if (e.isRejected) { clearLocked(); null } else throw e
        }
    }

    private suspend fun store(tokens: AuthTokens) {
        mutex.withLock {
            tokenStore.save(tokens)
            cached = tokens
        }
        _state.value = signedIn(tokens)
    }

    private fun clearLocked() { cached = null; tokenStore.clear() }

    private fun signedIn(tokens: AuthTokens): SessionState =
        SessionState.SignedIn(parseSessionUser(tokens.accessToken) ?: SessionUser("unknown", "unknown", null, null, emptyList()))

    private fun messageFor(e: AuthException): String = when {
        e.status == 0 -> "No se puede conectar con el servidor. Revisa tu conexión."
        e.isRateLimited -> "Demasiados intentos. Espera un momento e inténtalo de nuevo."
        e.status == 401 -> "Correo o contraseña incorrectos"
        e.status == 403 -> "Esta cuenta no puede iniciar sesión. Contacta a tu administrador."
        e.status in 500..599 -> "El servicio no está disponible. Inténtalo más tarde."
        else -> e.message ?: "No se pudo iniciar sesión"
    }
}
