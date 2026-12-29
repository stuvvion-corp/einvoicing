# SRI — comprobantes recibidos

Implementación inicial de `feat/sri-received-documents` dentro de `einvoicing`. No crea un servicio separado ni modifica el flujo de emisión.

## Flujo

1. Un usuario OWNER solicita un challenge para el emisor.
2. La extensión STUVVION entrega RUC/identificación adicional/clave directamente al endpoint de credenciales. La clave no pasa por el JavaScript de la app.
3. El backend consume el challenge de un solo uso, sella los datos con el `CertificateVault` (AES-256-GCM y AAD `organizationId|issuerId`) y guarda la versión/estado.
4. La app crea una sincronización indicando emisor y fechas.
5. El worker recupera el secreto en memoria, inicia sesión Keycloak, establece la sesión JSF del portal, lista las claves de acceso recibidas por mes y recupera el XML autorizado con el `SriGateway` SOAP ya existente.
6. Si SOAP todavía no devuelve autorización, el worker hace un segundo pase SOAP y usa el fallback XML del portal JSF para las claves pendientes. El XML firmado original se guarda en `received_document`; la clave de acceso es idempotente por organización.

## API

- `POST /api/v1/sri/received-documents/credentials/challenges` — Bearer Management, OWNER. Body: `{"issuerId":"<uuid>"}`. Devuelve challenge y vencimiento.
- `POST /api/v1/sri/received-documents/credentials` — endpoint público limitado por challenge. Body: `{"challenge":"...","additionalId":"...","password":"..."}`. El challenge expira en 3 minutos y solo se consume una vez.
- `GET /api/v1/sri/received-documents/credentials?issuerId=<uuid>` — estado de credenciales.
- `POST /api/v1/sri/received-documents/sync` — Bearer Management. Body: `{"issuerId":"<uuid>","dateFrom":"YYYY-MM-DD","dateTo":"YYYY-MM-DD"}`. Responde 202 y un id.
- `GET /api/v1/sri/received-documents/sync/<id>` — progreso/resultado de la sincronización.

## Configuración requerida

- `SRI_PORTAL_BASE_URL` (default `https://srienlinea.sri.gob.ec`)
- `SRI_PORTAL_DOCS_ISSUED_PATH` (default `/comprobantes-electronicos-internet/pages/consultas/menu.jsf`)
- `SRI_PORTAL_DOCS_RECEIVED_PATH` (default `/comprobantes-electronicos-internet/pages/consultas/recibidos/comprobantesRecibidos.jsf`)
- `SRI_PORTAL_MENU_CONTEXTO` (default `https://srienlinea.sri.gob.ec/tuportal-internet`)
- `SRI_PORTAL_MENU_PATH` (default `Facturación Electrónica`; es el valor de `pathMPT`, no una URL)
- `SRI_PORTAL_MENU_FAVORITO` (default `S`)
- `SRI_HTTP_TIMEOUT` (segundos; default `30`)

Estas variables corresponden al `.env` y a `fiscal-extraction.sri` del Laravel de referencia. El backend hace GET del menú de emitidos con el contexto MPT y después abre la ruta de recibidos con el mismo contexto. `SRI_PORTAL_LOGIN_PATH`, `SRI_PORTAL_RIDE_PATH` y `SRI_SESSION_TTL_MINUTES` se conservan como referencia de la app anterior; este worker descubre el formulario Keycloak mediante el flujo OIDC configurado y usa sesiones efímeras por sincronización. El RIDE/PDF queda fuera del alcance de recibidos.

Los WSDL SOAP de autorización reutilizan `SRI_AUTORIZACION_TEST` y `SRI_AUTORIZACION_PROD` ya configurados en el servicio.

## Seguridad y límites

- Cookies y token de Keycloak son efímeros y aislados por ejecución; no se guardan en DB ni logs.
- La clave SRI se almacena cifrada con el vault existente.
- No se registra la contraseña, tokens, cookies ni cuerpos XML en logs.
- Se limita a una sincronización activa por emisor y se acota la concurrencia global.
- Solo si el portal presenta un widget CAPTCHA interactivo se marca `REQUIRES_USER_ACTION`; la mera presencia de scripts/referencias genéricas a reCAPTCHA no detiene la consulta. No se resuelve ni evade ningún desafío.
- Si el SRI rechaza credenciales, estas pasan a `INVALID`; la app debe solicitar actualización mediante la extensión.
- La extracción lista claves de acceso del portal y consulta el XML autorizado por SOAP. Si el SOAP no devuelve autorización en el primer pase, se repite la consulta SOAP y después se intenta el XML desde `lnkXml` en el portal de recibidos. Si el portal tampoco entrega un XML autorizado, el resultado queda `PARTIAL`. El RIDE/PDF no forma parte de este flujo.

## Validación pendiente antes de producción

- Confirmar las rutas de navegación actuales del portal en entorno autorizado.
- CI ejecutado: `./gradlew clean test integrationTest` y construcción Docker completados correctamente en el commit `96c84565ab7728d6bfbfe6e651dd7a90e3b7a51f`.
- Pendiente: pruebas controladas con una cuenta de contribuyente autorizada.
- Validar el formulario Keycloak y la respuesta JSF actual; el SRI puede modificar su interfaz.
- Probar la ruta de desafío CAPTCHA interactivo (si se presenta): pedir intervención sin automatizarla.
- Validar navegación MPT con los valores de configuración de Laravel, reintento mensual, segundo pase SOAP y fallback XML de portal.