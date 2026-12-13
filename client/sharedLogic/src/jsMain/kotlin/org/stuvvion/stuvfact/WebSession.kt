package org.stuvvion.stuvfact

import kotlin.js.JsExport
import org.stuvvion.stuvfact.core.config.AppEnvironment
import org.stuvvion.stuvfact.core.config.EnvironmentConfig
import org.stuvvion.stuvfact.core.storage.WebSessionStorage
import org.stuvvion.stuvfact.di.AppContainer
import org.stuvvion.stuvfact.facade.SessionFacade

/** Entry point for React. Tokens live in the tab's sessionStorage: a reload keeps the session, 30 min without activity ends it. */
@JsExport
fun createWebSession(authBaseUrl: String, apiBaseUrl: String, environment: String): SessionFacade = AppContainer(
    config = EnvironmentConfig(AppEnvironment.parse(environment), authBaseUrl, apiBaseUrl),
    secureStorage = WebSessionStorage(),
).facade
