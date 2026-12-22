package org.stuvvion.einvoicing.shared

/** Atributo de la petición con el `code` del error devuelto, para la observabilidad. */
const val ERROR_CODE_ATTRIBUTE = "einvoicing.errorCode"

/** Errores de negocio sin dependencia de Spring; el adaptador web los traduce a problem+json. */
sealed class EinvoicingException(message: String, val code: String) : RuntimeException(message)

class NotFoundException(message: String = "not found") : EinvoicingException(message, "not_found")
class ValidationException(val violations: List<String>) :
    EinvoicingException("validation failed: " + violations.joinToString("; "), "validation_failed")
class ConflictException(message: String) : EinvoicingException(message, "conflict")
class ForbiddenException(message: String = "forbidden") : EinvoicingException(message, "forbidden")
class EntitlementDeniedException(message: String) : EinvoicingException(message, "entitlement_denied")
class UpstreamUnavailableException(message: String) : EinvoicingException(message, "upstream_unavailable")
class TooManyRequestsException(message: String) : EinvoicingException(message, "rate_limited")
