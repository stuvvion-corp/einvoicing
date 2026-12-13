package org.stuvvion.stuvfact.core.config

enum class AppEnvironment {
    DEV, TEST, PROD;

    companion object {
        /** "QA" is an alias of TEST (Android flavor `qa`, web `.env.qa`, iOS `Qa.xcconfig`). */
        fun parse(value: String): AppEnvironment {
            val v = value.trim().uppercase().let { if (it == "QA") "TEST" else it }
            return entries.firstOrNull { it.name == v } ?: error("Unknown environment '$value' (expected DEV | QA/TEST | PROD)")
        }
    }
}

/**
 * Immutable per-environment configuration, built by each platform from its native mechanism
 * (Android: BuildConfig per flavor, iOS: xcconfig -> Info.plist, Web: Vite .env.<mode>).
 *
 * - [authBaseUrl]: STUVVION Management, the only identity service (customer realm `/api/v1/tenant/auth/`).
 * - [apiBaseUrl]: this product's backend, which only validates Management tokens (JWKS) and never issues them.
 */
class EnvironmentConfig(
    val environment: AppEnvironment,
    authBaseUrl: String,
    apiBaseUrl: String,
) {
    val authBaseUrl: String = authBaseUrl.trim().trimEnd('/')
    val apiBaseUrl: String = apiBaseUrl.trim().trimEnd('/')
    val isProd: Boolean get() = environment == AppEnvironment.PROD

    init {
        require(this.authBaseUrl.isNotEmpty()) { "authBaseUrl is not configured for $environment" }
        require(this.apiBaseUrl.isNotEmpty()) { "apiBaseUrl is not configured for $environment" }
        require(!isProd || (this.authBaseUrl.startsWith("https://") && this.apiBaseUrl.startsWith("https://"))) {
            "PROD requires HTTPS"
        }
    }
}
