package app.tinkerspark.accessgate

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class AccessGateTest {

    @Test
    fun `a redirect to the Access login is a login answer`() = assertEquals(
        GateAnswer.LOGIN,
        gateAnswer(302, mapOf("Location" to "https://team.cloudflareaccess.com/cdn-cgi/access/login/books.example.com")::get),
    )

    @Test
    fun `a challenge or an HTML 403 from Cloudflare is a block`() {
        assertEquals(GateAnswer.BLOCKED, gateAnswer(403, mapOf("cf-mitigated" to "challenge")::get))
        assertEquals(
            GateAnswer.BLOCKED,
            gateAnswer(403, mapOf("Server" to "cloudflare", "Content-Type" to "text/html; charset=UTF-8")::get),
        )
    }

    // What a real application with only a Service Auth policy sends: 403 without a token, 401 with a wrong one.
    @Test
    fun `a refusal carrying the Access application headers asks for the token`() {
        for (status in listOf(401, 403)) {
            val headers = mapOf("Server" to "cloudflare", "Content-Type" to "application/json", "Cf-Access-Aud" to "a1")
            assertEquals(GateAnswer.LOGIN, gateAnswer(status, headers::get))
        }
        assertNull(gateAnswer(200, mapOf("Cf-Access-Aud" to "a1")::get))
        assertNull(gateAnswer(404, mapOf("Cf-Access-Aud" to "a1")::get))
    }

    @Test
    fun `a server refusal is not Cloudflare`() {
        assertNull(gateAnswer(401, mapOf("Server" to "cloudflare", "Content-Type" to "application/json")::get))
        assertNull(gateAnswer(403, mapOf("Server" to "cloudflare", "Content-Type" to "application/json")::get))
        assertNull(gateAnswer(302, mapOf("Location" to "https://books.example.com/login")::get))
        assertNull(gateAnswer(302, mapOf("Location" to "https://cloudflareaccess.com.example.com/cdn-cgi/access/x")::get))
        assertNull(gateAnswer(200, mapOf("cf-mitigated" to "challenge")::get))
    }

    @Test
    fun `origins compare by scheme host and port`() {
        assertEquals(originOf("https://Books.Example.com/abs"), originOf("https://books.example.com:443"))
        assertEquals("https://books.example.com:443", originOf("https://books.example.com/a?b=c").toString())
        assertNotEquals(originOf("http://books.example.com"), originOf("https://books.example.com"))
        assertNull(originOf("books.example.com"))
        assertNull(originOf("ftp://books.example.com"))
    }

    @Test
    fun `a pasted token is cleaned or refused`() {
        val token = AccessToken.of(" CF-Access-Client-Id: abc.access \n", "cf-access-client-secret: s3cret")!!
        assertEquals("abc.access" to "s3cret", token.clientId to token.clientSecret)
        assertNull(AccessToken.of("abc", "two\nlines"))
        assertNull(AccessToken.of("abc", ""))
        assertNull(AccessToken.of("abc", "café"))
        assertNull(AccessToken.of("a b", "secret"))
        assertFalse("s3cret" in token.toString())
    }
}
