package app.tinkerspark.accessgate

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Response

/**
 * [passAccessGate] for code on OkHttp itself, such as a media player. Add it with `addNetworkInterceptor`, so it sees
 * every hop. Blocks the calling thread while [tokens] answers.
 */
class AccessGateInterceptor(private val tokens: AccessTokens) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url.toString()
        val origin = originOf(url)
        val request = chain.request().newBuilder().removeHeader(CLIENT_ID_HEADER).removeHeader(CLIENT_SECRET_HEADER)
        if (origin?.scheme == "https") {
            runBlocking { tokens.tokenFor(origin) }?.let {
                request.header(CLIENT_ID_HEADER, it.clientId).header(CLIENT_SECRET_HEADER, it.clientSecret)
            }
        }
        val response = chain.proceed(request.build())
        val answer = gateAnswer(response.code) { response.header(it) }
        if (answer != null && origin != null) {
            response.close()
            throw AccessGateException(answer, origin)
        }
        return response
    }
}
