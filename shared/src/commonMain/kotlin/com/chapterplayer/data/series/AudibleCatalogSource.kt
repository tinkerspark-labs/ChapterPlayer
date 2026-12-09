package com.chapterplayer.data.series

import com.chapterplayer.domain.browse.AudibleStore
import com.chapterplayer.domain.browse.BookMatch
import com.chapterplayer.domain.browse.KnownBook
import com.chapterplayer.domain.browse.knownBooksOf
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.http.HttpHeaders
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Audible's public catalogue: an anonymous read-only GET, no sign-in, no library, no download. Only the series name goes out
 * (not the author: Audible spells names its own way). The store follows the person's choice.
 */
class AudibleCatalogSource(private val client: HttpClient, private val store: suspend () -> AudibleStore) : SeriesSource {
    override suspend fun find(seriesName: String, author: String?): List<KnownBook> {
        val answer: AudibleCatalogDto = client.get("https://${store().catalogHost}/1.0/catalog/products") {
            header(HttpHeaders.UserAgent, "ChapterPlayer")
            parameter("title", seriesName)
            parameter("num_results", "50")
            parameter("response_groups", "series,product_desc")
        }.body()
        return knownBooksOf(seriesName, answer.products.mapNotNull { p ->
            p.title?.let { BookMatch(it, p.series.mapNotNull { s -> s.title?.let { n -> n to s.sequence } }) }
        })
    }
}

@Serializable
internal data class AudibleCatalogDto(@SerialName("products") val products: List<AudibleProductDto> = emptyList())

@Serializable
internal data class AudibleProductDto(
    @SerialName("title") val title: String? = null,
    @SerialName("series") val series: List<AudibleSeriesDto> = emptyList(),
)

@Serializable
internal data class AudibleSeriesDto(
    @SerialName("title") val title: String? = null,
    @SerialName("sequence") val sequence: String? = null,
)
