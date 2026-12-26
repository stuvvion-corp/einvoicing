# 21 — Estado real y roadmap

Leyenda: **escrito** = código sin compilar · **verificado** = ejecutado con evidencia.

## Verificado (ejecutado en la sesión de generación)
- 13 XSD del SRI + xmldsig: `xmllint` compila y valida 12/13 muestras (la 13.ª, plantilla con `incoTerm` vacío).
- XML dorado de factura 1.1.0 valida contra `factura_V1.1.0.xsd` y `V2.1.0.xsd`.
- Módulo 11: constantes de `AccessKeyTest` calculadas con una implementación Python independiente.
- Revisión estática: llaves balanceadas e imports internos existentes (script en README).

## Escrito, NO compilado, NO ejecutado
Todo el Kotlin, Gradle, SQL de Flyway y Dockerfile. La red de la sesión bloqueó Maven Central, no hay `kotlinc` ni dependencias. **El primer `./gradlew test` es la validación real**; se esperan errores de compilación y ajustes de API, en especial:
- Coordenadas/paquetes de Spring Boot 4 (`spring-boot-starter-flyway`, Jackson 3 `tools.jackson.*`) y DSS 6 (`Pkcs12SignatureToken`, `XAdESService`) — marcados `[VERIFICAR]`.
- Binding R2DBC de `bytea`/`jsonb`/`timestamptz`.

## Qué debe ejecutar el propietario (en orden)
1. `./gradlew test` → corregir compilación; compartir la salida literal.
2. `docker compose -f compose.dev.yml up -d` y `./gradlew integrationTest` (hay que escribir los de Testcontainers: PENDIENTE).
3. Firmar el XML dorado con P12 de pruebas y enviarlo a celcer (doc 12).
4. Releer ficha técnica **v2.34** y cerrar los ★ de `04_AUDITORIA_TRIBUTARIA.md`.
5. Crear en Management cuenta de servicio y entitlements (`08`).
6. **Rotar los secretos expuestos** en los repos originales (ver auditoría Fase 0).

## Roadmap
| Fase | Contenido | Estado |
|---|---|---|
| 1 | Factura 1.1.0 asíncrona, conciliación, idempotencia, Management | escrito |
| 2 | Alta de emisor/establecimiento/punto/certificado por API; pruebas de integración | pendiente |
| 3 | Notas de crédito/débito, retenciones, guías, liquidaciones | pendiente |
| 4 | Webhooks de estado hacia ERP, cuota mensual, alertas | pendiente |
| 5 | Otras jurisdicciones | no iniciado |

## Estado 2026-11-30
Hecho (sin compilar Kotlin): Anexo 26, RIDE, alta de emisores y certificado único, contingencia, módulo Chile parcial (docs/15).
Pendiente: servicio/endpoints de emisión Chile, validación XSD/SII, notas de crédito/débito, retenciones, guías, liquidaciones; anulación; alertas externas; rol de administrador en altas; rotar secretos expuestos.


## Estado 2026-11-30 (entrega 2)
Hecho (escrito, sin compilar): comprobantes EC completos, anulación, RBAC, auditoría, rotación de vault, escáner de secretos.
Pendiente: compilar y ejecutar tests; Chile 56/61/52 y emisión CL; validar contra XSD del SII (`schema_dte.zip`) y certificación `maullin`; contrastar normas SRI con el texto oficial; políticas ISO organizacionales; SAST/SCA en CI.


## Estado 2026-12-13 (verificado con ejecución)
- `./gradlew test -PjavaVersion=21`: **84/84** OK. `./gradlew integrationTest`: E2E con PostgreSQL 17 (Testcontainers) OK: alta emisor/establecimiento/punto, carga P12, emisión idempotente, firma XAdES verificada, RECIBIDA → AUTORIZADO (SRI simulado), RBAC y aislamiento por tenant, avisos de caducidad.
- Corregido: 43 errores de compilación (declaraciones duplicadas, API Spring 7/Jackson 3/R2DBC), falta de `dss-utils-apache-commons` (la firma fallaba en runtime), falta de `spring-boot-starter-webclient` (el contexto no arrancaba), workers arrancando antes de Flyway, DOCTYPE externo en `xmldsig-core-schema.xsd` (XSD no validaba).
- Firma alineada al perfil de la ficha SRI (ver docs/12) + verificación JSR-105 antes del envío.
- Pendiente real: validar contra **celcer** con un P12 real (red de la sesión no alcanza al SRI); contrato Uanataca/Namirial (docs/25); JDK 25 en CI (se probó con 21 vía `-PjavaVersion=21`).

## Estado 2026-12-22 — Webhooks salientes (Fase 4)
- `POST/GET/DELETE /api/v1/webhooks` (solo OWNER): URL https:443 sin credenciales, resolución DNS sin IPs internas (SSRF); el secreto `whsec_…` se devuelve una vez y queda sellado (AES-GCM, AAD org|endpoint).
- Evento `document.authorized|not_authorized|returned` vía outbox transaccional (reintento con backoff), cabeceras `Stuvfact-Signature: t=…,v1=HMAC-SHA256(secret, "t.body")` y `Stuvfact-Event-Id` (idempotencia del receptor). Migración V8.
- Verificado: 96/96 `./gradlew test` (incl. ArchUnit); DDL V8 aplicado en PostgreSQL local. NO verificado: entrega HTTP real y repositorio R2DBC contra BD (sin Docker aquí; corre en CI con integrationTest). Limitación: la IP validada puede cambiar entre la validación y la conexión (DNS rebinding) — mitigar con proxy de salida en producción.

## Estado 2026-12-22 — Envío del comprobante por correo
- Al autorizarse, la outbox (`email.document`) envía al comprador (campoAdicional "Email" del XML firmado) el XML autorizado y el RIDE (HTML) por la API de Resend (`attachments[{filename,content base64}]`, `Idempotency-Key = doc-<id>-authorized`). Sin `RESEND_API_KEY`/`MAIL_FROM` no se envía (no es error). Remitente: el de la plataforma.
- Verificado: 100/100 `./gradlew test`. NO verificado: envío real a Resend (sin clave). Pendiente: RIDE en PDF (hoy HTML), remitente/dominio por emisor, plantilla por emisor.

## Estado 2026-12-22 — RIDE en PDF con código de barras
- `GET /api/v1/invoices/{id}/ride.pdf` (OpenHTMLtoPDF sobre el RIDE XHTML) con Code 128 de la clave de acceso (zxing); el correo adjunta el PDF y cae a HTML si el render falla.
- Verificado: 103/103 `./gradlew test -PjavaVersion=21`; el código de barras generado se decodifica de vuelta a la clave exacta. NO verificado: aceptación visual contra el formato RIDE del SRI por un contador, ni envío real por Resend.

## Estado 2026-12-26 — Compra de certificados (Uanataca Precompra)
- Adaptador, API, seguimiento y migración V15 (docs/25). Apagado por defecto.
- Verificado: 126/126 `test` y 3/3 `integrationTest` (PostgreSQL 16 local, proveedor simulado). NO verificado: `api-test` de Uanataca.
