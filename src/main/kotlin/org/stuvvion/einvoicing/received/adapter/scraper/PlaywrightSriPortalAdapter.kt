package org.stuvvion.einvoicing.received.adapter.scraper

import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Page
import com.microsoft.playwright.Playwright
import com.microsoft.playwright.options.LoadState
import org.stuvvion.einvoicing.received.port.CaptchaSolverPort
import org.stuvvion.einvoicing.received.port.SriPortalScraperPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap

@Component
class PlaywrightSriPortalAdapter(
    private val captchaSolver: CaptchaSolverPort,
    @Value("\${einvoicing.sri.portal.base-url:https://sri.gob.ec}")
    private val baseUrl: String,
    @Value("\${einvoicing.sri.portal.warmup-path:/tuportal-internet/accederAplicacion.jspa?redireccion=57&idGrupo=55}")
    private val warmupPath: String,
    @Value("\${einvoicing.sri.portal.received-path:/comprobantes-electronicos-internet/pages/consultas/recibidos/comprobantesRecibidos.jsf}")
    private val receivedPath: String,
    @Value("\${einvoicing.sri.portal.timeout-ms:30000}")
    private val timeoutMs: Double
) : SriPortalScraperPort {

    private val log = LoggerFactory.getLogger(javaClass)
    private val accessKeyRegex = Regex("""\b\d{49}\b""")

    override suspend fun scrapeAccessKeys(
        ruc: String,
        password: String,
        year: String,
        month: String,
        day: String
    ): Set<String> = withContext(Dispatchers.IO) {
        val keys = ConcurrentHashMap.newKeySet<String>()

        Playwright.create().use { playwright ->
            val browser = playwright.chromium().launch(
                BrowserType.LaunchOptions()
                    .setHeadless(true)
                    .setArgs(
                        listOf(
                            "--disable-blink-features=AutomationControlled",
                            "--no-sandbox",
                            "--disable-dev-shm-usage"
                        )
                    )
            )

            browser.use {
                val context = it.newContext(
                    Browser.NewContextOptions()
                        .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                        .setLocale("es-EC")
                        .setTimezoneId("America/Guayaquil")
                )

                val page = context.newPage().apply {
                    setDefaultTimeout(timeoutMs)
                    setDefaultNavigationTimeout(timeoutMs)
                }

                // Interceptor de respuestas AJAX de PrimeFaces (comprobantesRecibidos.jsf)
                page.onResponse { response ->
                    if (response.url().contains("comprobantesRecibidos.jsf") && response.status() == 200) {
                        runCatching {
                            val body = response.text()
                            accessKeyRegex.findAll(body).forEach { match ->
                                keys.add(match.value)
                            }
                        }.onFailure { ex ->
                            log.debug("No se pudo leer cuerpo de respuesta AJAX: {}", ex.message)
                        }
                    }
                }

                // 1. Iniciar sesión en SRI en Línea (Keycloak / OIDC)
                val cleanBaseUrl = baseUrl.trimEnd('/')
                page.navigate("$cleanBaseUrl/sri-en-linea/inicio/NAT")
                page.waitForLoadState(LoadState.NETWORKIDLE)

                val loginTrigger = page.locator("a:has-text('Iniciar sesión')").first()
                if (loginTrigger.isVisible) {
                    loginTrigger.click()
                }

                page.waitForSelector("#usuario")
                page.fill("#usuario", ruc)
                page.fill("#password", password)
                page.click("#kc-login")
                page.waitForLoadState(LoadState.NETWORKIDLE)

                // Validar que no haya quedado en pantalla de error de credenciales
                if (page.locator("#input-error").isVisible) {
                    val errorMsg = page.locator("#input-error").innerText().trim()
                    error("Autenticación rechazada por el SRI para RUC $ruc: $errorMsg")
                }

                // 2. Ejecutar warmup de contexto de menú para habilitar el módulo de Facturación Electrónica
                page.navigate("$cleanBaseUrl$warmupPath")
                page.waitForLoadState(LoadState.NETWORKIDLE)

                // 3. Navegar a Comprobantes Electrónicos Recibidos
                page.navigate("$cleanBaseUrl$receivedPath")
                page.waitForLoadState(LoadState.NETWORKIDLE)
                page.waitForSelector("select[id$='frmPrincipal:ano']")

                // 4. Seleccionar filtros de Año, Mes y Día ("0" = Todos los días)
                page.selectOption("select[id$='frmPrincipal:ano']", year)
                page.selectOption("select[id$='frmPrincipal:mes']", month)
                page.selectOption("select[id$='frmPrincipal:dia']", day)

                // 5. Resolver reCAPTCHA v2 e inyectar token antes de consultar
                val captchaLocator = page.locator(".g-recaptcha").first()
                if (captchaLocator.isVisible) {
                    val siteKey = captchaLocator.getAttribute("data-sitekey")
                        ?: error("No se encontró data-sitekey de reCAPTCHA en el portal SRI")
                    val token = runBlocking { captchaSolver.solveRecaptchaV2(page.url(), siteKey) }

                    page.evaluate(
                        """(t) => {
                            const field = document.getElementById('g-recaptcha-response');
                            if (field) {
                                field.innerHTML = t;
                                field.value = t;
                            }
                            if (typeof onSubmit === 'function') {
                                onSubmit(t);
                            }
                        }""",
                        token
                    )
                }

                // 6. Ejecutar consulta y esperar resultados (o mensaje de "No existen datos")
                page.click("button[id$='btnRecaptcha']")
                page.waitForLoadState(LoadState.NETWORKIDLE)

                val tablaLocator = page.locator("div[id$='tablaCompRecibidos']")
                if (!tablaLocator.isVisible) {
                    log.info("Sin tabla de resultados para RUC {} en {}-{}-{}", ruc, year, month, day)
                    return@withContext emptySet()
                }

                // 7. Recorrer todas las páginas de PrimeFaces (el interceptor onResponse captura cada AJAX)
                var hasNext = true
                while (hasNext) {
                    // Respaldo leyendo el DOM visible actual además del interceptor AJAX
                    val tbody = page.locator("tbody[id$='tablaCompRecibidos_data']")
                    if (tbody.isVisible) {
                        accessKeyRegex.findAll(tbody.innerText()).forEach { keys.add(it.value) }
                    }

                    val nextBtn = page.locator("a.ui-paginator-next").first()
                    val classes = if (nextBtn.isVisible) nextBtn.getAttribute("class").orEmpty() else "ui-state-disabled"

                    if (!classes.contains("ui-state-disabled")) {
                        nextBtn.click()
                        page.waitForTimeout(1_000.0)
                        page.waitForLoadState(LoadState.NETWORKIDLE)
                    } else {
                        hasNext = false
                    }
                }
            }
        }

        keys.toSet()
    }
}