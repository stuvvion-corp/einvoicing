package org.stuvvion.einvoicing.issuer.branding

import java.util.UUID
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository

@Repository
class R2dbcIssuerBrandingRepository(private val db: DatabaseClient) : IssuerBrandingRepository {
    override suspend fun find(org: UUID, issuerId: UUID): IssuerBranding? =
        db.sql("SELECT logo, logo_type, email, phone, website FROM einvoicing.issuer_branding WHERE organization_id=:o AND issuer_id=:i")
            .bind("o", org).bind("i", issuerId)
            .map { r ->
                IssuerBranding(
                    r.get("logo", ByteArray::class.java), r.get("logo_type", String::class.java), r.get("email", String::class.java),
                    r.get("phone", String::class.java), r.get("website", String::class.java),
                )
            }.one().awaitSingleOrNull()

    override suspend fun save(org: UUID, issuerId: UUID, branding: IssuerBranding): Boolean {
        var s = db.sql(
            "INSERT INTO einvoicing.issuer_branding (issuer_id, organization_id, logo, logo_type, email, phone, website) " +
                "SELECT id, organization_id, :logo, :type, :email, :phone, :web FROM einvoicing.issuer WHERE id=:i AND organization_id=:o " +
                "ON CONFLICT (issuer_id) DO UPDATE SET logo=excluded.logo, logo_type=excluded.logo_type, email=excluded.email, " +
                "phone=excluded.phone, website=excluded.website, updated_at=now()",
        ).bind("i", issuerId).bind("o", org)
        s = branding.logo?.let { s.bind("logo", it) } ?: s.bindNull("logo", ByteArray::class.java)
        listOf("type" to branding.logoType, "email" to branding.email, "phone" to branding.phone, "web" to branding.website)
            .forEach { (name, value) -> s = value?.let { s.bind(name, it) } ?: s.bindNull(name, String::class.java) }
        return s.fetch().rowsUpdated().awaitSingle() > 0
    }
}
