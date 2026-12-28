package it.brancatelli.imagobook.android

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import okio.Buffer

class AccountDeletionTest {
    private val auth = Session(origin("example.org"), "client", "sample", null, 2_000_000L)
    private var calls = 0
    private var ticks = 1L
    private var response = Reply(204, "")
    private val api = OpenBook(Transport {
        assertEquals("POST", it.method)
        assertEquals("Bearer sample", it.header("Authorization"))
        if (++calls == 1) {
            assertEquals("/rest/v1/me/delete/code", it.url.encodedPath)
            assertEquals(0L, it.body!!.contentLength())
        } else {
            assertEquals("/rest/v1/me/delete", it.url.encodedPath)
            val payload = JSONObject(Buffer().apply { it.body!!.writeTo(this) }.readUtf8())
            assertEquals(1, payload.length())
            assertEquals("00123456", payload.getString("confirmationCode"))
        }
        response
    })

    private fun request(session: Session = auth) = DeletionChallenge.request(api, session, 1_000L) { ticks }

    @Test fun onlyEightAsciiDigitsAndOneConfirmation() {
        val challenge = request()
        assertEquals(600_000L, challenge.remaining())
        for (invalid in listOf("１２３４５６７８", "1234567", "123456789", "1234567 ", "1234567a")) {
            assertThrows(IllegalArgumentException::class.java) { challenge.confirm(api, auth, invalid, 1_000L) }
        }
        challenge.confirm(api, auth, "00123456", 1_000L)
        assertThrows(CodeExpired::class.java) { challenge.confirm(api, auth, "00123456", 1_000L) }
        assertEquals(2, calls)
    }

    @Test fun sessionRotationNeverSendsCode() {
        val challenge = request()
        val renewed = Session(auth.instance, auth.client, "renewed", null, auth.expires)
        assertThrows(CodeExpired::class.java) { challenge.confirm(api, renewed, "00123456", 1_000L) }
        assertEquals(1, calls)
    }

    @Test fun countdownStopsBeforeRenewalAndUsesElapsedTime() {
        val short = Session(auth.instance, auth.client, auth.token, null, 65_000L)
        val challenge = request(short)
        assertEquals(4_000L, challenge.remaining())
        ticks += 4_000L
        assertThrows(CodeExpired::class.java) { challenge.confirm(api, short, "00123456", 500L) }
        assertEquals(1, calls)
    }

    @Test fun uncertaintyDoesNotEchoTheResponseOrAllowReplay() {
        val challenge = request()
        response = Reply(500, "00123456")
        val error = assertThrows(WriteUnconfirmed::class.java) { challenge.confirm(api, auth, "00123456", 1000) }
        assertFalse(error.toString().contains(response.body))
        assertThrows(CodeExpired::class.java) { challenge.confirm(api, auth, "00123456", 1000) }
        assertEquals(2, calls)
    }

    @Test fun missingEndpointAndLastAdministratorAreDistinct() {
        response = Reply(405, "")
        assertThrows(DeletionUnsupported::class.java) { request() }
        calls = 0
        response = Reply(204, "")
        val challenge = request()
        response = Reply(422, """{"errors":{"account":["no other admin"]}}""")
        assertThrows(LastAdministrator::class.java) { challenge.confirm(api, auth, "00123456", 1000) }
    }
}
