package com.chapterplayer.ui.components

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap

/** Hands a picture to the system share sheet so the person picks where it goes (the yearly recap's cards). */
fun interface ImageSharer {
    /** [fileName] carries no book data; [image] is shared as a PNG and is not kept after the share. */
    fun share(title: String, fileName: String, image: ImageBitmap)
}

/** The platform's sharer, or null where none is provided (the recap then shows no Share button). */
val LocalImageSharer = staticCompositionLocalOf<ImageSharer?> { null }
