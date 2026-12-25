package app.tinkerspark.accessgate

import io.ktor.http.Url
import kotlinx.io.IOException

/** The two headers a Cloudflare Access service token travels in. */
const val CLIENT_ID_HEADER = "CF-Access-Client-Id"
const val CLIENT_SECRET_HEADER = "CF-Access-Client-Secret"

/** What a token belongs to: scheme, host and port, never a path. */
data class Origin(val scheme: String, val host: String, val port: Int) {
    override fun toString() = "$scheme://$host:$port"
}

/** The origin of an http or https address, or null for anything else. */
fun originOf(url: String): Origin? {
    val text = url.trim()
    val scheme = text.substringBefore("://", "").lowercase()
    if (scheme != "http" && scheme != "https") return null
    val parsed = try {
        Url(text)
    } catch (_: Exception) {
        return null
    }
    if (parsed.host.isEmpty()) return null
    return Origin(scheme, parsed.host.lowercase(), parsed.port)
}

/** A service token. [toString] never shows it. */
class AccessToken private constructor(val clientId: String, val clientSecret: String) {
    override fun equals(other: Any?) =
        other is AccessToken && other.clientId == clientId && other.clientSecret == clientSecret

    override fun hashCode() = 31 * clientId.hashCode() + clientSecret.hashCode()

    override fun toString() = "AccessToken(hidden)"

    companion object {
        /**
         * The token from what was typed or pasted (the dashboard copies the header name too), or null when a value
         * is not one plain word: an HTTP client refuses such a header with the value in its message.
         */
        fun of(clientId: String, clientSecret: String): AccessToken? {
            val id = clean(clientId, CLIENT_ID_HEADER) ?: return null
            val secret = clean(clientSecret, CLIENT_SECRET_HEADER) ?: return null
            return AccessToken(id, secret)
        }

        private fun clean(value: String, header: String): String? {
            var text = value.trim()
            if (text.startsWith("$header:", ignoreCase = true)) text = text.substring(header.length + 1).trim()
            return text.takeIf { it.isNotEmpty() && it.all { c -> c in '!'..'~' } }
        }
    }
}

/** Where the host app keeps its tokens. */
fun interface AccessTokens {
    suspend fun tokenFor(origin: Origin): AccessToken?
}

/** Cloudflare answered in place of the server: its login page, or a refusal. [text] holds no address and no token. */
enum class GateAnswer(val text: String) {
    LOGIN("Cloudflare Access stopped the request. Check this server's access token."),
    BLOCKED("Cloudflare blocked the request. Check the access token and any firewall or bot rules."),
}

/** Null when the answer is the server's own. [header] must match names without regard to case. */
fun gateAnswer(status: Int, header: (String) -> String?): GateAnswer? = when {
    status in REDIRECTS && header("Location")?.let(::isAccessLogin) == true -> GateAnswer.LOGIN
    // Access refusing on a Service Auth policy: no redirect, 403 without a token and 401 with a bad one.
    (status == UNAUTHORIZED || status == FORBIDDEN) && header("Cf-Access-Aud") != null -> GateAnswer.LOGIN
    status != FORBIDDEN -> null
    header("cf-mitigated") != null -> GateAnswer.BLOCKED
    // Other Cloudflare refusals: every tunnelled answer says "cloudflare", so only its HTML page is taken for one.
    // A server's own HTML 403 would read the same.
    header("Server").equals("cloudflare", ignoreCase = true) &&
        header("Content-Type")?.startsWith("text/html", ignoreCase = true) == true -> GateAnswer.BLOCKED
    else -> null
}

private val REDIRECTS = setOf(301, 302, 303, 307, 308)
private const val UNAUTHORIZED = 401
private const val FORBIDDEN = 403

private fun isAccessLogin(location: String): Boolean {
    val origin = originOf(location) ?: return false
    return origin.host.endsWith(".cloudflareaccess.com") && "/cdn-cgi/access/" in location
}

/** The gate's refusal behind this failure, however it was wrapped on the way up. */
val Throwable.accessGate: AccessGateException?
    get() = generateSequence(this) { it.cause?.takeIf { cause -> cause !== it } }.take(MAX_CAUSES)
        .filterIsInstance<AccessGateException>().firstOrNull()

private const val MAX_CAUSES = 10

/** The request never reached the server. */
class AccessGateException(val answer: GateAnswer, val origin: Origin) : IOException(answer.text)
