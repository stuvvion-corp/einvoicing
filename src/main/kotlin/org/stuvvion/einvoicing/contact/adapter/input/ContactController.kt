package org.stuvvion.einvoicing.contact.adapter.input

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.core.io.buffer.DataBuffer
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import reactor.core.publisher.Flux
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.contact.application.*
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.shared.Spreadsheet
import org.stuvvion.einvoicing.shared.uploadedBytes
import java.util.UUID

data class ContactRequest(
    @field:Size(max = 8) val kind: String = "CUSTOMER",
    @field:NotBlank @field:Size(max = 2) val idType: String,
    @field:NotBlank @field:Size(max = 20) val identification: String,
    @field:NotBlank @field:Size(max = 300) val legalName: String,
    @field:Size(max = 300) val tradeName: String? = null,
    @field:Size(max = 200) val email: String? = null,
    @field:Size(max = 30) val phone: String? = null,
    @field:Size(max = 300) val address: String? = null,
) {
    fun toInput() = ContactInput(kind, idType, identification, legalName, tradeName, email, phone, address)
}
data class CsvImportRequest(@field:NotBlank @field:Size(max = 2_000_000) val csv: String)
data class ContactIdResponse(val id: UUID)

@RestController
@RequestMapping("/api/v1/contacts")
class ContactController(private val svc: ContactService) {
    @GetMapping
    suspend fun search(
        @AuthenticationPrincipal jwt: Jwt, @RequestParam(required = false) q: String?, @RequestParam(required = false) kind: String?,
        @RequestParam(defaultValue = "25") limit: Int, @RequestParam(defaultValue = "0") offset: Int,
    ) = svc.search(Authz.actor(jwt).organizationId, q, kind, limit, offset)

    @GetMapping("/{id}")
    suspend fun get(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) = svc.get(Authz.actor(jwt).organizationId, id)

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody r: ContactRequest) =
        ContactIdResponse(svc.create(Authz.actor(jwt).organizationId, r.toInput()))

    @PutMapping("/{id}")
    suspend fun update(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @Valid @RequestBody r: ContactRequest) =
        svc.update(Authz.actor(jwt).organizationId, id, r.toInput()).let { svc.get(Authz.actor(jwt).organizationId, id) }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) = svc.delete(Authz.actor(jwt).organizationId, id)

    @PostMapping("/import")
    suspend fun import(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody r: CsvImportRequest) =
        svc.importRows(Authz.actor(jwt).organizationId, Spreadsheet.read(r.csv.toByteArray(Charsets.UTF_8)))

    /** Archivo .xlsx o .csv tal cual, como cuerpo de la petición. */
    @PostMapping("/import/file", consumes = [MediaType.APPLICATION_OCTET_STREAM_VALUE])
    suspend fun importFile(@AuthenticationPrincipal jwt: Jwt, @RequestBody body: Flux<DataBuffer>) =
        svc.importRows(Authz.actor(jwt).organizationId, Spreadsheet.read(uploadedBytes(body)))

    @GetMapping("/import/template.xlsx", produces = [Spreadsheet.XLSX_TYPE])
    suspend fun excelTemplate(): ByteArray = Spreadsheet.write(listOf(
        listOf("tipo_id", "identificacion", "razon_social", "nombre_comercial", "email", "telefono", "direccion"),
        listOf("04", "1790000000001", "EMPRESA EJEMPLO S.A.", "Ejemplo", "ventas@ejemplo.com", "0991234567", "Av. Principal 123"),
    ))

    @GetMapping("/import/template", produces = ["text/csv"])
    suspend fun template() = "tipo_id,identificacion,razon_social,nombre_comercial,email,telefono,direccion\n04,1790000000001,EMPRESA EJEMPLO S.A.,Ejemplo,ventas@ejemplo.com,0991234567,Av. Principal 123\n"
}
