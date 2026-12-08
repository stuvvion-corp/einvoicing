# STUVVION Facturación Electrónica (`stuvfact`)

Servicio de facturación electrónica (Ecuador/SRI primero). Kotlin · Spring Boot 4 WebFlux · coroutines · R2DBC/PostgreSQL · Flyway · hexagonal.

> **Estado: escrito, no compilado.** Léase `docs/21_ROADMAP_Y_ESTADO.md` antes de usarlo. No hay evidencia de cumplimiento tributario hasta pasar pruebas contra celcer.

## Principios
- Sin auth propio: valida tokens de **Management** (JWKS). Tenant = claim `org_id`.
- Plan, derechos y consumo: Management.
- Sin base de datos ni entidades compartidas con el ERP; integración por API versionada.
- Resultado incierto del SRI ⇒ se consulta antes de reenviar. Documentos autorizados no se borran.

## Arranque rápido
```bash
cp .env.example .env   # completar; nunca versionar
docker compose -f compose.dev.yml up -d
./gradlew test         # unitarias (sin infraestructura)
./gradlew bootRun
```
Requiere `VAULT_MASTER_KEY` (`openssl rand -base64 32`), cuenta de servicio en Management y JWKS accesible.

## Documentación
`docs/04` tributaria · `08` Management · `11` ciclo de vida · `12` firma · `13` API · `21` estado · `23` decisiones.

## Estructura
`document/` (dominio, puertos, servicios, adaptadores web/persistencia/SRI/firma/XML/Management) · `issuer/` · `shared/` · `config/`. Reglas verificadas por `ArchitectureTest`.
