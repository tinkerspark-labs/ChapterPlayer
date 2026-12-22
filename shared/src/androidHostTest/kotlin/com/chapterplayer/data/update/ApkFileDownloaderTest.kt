package com.chapterplayer.data.update

import com.chapterplayer.domain.update.ApkAsset
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ApkFileDownloaderTest {
    private val dir: File = Files.createTempDirectory("apk-test").toFile()
    private val target = File(dir, "ChapterPlayer-0.5.21.apk")
    private val bytes = ByteArray(150_000) { (it % 251).toByte() }
    private val asset = ApkAsset("a.apk", "https://api.github.com/repos/x/y/releases/assets/1", bytes.size.toLong())
    private val requests = mutableListOf<HttpRequestData>()

    private fun stalling(stallMs: Long, handler: suspend () -> Unit): ApkFileDownloader {
        val engine = MockEngine { handler(); respond(bytes, HttpStatusCode.OK) }
        return ApkFileDownloader(HttpClient(engine) { followRedirects = false; expectSuccess = false }, stallMs)
    }

    private fun downloader(answer: (Int, HttpRequestData) -> Pair<HttpStatusCode, Map<String, String>> ): ApkFileDownloader {
        var n = 0
        val engine = MockEngine { r ->
            requests += r
            val (status, headers) = answer(n++, r)
            val body = if (status == HttpStatusCode.OK) bytes else ByteArray(0)
            respond(body, status, headersOf(*headers.map { (k, v) -> k to listOf(v) }.toTypedArray()))
        }
        return ApkFileDownloader(HttpClient(engine) { followRedirects = false; expectSuccess = false })
    }

    private val redirectThenFile = { n: Int, _: HttpRequestData ->
        if (n == 0) HttpStatusCode.Found to mapOf(HttpHeaders.Location to "https://storage.example/file") else HttpStatusCode.OK to emptyMap()
    }

    @Test
    fun `the file is followed through the redirect written and renamed with progress`() = runTest {
        val progress = mutableListOf<Long>()
        downloader(redirectThenFile).download(asset, target) { done, total -> progress += done; assertEquals(bytes.size.toLong(), total) }
        assertContentEquals(bytes, target.readBytes())
        assertFalse(File(target.path + ".part").exists())
        assertEquals(bytes.size.toLong(), progress.last())
        assertEquals("application/octet-stream", requests.first().headers[HttpHeaders.Accept])
        assertEquals(listOf("api.github.com", "storage.example"), requests.map { it.url.host })
    }

    @Test
    fun `a body shorter than the listed size is never kept`() = runTest {
        val short = asset.copy(size = bytes.size + 10L)
        val error = assertFailsWith<UpdateFailure> { downloader(redirectThenFile).download(short, target) { _, _ -> } }
        assertEquals("The download was cut short. Try again.", error.message)
        assertFalse(target.exists())
        assertFalse(File(target.path + ".part").exists())
    }

    @Test
    fun `a redirect to plain http or a loop is refused`() = runTest {
        assertFailsWith<UpdateFailure> {
            downloader { _, _ -> HttpStatusCode.Found to mapOf(HttpHeaders.Location to "http://storage.example/file") }.download(asset, target) { _, _ -> }
        }
        assertFailsWith<UpdateFailure> {
            downloader { _, _ -> HttpStatusCode.Found to mapOf(HttpHeaders.Location to "https://storage.example/again") }.download(asset, target) { _, _ -> }
        }
        assertFalse(target.exists())
    }

    @Test
    fun `a missing file or a rate limit says so`() = runTest {
        assertTrue(assertFailsWith<UpdateFailure> { downloader { _, _ -> HttpStatusCode.NotFound to emptyMap() }.download(asset, target) { _, _ -> } }.message!!.contains("no longer"))
        assertTrue(assertFailsWith<UpdateFailure> { downloader { _, _ -> HttpStatusCode.Forbidden to emptyMap() }.download(asset, target) { _, _ -> } }.message!!.contains("limiting"))
    }

    @Test
    fun `a server that never answers is given up on`() = runTest {
        val error = assertFailsWith<UpdateFailure> { stalling(200) { kotlinx.coroutines.delay(60_000) }.download(asset, target) { _, _ -> } }
        assertTrue(error.message!!.contains("stopped"))
        assertFalse(target.exists())
    }

    @Test
    fun `a body that stops arriving is given up on`() = runTest {
        val channel = io.ktor.utils.io.ByteChannel()
        channel.writeFully(bytes, 0, 1000)
        val engine = MockEngine { respond(channel, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, bytes.size.toString())) }
        val d = ApkFileDownloader(HttpClient(engine) { followRedirects = false; expectSuccess = false }, 200)
        val error = assertFailsWith<UpdateFailure> { d.download(asset, target) { _, _ -> } }
        assertTrue(error.message!!.contains("stopped"))
        assertFalse(target.exists())
        assertFalse(File(target.path + ".part").exists())
    }

    @Test
    fun `a body longer than the listed size is cut off`() = runTest {
        val small = asset.copy(size = 1000)
        val error = assertFailsWith<UpdateFailure> { downloader(redirectThenFile).download(small, target) { _, _ -> } }
        assertTrue(error.message!!.contains("cut short") || error.message!!.contains("did not match"))
        assertFalse(target.exists())
    }

    @Test
    fun `a leftover part file is replaced`() = runTest {
        File(target.path + ".part").writeBytes(byteArrayOf(1, 2, 3))
        downloader(redirectThenFile).download(asset, target) { _, _ -> }
        assertContentEquals(bytes, target.readBytes())
    }
}
