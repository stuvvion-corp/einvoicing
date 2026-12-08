# Cambios 2026-11-30 (delta sobre stuvvion-einvoicing)
- V2 migración (jurisdicción, tablas Chile, metadatos de certificado) — ejecutada en PostgreSQL 16.
- Anexo 26 / RUC Proveedor; golden XML actualizado (xmllint OK vs XSD 1.1.0 y 2.1.0).
- RIDE HTML con proveedor; `SecureXml`.
- Alta de emisores y certificado único sellado; `Pkcs12Support`; firmador elige clave vigente.
- Contingencia: monitor, gateway resiliente, envío inmediato, watcher, API.
- Chile (POR VALIDAR): Rut, DTE/TED, CAF, XMLDSig, EnvioDTE, cliente SII.
- Kotlin NO compilado (Maven/Gradle bloqueados). Tests Kotlin escritos, no ejecutados.
# CHANGELOG 2026-11-30 (entrega 2)
## Facturación
- Comprobantes EC: notas de crédito/débito, retenciones, guías, liquidaciones (`voucher/*`), XSD por tipo, XML validados con `xmllint` contra XSD oficiales (goldens).
- Anulación: `VoidPolicy` + `VoidService` (la anulación se confirma en el portal SRI; no hay web service).
- Seguridad: RBAC OWNER/MEMBER (`Authz`), `audit_log` append-only (V3), vault v2 con rotación de claves, `secret-scan.sh`, docs 17/18.
- Validación normativa: docs 04 y 15 actualizados con hallazgos y certeza.
## No implementado
- Chile NC 61 / ND 56 / Guía 52 (zona Referencia, IndTraslado) y endpoints de emisión CL.
- Validación XSD del SII (binarios ilegibles desde aquí).
## ERP
- Retirados planes, pagos SaaS y administración de tenants; entitlements vía Management; secuencial atómico; `.env*` retirados.
# 2026-12-07 · Espacio de trabajo web y consulta de RUC
- Nuevo: consulta de contribuyente por RUC/cédula (Taxo + catastro SRI opcional), validación de cédula/RUC, caché y límite por organización.
- Nuevo: contactos (CRUD + CSV), catálogo, borradores, búsqueda/exportación de comprobantes, consulta por clave de acceso, listados de emisores/establecimientos/puntos.
- Nuevo: sesión web por SSO de Management (sin login propio) + filtro de sesión con CSRF por cabecera.
- Nuevo: frontend `web/` (Vue 3 + Vite + TS), servido desde `static/`; Dockerfile con etapa de build web.
- Migración `V5__workspace.sql`.
- Cambio: `ManagementClient` pide además el scope `tenant:sso:validate`.
- Cambio: error `rate_limited` → HTTP 429.
- Sin compilar el código Kotlin (ver docs/24).
