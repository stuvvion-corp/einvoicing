package org.stuvvion.einvoicing.shared

import org.springframework.security.oauth2.jwt.Jwt
import java.util.UUID

/**
 * Autorización por rol de tenant. Management emite `role` = OWNER | MEMBER y `actor_type` = TENANT_USER en los tokens de usuario.
 * OWNER administra (emisores, establecimientos, puntos, certificado, anulaciones); MEMBER opera (emitir, consultar, reintentar).
 * Un token sin `role` (p. ej. de servicio) NO es administrador. Principio de mínimo privilegio (ISO/IEC 27001:2022 A.5.15, A.8.2).
 */
object Authz {
    fun actor(jwt: Jwt, correlation: String? = null): Actor {
        val org = jwt.getClaimAsString("org_id")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: throw ForbiddenException("el token no pertenece a una organización")
        return Actor(org, jwt.subject ?: "unknown", jwt.getClaimAsString("role"), correlation?.take(64))
    }

    /** Lanza ForbiddenException salvo que el actor sea OWNER de su organización. */
    fun requireOwner(a: Actor) { if (!a.isOwner) throw ForbiddenException("requiere rol de administrador (OWNER) de la organización") }
}
