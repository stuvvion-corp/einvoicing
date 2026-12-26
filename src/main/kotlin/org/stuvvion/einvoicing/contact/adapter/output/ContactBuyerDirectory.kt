package org.stuvvion.einvoicing.contact.adapter.output

import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.contact.application.ContactService
import org.stuvvion.einvoicing.document.application.port.output.BuyerDirectory
import org.stuvvion.einvoicing.document.domain.model.Buyer
import java.util.UUID

@Component
class ContactBuyerDirectory(private val contacts: ContactService) : BuyerDirectory {
    private val log = LoggerFactory.getLogger(javaClass)

    override suspend fun remember(org: UUID, buyer: Buyer) {
        try {
            contacts.remember(org, buyer.idType, buyer.id, buyer.name, buyer.email, buyer.address)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Sin datos del comprador en el log.
            log.warn("no se guardó el comprador como contacto: {}", e.javaClass.simpleName)
        }
    }
}
