package com.chapterplayer.data.update

import com.chapterplayer.domain.update.AvailableUpdate
import com.chapterplayer.domain.update.ReleaseAsset
import com.chapterplayer.domain.update.updateFrom
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val LATEST_RELEASE_API = "https://api.github.com/repos/tinkerspark-labs/ChapterPlayer/releases/latest"

/** Asks where the newest release is. Throws when it cannot be read; null means the installed app is the newest. */
fun interface UpdateChecker {
    suspend fun latest(installed: String): AvailableUpdate?
}

/**
 * One anonymous GET to the public repository's latest release. The request carries no version, no id and no token: GitHub
 * sees an address and the name "ChapterPlayer", nothing else.
 */
class GithubUpdateChecker(private val client: HttpClient) : UpdateChecker {
    override suspend fun latest(installed: String): AvailableUpdate? {
        val release: ReleaseDto = client.get(LATEST_RELEASE_API) {
            header(HttpHeaders.UserAgent, "ChapterPlayer")
            header(HttpHeaders.Accept, "application/vnd.github+json")
        }.body()
        return updateFrom(release.tag, release.body.orEmpty(), release.assets.mapNotNull { it.asset() }, installed)
    }
}

@Serializable
internal data class ReleaseDto(
    @SerialName("tag_name") val tag: String = "",
    @SerialName("body") val body: String? = null,
    @SerialName("assets") val assets: List<AssetDto> = emptyList(),
)

@Serializable
internal data class AssetDto(
    @SerialName("name") val name: String = "",
    @SerialName("size") val size: Long = 0,
    @SerialName("url") val apiUrl: String? = null,
    @SerialName("browser_download_url") val url: String? = null,
) {
    fun asset() = url?.let { ReleaseAsset(name, it, apiUrl.orEmpty(), size) }
}
