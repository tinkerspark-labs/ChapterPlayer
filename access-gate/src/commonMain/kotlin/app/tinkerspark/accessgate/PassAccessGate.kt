package app.tinkerspark.accessgate

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin

/**
 * Sends the token of [tokens] with every https request to its origin, and with no other request, and throws
 * [AccessGateException] when Cloudflare answers in place of the server. Apply it after any interceptor that follows
 * redirects itself: it then runs inside each hop.
 */
fun HttpClient.passAccessGate(tokens: AccessTokens): HttpClient = apply {
    plugin(HttpSend).intercept { request ->
        // A redirected request is a copy of the one before, so whatever it carries is dropped first.
        request.headers.remove(CLIENT_ID_HEADER)
        request.headers.remove(CLIENT_SECRET_HEADER)
        val origin = originOf(request.url.buildString())
        if (origin?.scheme == "https") {
            tokens.tokenFor(origin)?.let {
                request.headers.append(CLIENT_ID_HEADER, it.clientId)
                request.headers.append(CLIENT_SECRET_HEADER, it.clientSecret)
            }
        }
        val call = execute(request)
        val answer = gateAnswer(call.response.status.value) { call.response.headers[it] }
        if (answer != null && origin != null) throw AccessGateException(answer, origin)
        call
    }
}
