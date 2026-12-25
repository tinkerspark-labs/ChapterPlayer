package com.chapterplayer.data.remote

import app.tinkerspark.accessgate.AccessGateException
import app.tinkerspark.accessgate.GateAnswer
import app.tinkerspark.accessgate.passAccessGate
import com.chapterplayer.data.diagnostics.diagnosticsFailureText
import com.chapterplayer.data.remote.InstallId
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.remote.abs.AbsApiService
import com.chapterplayer.data.remote.abs.AbsSessionManager
import com.chapterplayer.data.remote.abs.AbsSignIn
import com.chapterplayer.data.remote.jellyfin.JellyfinApiService
import com.chapterplayer.data.remote.jellyfin.JellyfinSignIn
import com.chapterplayer.data.remote.plex.KtorPlexConnectionProbe
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.sync.syncFailureReason
import com.chapterplayer.domain.jellyfin.JellyfinClient
import com.chapterplayer.domain.plex.ConnectionProblem
import com.chapterplayer.domain.plex.ProblemKind
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val LOGIN_PAGE = "https://team.cloudflareaccess.com/cdn-cgi/access/login/books.example.com"
private const val BASE = "https://books.example.com"
private val installId = object : InstallId { override val value = "client-1" }

/** Cloudflare answering in place of each server: it is said as that, and nobody is signed out. */
class AccessGateAnswersTest {

    private var requests = 0

    private fun gated(blocked: Boolean = false, config: HttpClientConfig<*>.() -> Unit): HttpClient {
        val engine = MockEngine {
            requests++
            if (blocked) {
                respond("<html/>", HttpStatusCode.Forbidden, headersOf(
                    HttpHeaders.Server to listOf("cloudflare"), HttpHeaders.ContentType to listOf("text/html"),
                ))
            } else {
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, LOGIN_PAGE))
            }
        }
        return HttpClient(engine) { config() }.passAccessGate { null }
    }

    private fun api(blocked: Boolean = false) = gated(blocked) { installApiDefaults(isDebuggable = false, sink = {}) }

    @Test
    fun `an Access answer reaches the caller of an Audiobookshelf sign-in`() = runTest {
        val signIn = AbsSignIn(AbsApiService(api()))
        assertFailsWith<AccessGateException> { signIn.withPassword(BASE, "u", "pw") }
        assertFailsWith<AccessGateException> { signIn.withApiKey(BASE, "key") }
    }

    @Test
    fun `an Access answer reaches the caller of a Jellyfin sign-in`() = runTest {
        val info: (String) -> JellyfinClient = { JellyfinClient("Android", it, "1") }
        val probe = JellyfinApiService(gated { installProbeDefaults(isDebuggable = false, sink = {}) }, info)
        val signIn = JellyfinSignIn(JellyfinApiService(api(), info), probe, installId)
        assertFailsWith<AccessGateException> { signIn.withPassword(BASE, "row", "u", "pw") }
        assertFailsWith<AccessGateException> { signIn.startQuickConnect(BASE, "row", null) }
    }

    @Test
    fun `a gated Plex address is reported as gated`() = runTest {
        val probe = KtorPlexConnectionProbe(gated { installProbeDefaults(isDebuggable = false, sink = {}) })
        assertEquals(ConnectionProblem(ProblemKind.ACCESS_GATE), probe.probe(BASE, "machine"))
    }

    @Test
    fun `a blocked Plex address is not reported as a missing token`() = runTest {
        val probe = KtorPlexConnectionProbe(gated(blocked = true) { installProbeDefaults(isDebuggable = false, sink = {}) })
        assertEquals(ConnectionProblem(ProblemKind.ACCESS_BLOCKED), probe.probe(BASE, "machine"))
    }

    @Test
    fun `a refusal is never an HTTP status that signs a server out`() = runTest {
        for (blocked in listOf(false, true)) {
            val refused = assertFailsWith<AccessGateException> { api(blocked).get("$BASE/api/me") }
            val text = if (blocked) GateAnswer.BLOCKED.text else GateAnswer.LOGIN.text
            assertEquals(text, syncFailureReason(refused, BASE))
            assertEquals(text, diagnosticsFailureText(refused))
        }
    }

    @Test
    fun `a gated token refresh keeps the Audiobookshelf tokens`() = runTest {
        // An access token that expired in 1970, so a refresh is tried first.
        val expired = "h.eyJleHAiOjF9.s"
        val server = ServerConfig("a", ServerSource.ABS, "A", BASE, expired, refreshToken = "refresh")
        var saved = 0
        val servers = object : ServerRepository {
            override fun observeAll(): Flow<List<ServerConfig>> = flowOf(listOf(server))
            override suspend fun getById(id: String) = server
            override suspend fun save(config: ServerConfig) { saved++ }
            override suspend fun delete(id: String) {}
            override suspend fun setLibraryEnabled(serverId: String, libraryId: String, enabled: Boolean) {}
        }
        for (blocked in listOf(false, true)) {
            val manager = AbsSessionManager(AbsApiService(api(blocked)), servers)
            assertFailsWith<AccessGateException> { manager.authorized(server) { error("not reached") } }
        }
        assertEquals(0, saved)
    }
}
