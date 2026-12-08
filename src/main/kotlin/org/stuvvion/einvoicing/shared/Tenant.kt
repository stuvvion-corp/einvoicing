package org.stuvvion.einvoicing.shared

import java.util.UUID

/**
 * Contexto de la petición, derivado SIEMPRE del token validado de Management (claim org_id).
 * Jamás se acepta organizationId desde el cuerpo, la ruta ni cabeceras del cliente.
 */
data class RequestContext(
    val organizationId: UUID,
    val actorId: String,
    val correlationId: String?,
)

/** Quién actúa, derivado del token de Management (org_id, sub, role = OWNER|MEMBER). */
data class Actor(val organizationId: UUID, val id: String, val role: String?, val correlationId: String?) {
    fun toContext() = RequestContext(organizationId, id, correlationId)
    val isOwner get() = role == "OWNER"
}
