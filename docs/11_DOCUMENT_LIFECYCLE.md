# 11 — Ciclo de vida del documento

Dos estados separados: **técnico** (`state`, lo que hace este sistema) y **tributario** (`taxStatus`, lo que reconoce el SRI).

```
VALIDATING → GENERATED → SIGNED → SUBMITTING → SUBMITTED → AUTHORIZED
                                      │  ├→ PROCESSING → AUTHORIZED / NOT_AUTHORIZED
                                      │  ├→ RETURNED (DEVUELTA, terminal)
                                      │  └→ SUBMISSION_UNCERTAIN ──(consultar)──→ AUTHORIZED / NOT_AUTHORIZED / PROCESSING / SUBMITTED
                                      └→ (crash) se trata como SUBMISSION_UNCERTAIN
```

Reglas:
1. **Timeout ≠ rechazo.** Corte, 5xx, SOAP Fault o respuesta ilegible ⇒ `SUBMISSION_UNCERTAIN`.
2. **Consultar antes de reenviar.** Desde incierto se pregunta por la clave de acceso; solo si el SRI no la conoce (`NotFound`) se reenvía el **mismo XML firmado** (misma clave y secuencial).
3. Error **43** ⇒ ya recibida (SUBMITTED). Error **70** ⇒ PROCESSING, sin reenvío ni nueva clave.
4. Pasado el plazo de 24 h sin autorización: evento `AUTHORIZATION_DEADLINE_EXCEEDED` + log de alerta; **no** se marca fallido ni se reemite; se sigue consultando.
5. Los estados terminales no tienen salida (test). Un documento autorizado **no se borra** (trigger) y artefactos/eventos son append-only (trigger).
6. Concurrencia: versión optimista (`version`) + arrendamiento `FOR UPDATE SKIP LOCKED`; varios workers son seguros.
7. Idempotencia de emisión: `Idempotency-Key` + hash del cuerpo; misma clave con otro cuerpo ⇒ 409.
8. Reporte de consumo a Management **fuera** de la transacción; si falla, outbox (no revierte la autorización).
9. La secuencia se consume dentro de la misma transacción que genera y firma: si algo falla, no se quema secuencial.

## Pendiente
Notas de crédito/débito, retenciones, guías, liquidaciones; reintento manual administrativo; alertas (hoy solo logs).

## Actualización 2026-11-30
Con el circuito del SRI abierto el documento permanece `SUBMISSION_UNCERTAIN` (nunca rechazado) y se concilia al recuperarse. Ver docs/14_CONTINGENCIA.md.
