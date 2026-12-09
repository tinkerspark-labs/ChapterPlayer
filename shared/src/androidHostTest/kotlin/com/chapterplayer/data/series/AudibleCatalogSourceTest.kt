package com.chapterplayer.data.series

import com.chapterplayer.data.remote.installApiDefaults
import com.chapterplayer.domain.browse.AudibleStore
import com.chapterplayer.domain.browse.KnownBook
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

class AudibleCatalogSourceTest {
    private val requests = mutableListOf<HttpRequestData>()
    private var status = HttpStatusCode.OK
    private var body = """{"products":[
        {"title":"Two","series":[{"title":"Test Saga","sequence":"2"}]},
        {"title":"One","series":[{"title":"Test Saga","sequence":"1"}]},
        {"title":"Other","series":[{"title":"Test Saga Origins","sequence":"1"}]},
        {"title":"No number","series":[{"title":"Test Saga"}]},
        {"title":"Alone"}]}"""
    private var store = AudibleStore.US

    private fun source() = AudibleCatalogSource(
        HttpClient(MockEngine { r -> requests += r; respond(body, status, headersOf(HttpHeaders.ContentType, "application/json")) }) {
            installApiDefaults(isDebuggable = false)
        },
    ) { store }

    @Test
    fun `books of the matching series come back in order and others are dropped`() = runTest {
        assertEquals(listOf(KnownBook(1.0, "One"), KnownBook(2.0, "Two")), source().find("Test Saga", "Someone"))
    }

    @Test
    fun `the request is an anonymous read of the public catalogue`() = runTest {
        source().find("Test Saga", "Someone")
        val r = requests.single()
        assertEquals("api.audible.com", r.url.host)
        assertEquals("/1.0/catalog/products", r.url.encodedPath)
        assertEquals("Test Saga", r.url.parameters["title"])
        assertEquals("50", r.url.parameters["num_results"])
        assertEquals("series,product_desc", r.url.parameters["response_groups"])
        assertNull(r.url.parameters["author"])
        assertNull(r.headers[HttpHeaders.Authorization])
        assertEquals("ChapterPlayer", r.headers[HttpHeaders.UserAgent])
    }

    @Test
    fun `the host follows the chosen store`() = runTest {
        store = AudibleStore.UK
        source().find("Test Saga", null)
        assertEquals("api.audible.co.uk", requests.single().url.host)
    }

    @Test
    fun `no products gives an empty list`() = runTest {
        body = "{}"
        assertEquals(emptyList(), source().find("Test Saga", null))
    }

    @Test
    fun `a server error is thrown so the chain can move on`() = runTest {
        status = HttpStatusCode.InternalServerError
        assertFailsWith<Exception> { source().find("Test Saga", null) }
    }
}
