package org.stuvvion.einvoicing.document.adapter.output.persistence

import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.document.application.port.output.RequestSerializer
import org.stuvvion.einvoicing.document.domain.model.InvoiceData
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule

/** JSON canónico (claves ordenadas) para que el hash de idempotencia sea estable. Jackson 3 [VERIFICAR coordenadas]. */
@Component
class JacksonRequestSerializer : RequestSerializer {
    private val mapper = JsonMapper.builder()
        .addModule(kotlinModule())
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .build()

    override fun toJson(data: InvoiceData): String = mapper.writeValueAsString(data)
    override fun toJsonAny(data: Any): String = mapper.writeValueAsString(data)
}
