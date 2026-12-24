package org.stuvvion.einvoicing.access

import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.stuvvion.einvoicing.document.application.port.output.EntitlementsPort
import org.stuvvion.einvoicing.document.application.port.output.PlanAccess
import org.stuvvion.einvoicing.shared.Authz

/** La web lo consulta al entrar para mostrar la aplicación, el modo solo lectura o la pantalla de contratación. */
@RestController
@RequestMapping("/api/v1/access")
class AccessController(private val entitlements: EntitlementsPort) {
    @GetMapping
    suspend fun current(@AuthenticationPrincipal jwt: Jwt): PlanAccess = entitlements.access(Authz.actor(jwt).organizationId)
}
