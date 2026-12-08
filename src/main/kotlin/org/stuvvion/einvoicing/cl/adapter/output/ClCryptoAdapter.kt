package org.stuvvion.einvoicing.cl.adapter.output

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.cl.application.*
import org.stuvvion.einvoicing.cl.domain.DteData
import org.stuvvion.einvoicing.cl.domain.DteTotals
import org.stuvvion.einvoicing.document.adapter.output.persistence.CertificateSecrets
import org.stuvvion.einvoicing.document.adapter.output.vault.CertificateVault
import org.stuvvion.einvoicing.shared.crypto.Pkcs12Support
import org.stuvvion.einvoicing.shared.crypto.SigningEntry
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

/** Único lugar donde el CAF y el certificado se abren en claro; el material vive solo durante la operación. */
@Component
@ConditionalOnProperty("einvoicing.chile.enabled", havingValue = "true")
class ClCryptoAdapter(private val vault: CertificateVault, private val secrets: CertificateSecrets, private val clock: Clock) : ClCryptoPort {

    override fun parseCaf(bytes: ByteArray): CafInfo = CafParser.parse(bytes).let {
        CafInfo(it.rutEmisor, it.tipoDte, it.desde, it.hasta, it.fechaAutorizacion, it.privateKey.encoded)
    }

    override fun seal(plain: ByteArray, org: UUID, issuerId: UUID): ByteArray = vault.seal(plain, org, issuerId)

    private suspend fun entry(org: UUID, issuerId: UUID): SigningEntry {
        val (p12, pass) = secrets.load(org, issuerId)
        val chars = pass.toCharArray()
        try { return Pkcs12Support.select(Pkcs12Support.load(p12, chars), chars, Instant.now(clock)) } finally { chars.fill('\u0000') }
    }

    override suspend fun buildAndSign(org: UUID, issuerId: UUID, data: DteData, totals: DteTotals, sealedCaf: ByteArray, now: LocalDateTime): ByteArray {
        val caf = CafParser.parse(vault.open(sealedCaf, org, issuerId))
        val xml = DteXmlBuilder.build(data, caf, totals, now)
        val e = entry(org, issuerId)
        val signed = withContext(Dispatchers.Default) { DsigSigner.sign(xml, "F${data.folio}T${data.type.code}", "DTE", e) }
        return signed.toByteArray(Charsets.ISO_8859_1)
    }

    override suspend fun signEnvio(org: UUID, issuerId: UUID, issuer: ClIssuerInfo, signedDte: String, type: Int, now: LocalDateTime): ByteArray {
        val e = entry(org, issuerId)
        val envio = EnvioDteBuilder.build(issuer.rut, rutOf(e, issuer.rut), resolutionDate = issuer.resolutionDate.toString(), resolutionNumber = issuer.resolutionNumber,
            signedDtes = listOf(signedDte), typeCounts = mapOf(type to 1), tmst = now.withNano(0).toString())
        val signed = withContext(Dispatchers.Default) { DsigSigner.sign(envio, "SetDoc", "EnvioDTE", e) }
        return signed.toByteArray(Charsets.ISO_8859_1)
    }

    private fun rutOf(e: SigningEntry, fallback: String): String = runCatching {
        javax.naming.ldap.LdapName(e.certificate.subjectX500Principal.getName("RFC2253")).rdns
            .firstOrNull { it.type.equals("SERIALNUMBER", true) || it.type == "2.5.4.5" }?.value?.toString()
            ?.let { org.stuvvion.einvoicing.cl.domain.Rut.normalize(it) }?.takeIf { org.stuvvion.einvoicing.cl.domain.Rut.isValid(it) }
    }.getOrNull() ?: fallback

    override suspend fun senderRut(org: UUID, issuerId: UUID, fallback: String): String = rutOf(entry(org, issuerId), fallback)

    override suspend fun signSeed(org: UUID, issuerId: UUID, seed: String): String {
        val e = entry(org, issuerId)
        return withContext(Dispatchers.Default) { DsigSigner.signWhole("<getToken><item><Semilla>$seed</Semilla></item></getToken>", e) }
    }
}
