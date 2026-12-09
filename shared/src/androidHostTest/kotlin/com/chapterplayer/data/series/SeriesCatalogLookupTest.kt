package com.chapterplayer.data.series

import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.remote.abs.AbsApiService
import com.chapterplayer.data.remote.abs.AbsAuthorizer
import com.chapterplayer.data.remote.installApiDefaults
import com.chapterplayer.domain.browse.AudibleStore
import com.chapterplayer.domain.browse.KnownBook
import com.chapterplayer.testing.FakeAppSettings
import com.chapterplayer.testing.FakeServerList
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SeriesCatalogLookupTest {
    private val requests = mutableListOf<HttpRequestData>()
    private var status = HttpStatusCode.OK
    private val body = """[{"title":"One","series":[{"series":"Saga","sequence":"1"}]},{"title":"Two","series":[{"series":"Saga","sequence":"2"}]}]"""
    private var answer: (HttpRequestData) -> String = { body }
    private val settings = FakeAppSettings().also { it.missingBooksLookupFlow.value = true }
    private val store = InMemorySeriesCatalog()
    private var now = 1_000L
    private val abs = ServerConfig(id = "s1", source = ServerSource.ABS, name = "Home", baseUrl = "http://abs.test", token = "t")
    private val plex = abs.copy(id = "s2", source = ServerSource.PLEX)

    private val authorizer = object : AbsAuthorizer {
        override suspend fun <T> authorized(server: ServerConfig, call: suspend (bearerToken: String) -> T): T = call("Bearer t")
    }

    private var fallbacks = emptyList<SeriesSource>()

    private fun lookup() = SeriesCatalogLookup(
        FakeServerList(listOf(abs, plex)), authorizer,
        AbsApiService(HttpClient(MockEngine { r -> requests += r; respond(answer(r), status, headersOf(HttpHeaders.ContentType, "application/json")) }) {
            installApiDefaults(isDebuggable = false)
        }),
        store, settings, fallbacks, nowMs = { now },
    )

    private suspend fun saved() = store.lists.first()["s1|saga"]

    @Test
    fun `with the setting off nothing is asked`() = runTest {
        settings.missingBooksLookupFlow.value = false
        lookup().refreshIfStale("s1", "saga", "Saga", "Author")
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `the series name and author go to the server and the list is saved`() = runTest {
        lookup().refreshIfStale("s1", "saga", "Saga #2", "Author")
        val url = requests.single().url
        assertEquals("/api/search/books", url.encodedPath)
        assertEquals("Saga", url.parameters["title"])
        assertEquals("Author", url.parameters["author"])
        assertEquals("audible", url.parameters["provider"])
        assertEquals(listOf(KnownBook(1.0, "One"), KnownBook(2.0, "Two")), saved()?.books)
    }

    @Test
    fun `a fresh list is not asked again but a week old one is`() = runTest {
        val l = lookup()
        l.refreshIfStale("s1", "saga", "Saga", null)
        now += 6 * 24 * 3600_000L
        l.refreshIfStale("s1", "saga", "Saga", null)
        assertEquals(1, requests.size)
        now += 2 * 24 * 3600_000L
        l.refreshIfStale("s1", "saga", "Saga", null)
        assertEquals(2, requests.size)
    }

    @Test
    fun `a failed lookup shows no error, keeps the old list and tries again in a day`() = runTest {
        val l = lookup()
        l.refreshIfStale("s1", "saga", "Saga", null)
        now += 8 * 24 * 3600_000L
        status = HttpStatusCode.InternalServerError
        l.refreshIfStale("s1", "saga", "Saga", null)
        assertEquals(2, saved()?.books?.size)
        now += 3600_000L
        l.refreshIfStale("s1", "saga", "Saga", null)
        assertEquals(2, requests.size)
        now += 24 * 3600_000L
        l.refreshIfStale("s1", "saga", "Saga", null)
        assertEquals(3, requests.size)
    }

    private fun book(title: String, n: Int) = """{"title":"$title","series":[{"series":"Saga","sequence":"$n"}]}"""

    @Test
    fun `when the chosen store finds nothing the United States store is the backup`() = runTest {
        settings.audibleStoreFlow.value = AudibleStore.DE
        answer = { r -> if (r.url.parameters["provider"] == "audible") "[" + book("One", 1) + "]" else "[]" }
        lookup().refreshIfStale("s1", "saga", "Saga", null)
        assertEquals(listOf("audible.de", "audible"), requests.map { it.url.parameters["provider"] })
        assertEquals(listOf(KnownBook(1.0, "One")), saved()?.books)
    }

    @Test
    fun `a gap in the numbers is searched for by name in the chosen store`() = runTest {
        settings.audibleStoreFlow.value = AudibleStore.UK
        answer = { r ->
            val t = r.url.parameters["title"]
            if (t == "Saga book 2") "[" + book("Two", 2) + "]" else "[" + book("One", 1) + "," + book("Three", 3) + "]"
        }
        lookup().refreshIfStale("s1", "saga", "Saga", null)
        assertEquals(listOf("Saga", "Saga book 2"), requests.map { it.url.parameters["title"] })
        assertEquals(listOf("audible.uk", "audible.uk"), requests.map { it.url.parameters["provider"] })
        assertEquals(listOf("One", "Two", "Three"), saved()?.books?.map { it.title })
    }

    @Test
    fun `at most six gaps are searched`() = runTest {
        answer = { "[" + book("One", 1) + "," + book("Twenty", 20) + "]" }
        lookup().refreshIfStale("s1", "saga", "Saga", null)
        assertEquals(1 + 6, requests.size)
    }

    @Test
    fun `a server that is not Audiobookshelf never gets the search`() = runTest {
        lookup().refreshIfStale("s2", "saga", "Saga", null)
        assertTrue(requests.isEmpty())
    }

    private val extra = listOf(KnownBook(1.0, "Public one"))
    private val asked = mutableListOf<String>()
    private fun source(result: () -> List<KnownBook>) = SeriesSource { n, _ -> asked += n; result() }

    @Test
    fun `when the server finds books the fallback is never asked`() = runTest {
        fallbacks = listOf(source { extra })
        lookup().refreshIfStale("s1", "saga", "Saga", null)
        assertTrue(asked.isEmpty())
        assertEquals(2, saved()?.books?.size)
    }

    @Test
    fun `when the server finds nothing the fallback list is saved`() = runTest {
        answer = { "[]" }
        fallbacks = listOf(source { extra })
        lookup().refreshIfStale("s1", "saga", "Saga #2", "Author")
        assertEquals(listOf("Saga"), asked)
        assertEquals(extra, saved()?.books)
    }

    @Test
    fun `when the server fails the fallback still runs`() = runTest {
        status = HttpStatusCode.InternalServerError
        fallbacks = listOf(source { extra })
        lookup().refreshIfStale("s1", "saga", "Saga", null)
        assertEquals(extra, saved()?.books)
    }

    @Test
    fun `a server that is not Audiobookshelf uses the fallback`() = runTest {
        fallbacks = listOf(source { extra })
        lookup().refreshIfStale("s2", "saga", "Saga", null)
        assertTrue(requests.isEmpty())
        assertEquals(extra, store.lists.first()["s2|saga"]?.books)
    }

    @Test
    fun `when every step fails the old list stays and the retry is in a day`() = runTest {
        fallbacks = listOf(source { error("down") })
        val l = lookup()
        l.refreshIfStale("s1", "saga", "Saga", null)
        now += 8 * 24 * 3600_000L
        status = HttpStatusCode.InternalServerError
        l.refreshIfStale("s1", "saga", "Saga", null)
        assertEquals(2, saved()?.books?.size)
        now += 24 * 3600_000L
        l.refreshIfStale("s1", "saga", "Saga", null)
        assertEquals(2, asked.size)
    }
}
