package org.stuvvion.stuvfact.core.money

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.jsonPrimitive

/**
 * Importe exacto como texto en Kotlin y como número JSON en el cable (BigDecimal en el backend), sin pasar por Double.
 * Rechaza al serializar cualquier texto que no sea un decimal válido para no enviar JSON malformado.
 */
@OptIn(ExperimentalSerializationApi::class)
object DecimalAsNumber : KSerializer<String> {
    override val descriptor = PrimitiveSerialDescriptor("DecimalAsNumber", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: String) {
        val v = Decimal.parse(value)?.toString() ?: throw SerializationException("importe inválido")
        if (encoder is JsonEncoder) encoder.encodeJsonElement(JsonUnquotedLiteral(v)) else encoder.encodeString(v)
    }

    override fun deserialize(decoder: Decoder): String =
        if (decoder is JsonDecoder) decoder.decodeJsonElement().jsonPrimitive.content else decoder.decodeString()
}
