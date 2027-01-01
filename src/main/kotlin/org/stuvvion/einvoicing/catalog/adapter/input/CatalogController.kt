package org.stuvvion.einvoicing.catalog.adapter.input

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.core.io.buffer.DataBuffer
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import reactor.core.publisher.Flux
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.catalog.application.*
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.shared.Spreadsheet
import org.stuvvion.einvoicing.shared.ValidationException
import org.stuvvion.einvoicing.shared.uploadedBytes
import java.math.BigDecimal
import java.util.Base64
import java.util.UUID

data class CatalogRequest(
    /** Vacío al crear: se genera con el nombre de la empresa. */
    @field:Size(max = 25) val code: String = "",
    @field:NotBlank @field:Size(max = 300) val name: String,
    @field:Pattern(regexp = "^(PRODUCT|SERVICE)$") val kind: String = "PRODUCT",
    @field:DecimalMin("0") @field:Digits(integer = 8, fraction = 6) val unitPrice: BigDecimal = BigDecimal.ZERO,
    @field:NotBlank val vatRate: String = "FIFTEEN",
    @field:Size(max = 300) val companyName: String? = null,
    /** `null` conserva la descripción guardada; vacío la quita. */
    @field:Size(max = 2000) val description: String? = null,
    /** PNG o JPG en base64, hasta 150 KB. `null` conserva la imagen; vacío la quita. */
    @field:Size(max = 210_000) val image: String? = null,
) {
    fun toInput() = CatalogInput(code, name, kind, unitPrice, vatRate, description, image?.let {
        runCatching { Base64.getDecoder().decode(it) }.getOrElse { throw ValidationException(listOf("imagen: base64 inválido")) }
    })
}
data class CatalogIdResponse(val id: UUID)
data class CatalogImageResponse(val image: String, val type: String)

@RestController
@RequestMapping("/api/v1/catalog")
class CatalogController(private val svc: CatalogService) {
    @GetMapping
    suspend fun search(@AuthenticationPrincipal jwt: Jwt, @RequestParam(required = false) q: String?,
                       @RequestParam(defaultValue = "25") limit: Int, @RequestParam(defaultValue = "0") offset: Int,
                       @RequestParam(defaultValue = "ACTIVE") status: CatalogStatus) =
        svc.search(Authz.actor(jwt).organizationId, q, limit, offset, status)

    @GetMapping("/{id}/image")
    suspend fun image(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) =
        svc.image(Authz.actor(jwt).organizationId, id).let { CatalogImageResponse(Base64.getEncoder().encodeToString(it.bytes), it.type) }

    @PostMapping("/{id}/restore") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun restore(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) = svc.restore(Authz.actor(jwt).organizationId, id)

    /** Archivo .xlsx o .csv tal cual, como cuerpo de la petición. */
    @PostMapping("/import/file", consumes = [MediaType.APPLICATION_OCTET_STREAM_VALUE])
    suspend fun importFile(@AuthenticationPrincipal jwt: Jwt, @RequestParam(required = false) companyName: String?,
                           @RequestBody body: Flux<DataBuffer>) =
        svc.importRows(Authz.actor(jwt).organizationId, Spreadsheet.read(uploadedBytes(body)), companyName)

    @GetMapping("/import/template.xlsx", produces = [Spreadsheet.XLSX_TYPE])
    suspend fun excelTemplate(): ByteArray = Spreadsheet.write(listOf(
        listOf("codigo (opcional)", "nombre", "tipo (PRODUCTO o SERVICIO)", "precio sin IVA", "iva (15, 5, 0, exento, no objeto)"),
        listOf("", "Ejemplo: Consultoría por hora", "SERVICIO", "25.00", "15"),
    ))

    @GetMapping("/{id}")
    suspend fun get(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) = svc.get(Authz.actor(jwt).organizationId, id)

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody r: CatalogRequest) =
        CatalogIdResponse(svc.create(Authz.actor(jwt).organizationId, r.toInput(), r.companyName))

    @PutMapping("/{id}")
    suspend fun update(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @Valid @RequestBody r: CatalogRequest) =
        svc.update(Authz.actor(jwt).organizationId, id, r.toInput()).let { svc.get(Authz.actor(jwt).organizationId, id) }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) = svc.delete(Authz.actor(jwt).organizationId, id)
}
