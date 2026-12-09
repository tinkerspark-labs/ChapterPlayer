package com.chapterplayer.ui.recap

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import coil3.compose.LocalPlatformContext
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import com.chapterplayer.domain.stats.RecapCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.withFrameNanos

/** The picture's size in pixels. */
internal const val PICTURE_WIDTH = 1080
internal const val PICTURE_HEIGHT = 1920
private const val COVER_WAIT_MS = 3_000L

/** The file name of a shared card: no title, no book id, no server (never put book data here). */
fun recapFileName(year: Int, page: Int): String = "chapterplayer-recap-$year-$page.png"

internal class Pending(val card: RecapCard, val covers: Map<String, String?>)

/** Draws one card at [PICTURE_WIDTH] x [PICTURE_HEIGHT] out of sight and returns it as a bitmap. Use with [RecapCaptureHost]. */
@Stable
class RecapCapture internal constructor(internal val layer: GraphicsLayer, private val preload: suspend (String) -> Unit) {
    private var pending by mutableStateOf<Pending?>(null)

    internal val current: Pending? get() = pending

    /** The covers are fetched first (at most 3 seconds each; a book without its cover is drawn as a spine). */
    suspend fun capture(card: RecapCard, covers: Map<String, String?>): ImageBitmap {
        coroutineScope {
            covers.values.filterNotNull().distinct().map { url ->
                async { withTimeoutOrNull(COVER_WAIT_MS) { runCatching { preload(url) }.onFailure { if (it is CancellationException) throw it } } }
            }.awaitAll()
        }
        try {
            pending = Pending(card, covers)
            repeat(FRAMES_TO_SETTLE) { withFrameNanos { } }
            return layer.toImageBitmap()
        } finally {
            pending = null
        }
    }

    private companion object {
        const val FRAMES_TO_SETTLE = 4
    }
}

@Composable
fun rememberRecapCapture(): RecapCapture {
    val layer = rememberGraphicsLayer()
    val context = LocalPlatformContext.current
    return remember(layer, context) {
        RecapCapture(layer) { url -> SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url).build()) }
    }
}

/** Place once in the screen: it composes the card being captured in a zero-size box, so nothing shows. */
@Composable
fun RecapCaptureHost(capture: RecapCapture) {
    val pending = capture.current ?: return
    val density = LocalDensity.current
    Box(Modifier.size(0.dp)) {
        Box(
            Modifier
                .requiredSize(with(density) { PICTURE_WIDTH.toDp() }, with(density) { PICTURE_HEIGHT.toDp() })
                .drawWithContent { capture.layer.record { this@drawWithContent.drawContent() } },
        ) {
            RecapCardView(pending.card, pending.covers, Modifier.fillMaxSize())
        }
    }
}
