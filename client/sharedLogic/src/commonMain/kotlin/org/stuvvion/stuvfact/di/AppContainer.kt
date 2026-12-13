package org.stuvvion.stuvfact.di

import io.ktor.client.HttpClient
import org.stuvvion.stuvfact.core.auth.AuthApi
import org.stuvvion.stuvfact.core.auth.SessionManager
import org.stuvvion.stuvfact.core.auth.TokenStore
import org.stuvvion.stuvfact.core.config.EnvironmentConfig
import org.stuvvion.stuvfact.core.http.createApiHttpClient
import org.stuvvion.stuvfact.core.http.createAuthHttpClient
import org.stuvvion.stuvfact.core.storage.SecureStorage
import org.stuvvion.stuvfact.core.time.nowMillis
import org.stuvvion.stuvfact.facade.SessionFacade
import org.stuvvion.stuvfact.features.invoicing.InvoicingApi

/**
 * Manual composition (no DI framework): exportable to Swift/JS with no extra dependencies.
 * Each platform provides only a [SecureStorage].
 */
class AppContainer(
    val config: EnvironmentConfig,
    secureStorage: SecureStorage,
) {
    internal val now: () -> Long = ::nowMillis

    private val authHttp: HttpClient = createAuthHttpClient(config)

    val auth = AuthApi(config, authHttp)

    val session: SessionManager = SessionManager(auth = auth, tokenStore = TokenStore(secureStorage))

    /** Authenticated HTTP client for the e-invoicing API. */
    val apiClient: HttpClient by lazy { createApiHttpClient(config, session) }

    /** Facturación electrónica. */
    val invoicing: InvoicingApi by lazy { InvoicingApi(apiClient) }

    /** Full sign-out: revokes the Management session and deletes local credentials. */
    suspend fun signOut() {
        session.signOut()
    }

    /** Facade without advanced Kotlin types for SwiftUI and React. */
    val facade: SessionFacade by lazy { SessionFacade(this) }
}
