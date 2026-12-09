package com.chapterplayer.domain.browse

private const val NAME_TAG = "Series: "
private const val POSITION_TAG = "Series Position: "
private const val END_TAG = "Series Position End: "
private const val MAX_NAME = 200

/**
 * The series of a Jellyfin book from the tags the Dust Jacket plugin writes ("Series: <name>", "Series Position: 3.5", and for
 * a box set "Series Position End: 3"). Null when there is no name, or when the tags name two different series (Jellyfin only
 * adds tags, so a changed series leaves a stale one until the plugin's next scan). The name is taken as written (a "#" or a
 * comma stays); the position is kept as written, or "first-last" for a box set (see [boxedRange]). Tags are untrusted text.
 */
fun jellyfinSeries(tags: List<String>): ParsedSeries? {
    fun values(prefix: String) = tags.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix).trim() }
    val names = values(NAME_TAG).filter { it.isNotEmpty() }
    val name = names.firstOrNull()?.take(MAX_NAME) ?: return null
    if (names.any { !it.equals(names.first(), ignoreCase = true) }) return null
    val position = values(POSITION_TAG).firstOrNull()?.takeIf { p -> p.toDoubleOrNull()?.isFinite() == true }
    val first = position?.toIntOrNull()
    val end = values(END_TAG).firstOrNull()?.toIntOrNull()
    val isBox = first != null && end != null && end - first in 1..MAX_BOX
    val sequence = if (isBox) "$first-$end" else position
    return ParsedSeries(name, sequence)
}
