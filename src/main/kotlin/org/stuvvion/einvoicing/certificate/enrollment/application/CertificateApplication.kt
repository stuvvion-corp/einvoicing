package org.stuvvion.einvoicing.certificate.enrollment.application

import org.stuvvion.einvoicing.contact.domain.EcuadorId
import java.security.MessageDigest
import java.time.LocalDate
import java.time.Period
import java.util.UUID

enum class HolderIdType { CEDULA, PASAPORTE, RUC }
enum class Sex { HOMBRE, MUJER }

/** Archivos que admite el proveedor; [field] es el nombre del campo en su contrato. */
enum class AttachmentKind(val field: String, val accepts: Set<String>, val maxBytes: Int = 4 * 1024 * 1024) {
    FRONT_ID("frontIdentification", AttachmentTypes.PHOTO), BACK_ID("backIdentification", AttachmentTypes.PHOTO), SELFIE("selfie", AttachmentTypes.PHOTO),
    /** MP4 y 15 MB: límites del proveedor. Los demás formatos y tamaños no están documentados y son límites nuestros. */
    SENIOR_VIDEO("seniorVideo", setOf(AttachmentTypes.MP4), 15 * 1024 * 1024),
    RUC_FILE("rucFile", AttachmentTypes.DOCUMENT), CONSTITUTION("constitution", AttachmentTypes.DOCUMENT), APPOINTMENT("appointment", AttachmentTypes.DOCUMENT),
    ACCEPTANCE_APPOINTMENT("acceptanceAppointment", AttachmentTypes.DOCUMENT), AUTHORIZATION("authorization", AttachmentTypes.DOCUMENT),
    MANAGER_ID("managerIdentification", AttachmentTypes.DOCUMENT), ADDITIONAL("additionalFile", AttachmentTypes.DOCUMENT);

    companion object { fun byField(f: String) = entries.firstOrNull { it.field == f } }
}

object AttachmentTypes {
    const val JPEG = "image/jpeg"; const val PNG = "image/png"; const val PDF = "application/pdf"; const val MP4 = "video/mp4"
    val PHOTO = setOf(JPEG, PNG)
    val DOCUMENT = setOf(PDF, JPEG, PNG)

    /** Por contenido: ni la extensión ni el Content-Type del cliente son de fiar. */
    fun detect(b: ByteArray): String? = when {
        b.startsWith(0xFF, 0xD8, 0xFF) -> JPEG
        b.startsWith(0x89, 0x50, 0x4E, 0x47) -> PNG
        b.startsWith(0x25, 0x50, 0x44, 0x46) -> PDF
        b.size > 8 && b.copyOfRange(4, 8).contentEquals("ftyp".toByteArray()) -> MP4
        else -> null
    }
    private fun ByteArray.startsWith(vararg p: Int) = size >= p.size && p.indices.all { this[it] == p[it].toByte() }
}

class Attachment(val kind: AttachmentKind, val content: ByteArray) { val type: String? = AttachmentTypes.detect(content) }

/** Empresa del certificado (representante legal o miembro de empresa). El RUC es siempre el del emisor. */
data class CompanyData(
    val name: String = "", val position: String = "", val reason: String = "", val department: String? = null,
    val managerIdType: HolderIdType? = null, val managerIdentification: String? = null, val managerNames: String? = null, val managerLastName: String? = null,
)

data class ApplicantData(
    val productId: UUID,
    val idType: HolderIdType, val identification: String = "", val fingerprintCode: String? = null,
    val names: String = "", val lastName1: String = "", val lastName2: String? = null,
    val birthDate: LocalDate, val nationality: String = "", val sex: Sex,
    val phone: String = "", val email: String = "", val province: String = "", val city: String = "", val address: String = "",
    val company: CompanyData? = null,
    /** El titular autoriza entregar sus datos personales y biométricos (cédula, selfie) al proveedor. */
    val dataConsent: Boolean = false,
)

/** Contiene datos biométricos: vive solo en memoria durante el envío. No se guarda ni se registra. */
class CertificateApplication(val data: ApplicantData, val attachments: List<Attachment>) {

    fun violations(issuerRuc: String, today: LocalDate): List<String> = buildList {
        val d = data
        if (!d.dataConsent) add("dataConsent: el titular debe autorizar el envío de sus datos al proveedor")
        when (d.idType) {
            HolderIdType.CEDULA -> {
                addAll(EcuadorId.validate(EcuadorId.CEDULA, d.identification))
                if (d.fingerprintCode.isNullOrBlank()) add("fingerprintCode: el código dactilar es obligatorio con cédula")
            }
            HolderIdType.RUC -> addAll(EcuadorId.validate(EcuadorId.RUC, d.identification))
            HolderIdType.PASAPORTE -> addAll(EcuadorId.validate(EcuadorId.PASSPORT, d.identification))
        }
        required("names" to d.names, "lastName1" to d.lastName1, "nationality" to d.nationality, "province" to d.province, "city" to d.city, "address" to d.address)
        // Producción responde 500 con el formato 593XXXXXXXXX (documentado por el proveedor).
        if (!Regex("09\\d{8}").matches(d.phone)) add("phone: 10 dígitos con formato 09XXXXXXXX")
        if (!Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+").matches(d.email)) add("email: correo inválido; el proveedor envía ahí el enlace para generar la firma")
        if (!d.birthDate.isBefore(today)) add("birthDate: fecha de nacimiento inválida")

        val kinds = attachments.map { it.kind }
        kinds.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.forEach { add("${it.field}: archivo repetido") }
        val needed = mutableListOf(AttachmentKind.FRONT_ID, AttachmentKind.BACK_ID, AttachmentKind.SELFIE)
        if (Period.between(d.birthDate, today).years > 65) needed += AttachmentKind.SENIOR_VIDEO
        if (d.company != null) {
            needed += AttachmentKind.RUC_FILE
            required("company.name" to d.company.name, "company.position" to d.company.position, "company.reason" to d.company.reason)
        } else if (d.idType != HolderIdType.PASAPORTE && d.identification.take(10) != issuerRuc.take(10)) {
            // Evita pagar un certificado personal de alguien ajeno al emisor.
            add("identification: sin datos de empresa, el titular debe ser el dueño del RUC del emisor")
        }
        needed.filter { it !in kinds }.forEach { add("${it.field}: archivo obligatorio") }
        attachments.forEach {
            if (it.type !in it.kind.accepts) add("${it.kind.field}: formato no admitido (${it.kind.accepts.joinToString()})")
            if (it.content.size > it.kind.maxBytes) add("${it.kind.field}: supera ${it.kind.maxBytes / (1024 * 1024)} MB")
        }
    }

    private fun MutableList<String>.required(vararg f: Pair<String, String>) = f.forEach { (n, v) -> if (v.isBlank()) add("$n: obligatorio") }

    /** Huella para distinguir una repetición de otra solicitud con la misma clave de idempotencia. */
    fun fingerprint(issuerId: UUID): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("$issuerId|$data".toByteArray())
        attachments.sortedBy { it.kind }.forEach { a -> md.update("|${a.kind}|${a.content.size}|".toByteArray()); md.update(a.content) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
