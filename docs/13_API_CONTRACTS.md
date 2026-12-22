# 13 — Contratos de API (v1)

Todas requieren `Authorization: Bearer <token de Management>`. Errores en `application/problem+json` con `code`.

| Método | Ruta | Descripción |
|---|---|---|
| POST | `/api/v1/invoices` | Emite (valida, consume secuencial, genera, valida XSD, firma). Cabecera obligatoria `Idempotency-Key`. **202** + `Location`; el envío al SRI es asíncrono |
| GET | `/api/v1/invoices/{id}` | Estado técnico y tributario |
| GET | `/api/v1/invoices?limit&cursor` | Paginación por cursor (`createdAt,id`), máx. 100 |
| GET | `/api/v1/invoices/{id}/xml?kind=XML_ORIGINAL\|XML_SIGNED\|XML_AUTHORIZED` | Artefacto |

Códigos: 401/403 token; 402 plan sin facturación; 404; 409 conflicto/idempotencia; 422 validación; 503 Management no verificable (fail-closed).

Cuerpo de `POST` (resumen): `emissionPointId`, `issueDate`, `buyer{idType,id,name,address?,email?}`, `lines[{mainCode,description,quantity,unitPrice,discount,vat}]`, `payments[{method,total}]`, `additionalInfo`, `tip`. `vat` ∈ ZERO, FIVE, TWELVE, THIRTEEN, FOURTEEN, FIFTEEN, NOT_SUBJECT, EXEMPT.

No existen endpoints de auth. Pendiente: alta de emisor/establecimiento/punto/certificado por API, webhooks de estado, otros comprobantes.

## Adiciones 2026-11-30 (todas requieren token de Management con `org_id`)
| Método | Ruta | Descripción |
|---|---|---|
| GET | `/api/v1/invoices/{id}/ride` | RIDE HTML con bloque de proveedor (Anexo 26) |
| POST | `/api/v1/invoices/{id}/retry` | Reintento manual (202); concilia antes de reenviar |
| GET | `/api/v1/contingency/status` | Modo SRI, cola pendiente y antigüedad del tenant |
| POST | `/api/v1/issuers` | Alta de emisor (`jurisdiction` EC\|CL) |
| POST | `/api/v1/issuers/{id}/establishments` , `…/{eid}/emission-points` | Alta de establecimiento y punto |
| PUT/GET | `/api/v1/issuers/{id}/certificate` | Carga única del P12 (multipart `p12`,`password`) / estado y vencimiento |
Pendiente: restringir altas a rol de administrador del tenant cuando Management defina el scope.


## Comprobantes adicionales (2026-11-30)
`POST /api/v1/{credit-notes|debit-notes|withholdings|dispatch-guides|purchase-settlements}` — cuerpo `{emissionPointId, data}` + cabecera `Idempotency-Key`. `GET /api/v1/invoices/{id}/void-eligibility`, `POST /api/v1/invoices/{id}/void` (solo `OWNER`, requiere `confirmedInSriPortal`), `GET /api/v1/invoices/{id}/ride`. Altas de emisor/establecimiento/punto/certificado: solo `OWNER` (403 si no).

## Observabilidad (2026-12-22, solo `OWNER`)
| Método | Ruta | Descripción |
|---|---|---|
| GET | `/api/v1/observability/overview?period&environment` | Comprobantes por resultado y su comparación con el periodo anterior, tiempo hasta la autorización, rechazos por código del SRI, caducidad de certificados, tráfico de API y webhooks |
| GET | `/api/v1/observability/requests?period&status&before&limit` | Peticiones a la API. `status` admite `404` o `5xx`; se pagina con `nextBefore` |
| GET | `/api/v1/observability/webhook-deliveries?period&failed&before&limit` | Cada intento de entrega, con su código HTTP o el tipo de fallo |

`period` ∈ `24h`, `7d` (por defecto), `30d`. Toda respuesta autenticada lleva `X-Request-Id`, el mismo que aparece en `requests`.
Se guarda el patrón de la ruta (`/api/v1/invoices/{id}`), nunca la ruta real, el cuerpo ni la IP. Retención: `OBSERVABILITY_RETENTION_DAYS` (60).
