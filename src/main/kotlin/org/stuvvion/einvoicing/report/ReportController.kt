package org.stuvvion.einvoicing.report

import jakarta.validation.Valid
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.YearMonth
import java.util.UUID
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.shared.ValidationException
import org.stuvvion.einvoicing.sri.received.application.SriDownloadService

/** Uno de los dos: el XML del comprobante, o su clave de acceso para traerlo del SRI. */
data class ImportRequest(val issuerId: UUID, @field:Size(max = 200_000) val xml: String? = null, val accessKey: String? = null)
data class ImportResponse(val imported: Boolean, val number: String?, val supplier: String?, val pending: Boolean = false)
data class SupportCodeRequest(@field:Pattern(regexp = "\\d{2}") val supportCode: String)

@RestController
@RequestMapping("/api/v1")
class ReportController(private val service: ReportService, private val downloads: SriDownloadService) {

    @GetMapping("/purchases/pending")
    suspend fun pending(@AuthenticationPrincipal jwt: Jwt, @RequestParam issuerId: UUID) =
        downloads.pending(Authz.actor(jwt).organizationId, issuerId)

    @GetMapping("/purchases")
    suspend fun purchases(@AuthenticationPrincipal jwt: Jwt, @RequestParam issuerId: UUID, @RequestParam month: String) =
        service.received(Authz.actor(jwt).organizationId, issuerId, period(month))

    @PostMapping("/purchases")
    suspend fun import(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody body: ImportRequest): ResponseEntity<ImportResponse> {
        val org = Authz.actor(jwt).organizationId
        var pending = false
        val voucher = when {
            !body.xml.isNullOrBlank() -> service.import(org, body.issuerId, body.xml.toByteArray(Charsets.UTF_8))
            !body.accessKey.isNullOrBlank() -> downloads.importByKey(org, body.issuerId, body.accessKey.trim()).also { pending = it.pending }.voucher
            else -> throw ValidationException(listOf("envíe el XML o la clave de acceso"))
        }
        return ResponseEntity.status(if (pending) HttpStatus.ACCEPTED else HttpStatus.OK)
            .body(ImportResponse(voucher != null, voucher?.number, voucher?.issuerName, pending))
    }

    @GetMapping("/purchases/{id}/xml")
    suspend fun xml(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): ResponseEntity<ByteArray> =
        service.xml(Authz.actor(jwt).organizationId, id).let { (key, xml) -> file("$key.xml", MediaType.APPLICATION_XML, xml) }

    @GetMapping("/purchases/{id}/ride.pdf")
    suspend fun pdf(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): ResponseEntity<ByteArray> =
        service.pdf(Authz.actor(jwt).organizationId, id).let { (key, pdf) -> file("$key.pdf", MediaType.APPLICATION_PDF, pdf) }

    @GetMapping("/purchases/{id}/json")
    suspend fun json(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): ResponseEntity<Map<String, Any>> =
        service.json(Authz.actor(jwt).organizationId, id).let { (key, json) -> file("$key.json", MediaType.APPLICATION_JSON, json) }

    private fun <T : Any> file(name: String, type: MediaType, body: T): ResponseEntity<T> =
        ResponseEntity.ok().contentType(type).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"$name\"").body(body)

    @PutMapping("/purchases/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun supportCode(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @Valid @RequestBody body: SupportCodeRequest) =
        service.setSupportCode(Authz.actor(jwt).organizationId, id, body.supportCode)

    @DeleteMapping("/purchases/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) = service.delete(Authz.actor(jwt).organizationId, id)

    @GetMapping("/reports/summary")
    suspend fun summary(@AuthenticationPrincipal jwt: Jwt, @RequestParam issuerId: UUID, @RequestParam month: String) =
        service.summary(Authz.actor(jwt).organizationId, issuerId, period(month))

    @GetMapping("/reports/ats")
    suspend fun ats(@AuthenticationPrincipal jwt: Jwt, @RequestParam issuerId: UUID, @RequestParam month: String): ResponseEntity<ByteArray> {
        val ats = service.ats(Authz.actor(jwt).organizationId, issuerId, period(month))
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_XML)
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"${ats.fileName}\"").body(ats.xml.toByteArray(Charsets.UTF_8))
    }

    private fun period(month: String): YearMonth =
        runCatching { YearMonth.parse(month) }.getOrNull() ?: throw ValidationException(listOf("el mes va como AAAA-MM"))
}
