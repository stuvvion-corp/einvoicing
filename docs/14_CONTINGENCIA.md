# 14 — Contingencia (Facturación)

## Qué es y qué NO es
La ficha técnica offline del SRI (v2.34, Tabla 2) solo admite **tipo de emisión 1 (normal)**. No existe un código "contingencia" para emitir sin conexión.
La contingencia de STUVVION es por tanto **operativa**: cuando el SRI no responde, el sistema sigue generando y firmando comprobantes con su fecha real, los **encola** y los transmite apenas el servicio vuelve. No se cambia la clave de acceso ni se reemite.

## Mecanismo
| Pieza | Archivo | Función |
|---|---|---|
| Circuit breaker | `contingency/ContingencyMonitor` | N fallos de transporte consecutivos (def. 3) → `CONTINGENCY`; una sonda cada 30 s; éxito → `NORMAL` |
| Gateway resiliente | `ResilientSriGateway` (@Primary) | Con circuito abierto no toca la red: devuelve `Uncertain` ⇒ el documento queda `SUBMISSION_UNCERTAIN`, **nunca rechazado** |
| Envío inmediato | `ImmediateDispatchEmit` (@Primary) | Tras emitir (202) dispara el envío sin esperar al worker (transmisión inmediata, vigente desde 2026-01-01) |
| Recuperación | `ContingencyWatcher` | Al recuperarse el SRI adelanta `next_attempt_at` de toda la cola |
| Alertas | `ContingencyWatcher` | Logs `ALERTA` a los 15 min, 4 h y 22 h de antigüedad (límite SRI de autorización: 24 h) |
| API | `ContingencyController` | `GET /api/v1/contingency/status`, `POST /api/v1/invoices/{id}/retry` (202) |

## Reglas
1. Timeout ≠ rechazo: se concilia consultando la autorización antes de reenviar (errores 43/70 = ya recibido).
2. Reintento manual usa el mismo flujo; no duplica envíos; solo del tenant del token.
3. `status` solo cuenta documentos de la organización del token.
## Observabilidad (activa en producción)
Métricas en `/actuator/prometheus` (`ContingencyMetrics`): `einvoicing_contingency_mode`, `einvoicing_contingency_open_seconds`, `einvoicing_contingency_consecutive_failures`, `einvoicing_queue_pending_documents`, `einvoicing_queue_oldest_pending_seconds`, `einvoicing_contingency_alerts_total{threshold_min}`.
Reglas de alerta: `ops/prometheus/contingency-alerts.yml` (circuito abierto 2 min / 15 min, pendiente > 22 h, cola alta con SRI operativo, métricas ausentes). La cola global incluye SRI (`fiscal_document`) y SII (`cl_document`).

## Runbook
1. **SriCircuitOpen**: confirmar la caída en el estado del SRI. No hacer nada sobre los comprobantes: quedan firmados y en cola; se transmiten solos al volver (el watcher adelanta toda la cola).
2. **SriCircuitOpenLong / > 22 h**: avisar al cliente; el límite de autorización del SRI es 24 h. Registrar el incidente (hora de inicio, hora de recuperación, nº de comprobantes) como evidencia ante el SRI.
3. **Tras la recuperación**: `GET /api/v1/contingency/status` debe mostrar `mode=NORMAL` y `pendingDocuments` bajando. Los `SUBMISSION_UNCERTAIN` se concilian consultando la autorización (errores 43/70 = ya recibido); no reenviar a ciegas.
4. **Un documento atascado**: `POST /api/v1/invoices/{id}/retry` (mismo flujo, no duplica envíos).
5. **Métricas ausentes (`ContingencyMetricsMissing`)**: tratar como incidente; sin métricas no se detecta una caída del SRI.
Sondeo manual del circuito: `curl -s :8080/actuator/prometheus | grep einvoicing_`.

## Pendiente
Alertmanager → canal (Slack/correo/Management) lo configura quien opere el entorno; el estado `mode` es por instancia (cada réplica abre su propio circuito; la cola está en BD y es común); probar con el SRI de pruebas real.
