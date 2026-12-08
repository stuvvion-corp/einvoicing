package org.stuvvion.einvoicing.document.domain.model

/**
 * Estado TÉCNICO del proceso (lo que hace este sistema). Es distinto del estado TRIBUTARIO ([TaxStatus]),
 * que es lo que reconoce la autoridad.
 */
enum class DocumentState(val terminal: Boolean) {
    VALIDATING(false),
    VALIDATION_FAILED(true),
    GENERATED(false),
    SIGNED(false),
    SUBMITTING(false),
    /** Timeout/corte durante el envío: resultado INCIERTO. Nunca se asume rechazo ni se reenvía sin consultar. */
    SUBMISSION_UNCERTAIN(false),
    /** El SRI respondió RECIBIDA; falta la autorización. */
    SUBMITTED(false),
    /** El SRI indica en procesamiento (p. ej. error 70). No reenviar ni generar otra clave. */
    PROCESSING(false),
    AUTHORIZED(true),
    NOT_AUTHORIZED(true),
    /** El SRI respondió DEVUELTA (error de validación). Requiere corregir datos y emitir un documento nuevo. */
    RETURNED(true),
    FAILED(true);
}

/** Estado reconocido por la autoridad tributaria. */
enum class TaxStatus { NONE, RECEIVED, RETURNED, PROCESSING, AUTHORIZED, NOT_AUTHORIZED,
    /** Anulado ante el SRI (trámite en el portal; aquí solo se registra con confirmación del usuario). */
    VOIDED }
