# 12 — Firma XML y custodia de certificados

- Firma: XAdES-BES enveloped, RSA-SHA1, P12 2048 (ficha SRI v2.32). Implementada con DSS (`XadesSignerAdapter`) con `XAdES_BASELINE_B` + `SHA1`. **No validada contra celcer.**
- CPU-bound: se ejecuta en `Dispatchers.Default` con semáforo (`einvoicing.signing.max-concurrent`); nunca en el event loop.
- Custodia: P12 y contraseña se guardan **sellados** AES-256-GCM (`CertificateVault`, AAD = `org|issuer`); un blob copiado a otro tenant no descifra. Clave maestra en `VAULT_MASTER_KEY` (base64, 32 bytes), distinta por entorno. Material en claro solo en memoria durante la firma y se pone a cero después.
- Nunca se registran XML, claves, P12 ni contraseñas en logs ni en respuestas de error.

## Plan de prueba obligatorio (propietario)
1. Firmar el XML dorado con un P12 de pruebas y validar la firma con una herramienta independiente.
2. Enviar a `celcer` y confirmar RECIBIDA/AUTORIZADO.
3. Si el SRI rechaza por firma, probar `XAdES_BASELINE_B` vs. parámetros explícitos (política, propiedades firmadas).

## Pendiente
Carga/rotación de certificados por API (hoy se insertan por SQL/administración), rotación de `VAULT_MASTER_KEY` (re-sellado por lotes), alerta de vencimiento.

## Actualización 2026-11-30
La contraseña del P12 se pide **una sola vez** (`PUT /issuers/{id}/certificate`), se verifica y se sella junto al P12; el firmado la descifra en memoria. El firmador elige la clave vigente de mayor vencimiento (antes tomaba la primera). Chile reutiliza el mismo P12 (XMLDSig). Ver docs/16.


## Actualización 2026-12-13
Perfil SRI explícito en `XadesSigning`: referencia `URI="#comprobante"` con transformada enveloped-signature, C14N inclusiva, RSA-SHA1/SHA1, `xades:SigningCertificate` v1 (no `V2` de EN 319 132), KeyInfo firmado, MimeType `text/xml`. Tras firmar se verifica (JSR-105) y se rechaza si no es válida. Probado: `XadesSigningTest` (firma, XSD, alteración detectada, certificado vencido) y E2E. Sigue pendiente la prueba en celcer.
