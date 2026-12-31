package com.chapterplayer.data.remote.abs.dto

import kotlinx.serialization.Serializable

// No defaults here: an answer without the list must fail (never read as "no series"), and every field is always sent.

@Serializable
data class AbsSeriesDto(val name: String, val sequence: String?)

@Serializable
data class AbsSeriesList(val series: List<AbsSeriesDto>)

@Serializable
data class AbsItemSeriesMedia(val metadata: AbsSeriesList)

@Serializable
data class AbsItemSeriesDto(val media: AbsItemSeriesMedia)

@Serializable
data class AbsSeriesPatch(val metadata: AbsSeriesList)
