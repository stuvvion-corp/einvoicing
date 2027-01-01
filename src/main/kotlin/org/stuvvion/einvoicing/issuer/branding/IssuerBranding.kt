package org.stuvvion.einvoicing.issuer.branding

import java.util.UUID
import org.stuvvion.einvoicing.shared.ValidationException

/** Datos comerciales del emisor que se muestran en el RIDE y en el correo. No forman parte del XML firmado. */
class IssuerBranding(val logo: ByteArray?, val logoType: String?, val email: String?, val phone: String?, val website: String?) {
    companion object {
        /** Base64 de 150 KB cabe en el límite por defecto del cuerpo JSON (256 KB). */
        const val MAX_LOGO_BYTES = 150 * 1024

        /** Acepta solo PNG o JPEG decodificables y de tamaño moderado: el logo acaba dentro de un PDF. */
        fun logoType(bytes: ByteArray, name: String = "el logo"): String {
            if (bytes.size > MAX_LOGO_BYTES) throw ValidationException(listOf("$name admite hasta 150 KB"))
            val type = when {
                bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "image/png"
                bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "image/jpeg"
                else -> throw ValidationException(listOf("$name debe ser PNG o JPG"))
            }
            val size = javax.imageio.ImageIO.createImageInputStream(bytes.inputStream()).use { input ->
                val reader = javax.imageio.ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return@use null
                reader.input = input
                runCatching { reader.getWidth(0) to reader.getHeight(0) }.getOrNull().also { reader.dispose() }
            } ?: throw ValidationException(listOf("$name está dañado"))
            if (size.first > 2000 || size.second > 2000) throw ValidationException(listOf("$name admite hasta 2000 px por lado"))
            return type
        }
    }
}

interface IssuerBrandingRepository {
    suspend fun find(org: UUID, issuerId: UUID): IssuerBranding?
    /** Devuelve false si el emisor no existe en la organización. */
    suspend fun save(org: UUID, issuerId: UUID, branding: IssuerBranding): Boolean
}
