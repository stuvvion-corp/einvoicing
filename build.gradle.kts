plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.dependency.management)
}

group = "org.stuvvion"
version = "0.1.0"
description = "STUVVION Facturación Electrónica"

kotlin {
    jvmToolchain((findProperty("javaVersion") as String? ?: System.getenv("JAVA_VERSION") ?: "25").toInt())
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
    }
}

repositories { mavenCentral() }

dependencies {
    implementation(libs.boot.webflux)
    implementation(libs.boot.webclient)
    implementation(libs.jsoup)
    implementation(libs.boot.validation)
    implementation(libs.boot.security)
    implementation(libs.boot.oauth2.resource.server)   // valida tokens de Management por JWKS; NO hay login propio
    implementation(libs.boot.actuator)
    implementation(libs.micrometer.prometheus)

    implementation(libs.boot.data.r2dbc)
    implementation(libs.r2dbc.postgresql)
    implementation(libs.boot.flyway)
    implementation(libs.flyway.postgresql)
    runtimeOnly(libs.postgresql.jdbc)

    implementation(libs.caffeine)
    implementation(libs.openhtmltopdf)
    implementation(libs.zxing)
    implementation(libs.jackson.kotlin)
    implementation(libs.kotlin.reflect)
    implementation(libs.reactor.kotlin)
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.reactor)
    implementation("com.microsoft.playwright:playwright:1.49.0")

    // Firma XAdES-BES (ver docs/12_XML_SIGNATURE_ARCHITECTURE.md; NO verificada contra celcer)
    implementation(libs.dss.xades)
    implementation(libs.dss.token)
    implementation(libs.dss.service)
    implementation(libs.dss.utils.jdk)

    testImplementation(libs.boot.test)
    testImplementation(libs.reactor.test)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.security.test)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.archunit.junit5)
    testImplementation(libs.bcpkix)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test> { useJUnitPlatform() }
tasks.test { useJUnitPlatform { excludeTags("integration") } }
tasks.register<Test>("integrationTest") {
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform { includeTags("integration") }
    shouldRunAfter(tasks.test)
}
tasks.bootJar { archiveFileName.set("einvoicing.jar") }
