package com.chapterplayer.data.update

import com.chapterplayer.domain.update.ApkAsset
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

private const val MAX_REDIRECTS = 4
private const val CHUNK = 64 * 1024
private const val STALL_MS = 30_000L
private const val OK = 200
private const val FIRST_REDIRECT = 301
private const val LAST_REDIRECT = 308

/**
 * Fetches a release's APK from GitHub's asset API: the API answers with a redirect to short-lived storage, followed here by hand
 * (https only, a few hops) because the client follows none. The request is anonymous. The file is written to `<target>.part` and
 * renamed only when its length is exactly the size the release lists, so a partial file is never taken for an update.
 */
internal class ApkFileDownloader(private val client: HttpClient, private val stallMs: Long = STALL_MS) {

    suspend fun download(apk: ApkAsset, target: File, onProgress: (done: Long, total: Long) -> Unit) = withContext(Dispatchers.IO) {
        val part = File(target.path + ".part")
        part.delete()
        try {
            var url = apk.apiUrl
            var hop = 0
            while (true) {
                val next = guarded { started ->
                    client.prepareGet(url) {
                        header(HttpHeaders.Accept, "application/octet-stream")
                        header(HttpHeaders.UserAgent, "ChapterPlayer")
                    }.execute { response ->
                        started.complete(Unit)
                        read(response, part, apk.size, onProgress)
                    }
                }
                if (next == null) break
                if (++hop > MAX_REDIRECTS) throw UpdateFailure(FAILED)
                url = next
            }
            if (part.length() != apk.size) throw UpdateFailure(CUT_SHORT)
            target.delete()
            if (!part.renameTo(target)) throw UpdateFailure(FAILED)
        } finally {
            part.delete()
        }
    }

    /** Runs [request], giving up when no answer starts within the stall time (the client itself waits for ever). */
    private suspend fun guarded(request: suspend (CompletableDeferred<Unit>) -> String?): String? = coroutineScope {
        val started = CompletableDeferred<Unit>()
        val job = async { request(started) }
        if (withTimeoutOrNull(stallMs) { started.await() } == null) {
            job.cancel()
            throw UpdateFailure(STOPPED)
        }
        job.await()
    }

    /** The next address to ask when this answer is a redirect, or null once the body has been written. */
    private suspend fun read(response: HttpResponse, part: File, total: Long, onProgress: (Long, Long) -> Unit): String? {
        val status = response.status.value
        when {
            status == OK -> {
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(CHUNK)
                var done = 0L
                part.outputStream().use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = withTimeoutOrNull(stallMs) { channel.readAvailable(buffer, 0, buffer.size) } ?: throw UpdateFailure(STOPPED)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        done += read
                        // More than the release lists is not this file: stop before it fills the phone.
                        if (done > total) throw UpdateFailure(CUT_SHORT)
                        onProgress(done, total)
                    }
                }
                return null
            }
            status in FIRST_REDIRECT..LAST_REDIRECT ->
                return response.headers[HttpHeaders.Location]?.takeIf { it.startsWith("https://") } ?: throw UpdateFailure(FAILED)
            status == HTTP_FORBIDDEN || status == HTTP_TOO_MANY -> throw UpdateFailure("GitHub is limiting requests right now. Try again in a while.")
            status == HTTP_NOT_FOUND -> throw UpdateFailure("That release file is no longer on GitHub.")
            else -> throw UpdateFailure(FAILED)
        }
    }

    private companion object {
        const val FAILED = "The download failed. Check your connection and try again."
        const val STOPPED = "The download stopped arriving. Check your connection and try again."
        const val CUT_SHORT = "The download was cut short. Try again."
        const val HTTP_FORBIDDEN = 403
        const val HTTP_TOO_MANY = 429
        const val HTTP_NOT_FOUND = 404
    }
}
