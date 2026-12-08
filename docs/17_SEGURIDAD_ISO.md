# 17 — Seguridad y alineación con ISO (Facturación)

> **Alcance y honestidad:** una certificación ISO es del *sistema de gestión* de la organización (políticas, riesgos, auditoría interna, proveedores), no de un repositorio. Este documento mapea los **controles técnicos** que el código sí implementa (o no) frente a ISO/IEC 27001:2022 Anexo A. Se asumieron 27001/27002 y, para nube y datos personales, 27017/27018/27701; **confirmar qué normas ISO aplican a la organización** para ajustar el mapa.

| Control (27001:2022) | Qué hace el código | Archivo | Estado |
|---|---|---|---|
| A.5.15 / A.8.2 Control de acceso y privilegios | Roles de Management: `OWNER` administra (emisores, establecimientos, puntos, certificado, anulaciones); `MEMBER` opera. Token sin `role` no administra. Denegaciones auditadas | `shared/Authz`, `IssuerController`, `VoucherController` | Escrito, sin compilar |
| A.5.16 Gestión de identidad | Sin login/registro/JWT propios; solo valida tokens de Management (JWKS, `iss`, `aud`) | `SecurityConfig` | Escrito |
| A.8.3 Restricción de acceso a la información | Todo SQL filtra por `organization_id` del token; nunca de cuerpo/ruta | repositorios, `Authz.actor` | Escrito |
| A.8.5 Autenticación segura | Delegada a Management (MFA/política allí) | — | Fuera de alcance |
| A.8.15 Registro (logging) / A.5.28 evidencias | `audit_log` append-only (trigger anti-UPDATE/DELETE): actor, rol, acción, objetivo, resultado, correlación. Sin secretos ni contenido | `V3__audit_log.sql`, `audit/Audit.kt` | SQL ejecutado en PG16; Kotlin sin compilar |
| A.8.24 Criptografía / A.8.24 gestión de claves | P12 y contraseña sellados AES‑256‑GCM con AAD (org\|emisor); clave maestra por entorno; **rotación versionada** (`key-id`, `previous-keys`, re‑sellado `rekey-on-startup`) | `CertificateVault`, `CertificateRekeyRunner` | Kotlin sin compilar; prueba escrita no ejecutada |
| A.8.4 / A.5.17 Secretos | Todo secreto por variable de entorno; `.env*` fuera de git; `scripts/security/secret-scan.sh` (CI/pre‑commit) | `application.yml`, script | Script ejecutado (ver abajo) |
| A.8.7 Antimalware / A.8.26 requisitos de seguridad de apps | XML de entrada con parser sin DTD/entidades externas; límite de tamaño del P12 (200 KB); validación XSD antes de firmar; escape de XML y HTML (RIDE) | `SecureXml`, `Pkcs12Support`, `XsdValidatorAdapter` | Escrito |
| A.8.28 Codificación segura | Mensajes de error genéricos en P12 (no distingue contraseña vs archivo); contraseña no se registra ni se devuelve y se pone a cero en memoria | `Pkcs12Support`, `IssuerAdminService` | Escrito |
| A.8.14 Redundancia / A.5.30 continuidad | Contingencia SRI con circuit breaker, cola persistente, reintentos y alertas | `contingency/*`, docs/14 | Escrito |
| A.8.13 Copias de seguridad | **No implementado aquí**: depende de la plataforma (PITR de PostgreSQL). Los blobs sellados se respaldan con la BD; las claves **no** deben respaldarse junto a ellos | — | Proceso del operador |
| A.5.23 Servicios en la nube (27017) / A.5.34 PII (27018/27701) | Datos personales mínimos (identificación, nombre, dirección, email); sin tarjetas. Falta política de retención/anonimización y atención de derechos ARCO | — | **Pendiente** |
| A.8.8 Vulnerabilidades técnicas | Dependencias sin análisis (SCA) ni SAST en CI | — | **Pendiente** (añadir Dependabot/OWASP Dependency‑Check y gitleaks en CI) |
| A.5.7 / A.8.16 Monitoreo | Alertas de cola solo por log `ALERTA` | `ContingencyWatcher` | **Pendiente** integrar Alertmanager |

## Evidencia de retención fiscal
Los artefactos XML (original, firmado, autorizado) y eventos son **append‑only** por trigger. Plazo de conservación de comprobantes: **POR VALIDAR con la normativa vigente del SRI/SII** (no se implementó purga).

## Lo que debe hacer la organización (no es código)
Política de seguridad y alcance del SGSI, análisis y tratamiento de riesgos, inventario de activos, gestión de proveedores (Management, PostgreSQL gestionado, SRI/SII), plan de respuesta a incidentes, formación, auditoría interna y revisión por la dirección.
