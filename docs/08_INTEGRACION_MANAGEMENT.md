# 08 — Integración con Management (control plane)

Management es la **única** fuente de identidad, planes, pagos y consumo (ADR-006 de Management). Este servicio **no tiene** login, registro, refresh, emisión de JWT, usuarios ni contraseñas, ni facturación de planes propia.

| Necesidad | Mecanismo | Código |
|---|---|---|
| Autenticar al usuario | Resource server RS256 por JWKS (`/.well-known/jwks.json`); valida firma, expiración, `iss` ∈ {`stuvvion-management-tenant`, `stuvvion-management-service`} y `aud` = `stuvvion-management` | `SecurityConfig` |
| Tenant | Claim `org_id` del token; jamás de cuerpo/ruta/cabecera. Todo SQL filtra por `organization_id` | `InvoiceController.ctx` |
| Plan/derechos | `GET /api/v1/organizations/{org}/entitlements?appKey=stuvfact` con token de servicio; se exige estado ∈ {TRIAL, ACTIVE, PAST_DUE} y grant `einvoicing.enabled=true`; caché 5 min; **fail-closed** | `ManagementClient` |
| Consumo | `POST /api/v1/usage/events` (métrica `einvoicing.documents.authorized`, `eventId` = id del documento, idempotente); si falla, outbox con reintentos | `ManagementClient`, `DocumentWorker` |
| Token de servicio | `POST /api/v1/oauth/token` (client_credentials, 5 min), cuenta `stuvvion-stuvfact` con scopes `entitlements:read usage:write` y `appKey=stuvfact` | `ManagementClient` |

## Acciones requeridas en Management (no hechas)
1. Crear la cuenta de servicio `stuvvion-stuvfact` (appKey `stuvfact`).
2. Definir entitlements para el app_key `stuvfact`: `einvoicing.enabled` (BOOLEAN) y, a futuro, `einvoicing.documents.monthly` (INT). Hoy el catálogo tiene el app_key pero **ningún grant**.
3. Confirmar el nombre de la métrica de consumo.

## Decisiones abiertas
- **ERP → Facturación**: un token de servicio no lleva `org_id`; hay que definir si el ERP reenvía el token del usuario (recomendado para MVP) o si se acuerda un claim/cabecera firmada de organización. Hoy solo se aceptan tokens de organización.
- **Límites del plan**: se cumplen `einvoicing.issuers.max`, `einvoicing.emission_points.max` y `einvoicing.documents.monthly` (mes calendario de Ecuador, solo producción; las notas de crédito nunca se bloquean). Un grant ausente no restringe: los planes tienen que definirlos.
- **Roles/scopes** `tenant:*` no se comprueban por endpoint todavía.
- **SSO launch** (`/tenant/apps/stuvfact/launch`): solo si Facturación tendrá UI propia; hoy es API pura.

## Acceso a la aplicación según el plan

La cuenta es común a todos los productos, así que `PlanAccessFilter` comprueba la suscripción de `stuvfact` en toda `/api/v1/**` (salvo `/api/v1/auth/**` y `/api/v1/access`):

| Nivel | Cuándo | Efecto |
|---|---|---|
| `FULL` | TRIAL, ACTIVE o PAST_DUE con `module.einvoicing` | Todo |
| `READ_ONLY` | SUSPENDED o CANCELED | Consultar y recuperar la contraseña de la firma; el resto responde 402 |
| `NONE` | Sin suscripción, sin el módulo o aún sin primer pago | 402 en todo |

`GET /api/v1/access` devuelve `{level, reason}` para que la web muestre la pantalla de contratación.
