package com.chapterplayer.ui.recap

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chapterplayer.domain.stats.RecapCard
import com.chapterplayer.ui.components.EmptyState
import com.chapterplayer.ui.components.LocalImageSharer
import com.chapterplayer.ui.theme.AmberGold
import com.chapterplayer.ui.theme.BackgroundDeep
import com.chapterplayer.ui.theme.TextPrimary
import com.chapterplayer.ui.theme.TextSecondary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** One year's recap: swipeable cards, page dots and the Hide titles switch. */
@Composable
fun RecapScreen(
    year: Int,
    onBack: () -> Unit,
    viewModel: RecapViewModel = koinViewModel(key = "recap$year") { parametersOf(year) },
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sharer = LocalImageSharer.current
    val capture = rememberRecapCapture()
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    RecapContent(
        state, onBack, viewModel::onHideTitles,
        onShare = sharer?.takeUnless { sharing }?.let { send ->
            { page ->
                val card = state.cards.getOrNull(page)
                if (card != null) scope.launch {
                    sharing = true
                    try {
                        val picture = capture.capture(card, state.covers)
                        // A picture that did not draw is empty: share nothing rather than a blank file.
                        if (picture.width > 0 && picture.height > 0) send.share("Your ${state.year} recap", recapFileName(state.year, page + 1), picture)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // No picture, no share; the card on screen is unchanged.
                    } finally {
                        sharing = false
                    }
                }
            }
        },
    )
    RecapCaptureHost(capture)
}

/** The screen without its view model (a screenshot test draws it). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecapContent(state: RecapUiState, onBack: () -> Unit, onHideTitles: (Boolean) -> Unit, onShare: ((Int) -> Unit)? = null) {
    Scaffold(
        containerColor = BackgroundDeep,
        topBar = {
            TopAppBar(
                title = { Text("Your ${state.year} recap", style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextSecondary) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BackgroundDeep),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = AmberGold) }
                state.cards.isEmpty() -> EmptyState(Icons.Default.AutoStories, "No recap for ${state.year}: it needs an hour of listening.")
                else -> Cards(state, onHideTitles, onShare)
            }
        }
    }
}

@Composable
private fun ColumnScope.Cards(state: RecapUiState, onHideTitles: (Boolean) -> Unit, onShare: ((Int) -> Unit)?) {
    val pager = rememberPagerState { state.cards.size }
    HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), pageSpacing = 12.dp, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp)) { page ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            RecapCardView(
                state.cards[page],
                state.covers,
                Modifier.aspectRatio(CARD_RATIO).clip(RoundedCornerShape(20.dp)).semantics { contentDescription = describe(state.cards[page]) },
            )
        }
    }
    Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(state.cards.size) { i ->
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (i == pager.currentPage) AmberGold else TextSecondary.copy(alpha = 0.4f)))
        }
    }
    if (onShare != null) {
        Button(onClick = { onShare(pager.currentPage) }, colors = ButtonDefaults.buttonColors(containerColor = AmberGold)) {
            Icon(Icons.Default.Share, contentDescription = null)
            Text("  Share this card")
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Hide titles and covers", color = TextPrimary, style = MaterialTheme.typography.bodyLarge)
        Switch(
            checked = state.hideTitles,
            onCheckedChange = onHideTitles,
            colors = SwitchDefaults.colors(checkedTrackColor = AmberGold),
        )
    }
}

/** The picture's shape: 1080 x 1920. */
internal const val CARD_RATIO = 1080f / 1920f

/** What a screen reader says for a card (titles only when they are shown). */
private fun describe(card: RecapCard): String = when (card) {
    is RecapCard.Hours -> "${card.headline} ${card.caption}. ${card.detail}"
    is RecapCard.Shelf -> "${card.headline} ${card.caption}"
    is RecapCard.TopBook -> listOfNotNull(card.title ?: "Your top book", card.author, card.caption).joinToString(". ")
    is RecapCard.Streak -> "${card.headline} ${card.caption}"
    is RecapCard.SeriesDone -> "${card.headline} ${card.caption}"
    is RecapCard.Personal -> "${card.label}. ${card.caption}"
    is RecapCard.Thanks -> card.caption
}
