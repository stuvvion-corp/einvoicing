# SRI — comprobantes recibidos

Implementación inicial de `feat/sri-received-documents` dentro de `einvoicing`. No crea un servicio separado ni modifica el flujo de emisión.

## Flujo

1. Un usuario OWNER solicita un challenge para el emisor.
2. La extensión STUVVION entrega RUC/identificación adicional/clave directamente al endpoint de credenciales. La clave no pasa por el JavaScript de la app.
3. El backend consume el challenge de un solo uso, sella los datos con el `CertificateVault` (AES-256-GCM y AAD `organizationId|issuerId`) y guarda la versión/estado.
4. La app crea una sincronización indicando emisor y fechas.
5. El worker recupera el secreto en memoria, inicia sesión Keycloak, establece la sesión JSF del portal, lista las claves de acceso recibidas por mes y recupera el XML autorizado con el `SriGateway` SOAP ya existente.
6. El XML original se guarda en `received_document`; la clave de acceso es idempotente por organización.

## API

- `POST /api/v1/sri/received-documents/credentials/challenges` — Bearer Management, OWNER. Body: `{"issuerId":"<uuid>"}`. Devuelve challenge y vencimiento.
- `POST /api/v1/sri/received-documents/credentials` — endpoint público limitado por challenge. Body: `{"challenge":"...","additionalId":"...","password":"..."}`. El challenge expira en 3 minutos y solo se consume una vez.
- `GET /api/v1/sri/received-documents/credentials?issuerId=<uuid>` — estado de credenciales.
- `POST /api/v1/sri/received-documents/sync` — Bearer Management. Body: `{"issuerId":"<uuid>","dateFrom":"YYYY-MM-DD","dateTo":"YYYY-MM-DD"}`. Responde 202 y un id.
- `GET /api/v1/sri/received-documents/sync/<id>` — progreso/resultado de la sincronización.

## Configuración requerida

- `SRI_PORTAL_BASE_URL` (default `https://srienlinea.sri.gob.ec`)
- `SRI_PORTAL_MENU_PATH`
- `SRI_PORTAL_RECEIVED_PATH`

Las dos rutas de portal se dejan explícitas porque el ZIP PHP de referencia proporcionado no incluía el archivo de configuración donde se definen `portal_documents_issued_path` y `portal_documents_received_path`. No se inventan rutas. Deben validarse en el portal actual antes de habilitar el worker.

Los WSDL SOAP de autorización reutilizan `SRI_AUTORIZACION_TEST` y `SRI_AUTORIZACION_PROD` ya configurados en el servicio.

## Seguridad y límites

- Cookies y token de Keycloak son efímeros y aislados por ejecución; no se guardan en DB ni logs.
- La clave SRI se almacena cifrada con el vault existente.
- No se registra la contraseña, tokens, cookies ni cuerpos XML en logs.
- Se limita a una sincronización activa por emisor y se acota la concurrencia global.
- Si el SRI solicita CAPTCHA u otra intervención, el worker termina en `REQUIRES_USER_ACTION`; no intenta resolver ni evadir el control.
- Si el SRI rechaza credenciales, estas pasan a `INVALID`; la app debe solicitar actualización mediante la extensión.
- La extracción lista claves de acceso del portal y consulta el XML autorizado por SOAP. Si el SOAP no devuelve autorización, el resultado queda `PARTIAL` para reintento posterior; el fallback de descarga XML desde el portal y RIDE todavía no forman parte de esta primera implementación.

## Validación pendiente antes de producción

- Confirmar las rutas de navegación actuales del portal en entorno autorizado.
- Ejecutar compilación/tests Gradle y pruebas controladas con una cuenta de contribuyente autorizada.
- Validar el formulario Keycloak y la respuesta JSF actual; el SRI puede modificar su interfaz.
- Probar la ruta CAPTCHA manual: el comportamiento esperado es pedir intervención y no automatizarla.