package org.stuvvion.einvoicing.workspace

import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ContentDisposition
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.shared.Authz
import java.time.LocalDate
import java.util.UUID

/** Lecturas para la aplicación web: listado filtrado de comprobantes, exportación CSV, consulta por clave de acceso y emisores. */
@RestController
@RequestMapping("/api/v1")
class WorkspaceController(private val svc: WorkspaceQueryService) {
    private fun filter(type: String?, state: String?, q: String?, from: LocalDate?, to: LocalDate?, env: Int?) = DocumentFilter(type, state, q, from, to, env)

    @GetMapping("/documents/search")
    suspend fun search(
        @AuthenticationPrincipal jwt: Jwt, @RequestParam(required = false) type: String?, @RequestParam(required = false) state: String?,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
        @RequestParam(required = false) environment: Int?, @RequestParam(defaultValue = "25") limit: Int, @RequestParam(defaultValue = "0") offset: Int,
    ) = svc.search(Authz.actor(jwt).organizationId, filter(type, state, q, from, to, environment), limit, offset)

    @GetMapping("/documents/stats")
    suspend fun stats(
        @AuthenticationPrincipal jwt: Jwt,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
    ) = svc.stats(Authz.actor(jwt).organizationId, filter(null, null, null, from, to, null))

    @GetMapping("/documents/export")
    suspend fun export(
        @AuthenticationPrincipal jwt: Jwt, @RequestParam(required = false) type: String?, @RequestParam(required = false) state: String?,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
        @RequestParam(required = false) environment: Int?,
    ): ResponseEntity<String> {
        val csv = svc.exportCsv(Authz.actor(jwt).organizationId, filter(type, state, q, from, to, environment))
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
            .header("Content-Disposition", ContentDisposition.attachment().filename("comprobantes.csv").build().toString()).body(csv)
    }

    @GetMapping("/documents/by-access-key/{key}")
    suspend fun byKey(@AuthenticationPrincipal jwt: Jwt, @PathVariable key: String) = svc.byAccessKey(Authz.actor(jwt).organizationId, key)

    @GetMapping("/issuers")
    suspend fun issuers(@AuthenticationPrincipal jwt: Jwt) = svc.issuers(Authz.actor(jwt).organizationId)

    @GetMapping("/issuers/{id}/establishments")
    suspend fun establishments(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) = svc.establishments(Authz.actor(jwt).organizationId, id)

    @GetMapping("/issuers/{id}/emission-points")
    suspend fun points(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) = svc.emissionPoints(Authz.actor(jwt).organizationId, id)
}
