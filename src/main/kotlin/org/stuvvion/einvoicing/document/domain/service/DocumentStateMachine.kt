package org.stuvvion.einvoicing.document.domain.service

import org.stuvvion.einvoicing.document.domain.model.DocumentState
import org.stuvvion.einvoicing.document.domain.model.DocumentState.*

/** Transiciones permitidas. Un documento AUTORIZADO nunca retrocede ni se borra. */
object DocumentStateMachine {

    private val allowed: Map<DocumentState, Set<DocumentState>> = mapOf(
        VALIDATING to setOf(GENERATED, VALIDATION_FAILED),
        GENERATED to setOf(SIGNED, FAILED),
        SIGNED to setOf(SUBMITTING),
        SUBMITTING to setOf(SUBMITTED, RETURNED, PROCESSING, SUBMISSION_UNCERTAIN, AUTHORIZED, NOT_AUTHORIZED),
        // desde incierto SOLO se llega consultando: autorizado / no autorizado / en proceso / recibido, o reintento (SUBMITTING)
        SUBMISSION_UNCERTAIN to setOf(SUBMITTING, SUBMITTED, PROCESSING, AUTHORIZED, NOT_AUTHORIZED),
        SUBMITTED to setOf(AUTHORIZED, NOT_AUTHORIZED, PROCESSING),
        PROCESSING to setOf(AUTHORIZED, NOT_AUTHORIZED, PROCESSING, SUBMITTED),
    )

    fun canTransition(from: DocumentState, to: DocumentState): Boolean = allowed[from]?.contains(to) == true

    fun require(from: DocumentState, to: DocumentState) {
        check(canTransition(from, to)) { "transición no permitida: $from -> $to" }
    }
}
