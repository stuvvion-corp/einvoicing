package org.stuvvion.stuvfact.core.storage

import kotlin.js.Date

/**
 * Web token storage in the tab's `sessionStorage`: a reload (F5) keeps the session, closing the tab ends it, other tabs and
 * other sites never see it. Tokens are discarded after [idleMillis] without user activity; the web app records activity under
 * [ACTIVITY_KEY] (see webApp/src/lib/idle.ts), which also signs out an open tab once that limit passes.
 * Trade-off accepted: a script injected into this origin (XSS) could read the refresh token, as it can already use the
 * in-memory one while the page is open. The Content-Security-Policy is what keeps scripts out.
 */
class WebSessionStorage(private val idleMillis: Double = DEFAULT_IDLE_MILLIS) : SecureStorage {
    private val store: dynamic = js("(typeof sessionStorage !== 'undefined') ? sessionStorage : null")

    override fun get(key: String): String? {
        if (store == null) return null
        val last = (store.getItem(ACTIVITY_KEY) as String?)?.toDoubleOrNull()
        if (last == null || Date.now() - last > idleMillis) {
            store.removeItem(PREFIX + key)
            return null
        }
        return store.getItem(PREFIX + key) as String?
    }

    override fun put(key: String, value: String) {
        if (store == null) return
        store.setItem(PREFIX + key, value)
        // A fresh sign-in counts as activity; token refreshes do not extend an idle session.
        if (store.getItem(ACTIVITY_KEY) == null) store.setItem(ACTIVITY_KEY, Date.now().toString())
    }

    override fun remove(key: String) {
        if (store == null) return
        store.removeItem(PREFIX + key)
        store.removeItem(ACTIVITY_KEY)
    }

    companion object {
        const val PREFIX = "stuvvion.session."
        const val ACTIVITY_KEY = "stuvvion.session.lastActivity"
        const val DEFAULT_IDLE_MILLIS = 30.0 * 60 * 1000
    }
}
