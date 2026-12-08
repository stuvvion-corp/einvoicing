package org.stuvvion.einvoicing.document.domain

import org.stuvvion.einvoicing.document.domain.model.DocumentState
import org.stuvvion.einvoicing.document.domain.model.DocumentState.*
import org.stuvvion.einvoicing.document.domain.service.DocumentStateMachine
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DocumentStateMachineTest {
    @Test fun `un incierto nunca pasa a devuelto sin consultar`() {
        assertFalse(DocumentStateMachine.canTransition(SUBMISSION_UNCERTAIN, RETURNED))
        assertFalse(DocumentStateMachine.canTransition(SUBMISSION_UNCERTAIN, FAILED))
        assertTrue(DocumentStateMachine.canTransition(SUBMISSION_UNCERTAIN, AUTHORIZED))
    }

    @Test fun `los estados terminales no tienen salida`() {
        DocumentState.entries.filter { it.terminal }.forEach { t ->
            DocumentState.entries.forEach { to -> assertFalse(DocumentStateMachine.canTransition(t, to), "$t -> $to") }
        }
    }

    @Test fun `camino feliz`() {
        listOf(VALIDATING to GENERATED, GENERATED to SIGNED, SIGNED to SUBMITTING, SUBMITTING to SUBMITTED, SUBMITTED to AUTHORIZED)
            .forEach { (a, b) -> assertTrue(DocumentStateMachine.canTransition(a, b), "$a -> $b") }
    }
}
