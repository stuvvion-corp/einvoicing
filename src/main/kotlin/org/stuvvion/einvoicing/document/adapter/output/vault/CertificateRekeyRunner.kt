package org.stuvvion.einvoicing.document.adapter.output.vault

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.config.EinvoicingProperties
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Rotación de la clave maestra (docs/18): con `einvoicing.vault.rekey-on-startup=true` re-sella al arrancar todo P12/contraseña
 * (tabla certificate) que no use la clave vigente. Cada fila se actualiza por separado; si una falla se registra el id (no el contenido).
 * Tras completarse, retirar la clave anterior de `previous-keys` y volver el flag a false.
 */
@Component
class CertificateRekeyRunner(private val db: DatabaseClient, private val vault: CertificateVault, private val props: EinvoicingProperties) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun run(args: ApplicationArguments) {
        if (!props.vault.rekeyOnStartup) return
        runBlocking {
            val rows = db.sql("SELECT id, organization_id, issuer_id, sealed_p12, sealed_password FROM einvoicing.certificate")
                .map { r -> arrayOf<Any>(r.get("id", UUID::class.java)!!, r.get("organization_id", UUID::class.java)!!, r.get("issuer_id", UUID::class.java)!!,
                    bytes(r.get("sealed_p12", ByteBuffer::class.java)!!), bytes(r.get("sealed_password", ByteBuffer::class.java)!!)) }
                .all().asFlow().toList()
            var done = 0; var failed = 0
            for (r in rows) {
                val id = r[0] as UUID; val org = r[1] as UUID; val iss = r[2] as UUID; val p12 = r[3] as ByteArray; val pw = r[4] as ByteArray
                if (vault.isCurrent(p12) && vault.isCurrent(pw)) continue
                try {
                    db.sql("UPDATE einvoicing.certificate SET sealed_p12 = :p, sealed_password = :w WHERE id = :id")
                        .bind("p", ByteBuffer.wrap(vault.reseal(p12, org, iss))).bind("w", ByteBuffer.wrap(vault.reseal(pw, org, iss))).bind("id", id)
                        .fetch().rowsUpdated().awaitSingle()
                    done++
                } catch (e: Exception) { failed++; log.error("rekey falló certificate={}: {}", id, e.javaClass.simpleName) }
            }
            log.info("rotación de clave: {} certificado(s) re-sellados, {} con error, {} ya vigentes", done, failed, rows.size - done - failed)
        }
    }

    private fun bytes(b: ByteBuffer) = ByteArray(b.remaining()).also { b.duplicate().get(it) }
}
