package org.stuvvion.einvoicing.issuer.adapter.output

import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.flow.toList
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.ConflictException
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.dao.DuplicateKeyException
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import org.stuvvion.einvoicing.document.adapter.output.vault.CertificateVault
import org.stuvvion.einvoicing.issuer.application.*
import org.stuvvion.einvoicing.shared.crypto.CertificateMetadata
import org.stuvvion.einvoicing.shared.crypto.Pkcs12Support
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class R2dbcIssuerAdminRepository(
    private val db: DatabaseClient,
    private val vault: CertificateVault,
    private val tx: TransactionalOperator,
    private val clock: Clock,
) : IssuerAdminRepository, CertificateStore {

    override suspend fun createIssuer(org: UUID, n: NewIssuer): UUID {
        val id = UUID.randomUUID()
        try {
            var s = db.sql(
                "INSERT INTO einvoicing.issuer (id, organization_id, ruc, legal_name, trade_name, matrix_address, accounting_required, " +
                        "special_taxpayer, withholding_agent, rimpe_legend, environment, jurisdiction, cl_giro, cl_acteco, cl_comuna) " +
                        "VALUES (:id,:o,:ruc,:ln,:tn,:ma,:ar,:st,:wa,:rl,:env,:j,:g,:a,:c)"
            ).bind("id", id).bind("o", org).bind("ruc", n.taxId).bind("ln", n.legalName).bind("ma", n.matrixAddress)
                .bind("ar", n.accountingRequired).bind("env", n.environment.toShort()).bind("j", n.jurisdiction)
            s = nb(s, "tn", n.tradeName); s = nb(s, "st", n.specialTaxpayer); s = nb(s, "wa", n.withholdingAgent)
            s = nb(s, "rl", n.rimpeLegend); s = nb(s, "g", n.clGiro); s = nb(s, "c", n.clComuna)
            s = if (n.clActeco == null) s.bindNull("a", Int::class.javaObjectType) else s.bind("a", n.clActeco)
            s.fetch().rowsUpdated().awaitSingle()
        } catch (e: DuplicateKeyException) {
            throw ConflictException("ya existe un emisor con ese identificador fiscal en la organización")
        }
        return id
    }

    override suspend fun updateEnvironment(org: UUID, issuerId: UUID, environment: Int) {
        db.sql("UPDATE einvoicing.issuer SET environment = :env WHERE organization_id = :o AND id = :i")
            .bind("env", environment.toShort()).bind("o", org).bind("i", issuerId).fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun jurisdictionOf(org: UUID, issuerId: UUID): String? =
        db.sql("SELECT jurisdiction FROM einvoicing.issuer WHERE organization_id=:o AND id=:i").bind("o", org).bind("i", issuerId)
            .map { r -> r.get("jurisdiction", String::class.java)!!.trim() }.one().awaitSingleOrNull()

    override suspend fun createEstablishment(org: UUID, issuerId: UUID, code: String, address: String): UUID {
        val id = UUID.randomUUID()
        try {
            db.sql("INSERT INTO einvoicing.establishment (id, organization_id, issuer_id, code, address) VALUES (:id,:o,:i,:c,:a)")
                .bind("id", id).bind("o", org).bind("i", issuerId).bind("c", code).bind("a", address).fetch().rowsUpdated().awaitSingle()
        } catch (e: DuplicateKeyException) { throw ConflictException("el establecimiento $code ya existe") }
        return id
    }

    override suspend fun createEmissionPoint(org: UUID, issuerId: UUID, establishmentId: UUID, code: String?): UUID {
        // El establecimiento debe ser del mismo emisor y organización.
        val ok = db.sql("SELECT 1 FROM einvoicing.establishment WHERE id=:e AND issuer_id=:i AND organization_id=:o")
            .bind("e", establishmentId).bind("i", issuerId).bind("o", org).map { _ -> 1 }.one().awaitSingleOrNull()
        if (ok == null) throw NotFoundException("establecimiento no encontrado")
        val id = UUID.randomUUID()
        val assigned = code ?: db.sql("SELECT coalesce(max(code::int), 0) + 1 AS n FROM einvoicing.emission_point WHERE establishment_id=:e AND organization_id=:o")
            .bind("e", establishmentId).bind("o", org).map { r -> r.get("n", Number::class.java)!!.toInt() }.one().awaitSingle()
            .let { if (it > 999) throw ConflictException("no quedan códigos de punto de emisión") else it.toString().padStart(3, '0') }
        try {
            db.sql("INSERT INTO einvoicing.emission_point (id, organization_id, establishment_id, code) VALUES (:id,:o,:e,:c)")
                .bind("id", id).bind("o", org).bind("e", establishmentId).bind("c", assigned).fetch().rowsUpdated().awaitSingle()
        } catch (e: DuplicateKeyException) { throw ConflictException("el punto de emisión $assigned ya existe") }
        return id
    }

    override suspend fun sequences(org: UUID, issuerId: UUID, pointId: UUID): Map<String, Long> {
        requirePoint(org, issuerId, pointId)
        return db.sql("SELECT document_type, last_value FROM einvoicing.document_sequence WHERE emission_point_id=:p AND organization_id=:o AND environment=2")
            .bind("p", pointId).bind("o", org)
            .map { r -> r.get("document_type", String::class.java)!! to r.get("last_value", Number::class.java)!!.toLong() }
            .all().asFlow().toList().toMap()
    }

    override suspend fun raiseSequences(org: UUID, issuerId: UUID, pointId: UUID, last: Map<String, Long>) {
        requirePoint(org, issuerId, pointId)
        tx.executeAndAwait {
            last.forEach { (type, value) ->
                db.sql("INSERT INTO einvoicing.document_sequence (emission_point_id, organization_id, document_type, environment, last_value) " +
                    "VALUES (:p,:o,:t,2,:v) ON CONFLICT (emission_point_id, document_type, environment) " +
                    "DO UPDATE SET last_value = greatest(einvoicing.document_sequence.last_value, excluded.last_value), updated_at = now()")
                    .bind("p", pointId).bind("o", org).bind("t", type).bind("v", value).fetch().rowsUpdated().awaitSingle()
            }
        }
    }

    private suspend fun requirePoint(org: UUID, issuerId: UUID, pointId: UUID) {
        db.sql("SELECT 1 FROM einvoicing.emission_point p JOIN einvoicing.establishment e ON e.id = p.establishment_id " +
            "WHERE p.id=:p AND p.organization_id=:o AND e.issuer_id=:i")
            .bind("p", pointId).bind("o", org).bind("i", issuerId).map { _ -> 1 }.one().awaitSingleOrNull()
            ?: throw NotFoundException("punto de emisión no encontrado")
    }

    override suspend fun certificateMetadata(org: UUID, issuerId: UUID): CertificateMetadata? =
        db.sql("SELECT subject, serial_hex, not_before, not_after, key_algorithm, fingerprint_sha256 FROM einvoicing.certificate WHERE organization_id=:o AND issuer_id=:i AND active")
            .bind("o", org).bind("i", issuerId).map { r ->
                CertificateMetadata(r.get("subject", String::class.java)!!, r.get("serial_hex", String::class.java)!!,
                    r.get("not_before", OffsetDateTime::class.java)!!.toInstant(), r.get("not_after", OffsetDateTime::class.java)!!.toInstant(),
                    r.get("key_algorithm", String::class.java) ?: "RSA", r.get("fingerprint_sha256", String::class.java)?.trim() ?: "")
            }.one().awaitSingleOrNull()

    /** Valida (abre el P12 con la contraseña, elige la clave vigente, prueba firma), sella y reemplaza el activo atómicamente. */
    override suspend fun replaceActive(org: UUID, issuerId: UUID, p12: ByteArray, password: CharArray, uploadedBy: String): CertificateMetadata {
        val now = Instant.now(clock)
        val ks = Pkcs12Support.load(p12, password)
        val entry = Pkcs12Support.select(ks, password, now)
        Pkcs12Support.selfTest(entry)
        val meta = Pkcs12Support.metadata(entry)
        val sealedP12 = vault.seal(p12, org, issuerId)
        val sealedPass = vault.seal(String(password).toByteArray(Charsets.UTF_8), org, issuerId)
        tx.executeAndAwait {
            db.sql("UPDATE einvoicing.certificate SET active = false, retired_at = now() WHERE issuer_id = :i AND organization_id = :o AND active")
                .bind("i", issuerId).bind("o", org).fetch().rowsUpdated().awaitSingle()
            db.sql(
                "INSERT INTO einvoicing.certificate (id, organization_id, issuer_id, subject, serial_hex, not_before, not_after, sealed_p12, " +
                        "sealed_password, active, uploaded_by, key_algorithm, fingerprint_sha256) VALUES (:id,:o,:i,:s,:sh,:nb,:na,:p,:pw,true,:u,:ka,:fp)"
            ).bind("id", UUID.randomUUID()).bind("o", org).bind("i", issuerId).bind("s", meta.subject).bind("sh", meta.serialHex)
                .bind("nb", meta.notBefore.atOffset(ZoneOffset.UTC)).bind("na", meta.notAfter.atOffset(ZoneOffset.UTC))
                .bind("p", java.nio.ByteBuffer.wrap(sealedP12)).bind("pw", java.nio.ByteBuffer.wrap(sealedPass)).bind("u", uploadedBy.take(200))
                .bind("ka", meta.keyAlgorithm).bind("fp", meta.fingerprintSha256).fetch().rowsUpdated().awaitSingle()
        }
        return meta
    }

    private fun nb(s: DatabaseClient.GenericExecuteSpec, n: String, v: String?) =
        if (v == null) s.bindNull(n, String::class.java) else s.bind(n, v)
}
