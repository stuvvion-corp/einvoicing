package org.stuvvion.stuvfact

import org.stuvvion.stuvfact.core.config.AppEnvironment
import org.stuvvion.stuvfact.core.config.EnvironmentConfig
import org.stuvvion.stuvfact.core.storage.KeychainSecureStorage
import org.stuvvion.stuvfact.di.AppContainer
import org.stuvvion.stuvfact.facade.SessionFacade

/** Entry point for SwiftUI: `IosSessionKt.createIosSession(...)`. Tokens are stored in the Keychain. */
fun createIosSession(authBaseUrl: String, apiBaseUrl: String, environment: String): SessionFacade = AppContainer(
    config = EnvironmentConfig(AppEnvironment.parse(environment), authBaseUrl, apiBaseUrl),
    secureStorage = KeychainSecureStorage(),
).facade
