package com.chapterplayer.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chapterplayer.domain.browse.SeriesSlot
import com.chapterplayer.domain.browse.audibleSearchUrl
import com.chapterplayer.ui.theme.AmberGold
import com.chapterplayer.ui.theme.SurfaceElevated
import com.chapterplayer.ui.theme.TextSecondary

/** "Book 3", "Book 2.5" or, for a boxed set, "Books 1 to 3"; empty without a number. */
internal fun numberLabel(slot: SeriesSlot): String {
    val first = slot.sequence ?: return ""
    val last = slot.end
    return if (last != null && last > first) "Books ${numberText(first)} to ${numberText(last)}" else "Book ${numberText(first)}"
}

/** "3" for 3.0 and "2.5" for 2.5. */
internal fun numberText(sequence: Double): String =
    if (sequence == sequence.toLong().toDouble()) sequence.toLong().toString() else sequence.toString()

/**
 * A series page with missing books (the setting is on): the Next in series card when the series is started, then the whole
 * series in order. An owned book opens its page; a missing one opens the Audible search for it.
 */
@Composable
internal fun SeriesWithMissing(page: SeriesPage, author: String?, onBookClick: (String) -> Unit, modifier: Modifier = Modifier) {
    val view = page.view
    val uri = LocalUriHandler.current
    val open = { slot: SeriesSlot -> uri.openUri(audibleSearchUrl(slot.title, author, page.store)) }
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        view.next?.let { next ->
            item(key = "next") { NextCard(next, onClick = { open(next) }) }
        }
        item(key = "heading") {
            Text(
                "The whole series",
                style = MaterialTheme.typography.titleMedium,
                color = AmberGold,
                modifier = Modifier.padding(top = 8.dp).semantics { heading() }
            )
        }
        items(view.slots, key = { slot -> slot.owned?.let { "b-${it.book.serverId}-${it.book.id}" } ?: "m-${slot.sequence}" }) { slot ->
            val owned = slot.owned
            if (owned != null) OwnedRow(slot, onClick = { onBookClick(owned.book.id) }) else MissingRow(slot, onClick = { open(slot) })
        }
    }
}

@Composable
private fun NextCard(slot: SeriesSlot, onClick: () -> Unit) {
    val number = numberLabel(slot)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, AmberGold, RoundedCornerShape(12.dp))
            .background(SurfaceElevated)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Next in series: ${slot.title}, $number. Find on Audible." },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MissingCover()
        Column(Modifier.weight(1f)) {
            Text("Next in series", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Text(slot.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("$number · Find on Audible", style = MaterialTheme.typography.bodySmall, color = AmberGold)
        }
    }
}

@Composable
private fun OwnedRow(slot: SeriesSlot, onClick: () -> Unit) {
    val book = slot.owned!!.book
    val number = numberLabel(slot)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceElevated)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(8.dp)
            .semantics(mergeDescendants = true) { contentDescription = "${book.title}, $number" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CoverArt(book, Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)))
        Column(Modifier.weight(1f)) {
            Text(book.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (number.isNotEmpty()) Text(number, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
    }
}

@Composable
private fun MissingRow(slot: SeriesSlot, onClick: () -> Unit) {
    val number = numberLabel(slot)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(12.dp))
            .dashedBorder(TextSecondary)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(8.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "${slot.title}, $number, not in your library. Find on Audible." + if (slot.isNext) " Next in series." else ""
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MissingCover()
        Column(Modifier.weight(1f)) {
            Text(slot.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "$number · " + if (slot.isNext) "next" else "not in your library",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }
        Text("Find on Audible", style = MaterialTheme.typography.labelMedium, color = AmberGold, textAlign = TextAlign.End)
    }
}

/** A dashed square with a plus: the cover of a book the person does not have. */
@Composable
internal fun MissingCover(modifier: Modifier = Modifier.size(56.dp)) {
    Box(modifier.dashedBorder(TextSecondary, radius = 8), contentAlignment = Alignment.Center) {
        Text("+", style = MaterialTheme.typography.titleLarge, color = TextSecondary)
    }
}

private fun Modifier.dashedBorder(color: Color, radius: Int = 12): Modifier = drawBehind {
    drawRoundRect(
        color = color.copy(alpha = 0.7f),
        style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
        cornerRadius = CornerRadius(radius.dp.toPx())
    )
}
