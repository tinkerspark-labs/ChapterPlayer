package com.chapterplayer.ui.recap

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.chapterplayer.domain.stats.RecapCard

private const val SHELF_COLUMNS = 3

/**
 * One recap card, filling its size. Look A (a big warm number on a gradient) for every card but the shelf, look B (the
 * person's own covers on a warm page) for the shelf. Sizes follow the card's width, so the on-screen card and the
 * shared 1080 x 1920 picture look alike; they ignore the font scale on purpose.
 * [covers] holds the cover URL of each book by id; a book without one (or with titles hidden) is drawn as a spine.
 */
@Composable
fun RecapCardView(card: RecapCard, covers: Map<String, String?>, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val unit = maxWidth / 100f
        when (card) {
            is RecapCard.Shelf -> ShelfCard(card, covers, unit)
            else -> GradientCard(card, covers, unit)
        }
    }
}

@Composable
private fun sp(size: Dp): TextUnit = with(LocalDensity.current) { size.toSp() }

@Composable
private fun GradientCard(card: RecapCard, covers: Map<String, String?>, u: Dp) {
    Column(
        Modifier.fillMaxSize().drawBehind {
            drawRect(
                Brush.linearGradient(
                    listOf(RecapColors.GradientStart, RecapColors.GradientMid, RecapColors.GradientEnd),
                    start = Offset(size.width * 0.35f, 0f),
                    end = Offset(size.width * 0.65f, size.height),
                ),
            )
        }.padding(u * 8),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Tag("Your ${card.year} in audiobooks", Color.White.copy(alpha = 0.85f), u)
        Spacer(Modifier.height(u * 6))
        when (card) {
            is RecapCard.Hours -> {
                Big(card.headline, u * 34, Color.White)
                Words(card.caption, u * 7, Color.White, FontWeight.SemiBold)
                if (card.detail.isNotEmpty()) Words(card.detail, u * 4.5f, Color.White.copy(alpha = 0.9f), top = u * 5)
            }
            is RecapCard.Streak -> {
                Big(card.headline, u * 22, Color.White)
                Words(card.caption, u * 6, Color.White, FontWeight.SemiBold)
            }
            is RecapCard.SeriesDone -> {
                Big(card.headline, u * 34, Color.White)
                Words(card.caption, u * 7, Color.White, FontWeight.SemiBold)
            }
            is RecapCard.Personal -> {
                Words(card.label, u * 12, Color.White, FontWeight.ExtraBold)
                Words(card.caption, u * 5, Color.White.copy(alpha = 0.9f), top = u * 6)
            }
            is RecapCard.TopBook -> {
                Cover(card.bookId, card.title, covers[card.bookId], Modifier.width(u * 46), u)
                Words(card.title ?: "Your top book", u * 7, Color.White, FontWeight.ExtraBold, top = u * 6, maxLines = 4)
                card.author?.let { Words(it, u * 4.5f, Color.White.copy(alpha = 0.9f), top = u * 2) }
                Words(card.caption, u * 4.5f, Color.White, top = u * 5)
            }
            is RecapCard.Thanks -> Words(card.caption, u * 9, Color.White, FontWeight.ExtraBold)
            is RecapCard.Shelf -> Unit
        }
    }
}

@Composable
private fun ShelfCard(card: RecapCard.Shelf, covers: Map<String, String?>, u: Dp) {
    Column(
        Modifier.fillMaxSize().background(RecapColors.ShelfBackground).padding(u * 8),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Tag("Your ${card.year} shelf", RecapColors.ShelfTag, u)
        Spacer(Modifier.height(u * 3))
        Big(card.headline, u * 17, RecapColors.ShelfText)
        Words(card.caption, u * 6, RecapColors.ShelfTag, FontWeight.SemiBold)
        Spacer(Modifier.height(u * 6))
        Column(verticalArrangement = Arrangement.spacedBy(u * 3)) {
            for (row in card.books.chunked(SHELF_COLUMNS)) {
                Row(horizontalArrangement = Arrangement.spacedBy(u * 3)) {
                    for (book in row) Cover(book.bookId, book.title, covers[book.bookId], Modifier.width(u * 26), u)
                }
            }
        }
    }
}

/** A cover, or a coloured spine (with the title's first letter when the title is shown) when there is no cover. */
@Composable
private fun Cover(bookId: String, title: String?, url: String?, modifier: Modifier, u: Dp) {
    Box(
        modifier.aspectRatio(1f).clip(RoundedCornerShape(u * 1.5f)).background(RecapColors.spine(bookId)),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else if (title != null) {
            Text(title.take(1).uppercase(), color = Color.White, fontSize = sp(u * 10), fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
private fun Tag(text: String, color: Color, u: Dp) =
    Text(text.uppercase(), color = color, fontSize = sp(u * 3.2f), fontWeight = FontWeight.SemiBold, letterSpacing = sp(u * 0.4f))

@Composable
private fun Big(text: String, size: Dp, color: Color) = Text(
    text,
    color = color,
    style = TextStyle(fontSize = sp(size), fontWeight = FontWeight.Black, lineHeight = sp(size * 1.05f)),
    textAlign = TextAlign.Center,
    maxLines = 1,
)

@Composable
private fun Words(
    text: String,
    size: Dp,
    color: Color,
    weight: FontWeight = FontWeight.Normal,
    top: Dp = 0.dp,
    maxLines: Int = 6,
) = Text(
    text,
    color = color,
    fontSize = sp(size),
    fontWeight = weight,
    textAlign = TextAlign.Center,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.padding(top = top).fillMaxWidth(),
)
