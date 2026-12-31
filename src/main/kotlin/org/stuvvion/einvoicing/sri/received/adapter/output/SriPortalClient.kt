package org.stuvvion.einvoicing.sri.received.adapter.output

import org.jsoup.Jsoup
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.sri.received.application.port.output.SriPortalException
import org.stuvvion.einvoicing.sri.received.application.port.output.SriPortalSession
import org.stuvvion.einvoicing.sri.received.application.port.output.SriReceivedFetchResult
import org.stuvvion.einvoicing.sri.received.application.port.output.SriReceivedPortal
import org.stuvvion.einvoicing.sri.received.application.port.output.SriReceivedRow
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID

private data class SriPortalSessionImpl(internal val http: HttpClient, internal val base: URI) : SriPortalSession

/**
 * Cliente aislado por ejecución. CookieManager no se comparte entre organizaciones ni ejecuciones.
 * El portal SRI usa Keycloak OIDC + sesión JSF; el código no persiste cookies ni tokens.
 */
@Component
class SriPortalClient(private val props: EinvoicingProperties) : SriReceivedPortal {
    private val cfg = props.sri.portal
    private val log = LoggerFactory.getLogger(SriPortalClient::class.java)

    override fun authenticateAndFetch(ruc: String, additionalId: String, password: String, dateFrom: LocalDate, dateTo: LocalDate): SriReceivedFetchResult {
        val from = YearMonth.from(dateFrom)
        val to = YearMonth.from(dateTo)
        require(ruc.matches(Regex("[0-9]{13}"))) { "RUC inválido" }
        require(from <= to) { "rango de fechas inválido" }
        require(from.plusMonths(59) >= to) { "el rango máximo permitido es 60 meses" }
        if (cfg.issuedPath.isBlank() || cfg.receivedPath.isBlank()) {
            throw SriPortalException("SRI_PORTAL_PATHS_NOT_CONFIGURED", "Configura SRI_PORTAL_DOCS_ISSUED_PATH y SRI_PORTAL_DOCS_RECEIVED_PATH.")
        }
        val (http, base) = openSession(ruc, additionalId, password)
        val result = fetchReceived(http, base, ruc, dateFrom, dateTo)
        return result.copy(rows = result.rows.distinctBy { it.accessKey })
    }

    override fun verify(ruc: String, additionalId: String, password: String) {
        openSession(ruc, additionalId, password)
    }

    private fun openSession(ruc: String, additionalId: String, password: String): Pair<HttpClient, URI> {
        val http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .cookieHandler(CookieManager().apply { setCookiePolicy(CookiePolicy.ACCEPT_ALL) })
            .connectTimeout(Duration.ofSeconds(cfg.timeoutSeconds.coerceIn(1, 60)))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build()
        val base = URI.create(cfg.baseUrl.trimEnd('/'))
        validateSriHost(base)
        val token = login(http, base, ruc, additionalId, password)
        if (token.isBlank()) throw SriPortalException("SRI_AUTH_FAILED", "Keycloak no devolvió token de sesión.")
        return http to base
    }

    private fun login(http: HttpClient, base: URI, ruc: String, additionalId: String, password: String): String {
        val authorize = base.resolve(cfg.keycloakAuthorizePath).toString() + "?" + form(mapOf(
            "client_id" to cfg.keycloakClientId,
            "redirect_uri" to cfg.keycloakRedirectUri,
            "state" to UUID.randomUUID().toString(),
            "nonce" to UUID.randomUUID().toString(),
            "response_mode" to "query",
            "response_type" to "code",
            "scope" to "openid",
        ))
        val page = send(http, "GET", URI.create(authorize))
        if (page.statusCode() !in 200..399) throw SriPortalException("SRI_LOGIN_PAGE_FAILED", "No se pudo abrir el login del SRI (HTTP ${page.statusCode()}).")
        requireNoCaptcha(page.body())
        val doc = Jsoup.parse(page.body(), page.uri().toString())
        val loginForm = doc.selectFirst("form#kc-form-login")
            ?: throw SriPortalException("SRI_LOGIN_FORM_CHANGED", "El SRI no devolvió el formulario de autenticación esperado.")
        val action = loginForm.absUrl("action").takeIf { it.isNotBlank() }
            ?: throw SriPortalException("SRI_LOGIN_ACTION_MISSING", "El formulario Keycloak no tiene action.")
        val hidden = loginForm.select("input[type=hidden][name]").associate { it.attr("name") to it.attr("value") }.toMutableMap()
        val userField = loginForm.selectFirst("input[type=text][name],input[type=email][name]")?.attr("name")
            ?: throw SriPortalException("SRI_LOGIN_FORM_CHANGED", "No se encontró el campo de usuario del SRI.")
        val passField = loginForm.selectFirst("input[type=password][name]")?.attr("name")
            ?: throw SriPortalException("SRI_LOGIN_FORM_CHANGED", "No se encontró el campo de contraseña del SRI.")
        val user = if (additionalId.isBlank()) ruc else "${ruc}[ad]${additionalId}"
        // Esquema exigido por el formulario SRI actual, replicado del cliente de referencia suministrado.
        val hashed = md5(password) + sha512(password)
        hidden[userField] = user
        hidden[passField] = hashed
        // El formulario Keycloak del SRI también espera estos nombres explícitos (compatibilidad del portal de referencia).
        hidden["username"] = user
        hidden["password"] = hashed
        hidden["usuario"] = ruc
        hidden["ciAdicional"] = additionalId
        val response = send(http, "POST", safeUri(action), hidden, page.uri().toString())
        requireNoCaptcha(response.body())
        val responseDoc = Jsoup.parse(response.body())
        if (responseDoc.selectFirst(".kc-feedback-text") != null) {
            throw SriPortalException("SRI_CREDENTIALS_REJECTED", "El SRI rechazó las credenciales. Actualízalas desde la extensión STUVVION.")
        }
        val location = response.headers().firstValue("location").orElse(null)
            ?: throw SriPortalException("SRI_CREDENTIALS_REJECTED", "El SRI no aceptó las credenciales o requiere una acción adicional.")
        val callback = base.resolve(encodeUrl(location))
        val code = callback.rawQuery?.split("&")?.mapNotNull {
            val pair = it.split("=", limit = 2)
            if (pair.firstOrNull() == "code") pair.getOrNull(1) else null
        }?.firstOrNull()?.let { java.net.URLDecoder.decode(it, StandardCharsets.UTF_8) }
            ?: throw SriPortalException("SRI_AUTH_CODE_MISSING", "Keycloak no devolvió código de autorización.")
        val tokenResponse = send(http, "POST", base.resolve(cfg.keycloakTokenPath), mapOf(
            "code" to code,
            "grant_type" to "authorization_code",
            "client_id" to cfg.keycloakClientId,
            "redirect_uri" to cfg.keycloakRedirectUri,
        ), callback.toString())
        if (tokenResponse.statusCode() !in 200..299) throw SriPortalException("SRI_TOKEN_EXCHANGE_FAILED", "No se pudo completar el intercambio de sesión con el SRI.")
        val accessToken = Regex("\\\"access_token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"")
            .find(tokenResponse.body())?.groupValues?.getOrNull(1)
            ?: throw SriPortalException("SRI_TOKEN_MISSING", "Keycloak no devolvió access_token.")
        send(http, "GET", callback)
        val warmup = send(http, "GET", base.resolve(cfg.warmupPath))
        if (warmup.statusCode() !in 200..399) throw SriPortalException("SRI_SESSION_WARMUP_FAILED", "No se pudo inicializar la sesión del portal SRI.")
        return accessToken
    }

    private fun fetchReceived(http: HttpClient, base: URI, ruc: String, dateFrom: LocalDate, dateTo: LocalDate): SriReceivedFetchResult {
        val from = YearMonth.from(dateFrom)
        val to = YearMonth.from(dateTo)
        var form = openReceivedSearchForm(http, base)
        val all = mutableListOf<SriReceivedRow>()
        var incompleteMonths = 0
        var succeededMonths = 0
        var lastError: SriPortalException? = null
        var month = from
        while (month <= to) {
            try {
                val result = queryReceivedMonth(http, form, month, dateFrom, dateTo)
                all += result.first
                form = result.second
                succeededMonths++
            } catch (e: SriPortalException) {
                if (e.code == "SRI_REQUIRES_USER_ACTION") throw e
                incompleteMonths++
                try {
                    // Igual que el driver Laravel: reabre el formulario JSF y reintenta el mes una vez.
                    form = openReceivedSearchForm(http, base)
                    val retry = queryReceivedMonth(http, form, month, dateFrom, dateTo)
                    all += retry.first
                    form = retry.second
                    incompleteMonths--
                    succeededMonths++
                } catch (retryError: SriPortalException) {
                    if (retryError.code == "SRI_REQUIRES_USER_ACTION") throw retryError
                    lastError = retryError
                    log.warn("sri received month failed month={} code={}", month, retryError.code)
                } catch (retryError: Exception) {
                    // Se conserva como mes incompleto y se continúa con el siguiente.
                    log.warn("sri received month failed month={} cause={}", month, retryError.javaClass.name)
                }
            } catch (_: Exception) {
                incompleteMonths++
                try {
                    form = openReceivedSearchForm(http, base)
                    val retry = queryReceivedMonth(http, form, month, dateFrom, dateTo)
                    all += retry.first
                    form = retry.second
                    incompleteMonths--
                    succeededMonths++
                } catch (retryError: SriPortalException) {
                    if (retryError.code == "SRI_REQUIRES_USER_ACTION") throw retryError
                    lastError = retryError
                    log.warn("sri received month failed month={} code={}", month, retryError.code)
                } catch (retryError: Exception) {
                    // Se conserva como mes incompleto y se continúa con el siguiente.
                    log.warn("sri received month failed month={} cause={}", month, retryError.javaClass.name)
                }
            }
            month = month.plusMonths(1)
        }
        // Si no se pudo consultar ningún mes, es un fallo y no un resultado vacío.
        if (succeededMonths == 0) throw lastError ?: SriPortalException("SRI_QUERY_FAILED", "No se pudo consultar ningún mes en el SRI.")
        return SriReceivedFetchResult(all, incompleteMonths, SriPortalSessionImpl(http, base))
    }

    private fun openReceivedSearchForm(http: HttpClient, base: URI): JsfForm {
        val menuContext = mapOf(
            "contextoMPT" to cfg.menuContextUrl,
            "pathMPT" to cfg.menuContextPath,
            "actualMPT" to "Comprobantes electrónicos recibidos ",
            "linkMPT" to "${cfg.receivedPath}?",
            "esFavorito" to cfg.menuFavorite,
        )
        var page = send(http, "GET", base.resolve(cfg.issuedPath), menuContext)
        var finalUri = page.uri()
        for (hop in 0 until 5) {
            val security = securityForm(page.body(), finalUri) ?: break
            val response = send(http, "POST", security.first, security.second, finalUri.toString())
            val location = response.headers().firstValue("location").orElse(null)
            if (location != null) {
                page = send(http, "GET", finalUri.resolve(encodeUrl(location)))
                finalUri = page.uri()
            } else {
                page = response
                finalUri = security.first
            }
        }
        if (finalUri.toString().contains("/sri-en-linea/contribuyente/perfil")) {
            throw SriPortalException("SRI_SESSION_INVALIDATED", "El SRI invalidó la sesión durante la navegación.")
        }
        page = send(http, "GET", base.resolve(cfg.receivedPath), menuContext)
        if (page.statusCode() !in 200..399) {
            throw SriPortalException("SRI_RECEIVED_PAGE_FAILED", "No se pudo abrir comprobantes recibidos en el SRI.")
        }
        // The search command id is generated by JSF (j_idtNN), so read it from the page's rcBuscar function.
        val source = Regex("""rcBuscar\s*=\s*function[^}]*?source:\s*'([^']+)'""").find(page.body())?.groupValues?.get(1)
            ?: throw SriPortalException("PORTAL_SEARCH_UNAVAILABLE", "The SRI search command was not found; the portal may have changed.")
        val form = parseJsfForm(page.body(), page.uri())
        return form.copy(fields = form.fields + (SEARCH_SOURCE to source))
    }

    private fun queryReceivedMonth(
        http: HttpClient, form: JsfForm, month: YearMonth, dateFrom: LocalDate, dateTo: LocalDate,
    ): Pair<List<SriReceivedRow>, JsfForm> {
        val fields = form.fields.toMutableMap()
        val source = fields.remove(SEARCH_SOURCE) ?: error("Search source missing")
        fields["frmPrincipal:ano"] = month.year.toString()
        fields["frmPrincipal:mes"] = month.monthValue.toString()
        fields["frmPrincipal:dia"] = "0"
        fields["javax.faces.partial.ajax"] = "true"
        fields["javax.faces.source"] = source
        fields["javax.faces.partial.execute"] = "@all"
        fields["javax.faces.partial.render"] = "frmPrincipal:panelListaComprobantes frmPrincipal:tablaCompRecibidos"
        fields[source] = source
        // Sent empty on purpose: no token is generated. SRI accepts it only if this server is exempt.
        fields["g-recaptcha-response"] = ""
        val response = send(http, "POST", form.action, fields, form.action.toString(), mapOf(
            "Faces-Request" to "partial/ajax", "X-Requested-With" to "XMLHttpRequest",
        ))
        val html = partialUpdate(response.body(), "frmPrincipal:tablaCompRecibidos")
            ?: partialUpdate(response.body(), "frmPrincipal:panelListaComprobantes")
            ?: run {
                requireNoCaptcha(response.body())
                if (sriMessages(response.body()).any { it.contains("No existen datos", ignoreCase = true) }) return emptyList<SriReceivedRow>() to form
                throw SriPortalException("SRI_JSF_SESSION_EXPIRED", "La sesión JSF expiró durante la consulta mensual.")
            }
        val noData = sriMessages(response.body()).any { it.contains("No existen datos", ignoreCase = true) }
        if (!noData && !html.contains("tablaCompRecibidos")) {
            throw SriPortalException("PORTAL_SEARCH_UNAVAILABLE", "SRI did not run the search; check that the reCAPTCHA exemption is active for this server.")
        }
        val rows = mutableListOf<SriReceivedRow>()
        val tableRows = Jsoup.parse(html).select("table tbody tr")
        tableRows.forEach { tr ->
            val cells = tr.select("td").map { it.text().replace(Regex("\\s+"), " ").trim() }
            if (cells.size > 3) {
                val key = cells[3].trim()
                if (key.matches(Regex("[0-9]{49}"))) {
                    val counter = cells[1].trim()
                    val id = counter.takeWhile { it.isDigit() }
                    val name = counter.drop(id.length).trim()
                    val issueDate = runCatching {
                        LocalDate.parse(key.substring(0, 8), DateTimeFormatter.ofPattern("ddMMyyyy"))
                    }.getOrNull()
                    if (issueDate != null && !issueDate.isBefore(dateFrom) && !issueDate.isAfter(dateTo)) {
                        rows += SriReceivedRow(key, id, name, key.substring(0, 8))
                    }
                }
            }
        }
        if (rows.isEmpty()) {
            // Diagnóstico sin cookies, ViewState ni claves: solo la forma de la respuesta y los avisos del SRI.
            val updates = Regex("<update id=\"([^\"]+)\"").findAll(response.body()).map { it.groupValues[1] }.toList()
            val messages = sriMessages(response.body())
            log.warn(
                "sri received empty month={} http={} bytes={} updates={} tableRows={} maxCells={} messages={}",
                month, response.statusCode(), response.body().length, updates, tableRows.size,
                tableRows.maxOfOrNull { it.select("td").size } ?: 0, messages,
            )
            if (messages.any { it.contains("captcha", ignoreCase = true) }) {
                throw SriPortalException("SRI_REQUIRES_USER_ACTION", "El SRI rechazó la consulta mensual pidiendo CAPTCHA.")
            }
        }
        val newState = Regex("<update id=\"javax\\.faces\\.ViewState\">\\s*<!\\[CDATA\\[(.*?)]]>", setOf(RegexOption.DOT_MATCHES_ALL))
            .find(response.body())?.groupValues?.getOrNull(1)
        val updated = if (newState != null) form.copy(fields = form.fields + ("javax.faces.ViewState" to newState)) else form
        return rows to updated
    }

    /**
     * Fallback equivalente al downloadXmlFromPortal del Laravel: busca por fecha/tipo,
     * localiza la fila por clave de acceso y pulsa el comando JSF lnkXml.
     * Reutiliza exclusivamente la sesión efímera creada para esta sincronización.
     */
    override fun downloadReceivedXmlFallback(session: SriPortalSession, accessKey: String): ByteArray? {
        val portalSession = session as? SriPortalSessionImpl ?: return null
        if (!accessKey.matches(Regex("[0-9]{49}"))) return null
        val date = runCatching {
            LocalDate.parse(accessKey.substring(0, 8), DateTimeFormatter.ofPattern("ddMMyyyy"))
        }.getOrNull() ?: return null
        val docType = when (accessKey.substring(8, 10)) {
            "01" -> "1"
            "03" -> "2"
            "04" -> "3"
            "05" -> "4"
            "07" -> "6"
            else -> return null
        }
        val menuContext = mapOf(
            "contextoMPT" to cfg.menuContextUrl,
            "pathMPT" to cfg.menuContextPath,
            "actualMPT" to "Comprobantes electrónicos recibidos ",
            "linkMPT" to "${cfg.receivedPath}?",
            "esFavorito" to cfg.menuFavorite,
        )
        var page = send(portalSession.http, "GET", portalSession.base.resolve(cfg.issuedPath), menuContext)
        var finalUri = page.uri()
        for (hop in 0 until 5) {
            val security = securityForm(page.body(), finalUri) ?: break
            val response = send(portalSession.http, "POST", security.first, security.second, finalUri.toString())
            val location = response.headers().firstValue("location").orElse(null)
            if (location != null) {
                page = send(portalSession.http, "GET", finalUri.resolve(encodeUrl(location)))
                finalUri = page.uri()
            } else {
                page = response
                finalUri = security.first
            }
        }
        page = send(portalSession.http, "GET", portalSession.base.resolve(cfg.receivedPath), menuContext)
        if (page.statusCode() !in 200..399) return null
        val form = parseJsfForm(page.body(), page.uri())
        val baseFields = mapOf(
            "frmPrincipal:opciones" to "ruc",
            "frmPrincipal:ano" to date.year.toString(),
            "frmPrincipal:mes" to date.monthValue.toString(),
            "frmPrincipal:dia" to date.dayOfMonth.toString(),
            "frmPrincipal:cmbTipoComprobante" to docType,
        )
        val source = form.fields.getValue(SEARCH_SOURCE)
        val searchFields = (form.fields - SEARCH_SOURCE).toMutableMap().apply {
            put(source, source)
            put("g-recaptcha-response", "")
            putAll(baseFields)
            remove("frmPrincipal:txtParametro")
            put("javax.faces.partial.ajax", "true")
            put("javax.faces.source", source)
            put("javax.faces.partial.execute", "@all")
            put("javax.faces.partial.render", "frmPrincipal:panelListaComprobantes frmPrincipal:tablaCompRecibidos")
            put(source, source)
        }
        val search = send(portalSession.http, "POST", form.action, searchFields, form.action.toString(), mapOf(
            "Faces-Request" to "partial/ajax", "X-Requested-With" to "XMLHttpRequest"
        ))
        requireNoCaptcha(search.body())
        if (search.statusCode() !in 200..299 || !search.body().contains("<partial-response")) return null
        val html = partialUpdate(search.body(), "frmPrincipal:tablaCompRecibidos") ?: return null
        val rows = Jsoup.parse(html).select("table tbody tr")
        val rowIndex = rows.indexOfFirst { tr ->
            tr.select("td").getOrNull(3)?.text()?.trim() == accessKey
        }
        if (rowIndex < 0) return null
        val viewState = Regex("<update id=\"javax\\.faces\\.ViewState\">\\s*<!\\[CDATA\\[(.*?)]]>", setOf(RegexOption.DOT_MATCHES_ALL))
            .find(search.body())?.groupValues?.getOrNull(1) ?: return null
        val downloadFields = (form.fields - SEARCH_SOURCE).toMutableMap().apply {
            putAll(baseFields)
            remove("frmPrincipal:txtParametro")
            put("javax.faces.ViewState", viewState)
            val linkId = "frmPrincipal:tablaCompRecibidos:${rowIndex}:lnkXml"
            put(linkId, linkId)
        }
        val download = send(portalSession.http, "POST", form.action, downloadFields, form.action.toString())
        if (download.statusCode() !in 200..299) return null
        val contentType = download.headers().firstValue("content-type").orElse("").lowercase()
        if (!contentType.contains("xml")) return null
        val bytes = download.body().toByteArray(StandardCharsets.UTF_8)
        return try {
            val doc = Jsoup.parse(String(bytes, StandardCharsets.UTF_8), "", org.jsoup.parser.Parser.xmlParser())
            val envelope = doc.selectFirst("autorizacion")
            val comprobante = envelope?.selectFirst("comprobante")
            if (comprobante != null) {
                if (envelope.selectFirst("estado")?.text()?.trim() != "AUTORIZADO") return null
                val signed = comprobante.text()
                if (signed.isBlank()) null else signed.toByteArray(StandardCharsets.UTF_8)
            } else {
                bytes
            }
        } catch (_: Exception) { bytes }
    }

    private data class JsfForm(val action: URI, val fields: Map<String, String>)
    private fun parseJsfForm(html: String, pageUri: URI): JsfForm {
        val doc = Jsoup.parse(html, pageUri.toString())
        val form = doc.selectFirst("form#frmPrincipal,form[name=frmPrincipal]")
            ?: throw SriPortalException("SRI_JSF_FORM_MISSING", "No se encontró frmPrincipal; el SRI pudo cambiar su portal o expirar la sesión.")
        val action = form.absUrl("action").takeIf { it.isNotBlank() }?.let(::safeUri) ?: pageUri
        ensureSriUri(action)
        val fields = linkedMapOf<String, String>()
        form.select("input[name]").forEach { input ->
            val type = input.attr("type").lowercase()
            if (type !in setOf("submit", "button", "reset", "image") &&
                (type !in setOf("checkbox", "radio") || input.hasAttr("checked"))) {
                fields[input.attr("name")] = input.attr("value")
            }
        }
        form.select("select[name]").forEach { select ->
            val option = select.selectFirst("option[selected]") ?: select.selectFirst("option")
            fields[select.attr("name")] = option?.attr("value").orEmpty()
        }
        if (fields["javax.faces.ViewState"].isNullOrBlank()) throw SriPortalException("SRI_JSF_VIEWSTATE_MISSING", "El portal SRI no devolvió javax.faces.ViewState.")
        return JsfForm(action, fields)
    }

    private fun securityForm(html: String, pageUri: URI): Pair<URI, Map<String, String>>? {
        if (!html.contains("j_security_check")) return null
        val doc = Jsoup.parse(html, pageUri.toString())
        val form = doc.selectFirst("form[action*=j_security_check]") ?: return null
        val action = form.absUrl("action").takeIf { it.isNotBlank() }?.let(::safeUri) ?: return null
        ensureSriUri(action)
        return action to form.select("input[name]").associate { it.attr("name") to it.attr("value") }
    }

    /** Textos de aviso que PrimeFaces incluye en la respuesta parcial. */
    private fun sriMessages(xml: String): List<String> =
        Regex("<!\\[CDATA\\[(.*?)]]>", setOf(RegexOption.DOT_MATCHES_ALL)).findAll(xml)
            .flatMap {
                Jsoup.parse(it.groupValues[1])
                    .select("[class*=ui-messages-], [class*=ui-message-], .ui-growl-message, .ui-datatable-empty-message")
                    .map { el -> el.text().replace(Regex("[0-9]{10,}"), "#").take(200) }
            }
            .filter { it.isNotBlank() }.distinct().take(10).toList()

    private fun partialUpdate(xml: String, id: String): String? {
        val escaped = Regex.escape(id)
        val match = Regex("<update id=\"$escaped\">\\s*<!\\[CDATA\\[(.*?)]]>\\s*</update>", setOf(RegexOption.DOT_MATCHES_ALL)).find(xml)
        return match?.groupValues?.getOrNull(1)
    }

    private fun send(
        http: HttpClient, method: String, uri: URI, fields: Map<String, String> = emptyMap(),
        referer: String? = null, headers: Map<String, String> = emptyMap(),
    ): HttpResponse<String> {
        if (method == "GET") {
            var current = if (fields.isEmpty()) uri else withQuery(uri, fields)
            var currentReferer = referer
            repeat(15) {
                val response = sendOnce(http, "GET", current, emptyMap(), currentReferer, headers)
                val location = response.headers().firstValue("location").orElse(null)
                if (response.statusCode() in setOf(301, 302, 303, 307, 308) && location != null) {
                    currentReferer = current.toString()
                    current = current.resolve(encodeUrl(location))
                    ensureSriUri(current)
                } else return response
            }
            throw SriPortalException("SRI_TOO_MANY_REDIRECTS", "El portal SRI excedió el límite de redirecciones.")
        }
        return sendOnce(http, method, uri, fields, referer, headers)
    }

    private fun sendOnce(
        http: HttpClient, method: String, uri: URI, fields: Map<String, String>,
        referer: String?, headers: Map<String, String>,
    ): HttpResponse<String> {
        ensureSriUri(uri)
        val builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(cfg.timeoutSeconds.coerceIn(1, 120)))
            .header("User-Agent", cfg.userAgent)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "es-EC,es;q=0.9")
        if (referer != null) builder.header("Referer", referer)
        headers.forEach { (k, v) -> builder.header(k, v) }
        if (method == "POST") {
            builder.header("Content-Type", "application/x-www-form-urlencoded")
            builder.POST(HttpRequest.BodyPublishers.ofString(form(fields), StandardCharsets.UTF_8))
        } else builder.GET()
        return try { http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)) }
        catch (e: Exception) { throw SriPortalException("SRI_NETWORK_ERROR", "No fue posible comunicarse con el portal SRI (${e.javaClass.simpleName}).") }
    }

    private fun requireNoCaptcha(content: String) {
        // No confundir scripts/recursos genéricos de reCAPTCHA con un desafío activo.
        // Solo detener el flujo cuando el HTML contiene un widget interactivo.
        val doc = Jsoup.parse(content)
        val activeChallenge = doc.selectFirst("div.g-recaptcha[data-sitekey], iframe[title*=reCAPTCHA], iframe[src*=recaptcha/api2/bframe]") != null
        if (activeChallenge) {
            throw SriPortalException("SRI_REQUIRES_USER_ACTION", "El SRI presentó un desafío CAPTCHA interactivo; se requiere intervención del usuario.")
        }
    }

    private fun withQuery(uri: URI, fields: Map<String, String>): URI {
        val query = fields.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        val separator = if (uri.rawQuery.isNullOrBlank()) "?" else "&"
        return URI.create(uri.toString() + separator + query)
    }

    /** El SRI devuelve URL con espacios y tildes sin codificar, que [URI] rechaza con IllegalArgumentException. */
    private fun encodeUrl(value: String): String {
        val percents = value.trim().replace(Regex("%(?![0-9A-Fa-f]{2})"), "%25")
        return Regex("[^A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]").replace(percents) { match ->
            match.value.toByteArray(StandardCharsets.UTF_8).joinToString("") { "%%%02X".format(it) }
        }
    }

    private fun safeUri(value: String): URI = URI.create(encodeUrl(value))

    private fun ensureSriUri(uri: URI) {
        val baseHost = URI.create(cfg.baseUrl).host.lowercase()
        if (uri.scheme != "https" || uri.host?.lowercase() != baseHost) {
            throw SriPortalException("SRI_REDIRECT_BLOCKED", "El portal SRI intentó navegar a un host no permitido.")
        }
    }
    private fun validateSriHost(uri: URI) {
        require(uri.scheme == "https" && uri.host.equals("srienlinea.sri.gob.ec", true)) { "SRI portal base URL debe ser srienlinea.sri.gob.ec por HTTPS" }
    }
    private fun form(fields: Map<String, String>) = fields.entries.joinToString("&") {
        "${enc(it.key)}=${enc(it.value)}"
    }
    private fun enc(s: String) = URLEncoder.encode(s, StandardCharsets.UTF_8)
    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun sha512(s: String) = MessageDigest.getInstance("SHA-512").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val SEARCH_SOURCE = "search.source"
    }
}
