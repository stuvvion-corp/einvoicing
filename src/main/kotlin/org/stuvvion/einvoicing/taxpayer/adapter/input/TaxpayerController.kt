package org.stuvvion.einvoicing.taxpayer.adapter.input

import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.taxpayer.application.TaxpayerLookupService
import org.stuvvion.einvoicing.taxpayer.domain.Taxpayer

/** Autocompletado por RUC/cédula: devuelve razón social, dirección, estado y establecimientos del registro público. */
@RestController
@RequestMapping("/api/v1/taxpayers")
class TaxpayerController(private val svc: TaxpayerLookupService) {
    @GetMapping("/{id}")
    suspend fun lookup(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: String): Taxpayer =
        svc.lookup(Authz.actor(jwt).organizationId, id)
}
