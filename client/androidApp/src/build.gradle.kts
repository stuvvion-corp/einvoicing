import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}
dependencies {
    implementation(project(":sharedUI"))

    implementation(libs.androidx.activity.compose)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)
}

// Config por ambiente: -Pstuvvion.<env>.authBaseUrl (Management) y -Pstuvvion.<env>.apiBaseUrl (este producto)
// o ~/.gradle/gradle.properties (nunca en el repo).
fun envProp(env: String, name: String, default: String = ""): String =
    (findProperty("stuvvion.$env.$name") as String?) ?: default

android {
    namespace = "org.stuvvion.stuvfact"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "org.stuvvion.stuvfact"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = (findProperty("stuvvion.versionCode") as String?)?.toInt() ?: 1
        versionName = (findProperty("stuvvion.versionName") as String?) ?: "1.0"
    }

    // Release signing: credentials come from Gradle properties / CI secrets, never from the repository.
    //   -Pstuvvion.release.storeFile=/abs/path/upload.jks -Pstuvvion.release.storePassword=... \
    //   -Pstuvvion.release.keyAlias=... -Pstuvvion.release.keyPassword=...
    val releaseStoreFile = findProperty("stuvvion.release.storeFile") as String?
    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = findProperty("stuvvion.release.storePassword") as String?
                keyAlias = findProperty("stuvvion.release.keyAlias") as String?
                keyPassword = findProperty("stuvvion.release.keyPassword") as String?
            }
        }
    }

    flavorDimensions += "env"
    productFlavors {
        // DEV: valores por defecto del emulador (10.0.2.2 = host).
        // QA/PROD: valores obligatorios mediante propiedades de Gradle.
        listOf(
            Triple("dev", "http://10.0.2.2:8080", "http://10.0.2.2:8083"),
            Triple("qa", "", ""),
            Triple("prod", "", ""),
        ).forEach { (env, auth, api) ->
            create(env) {
                dimension = "env"
                buildConfigField("String", "APP_ENV", "\"${env.uppercase()}\"")
                buildConfigField("String", "AUTH_BASE_URL", "\"${envProp(env, "authBaseUrl", auth)}\"")
                buildConfigField("String", "API_BASE_URL", "\"${envProp(env, "apiBaseUrl", api)}\"")
            }
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        release {
            if (releaseStoreFile != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}