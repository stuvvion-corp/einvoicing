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
| PUT | `/api/v1/issuers/{id}/environment` | `{"environment":1|2}`; solo OWNER; producción exige certificado vigente |
Pendiente: restringir altas a rol de administrador del tenant cuando Management defina el scope.


## Comprobantes adicionales (2026-11-30)
`POST /api/v1/{credit-notes|debit-notes|withholdings|dispatch-guides|purchase-settlements}` — cuerpo `{emissionPointId, data}` + cabecera `Idempotency-Key`. `GET /api/v1/invoices/{id}/void-eligibility`, `POST /api/v1/invoices/{id}/void` (solo `OWNER`, requiere `confirmedInSriPortal`), `GET /api/v1/invoices/{id}/ride`. Altas de emisor/establecimiento/punto/certificado: solo `OWNER` (403 si no).


## Compra de certificados (2026-12-26, solo OWNER, ver docs/25)
`GET /api/v1/certificate-products`; `POST|GET /api/v1/issuers/{id}/certificate-requests` (POST multipart + `Idempotency-Key`, 202). 403 si la organización no está habilitada.
