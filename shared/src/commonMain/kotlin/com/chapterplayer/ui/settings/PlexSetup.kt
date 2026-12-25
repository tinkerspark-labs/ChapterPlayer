package com.chapterplayer.ui.settings

import app.tinkerspark.accessgate.originOf
import com.chapterplayer.domain.plex.ProblemKind
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.remote.plex.PlexTvApiService
import com.chapterplayer.data.remote.plex.PLEX_PRODUCT
import com.chapterplayer.data.remote.plex.PLEX_VERSION
import com.chapterplayer.data.remote.plex.dto.connectionCandidates
import com.chapterplayer.data.sync.PlexConnectionManager
import com.chapterplayer.data.sync.PlexConnectionProbe
import com.chapterplayer.domain.plex.ConnectionPick
import com.chapterplayer.domain.plex.PlexCandidate
import com.chapterplayer.domain.plex.PlexConnectionKind
import com.chapterplayer.domain.plex.connectionNote
import com.chapterplayer.domain.plex.pickConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val POLL_INTERVAL_MS = 2_000L
private const val POLL_MAX_ATTEMPTS = 150   // ~5 minutes

/**
 * Sign in with Plex: the pin, the poll for the token, the server list, the pick and its connections. Split out of
 * [ServerSetupViewModel] (review R13), beside [AbsSetupHandler] and [JellyfinSetupHandler].
 */
internal class PlexSetupHandler(
    private val scope: CoroutineScope,
    private val plexTvApiService: PlexTvApiService,
    private val plexConnections: PlexConnectionManager?,
    private val plexProbe: PlexConnectionProbe?,
    private val work: CoroutineDispatcher,
    private val uiState: MutableStateFlow<ServerSetupUiState>,
    private val access: AccessTokenHandler,
) {
    private var pollingJob: Job? = null

    // ── Plex OAuth flow ───────────────────────────────────────────────────────

    /**
     * Step 1: Create a pin on plex.tv and expose the pin code so the UI can
     * open the auth URL in the user's browser.
     */
    fun startOAuth() {
        scope.launch {
            val clientId = uiState.value.plexClientId
            try {
                val pin = plexTvApiService.createPin(
                    product = PLEX_PRODUCT,
                    version = PLEX_VERSION,
                    clientId = clientId
                )
                uiState.value = uiState.value.copy(
                    plexOAuthStep = PlexOAuthStep.AWAITING_AUTH,
                    plexPinId = pin.id,
                    plexPinCode = pin.code,
                    plexOAuthError = null
                )
                startPolling(pin.id, clientId)
            } catch (e: Exception) {
                uiState.value = uiState.value.copy(
                    plexOAuthError = "Couldn't reach plex.tv — check your internet connection."
                )
            }
        }
    }

    /**
     * Step 2: Poll plex.tv every 2s until the user completes sign-in and
     * authToken appears, then move to server discovery.
     */
    private fun startPolling(pinId: Long, clientId: String) {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            repeat(POLL_MAX_ATTEMPTS) {
                delay(POLL_INTERVAL_MS)
                try {
                    val pin = plexTvApiService.checkPin(
                        pinId = pinId,
                        product = PLEX_PRODUCT,
                        version = PLEX_VERSION,
                        clientId = clientId
                    )
                    if (pin.authToken != null) {
                        fetchPlexServers(pin.authToken, clientId)
                        return@launch
                    }
                } catch (_: Exception) {
                    // Transient errors are fine — keep polling
                }
            }
            // Timeout
            uiState.value = uiState.value.copy(
                plexOAuthStep = PlexOAuthStep.IDLE,
                plexPinCode = null,
                plexPinId = null,
                plexOAuthError = "Sign-in timed out. Please try again."
            )
        }
    }

    /**
     * Step 3: Once we have a token, fetch the user's Plex servers so they
     * can pick which one to connect ChapterPlayer to.
     */
    private suspend fun fetchPlexServers(token: String, clientId: String) {
        try {
            val resources = withContext(work) {
                plexTvApiService.getResources(
                    token = token,
                    product = PLEX_PRODUCT,
                    version = PLEX_VERSION,
                    clientId = clientId
                )
            }
            val servers = resources
                .filter { it.provides.contains("server") }
                .mapNotNull { resource ->
                    // Local first, then remote, then relay (see rankPlexConnections); tried when the server is picked.
                    val candidates = resource.connectionCandidates()
                    val first = candidates.firstOrNull() ?: return@mapNotNull null
                    PlexServerOption(
                        name = resource.name,
                        url = first.uri,
                        // Shared servers reject the account token; use the server's own token
                        accessToken = resource.accessToken ?: token,
                        candidates = candidates,
                        machineId = resource.clientIdentifier
                    )
                }

            if (servers.isEmpty()) {
                uiState.value = uiState.value.copy(
                    plexOAuthStep = PlexOAuthStep.IDLE,
                    plexOAuthError = "Signed in, but no Plex Media Servers found on your account."
                )
            } else {
                uiState.value = uiState.value.copy(
                    token = token,
                    plexOAuthStep = PlexOAuthStep.PICKING_SERVER,
                    availablePlexServers = servers,
                    plexOAuthError = null
                )
            }
        } catch (e: Exception) {
            uiState.value = uiState.value.copy(
                plexOAuthStep = PlexOAuthStep.IDLE,
                plexOAuthError = "Signed in, but couldn't fetch your servers. Please try again."
            )
        }
    }

    /**
     * Step 4: User picks a server from the dialog. Auto-fill the display name
     * (if the user hasn't typed one yet) and the server URL.
     */
    fun onServerSelected(server: PlexServerOption) {
        val candidates = server.candidates.ifEmpty { listOf(PlexCandidate(server.url, PlexConnectionKind.SAVED)) }
        uiState.value = uiState.value.copy(
            name = if (uiState.value.name.isBlank()) server.name else uiState.value.name,
            baseUrl = "",
            token = server.accessToken,
            plexOAuthStep = PlexOAuthStep.IDLE,
            availablePlexServers = emptyList(),
            plexCheckingConnection = true,
            plexCandidates = candidates,
            plexMachineId = server.machineId,
            plexChosen = null,
            plexProbeFailures = emptyList(),
            plexConnectionNote = null
        )
        connectionJob?.cancel()
        connectionJob = scope.launch {
            val probe = plexProbe
            val pick = if (probe == null) {
                ConnectionPick(candidates.first(), emptyList())
            } else {
                // The probe sends no token; the answer must name this server.
                withContext(work) { pickConnection(candidates) { uri -> probe.probe(uri, server.machineId) } }
            }
            uiState.value = uiState.value.copy(
                // With no answer the first connection is kept: the server may just be off; the app tries again later.
                baseUrl = (pick.winner ?: candidates.first()).uri,
                plexCheckingConnection = false,
                plexChosen = pick.winner,
                plexProbeFailures = pick.failures,
                plexConnectionNote = connectionNote(pick)
            )
            // Nothing answered and Cloudflare stood in front of one address: ask for its token, then try again.
            pick.failures.takeIf { pick.winner == null }
                ?.firstOrNull { it.problem.kind == ProblemKind.ACCESS_GATE }
                ?.let { originOf(it.candidate.uri) }
                ?.let { origin -> access.ask(origin) { onServerSelected(server) } }
        }
    }

    private var connectionJob: Job? = null

    /** Cancel an in-flight OAuth flow (e.g. user navigated back or switched to ABS). */
    fun cancel() {
        pollingJob?.cancel()
        connectionJob?.cancel()
        uiState.value = uiState.value.copy(
            plexCheckingConnection = false,
            plexOAuthStep = PlexOAuthStep.IDLE,
            plexPinCode = null,
            plexPinId = null,
            availablePlexServers = emptyList()
        )
    }

    /**
     * A Plex server saved from a fresh sign-in keeps the connections it was chosen from. One whose address or token was
     * changed by hand (or whose address is not among the listed connections) forgets the old list, so nothing verified
     * for the old address applies to the new one; the next sync asks plex.tv again. Best effort.
     */
    suspend fun rememberConnections(config: ServerConfig, stored: ServerConfig?, state: ServerSetupUiState) {
        if (config.source != ServerSource.PLEX) return
        val manager = plexConnections ?: return
        try {
            if (state.plexCandidates.any { it.uri == config.baseUrl }) {
                manager.remember(config.id, state.plexMachineId, state.plexCandidates, state.plexChosen, state.plexProbeFailures)
            } else if (stored == null || stored.baseUrl.trimEnd('/') != config.baseUrl.trimEnd('/') || stored.token != config.token) {
                manager.forget(config.id)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // The first sync asks plex.tv for the connections again.
        }
    }

    /** The view model is going away. */
    fun stop() {
        pollingJob?.cancel()
        connectionJob?.cancel()
    }
}
