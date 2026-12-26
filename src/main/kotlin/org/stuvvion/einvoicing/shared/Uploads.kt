package org.stuvvion.einvoicing.shared

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.core.io.buffer.DataBuffer
import org.springframework.core.io.buffer.DataBufferLimitException
import org.springframework.core.io.buffer.DataBufferUtils
import reactor.core.publisher.Flux

/** Cuerpo binario de una carga masiva, con tope de tamaño (el límite general de JSON es mucho menor). */
suspend fun uploadedBytes(body: Flux<DataBuffer>): ByteArray {
    val buffer = try {
        DataBufferUtils.join(body, Spreadsheet.MAX_FILE_BYTES).awaitSingleOrNull()
    } catch (e: DataBufferLimitException) {
        throw ValidationException(listOf("el archivo supera los 2 MB"))
    } ?: throw ValidationException(listOf("el archivo está vacío"))
    return try {
        ByteArray(buffer.readableByteCount()).also { buffer.read(it) }
    } finally {
        DataBufferUtils.release(buffer)
    }
}
