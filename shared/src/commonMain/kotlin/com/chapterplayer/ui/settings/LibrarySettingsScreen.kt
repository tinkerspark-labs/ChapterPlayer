package com.chapterplayer.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.chapterplayer.data.series.SeriesCatalogRepository
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.domain.browse.AudibleStore
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** What the Library page's switch says, shown on the page and as the hub row's summary. */
internal const val MISSING_BOOKS_DESCRIPTION =
    "On a series page, shows the books of the series you do not have yet, with a link to search for them in Audible. " +
        "Your Audiobookshelf server looks the series up with its own metadata provider, so the series name and author " +
        "go to your server and from there to that provider. If that finds nothing, or there is no Audiobookshelf server, " +
        "the series name alone goes to Audible's public catalogue, with no sign-in. Nothing else is sent. " +
        "Turning this off deletes the saved lists."

/** Settings, Library: the missing-books switch (off by default). */
@Composable
fun LibrarySettingsScreen(
    onBack: () -> Unit,
    settings: AppSettings = koinInject(),
    catalog: SeriesCatalogRepository = koinInject(),
) {
    val on by settings.missingBooksLookup.collectAsState(initial = false)
    val store by settings.audibleStore.collectAsState(initial = AudibleStore.US)
    val scope = rememberCoroutineScope()
    SettingsPage(title = "Library", onBack = onBack) {
        SwitchCard(
            title = "Look for missing books in a series",
            description = MISSING_BOOKS_DESCRIPTION,
            checked = on,
            onChange = { enabled ->
                scope.launch {
                    settings.setMissingBooksLookup(enabled)
                    if (!enabled) catalog.clear()
                }
            }
        )
        ChoiceRowCard(
            title = "Audible store",
            choices = AudibleStore.entries.map { ChoiceLine(it, it.label) },
            selected = store,
            onSelect = { chosen ->
                scope.launch {
                    settings.setAudibleStore(chosen)
                    catalog.clear() // the lists belong to the store they were asked in
                }
            },
            modifier = Modifier.padding(top = 12.dp),
            supporting = "The country store the series are looked up in and the search links open.",
        )
    }
}
