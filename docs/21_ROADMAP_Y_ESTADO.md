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
