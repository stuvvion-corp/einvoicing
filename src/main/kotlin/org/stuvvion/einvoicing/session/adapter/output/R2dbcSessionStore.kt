package org.stuvvion.einvoicing.session.adapter.output

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.einvoicing.session.application.*
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class R2dbcSessionStore(private val db: DatabaseClient) : SessionStore {
    override suspend fun save(tokenHash: String, i: SsoIdentity, expiresAt: Instant) {
        db.sql("INSERT INTO einvoicing.app_session (token_hash, organization_id, user_id, email, display_name, role, organization_name, subscription_status, expires_at) " +
            "VALUES (:h,:o,:u,:e,:d,:r,:on,:s,:x)")
            .bind("h", tokenHash).bind("o", i.organizationId).bind("u", i.userId).bind("e", i.email).bind("d", i.displayName).bind("r", i.role)
            .bind("on", i.organizationName).bind("s", i.subscriptionStatus).bind("x", OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC))
            .fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun find(tokenHash: String, now: Instant): AppSession? =
        db.sql("SELECT organization_id, user_id, email, display_name, role, organization_name, subscription_status, expires_at FROM einvoicing.app_session WHERE token_hash=:h AND expires_at > :n")
            .bind("h", tokenHash).bind("n", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
            .map { r -> AppSession(SsoIdentity(r.get("user_id", UUID::class.java)!!, r.get("email", String::class.java)!!, r.get("display_name", String::class.java)!!,
                r.get("role", String::class.java)!!, r.get("organization_id", UUID::class.java)!!, r.get("organization_name", String::class.java)!!, "",
                r.get("subscription_status", String::class.java)!!), r.get("expires_at", OffsetDateTime::class.java)!!.toInstant()) }
            .one().awaitSingleOrNull()

    override suspend fun delete(tokenHash: String) { db.sql("DELETE FROM einvoicing.app_session WHERE token_hash=:h").bind("h", tokenHash).fetch().rowsUpdated().awaitSingle() }

    override suspend fun purgeExpired(now: Instant) =
        db.sql("DELETE FROM einvoicing.app_session WHERE expires_at <= :n").bind("n", OffsetDateTime.ofInstant(now, ZoneOffset.UTC)).fetch().rowsUpdated().awaitSingle()
}
