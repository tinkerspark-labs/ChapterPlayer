package app.tinkerspark.accessgate

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

private const val GATED = "https://books.example.com"

class PassAccessGateTest {

    private val token = AccessToken.of("abc.access", "s3cret")!!
    private val tokens = AccessTokens { origin -> token.takeIf { origin == originOf(GATED) } }
    private val seen = mutableListOf<HttpRequestData>()

    private fun client(answer: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { respond("ok") }) =
        HttpClient(MockEngine { request -> seen += request; answer(request) }) { expectSuccess = false }
            .passAccessGate(tokens)

    private fun HttpRequestData.sent() = headers[CLIENT_ID_HEADER] to headers[CLIENT_SECRET_HEADER]

    private val both = "abc.access" to "s3cret"
    private val neither = null to null

    @Test
    fun `the token goes to its own origin`() = runTest {
        client().get("$GATED/api/items")
        assertEquals(both, seen.single().sent())
    }

    @Test
    fun `nothing is sent over http or to another host`() = runTest {
        val client = client()
        client.get("http://books.example.com/x")
        client.get("https://other.example.com/x")
        client.get("https://books.example.com:8443/x")
        assertEquals(listOf(neither, neither, neither), seen.map { it.sent() })
    }

    @Test
    fun `a redirect to another origin arrives without the headers`() = runTest {
        client { request ->
            if (request.url.host == "books.example.com") {
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://cdn.example.com/x"))
            } else {
                respond("ok")
            }
        }.get("$GATED/x")
        assertEquals(listOf(both, neither), seen.map { it.sent() })
    }

    @Test
    fun `a redirect onto the token origin gets them`() = runTest {
        client { request ->
            if (request.url.protocol.name == "http") {
                respond("", HttpStatusCode.MovedPermanently, headersOf(HttpHeaders.Location, "$GATED/x"))
            } else {
                respond("ok")
            }
        }.get("http://books.example.com/x")
        assertEquals(listOf(neither, both), seen.map { it.sent() })
    }

    @Test
    fun `an Access redirect throws and is not followed`() = runTest {
        val login = "https://team.cloudflareaccess.com/cdn-cgi/access/login/books.example.com"
        val client = client { respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, login)) }
        val refused = assertFailsWith<AccessGateException> { client.get("$GATED/x") }
        assertEquals(GateAnswer.LOGIN to originOf(GATED), refused.answer to refused.origin)
        assertEquals(1, seen.size)
    }

    @Test
    fun `an ordinary 401 passes through to the caller`() = runTest {
        val response = client { respond("", HttpStatusCode.Unauthorized) }.get("$GATED/x")
        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `a header already on the request never reaches another host`() = runTest {
        client().get("https://other.example.com/x") {
            headers.append(CLIENT_SECRET_HEADER, "s3cret")
        }
        assertNull(seen.single().headers[CLIENT_SECRET_HEADER])
    }
}
