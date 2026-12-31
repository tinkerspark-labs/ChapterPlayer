package com.chapterplayer.data.update

import com.chapterplayer.data.remote.ApiJson
import com.chapterplayer.data.remote.HttpStatusException
import com.chapterplayer.domain.update.AvailableUpdate
import com.chapterplayer.domain.update.LATEST_JSON_URL
import com.chapterplayer.domain.update.updateFrom
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable

/** Asks what the newest release is. Throws when it cannot be read; null means there is nothing newer to offer. */
fun interface UpdateChecker {
    suspend fun latest(installed: String): AvailableUpdate?
}

/**
 * One anonymous GET of the public repository's latest.json. The request carries no version, no id and no token: GitHub
 * sees an address and the name "ChapterPlayer", nothing else.
 */
class GithubUpdateChecker(private val client: HttpClient) : UpdateChecker {
    override suspend fun latest(installed: String): AvailableUpdate? {
        val text = try {
            client.get(LATEST_JSON_URL) { header(HttpHeaders.UserAgent, "ChapterPlayer") }.bodyAsText()
        } catch (e: HttpStatusException) {
            // A release without the file (0.5.22 and older) is nothing to offer, not a failure.
            if (e.status == HttpStatusCode.NotFound) return null
            throw e
        }
        // Decoded by hand: GitHub serves the file as application/octet-stream, which the client's JSON plugin ignores.
        val latest = ApiJson.decodeFromString<LatestDto>(text)
        return updateFrom(latest.version, latest.notes, latest.apkUrl, latest.size, installed)
    }
}

@Serializable
internal data class LatestDto(val version: String = "", val notes: String = "", val apkUrl: String = "", val size: Long = 0)
