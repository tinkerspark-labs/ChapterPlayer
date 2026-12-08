package com.chapterplayer.domain.browse

private const val SAFE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.~"
private const val HEX = "0123456789ABCDEF"

/** The Audible search for a book in [store] (the Audible app opens it on Android when it is installed, else the browser). Only the title and author are put in it. */
fun audibleSearchUrl(title: String, author: String?, store: AudibleStore = AudibleStore.US): String {
    val words = listOfNotNull(title.trim().takeIf { it.isNotEmpty() }, author?.trim()?.takeIf { it.isNotEmpty() }).joinToString(" ")
    val query = buildString {
        for (b in words.encodeToByteArray()) {
            val c = (b.toInt() and 0xFF)
            when {
                c.toChar() in SAFE && c < 0x80 -> append(c.toChar())
                c == ' '.code -> append('+')
                else -> append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
            }
        }
    }
    return "https://${store.host}/search?keywords=$query"
}
