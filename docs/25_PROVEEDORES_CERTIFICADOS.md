# 25 — Proveedores de certificados (Uanataca/Namirial) y caducidad

## Compra de certificados: Uanataca Precompra v1.1 (2026-12-26)
Fuente: [APIs de integración Módulo Precompra v1.1](https://namirial.atlassian.net/wiki/spaces/BES/pages/1408434222). Escrito contra esa página y probado con un servidor simulado; **no verificado contra `api-test`** (faltan credenciales).

| Uso | Llamada del proveedor |
|---|---|
| Token (~305 s) | `POST /auth/login` |
| Catálogo | `GET /products` |
| Crear solicitud (gasta Uanacréditos) | `POST /certificateRequests` → 201 + `Location` |
| Estado / conciliación | `GET /certificateRequests?uuid=` / `?q=` |
| Saldo | `GET /uanacredits/balance` → gauge `einvoicing_uanacredits_balance` |

**API propia** (solo OWNER): `GET /api/v1/certificate-products`; `POST /api/v1/issuers/{id}/certificate-requests` (multipart: `data` JSON + `frontIdentification`, `backIdentification`, `selfie`…, cabecera `Idempotency-Key`, 202); `GET` de la misma ruta.

**Flujo**: solicitud → revisión del proveedor → `ISSUED` → Uanataca envía al titular por correo el enlace para generar el P12 → el OWNER lo carga con `PUT /issuers/{id}/certificate`. La API no entrega el P12.

**Doble compra**: el proveedor no es idempotente. La fila se guarda antes de llamar, hay una solicitud abierta por emisor y un timeout o 5xx queda `UNCERTAIN`: se busca por identificación, producto y fecha, y nunca se reenvía. Sin registro a las 2 h pasa a `FAILED`. Con varias coincidencias se emite un log `ALERTA` para revisión manual.

**Datos personales**: fotos, documentos y contacto solo viven en memoria durante el envío. Se guarda la identificación y se exige `dataConsent`.

**Configuración**: `UANATACA_ENABLED` (false), `UANATACA_BASE_URL` (pruebas; producción `https://distribuidores.uanatacaec.com`), `UANATACA_USERNAME`, `UANATACA_PASSWORD`, `UANATACA_ALLOWED_ORGANIZATIONS` (vacío = ninguna: el saldo es de STUVVION y aún no hay cobro al cliente), `UANATACA_BODY_AS_ARRAY`. El proxy de producción limita `/api/` a 5 MB: subirlo a 25 MB antes de admitir video.

**Fuera de alcance**: token físico, ofertas y renovación (`renewalUuid` sin semántica documentada).

## SignBox / One-Shot / VOL (revisado 2026-12-13)
Sin contrato público legible (rutas, autenticación, esquemas, soporte XAdES) ni sandbox: no hay adaptador.

## Por qué no bloquea la facturación
El SRI exige XAdES-BES con el certificado del emisor; la firma se hace localmente con el P12 sellado (`XadesSigning`, perfil SRI: enveloped `#comprobante`, RSA-SHA1, C14N, `SigningCertificate` v1) y se verifica criptográficamente antes de enviar.

## Avisos de caducidad (implementado)
`CertificateExpiryWatcher` cada `einvoicing.certificates.watch-interval-minutes` (360) evalúa umbrales `alert-days` (30,15,7,1; 0 = vencido). Por aviso: auditoría del tenant `CERTIFICATE_EXPIRING|CERTIFICATE_EXPIRED`, contador `einvoicing_certificate_expiry_alerts_total{days}`, gauge `einvoicing_certificates_expiring`. Idempotente entre reinicios/instancias (`certificate_expiry_alert`, V6).

## Preguntas abiertas para Uanataca
1. ¿El cuerpo de `POST /certificateRequests` es un objeto o un arreglo? El texto describe un objeto y el ejemplo muestra un arreglo.
2. ¿`APPROVED` (ejemplo de respuesta) equivale a `ISSUED`? No está en la lista de estados; hoy se trata como en revisión.
3. Formatos y tamaños de fotos y documentos, y forma del cuerpo de error. Solo se documenta el video (MP4, 15 MB).
4. ¿Qué `uuid` va en `renewalUuid` y qué requisitos tiene la renovación?
5. ¿SignBox/One-Shot firman XAdES-BES enveloped con los parámetros del SRI?
