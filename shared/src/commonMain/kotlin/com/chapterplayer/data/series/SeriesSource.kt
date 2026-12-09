package com.chapterplayer.data.series

import com.chapterplayer.domain.browse.KnownBook

/** One place that can name the numbered books of a series (see [SeriesCatalogLookup]). It throws when it cannot be reached. */
fun interface SeriesSource {
    suspend fun find(seriesName: String, author: String?): List<KnownBook>
}
