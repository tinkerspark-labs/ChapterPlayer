package app.tinkerspark.accessgate

import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class AccessGateInterceptorTest {

    private val token = AccessToken.of("abc.access", "s3cret")!!
    private val interceptor = AccessGateInterceptor { origin -> token.takeIf { origin == originOf("https://books.example.com") } }

    /** Runs the interceptor over one request and returns what would have gone on the wire. */
    private fun send(request: Request, code: Int = 200, header: Pair<String, String>? = null): Request {
        var sent: Request? = null
        interceptor.intercept(chain(request) { onWire ->
            sent = onWire
            Response.Builder().request(onWire).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .apply { header?.let { header(it.first, it.second) } }.build()
        })
        return sent!!
    }

    private fun chain(request: Request, answer: (Request) -> Response): Interceptor.Chain =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Interceptor.Chain::class.java)) { _, method, args ->
            when (method.name) {
                "request" -> request
                "proceed" -> answer(args[0] as Request)
                else -> error("unused ${method.name}")
            }
        } as Interceptor.Chain

    private fun request(url: String) = Request.Builder().url(url).build()

    @Test
    fun `the token goes to its own origin`() {
        val sent = send(request("https://books.example.com/a.mp3"))
        assertEquals("abc.access" to "s3cret", sent.header(CLIENT_ID_HEADER) to sent.header(CLIENT_SECRET_HEADER))
    }

    @Test
    fun `a header carried over to another host is removed`() {
        val carried = request("https://cdn.example.com/a.mp3").newBuilder().header(CLIENT_SECRET_HEADER, "s3cret").build()
        assertNull(send(carried).header(CLIENT_SECRET_HEADER))
    }

    @Test
    fun `an Access redirect throws`() {
        val login = "Location" to "https://team.cloudflareaccess.com/cdn-cgi/access/login/books.example.com"
        assertFailsWith<AccessGateException> { send(request("https://books.example.com/a.mp3"), 302, login) }
    }
}
