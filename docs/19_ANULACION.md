# 19 — Anulación de comprobantes (Ecuador, SRI)

## Qué existe y qué no
- El SRI tiene un trámite **en línea** de anulación: el emisor solicita y el **receptor confirma**. No consta una API pública para automatizarlo (verificar en sri.gob.ec). Lo que se automatiza aquí es el **seguimiento propio**; la acción ante el SRI la hace una persona.
- Plazo: solicitud a más tardar el **día 7** del mes siguiente a la emisión (Res. NAC-DGERCGC25-00000017, según fuentes secundarias).

## Flujo propio (`voucher/application/VoidWorkflowService`, tabla `void_request`, migración V4)
`REQUESTED` → `FILED_IN_SRI` → `CONFIRMED` | `REJECTED`; `CANCELLED` por el emisor; `EXPIRED` si vence el plazo estando en `REQUESTED`. Solo OWNER opera; cualquier miembro consulta.
| Acción | Endpoint |
|---|---|
| Solicitar (motivo obligatorio, calcula `deadline`) | `POST /api/v1/invoices/{id}/void-requests` |
| Listar | `GET /api/v1/invoices/{id}/void-requests` |
| Marcar presentada en el SRI (referencia) | `POST /api/v1/void-requests/{id}/filed` |
| Registrar decisión del receptor | `POST /api/v1/void-requests/{id}/receiver-decision` |
| Cancelar | `POST /api/v1/void-requests/{id}/cancel` |
- `VoidRequestWatcher`: marca `EXPIRED` al vencer (registra evento `VOID_EXPIRED`: corresponde nota de crédito) y emite `ALERTA` a ≤ 2 días del plazo. Toda acción queda en `audit_log` con el actor real.
- La anulación no borra ni reemite el comprobante; si ya fue autorizado y venció el plazo, la corrección es una nota de crédito.

## Estado de verificación
Escrito; **no compilado**. `VoidRequestTest` (4 casos: flujo feliz, transiciones inválidas, vencimiento, aviso preventivo) no se ha ejecutado. La migración V4 aplicó sin error en PostgreSQL 16 (2026-12-03).
