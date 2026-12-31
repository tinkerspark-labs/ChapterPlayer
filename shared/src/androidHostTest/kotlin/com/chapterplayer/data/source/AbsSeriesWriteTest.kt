package com.chapterplayer.data.source

import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.remote.abs.AbsApiService
import com.chapterplayer.data.remote.abs.AbsAuthorizer
import com.chapterplayer.data.remote.installApiDefaults
import com.chapterplayer.domain.browse.SeriesFix
import com.chapterplayer.domain.browse.SeriesNotMatchedException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AbsSeriesWriteTest {
    private val requests = mutableListOf<HttpRequestData>()
    private val server = ServerConfig(
        id = "srv1", source = ServerSource.ABS, name = "Test", baseUrl = "http://abs.test/", token = "tok", libraryId = null
    )

    private object PassThrough : AbsAuthorizer {
        override suspend fun <T> authorized(server: ServerConfig, call: suspend (bearerToken: String) -> T): T = call("Bearer tok")
    }

    private fun source(item: String) = AbsLibrarySource(
        AbsApiService(
            HttpClient(MockEngine { r ->
                requests += r
                respond(if (r.method == HttpMethod.Get) item else "{}", headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }) { installApiDefaults(isDebuggable = false) }
        ),
        PassThrough,
    )

    @Test
    fun `the series are read first and all sent back with one changed`() = runTest {
        val item = """{"media":{"metadata":{"series":[{"id":"a","name":"Harbour ","sequence":null},{"id":"b","name":"Picks","sequence":"9"}]}}}"""
        source(item).saveSeries(server, "abs_li1", listOf("Harbour"), SeriesFix("Harbour", "3"))
        assertEquals(listOf(HttpMethod.Get, HttpMethod.Patch), requests.map { it.method })
        assertEquals("/api/items/li1/media", requests.last().url.encodedPath)
        assertEquals(
            """{"metadata":{"series":[{"name":"Harbour ","sequence":"3"},{"name":"Picks","sequence":"9"}]}}""",
            (requests.last().body as TextContent).text,
        )
    }

    @Test
    fun `an item that does not list its series is never written`() = runTest {
        assertFailsWith<Exception> { source("""{"media":{"metadata":{}}}""").saveSeries(server, "abs_li1", emptyList(), SeriesFix("Harbour", "3")) }
        assertEquals(listOf(HttpMethod.Get), requests.map { it.method })
    }

    @Test
    fun `a name the server does not list writes nothing`() = runTest {
        val item = """{"media":{"metadata":{"series":[{"name":"Harbour","sequence":null},{"name":"Picks","sequence":null}]}}}"""
        val refused = assertFailsWith<SeriesNotMatchedException> {
            source(item).saveSeries(server, "abs_li1", listOf("Harbour, Picks"), SeriesFix("Harbour, Picks", "3"))
        }
        assertEquals(listOf("Harbour", "Picks"), refused.names)
        assertEquals(listOf(HttpMethod.Get), requests.map { it.method })
    }
}
