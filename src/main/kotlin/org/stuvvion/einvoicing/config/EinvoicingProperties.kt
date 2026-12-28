package org.stuvvion.einvoicing.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "einvoicing")
data class EinvoicingProperties(
    val security: Security,
    val management: Management,
    val vault: Vault,
    val sri: Sri,
    val signing: Signing,
    val outbox: Outbox,
    val provider: Provider,
    val contingency: Contingency = Contingency(),
    val chile: Chile = Chile(),
    val taxpayer: Taxpayer = Taxpayer(),
    val session: Session = Session(),
    val certificates: Certificates = Certificates(),
    val mail: Mail = Mail(),
    val uanataca: Uanataca = Uanataca(),
) {
    /** API de Precompra de Uanataca Ecuador (docs/25). Cada solicitud gasta saldo de STUVVION: solo las organizaciones listadas pueden usarla. */
    data class Uanataca(
        val enabled: Boolean = false, val baseUrl: String = "https://api-test.uanatacaec.com/piccolos",
        val username: String = "", val password: String = "", val timeoutMs: Long = 45_000,
        val allowedOrganizations: List<java.util.UUID> = emptyList(),
        /** La documentación describe un objeto, pero su ejemplo lo envuelve en un arreglo. Por confirmar en pruebas. */
        val bodyAsArray: Boolean = false,
    ) {
        override fun toString() = "Uanataca(enabled=$enabled, baseUrl=$baseUrl)"
    }
    /** Correo saliente (Resend). Vacío = el envío de códigos falla de forma explícita. */
    data class Mail(val resendApiKey: String = "", val from: String = "", val apiUrl: String = "https://api.resend.com")
    /** Avisos de caducidad del certificado de firma (días antes; 0 = ya vencido se avisa siempre). */
    data class Certificates(val alertDays: List<Int> = listOf(30, 15, 7, 1), val watchIntervalMinutes: Long = 360)
    /** Proveedor del sistema (Anexo 26 ficha SRI v2.34). Obligatorio. */
    data class Provider(
        val ruc: String, val legalName: String, val tradeName: String? = null, val address: String? = null,
        val email: String? = null, val phone: String? = null, val softwareName: String = "STUVVION Facturación Electrónica",
    )
    /** Circuit breaker del SRI y alertas de cola (docs/14_CONTINGENCIA.md). */
    data class Contingency(
        val failureThreshold: Int = 3, val probeIntervalSeconds: Long = 30,
        val alertAfterMinutes: List<Long> = listOf(15, 240, 1320), val watchIntervalSeconds: Long = 60,
    )
    /** Endpoints SII (certificación = maullin, producción = palena). Rutas POR VALIDAR; ver docs/15_CHILE_SII.md. */
    data class Chile(
        val enabled: Boolean = false,
        val hostTest: String = "https://maullin.sii.cl", val hostProd: String = "https://palena.sii.cl",
        val uploadPath: String = "/cgi_dte/UPL/DTEUpload",
        val seedPath: String = "/DTEWS/CrSeed.jws", val tokenPath: String = "/DTEWS/GetTokenFromSeed.jws",
        val statusPath: String = "/DTEWS/QueryEstUp.jws",
    )
    data class Taxpayer(val sri: SriCatastro = SriCatastro(), val perMinute: Int = 30) {
        data class SriCatastro(val enabled: Boolean = true, val baseUrl: String = "https://srienlinea.sri.gob.ec", val timeoutMs: Long = 6000)
    }
    data class Session(val cookieName: String = "STUVFACT_SESSION", val ttlHours: Long = 8, val secureCookie: Boolean = true, val allowedOrigins: List<String> = emptyList())
    data class Security(val audience: String, val allowedIssuers: List<String>)
    data class Management(
        val baseUrl: String, val tokenUrl: String, val clientId: String, val clientSecret: String,
        val appKey: String, val entitlementsCacheSeconds: Long = 300, val failClosed: Boolean = true,
    )
    data class Vault(
        /** Clave vigente (32 bytes base64). Se usa para sellar. */
        val masterKey: String,
        /** Identificador de la clave vigente (1..255). Súbalo al rotar. */
        val keyId: Int = 1,
        /** Claves anteriores aún necesarias para abrir blobs viejos: kid → base64. Retirar tras re-sellar. */
        val previousKeys: Map<String, String> = emptyMap(),
        /** Re-sella al arrancar todo blob que no use la clave vigente (rotación). */
        val rekeyOnStartup: Boolean = false,
    )
    data class Sri(
        val recepcionTest: String, val autorizacionTest: String, val recepcionProd: String, val autorizacionProd: String,
        val connectTimeoutMs: Int = 5000, val readTimeoutMs: Int = 30000, val maxConcurrentCalls: Int = 8,
        val authorizationDeadlineHours: Long = 24,
        val portal: SriPortal = SriPortal(),
        /** Versión del XSD de factura. POR VALIDAR contra ficha v2.34 antes de producción (ver docs/04). */
        val invoiceSchemaVersion: String = "1.1.0",
        /** Feriados (ISO yyyy-MM-dd) que desplazan el plazo de anulación. Sin lista solo se consideran fines de semana. */
        val holidays: List<String> = emptyList(),
    )
    data class SriPortal(
        val baseUrl: String = "https://srienlinea.sri.gob.ec",
        val issuedPath: String = "/comprobantes-electronicos-internet/pages/consultas/menu.jsf",
        val receivedPath: String = "/comprobantes-electronicos-internet/pages/consultas/recibidos/comprobantesRecibidos.jsf",
        val menuContextUrl: String = "https://srienlinea.sri.gob.ec/tuportal-internet",
        val menuContextPath: String = "Facturación Electrónica",
        val menuFavorite: String = "S",
        val timeoutSeconds: Long = 30,
        val keycloakAuthorizePath: String = "/auth/realms/Internet/protocol/openid-connect/auth",
        val keycloakTokenPath: String = "/auth/realms/Internet/protocol/openid-connect/token",
        val keycloakClientId: String = "app-sri-claves-angular",
        val keycloakRedirectUri: String = "https://srienlinea.sri.gob.ec/sri-en-linea//contribuyente/perfil",
        val warmupPath: String = "/tuportal-internet/accederAplicacion.jspa?redireccion=57&idGrupo=55",
        val timeoutMs: Long = 30_000,
        val userAgent: String = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/128.0.0.0 Safari/537.36",
    ) {
        override fun toString() = "SriPortal(baseUrl=$baseUrl, issuedPath=$issuedPath, receivedPath=$receivedPath)"
    }
    data class Signing(val maxConcurrent: Int = 4)
    data class Outbox(val pollIntervalMs: Long = 2000, val batchSize: Int = 20)
}
