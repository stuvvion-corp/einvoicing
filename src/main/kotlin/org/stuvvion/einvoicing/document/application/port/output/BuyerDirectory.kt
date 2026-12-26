package org.stuvvion.einvoicing.document.application.port.output

import org.stuvvion.einvoicing.document.domain.model.Buyer
import java.util.UUID

/** Libreta de compradores: recuerda a quién se facturó. Nunca hace fallar la emisión. */
interface BuyerDirectory {
    suspend fun remember(org: UUID, buyer: Buyer)
}
