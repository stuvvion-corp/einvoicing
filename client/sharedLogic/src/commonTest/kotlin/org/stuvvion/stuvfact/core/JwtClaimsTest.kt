package org.stuvvion.stuvfact.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.stuvvion.stuvfact.core.auth.b64url
import org.stuvvion.stuvfact.core.auth.parseSessionUser

class JwtClaimsTest {
    private fun jwt(payload: String) = "h.${b64url(payload.encodeToByteArray())}.s"

    @Test
    fun parsesCustomerClaims() {
        val user = parseSessionUser(jwt("""{"sub":"c1","email":"ana@acme.ec","org_id":"o1","role":"OWNER","scope":"tenant:profile apps:open"}"""))
        assertNotNull(user)
        assertEquals("c1", user.userId)
        assertEquals("ana@acme.ec", user.username)
        assertEquals("o1", user.organizationId)
        assertEquals("OWNER", user.organizationRole)
        assertEquals(listOf("tenant:profile", "apps:open"), user.scopes)
    }

    @Test
    fun fallsBackToSubjectWithoutEmail() {
        val user = parseSessionUser(jwt("""{"sub":"c1","org_id":"o1","role":"MEMBER"}"""))
        assertEquals("c1", user?.username)
    }

    @Test
    fun malformedTokenYieldsNull() {
        assertNull(parseSessionUser("not-a-jwt"))
    }
}
