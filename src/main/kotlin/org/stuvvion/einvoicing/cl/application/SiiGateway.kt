package org.stuvvion.einvoicing.cl.application

/** Resultado de hablar con el SII. Un fallo de transporte NUNCA es rechazo: se concilia con QueryEstUp antes de reenviar. */
sealed interface SiiUpload { data class Accepted(val trackId: String, val raw: String) : SiiUpload; data class Rejected(val raw: String) : SiiUpload; data class Uncertain(val reason: String) : SiiUpload }
sealed interface SiiStatus { data class Final(val code: String, val accepted: Boolean, val raw: String) : SiiStatus; data class Processing(val raw: String) : SiiStatus; data class Uncertain(val reason: String) : SiiStatus }

interface SiiGateway {
    suspend fun upload(environment: Int, envioDteXml: ByteArray, rutSender: String, rutCompany: String, tokenXmlSigner: suspend (seed: String) -> String): SiiUpload
    suspend fun status(environment: Int, rutCompany: String, trackId: String, tokenXmlSigner: suspend (seed: String) -> String): SiiStatus
}
