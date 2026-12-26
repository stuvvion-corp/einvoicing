package org.stuvvion.einvoicing.certificate.enrollment

import org.stuvvion.einvoicing.certificate.enrollment.application.*
import org.stuvvion.einvoicing.config.EinvoicingProperties
import java.time.LocalDate
import java.util.UUID

internal object Fixtures {
    val PRODUCT: UUID = UUID.fromString("893c2379-3206-478d-8810-6b5b0a54c0e1")
    val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1)
    val data = ApplicantData(
        productId = PRODUCT, idType = HolderIdType.CEDULA, identification = "1710034065", fingerprintCode = "V1234I5678", names = "Mario Andrés", lastName1 = "Lozano",
        birthDate = LocalDate.of(1990, 5, 15), nationality = "Ecuatoriana", sex = Sex.HOMBRE, phone = "0984123456", email = "mario@example.com",
        province = "Pichincha", city = "Quito", address = "Av. Amazonas", dataConsent = true,
    )
    val photos = listOf(AttachmentKind.FRONT_ID, AttachmentKind.BACK_ID, AttachmentKind.SELFIE).map { Attachment(it, JPEG) }
    fun application(d: ApplicantData = data, files: List<Attachment> = photos) = CertificateApplication(d, files)

    fun props(url: String, password: String = "clave", timeoutMs: Long = 3000, asArray: Boolean = false, allowed: List<UUID> = emptyList()) = EinvoicingProperties(
        security = EinvoicingProperties.Security("aud", listOf("iss")), management = EinvoicingProperties.Management("http://m", "http://m/t", "c", "s", "stuvfact"),
        vault = EinvoicingProperties.Vault("x"), sri = EinvoicingProperties.Sri("a", "b", "c", "d"), signing = EinvoicingProperties.Signing(),
        outbox = EinvoicingProperties.Outbox(), provider = EinvoicingProperties.Provider("1790000000001", "X"),
        uanataca = EinvoicingProperties.Uanataca(true, url, "usuario", password, timeoutMs, allowed, asArray),
    )
}
