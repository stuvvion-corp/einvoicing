package org.stuvvion.einvoicing.document.adapter.output.persistence

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.document.adapter.output.vault.CertificateVault
import org.stuvvion.einvoicing.shared.ConflictException
import java.util.UUID

/** Único punto que lee material sellado. No se expone por API ni se registra en logs. */
@Component
class CertificateSecrets(private val db: DatabaseClient, private val vault: CertificateVault) {

    suspend fun load(org: UUID, issuerId: UUID): Pair<ByteArray, String> {
        val row = db.sql(
            "SELECT sealed_p12, sealed_password FROM einvoicing.certificate " +
                "WHERE organization_id = :org AND issuer_id = :issuer AND active"
        ).bind("org", org).bind("issuer", issuerId)
            .map { r -> (r.get("sealed_p12", ByteArray::class.java)!!) to (r.get("sealed_password", ByteArray::class.java)!!) }
            .one().awaitSingleOrNull() ?: throw ConflictException("el emisor no tiene certificado activo")
        val p12 = vault.open(row.first, org, issuerId)
        val pass = String(vault.open(row.second, org, issuerId), Charsets.UTF_8)
        return p12 to pass
    }
}
