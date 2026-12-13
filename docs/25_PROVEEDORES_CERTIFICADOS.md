# 25 — Proveedores de certificados (Uanataca/Namirial) y caducidad

## Qué está documentado públicamente (revisado 2026-12-13)
Fuente: espacio Confluence `namirial.atlassian.net/wiki/spaces/BES` (Uanataca-BES).
- **SignBox Optimizer**: API REST desplegada on-premise (Docker, imagen `uanataca_optimizer:1.1.0`, puerto 16100), firma por hash con claves en QSCD de Uanataca, sellado de tiempo y LTV. Documenta apariencia de firma PDF y webhooks `url_out` (documento firmado) / `urlback` (logs). Ejemplos solo en formato PAdES.
- **SignBox (LEGACY)**: llamada SIGN (`sign_api_v1_sign_post`), sandbox `https://signbox.developers.uanataca.com`, errores "Pin invalid", "Invalid Otp", "Invalid Environment".
- One-Shot, VOL, Registration Authority, Timestamp: páginas índice sin contrato.

## Qué NO está documentado (bloqueo)
Rutas, autenticación, esquemas de petición/respuesta y soporte XAdES de cualquier API: la referencia está en un visor JS externo (`cdn.developers.uanataca.com`) que no expone el contrato, y no hay credenciales sandbox. Tampoco hay API pública documentada de compra, pago o renovación.
**Decisión**: no se implementa adaptador HTTP (regla: no inventar endpoints). Se deja el puerto `CertificateProviderPort` con `NoCertificateProvider` (falla explícitamente; nunca simula éxito). Al recibir contrato + sandbox: crear `UanatacaCertificateProvider` como bean y el `@ConditionalOnMissingBean` cede.

## Por qué no bloquea la facturación
El SRI exige XAdES-BES con el certificado del emisor; la firma se hace localmente con el P12 sellado (`XadesSigning`, perfil SRI: enveloped `#comprobante`, RSA-SHA1, C14N, `SigningCertificate` v1) y se verifica criptográficamente antes de enviar.

## Avisos de caducidad (implementado)
`CertificateExpiryWatcher` cada `einvoicing.certificates.watch-interval-minutes` (360) evalúa umbrales `alert-days` (30,15,7,1; 0 = vencido). Por aviso: auditoría del tenant `CERTIFICATE_EXPIRING|CERTIFICATE_EXPIRED`, contador `einvoicing_certificate_expiry_alerts_total{days}`, gauge `einvoicing_certificates_expiring`. Idempotente entre reinicios/instancias (`certificate_expiry_alert`, V6).

## Preguntas abiertas para Namirial/Uanataca
1. Contrato OpenAPI de RA (emisión/renovación/revocación de certificados de persona natural y representante legal en Ecuador) y si existe compra por API.
2. ¿SignBox/One-Shot firman XAdES-BES enveloped de XML (no solo PAdES) con los parámetros que exige el SRI?
3. Autenticación (usuario/PIN/OTP), entornos sandbox/producción y verificación de webhooks.
