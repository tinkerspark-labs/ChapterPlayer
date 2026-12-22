package com.chapterplayer.data.update

import com.chapterplayer.data.remote.installApiDefaults
import com.chapterplayer.domain.update.ApkAsset
import com.chapterplayer.domain.update.RELEASES_PAGE
import com.chapterplayer.domain.update.RELEASE_ASSET_API
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GithubUpdateCheckerTest {
    private val requests = mutableListOf<HttpRequestData>()
    private var status = HttpStatusCode.OK
    private var body = """{"tag_name":"v0.5.15","body":"- one fix","draft":false,"assets":[
        {"name":"app.apk","size":4096,"url":"$RELEASE_ASSET_API/7","browser_download_url":"$RELEASES_PAGE/download/v0.5.15/app.apk"}]}"""

    private fun checker() = GithubUpdateChecker(
        HttpClient(MockEngine { r -> requests += r; respond(body, status, headersOf(HttpHeaders.ContentType, "application/json")) }) {
            installApiDefaults(isDebuggable = false)
        },
    )

    @Test
    fun `a newer release is read with its notes and apk link`() = runTest {
        val u = checker().latest("0.5.14")
        assertEquals("0.5.15", u?.version)
        assertEquals("- one fix", u?.notes)
        assertEquals("$RELEASES_PAGE/download/v0.5.15/app.apk", u?.downloadUrl)
        assertEquals(ApkAsset("app.apk", "$RELEASE_ASSET_API/7", 4096), u?.apk)
    }

    @Test
    fun `the request is anonymous and carries no version`() = runTest {
        checker().latest("0.5.14")
        val r = requests.single()
        assertEquals("api.github.com", r.url.host)
        assertNull(r.headers[HttpHeaders.Authorization])
        assertTrue(r.headers.entries().none { (_, v) -> v.any { it.contains("0.5.14") } })
        assertTrue(r.url.toString().none { it == '?' })
    }

    @Test
    fun `the installed version gets no update`() = runTest {
        assertNull(checker().latest("0.5.15"))
    }

    @Test
    fun `a server error is thrown so the caller can say it failed`() = runTest {
        status = HttpStatusCode.Forbidden
        assertFailsWith<Exception> { checker().latest("0.5.14") }
    }
}
