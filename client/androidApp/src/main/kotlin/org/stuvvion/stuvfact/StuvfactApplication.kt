package org.stuvvion.stuvfact

import android.app.Application
import org.stuvvion.stuvfact.core.config.AppEnvironment
import org.stuvvion.stuvfact.core.config.EnvironmentConfig
import org.stuvvion.stuvfact.core.storage.AndroidSecureStorage
import org.stuvvion.stuvfact.di.AppContainer

class StuvfactApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(
            config = EnvironmentConfig(
                environment = AppEnvironment.parse(BuildConfig.APP_ENV),
                authBaseUrl = BuildConfig.AUTH_BASE_URL,
                apiBaseUrl = BuildConfig.API_BASE_URL,
            ),
            secureStorage = AndroidSecureStorage(this),
        )
    }
}
