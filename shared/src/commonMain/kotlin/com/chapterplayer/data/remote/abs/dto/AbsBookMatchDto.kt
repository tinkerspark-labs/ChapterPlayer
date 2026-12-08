package com.chapterplayer.data.remote.abs.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One result of GET /api/search/books (the server asks its metadata provider): a book and the series it belongs to. */
@Serializable
data class AbsBookMatchDto(
    @SerialName("title") val title: String? = null,
    @SerialName("series") val series: List<AbsMatchSeriesDto>? = null,
)

@Serializable
data class AbsMatchSeriesDto(
    @SerialName("series") val series: String? = null,
    @SerialName("sequence") val sequence: String? = null,
)
