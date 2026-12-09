package com.chapterplayer.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chapterplayer.domain.browse.AudibleStore
import com.chapterplayer.domain.browse.NextToGet
import com.chapterplayer.domain.browse.audibleSearchUrl
import com.chapterplayer.ui.components.bookPress
import com.chapterplayer.ui.library.MissingCover
import com.chapterplayer.ui.library.numberLabel
import com.chapterplayer.ui.theme.AmberGold
import com.chapterplayer.ui.theme.TextSecondary

/** Home's "Next in your series": a book to get for each started series, each opening its Audible search. */
@Composable
internal fun NextToGetShelf(items: List<NextToGet>, store: AudibleStore, onHide: (String) -> Unit) {
    val uri = LocalUriHandler.current
    Text(
        text = "Next in your series",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() }
    )
    Spacer(Modifier.height(12.dp))
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(items, key = { it.key }) { item ->
            val number = numberLabel(item.slot)
            var menu by remember { mutableStateOf(false) }
            Column(
                Modifier
                    .width(150.dp)
                    .bookPress(onClick = { uri.openUri(audibleSearchUrl(item.slot.title, item.author, store)) }, onLongClick = { menu = true }, onClickLabel = "Find on Audible")
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${item.slot.title}, $number, ${item.seriesTitle}. Not in your library. Find on Audible."
                    }
            ) {
                MissingCover(Modifier.fillMaxWidth().aspectRatio(1f))
                Text(
                    item.slot.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp)
                )
                Text(
                    "${item.seriesTitle} · $number",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text("Find on Audible", style = MaterialTheme.typography.labelMedium, color = AmberGold)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Hide from Next in your series") }, onClick = { menu = false; onHide(item.key) })
                }
            }
        }
    }
}
