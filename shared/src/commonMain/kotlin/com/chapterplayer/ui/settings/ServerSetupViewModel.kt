@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.chapterplayer.ui.settings

import com.chapterplayer.data.security.AccessTokenStore
import com.chapterplayer.data.sync.ServerStatusRecord
import com.chapterplayer.domain.plex.ProblemKind
import app.tinkerspark.accessgate.originOf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chapterplayer.data.auth.AbsSignInPort
import com.chapterplayer.data.auth.JellyfinSignInPort
import com.chapterplayer.domain.jellyfin.JELLYFIN_ID_MISSING_TEXT
import com.chapterplayer.domain.jellyfin.JELLYFIN_ID_UNREADABLE_TEXT
import com.chapterplayer.data.auth.normalizeServerAddress
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.remote.plex.PlexClientIdentifier
import com.chapterplayer.data.remote.plex.PlexTvApiService
import com.chapterplayer.data.sync.PlexConnectionManager
import com.chapterplayer.data.sync.PlexConnectionProbe
import com.chapterplayer.data.sync.NoServerStatusStore
import com.chapterplayer.data.sync.ServerStatusStore
import com.chapterplayer.data.repository.ServerRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid

// ─────────────────────────────────────────────────────────────────────────────
// Server Setup ViewModel (add / edit, including Plex OAuth)
// ─────────────────────────────────────────────────────────────────────────────

class ServerSetupViewModel(
    private val serverRepository: ServerRepository,
    plexTvApiService: PlexTvApiService,
    private val plexClientIdentifier: PlexClientIdentifier,
    absSignIn: AbsSignInPort,
    /** Keeps the connections of a Plex server once it is saved; null keeps nothing. */
    plexConnections: PlexConnectionManager? = null,
    /** Tries the picked Plex server's connections; null takes the first one untried. */
    plexProbe: PlexConnectionProbe? = null,
    /** Where plex.tv's server list is read and the connections are tried (off the main thread). */
    work: CoroutineDispatcher = Dispatchers.Default,
    /** Signs in to Jellyfin servers; null offers no Jellyfin sign-in (it fails with the unreachable words). */
    jellyfinSignIn: JellyfinSignInPort? = null,
    /** Keeps a Jellyfin server's own id for the identity check on Sign in again and on an address change. */
    private val statusStore: ServerStatusStore = NoServerStatusStore,
    /** Cloudflare Access tokens; null asks for none. */
    accessTokens: AccessTokenStore? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ServerSetupUiState(plexClientId = plexClientIdentifier.value))
    val uiState: StateFlow<ServerSetupUiState> = _uiState

    private val probe = plexProbe
    /** A Plex server being edited: every address plex.tv listed for it, and the machine that should answer. */
    private var plexRecord = ServerStatusRecord()

    private val access = AccessTokenHandler(viewModelScope, accessTokens, _uiState)
    private val absHandler = AbsSetupHandler(viewModelScope, absSignIn, serverRepository, _uiState, access)
    private val jellyfinHandler =
        JellyfinSetupHandler(viewModelScope, jellyfinSignIn, serverRepository, statusStore, _uiState, access)
    private val plexHandler =
        PlexSetupHandler(viewModelScope, plexTvApiService, plexConnections, plexProbe, work, _uiState, access)

    // ── Cloudflare Access ───────────────────────────────────────────────────

    fun onAccessClientIdChanged(value: String) = access.onClientIdChanged(value)
    fun onAccessClientSecretChanged(value: String) = access.onClientSecretChanged(value)
    fun onAccessSubmit() = access.submit()
    fun onAccessRemove() = access.remove(accessAddresses())

    fun onAccessAdd() {
        val state = _uiState.value
        if (state.source != ServerSource.PLEX) return access.add(state.baseUrl)
        viewModelScope.launch {
            val https = accessAddresses().filter { originOf(it)?.scheme == "https" }
            val address = access.savedAmong(https)
                ?: gatedAmong(https)
                ?: https.firstOrNull { ".plex.direct" !in it }
                ?: state.baseUrl
            access.add(address)
        }
    }

    private fun accessAddresses(): List<String> =
        listOf(_uiState.value.baseUrl) + plexRecord.candidates.map { it.uri }

    private suspend fun gatedAmong(addresses: List<String>): String? {
        val tries = probe ?: return null
        return coroutineScope {
            addresses.map { uri -> async { uri to tries.probe(uri, plexRecord.machineId) } }.awaitAll()
        }.firstOrNull { it.second?.kind == ProblemKind.ACCESS_GATE }?.first
    }

    // ── Audiobookshelf add flow ──────────────────────────────────────────────

    fun onAbsAddressChanged(value: String) = absHandler.onAddressChanged(value)
    fun onAbsUsernameChanged(value: String) = absHandler.onUsernameChanged(value)
    fun onAbsPasswordChanged(value: String) = absHandler.onPasswordChanged(value)
    fun onAbsUseApiKeyChanged(value: Boolean) = absHandler.onUseApiKeyChanged(value)
    fun onAbsApiKeyChanged(value: String) = absHandler.onApiKeyChanged(value)
    fun onAbsLibraryToggled(id: String) = absHandler.onLibraryToggled(id)
    fun onAbsSignIn() = absHandler.signIn()
    fun onAbsSave() = absHandler.save()
    fun onAbsBack() = absHandler.onBack()
    fun onAbsSignInAgain(serverId: String) = absHandler.signInAgain(serverId)
    fun onAbsSecretsDiscarded() {
        absHandler.clearSecrets()
        access.clear()
    }

    // ── Jellyfin add flow and Sign in again ─────────────────────────────────

    fun onJellyfinAddressChanged(value: String) = jellyfinHandler.onAddressChanged(value)
    fun onJellyfinUsernameChanged(value: String) = jellyfinHandler.onUsernameChanged(value)
    fun onJellyfinPasswordChanged(value: String) = jellyfinHandler.onPasswordChanged(value)
    fun onJellyfinLibraryToggled(id: String) = jellyfinHandler.onLibraryToggled(id)
    fun onJellyfinSignIn() = jellyfinHandler.signIn()
    fun onJellyfinSave() = jellyfinHandler.save()
    fun onJellyfinBack() = jellyfinHandler.onBack()
    fun onJellyfinSignInAgain(serverId: String) = jellyfinHandler.signInAgain(serverId)
    fun onJellyfinSecretsDiscarded() = jellyfinHandler.clearSecrets()
    fun onJellyfinQuickConnect() = jellyfinHandler.signInWithQuickConnect()
    fun onJellyfinQuickConnectAgain(serverId: String) = jellyfinHandler.signInAgainWithQuickConnect(serverId)
    fun onJellyfinQuickConnectCancel() = jellyfinHandler.cancelQuickConnect()

    // ── Plex sign-in ─────────────────────────────────────────────────────────

    fun startPlexOAuth() = plexHandler.startOAuth()
    fun onPlexServerSelected(server: PlexServerOption) = plexHandler.onServerSelected(server)
    fun cancelPlexOAuth() = plexHandler.cancel()

    // ── Load existing server (edit mode) ─────────────────────────────────────

    fun loadServer(serverId: String) {
        viewModelScope.launch {
            val config = serverRepository.getById(serverId) ?: return@launch
            plexRecord = if (config.source == ServerSource.PLEX) statusStore.get(serverId) else ServerStatusRecord()
            _uiState.value = ServerSetupUiState(
                name = config.name,
                source = config.source,
                baseUrl = config.baseUrl,
                // An Audiobookshelf or Jellyfin edit never loads the stored token; saving keeps it from storage.
                token = if (config.source == ServerSource.ABS || config.source == ServerSource.JELLYFIN) "" else config.token,
                libraryId = config.libraryId ?: "",
                plexClientId = plexClientIdentifier.value
            )
            access.load(accessAddresses())
        }
    }

    // ── Form field updates ────────────────────────────────────────────────────

    fun onNameChanged(name: String) {
        _uiState.value = _uiState.value.copy(name = name)
    }

    fun onSourceChanged(source: ServerSource) {
        // Cancel any in-flight OAuth when switching away from Plex
        if (source != ServerSource.PLEX) cancelPlexOAuth()
        absHandler.clearSecrets()
        jellyfinHandler.clearSecrets()
        access.clear()
        if (source == ServerSource.JELLYFIN) jellyfinHandler.startAdd()
        _uiState.value = _uiState.value.copy(
            source = source,
            baseUrl = "",
            token = "",
            saveError = null
        )
    }

    fun onBaseUrlChanged(url: String) {
        _uiState.value = _uiState.value.copy(baseUrl = url)
    }

    fun onTokenChanged(token: String) {
        _uiState.value = _uiState.value.copy(token = token)
    }

    fun onLibraryIdChanged(id: String) {
        _uiState.value = _uiState.value.copy(libraryId = id)
    }

    fun onErrorDismissed() {
        _uiState.value = _uiState.value.copy(saveError = null, plexOAuthError = null)
    }

    // ── Save ─────────────────────────────────────────────────────────────────

    fun saveServer(existingId: String?) {
        val state = _uiState.value

        if (state.name.isBlank()) {
            _uiState.value = state.copy(saveError = "Display name is required.")
            return
        }
        if (state.plexCheckingConnection) {
            _uiState.value = state.copy(saveError = "Still checking how to reach the server. Try again in a moment.")
            return
        }
        if (existingId == null && (state.baseUrl.isBlank() || state.token.isBlank())) {
            val msg = if (state.source == ServerSource.PLEX)
                "Please sign in with Plex and select a server first."
            else
                "Server URL and API token are required."
            _uiState.value = state.copy(saveError = msg)
            return
        }

        viewModelScope.launch {
            _uiState.value = state.copy(isSaving = true, saveError = null)
            fun fail(message: String) {
                _uiState.value = _uiState.value.copy(isSaving = false, saveError = message)
            }
            try {
                // An edit starts from the stored server so its refresh token and
                // turned-off libraries are never erased by changing a name or address.
                val stored = existingId?.let { serverRepository.getById(it) }
                if (existingId != null && stored == null) {
                    fail(SERVER_GONE_MESSAGE)
                    return@launch
                }
                val config = when {
                    stored == null -> ServerConfig(
                        id = Uuid.random().toString(),
                        source = state.source,
                        name = state.name.trim(),
                        baseUrl = state.baseUrl.trimEnd('/'),
                        token = state.token.trim(),
                        libraryId = state.libraryId.takeIf { it.isNotBlank() }
                    )
                    // The stored server's own source decides, not the form's.
                    stored.source == ServerSource.JELLYFIN -> {
                        val address = normalizeServerAddress(state.baseUrl)
                        if (address == null) {
                            fail("Enter a valid server address.")
                            return@launch
                        }
                        // The token belongs to the old address: a new one asks for Sign in again, which checks the
                        // server's id, so no token or progress is mixed between two servers.
                        val moved = address != (normalizeServerAddress(stored.baseUrl) ?: stored.baseUrl)
                        if (moved) {
                            // Fail closed: the Sign in again after the move checks the server id kept at the first
                            // sign-in, so a row without one (or one that cannot be read now) cannot move.
                            when (storedServerId(statusStore, stored.id)) {
                                StoredServerId.Unreadable -> { fail(JELLYFIN_ID_UNREADABLE_TEXT); return@launch }
                                StoredServerId.Missing -> { fail(JELLYFIN_ID_MISSING_TEXT); return@launch }
                                is StoredServerId.Known -> Unit
                            }
                        }
                        stored.copy(name = state.name.trim(), baseUrl = address, token = if (moved) "" else stored.token)
                    }
                    stored.source == ServerSource.ABS -> {
                        // The token is kept as stored, so only the address needs checking.
                        val address = normalizeServerAddress(state.baseUrl)
                        if (address == null) {
                            fail("Enter a valid server address.")
                            return@launch
                        }
                        // Servers saved by older builds may hold an address that was never normalised.
                        if (address != (normalizeServerAddress(stored.baseUrl) ?: stored.baseUrl)) {
                            // The tokens belong to the old host; only a new sign-in may move them.
                            fail("To change the address, sign in again below.")
                            return@launch
                        }
                        stored.copy(name = state.name.trim(), baseUrl = address)
                    }
                    else -> {
                        if (state.baseUrl.isBlank() || state.token.isBlank()) {
                            fail("Please sign in with Plex and select a server first.")
                            return@launch
                        }
                        stored.copy(
                            name = state.name.trim(),
                            baseUrl = state.baseUrl.trimEnd('/'),
                            token = state.token.trim(),
                            libraryId = state.libraryId.takeIf { it.isNotBlank() }
                        )
                    }
                }
                if (stored?.source == ServerSource.JELLYFIN && config.baseUrl != stored.baseUrl && config.token.isEmpty()) {
                    serverRepository.saveUserAddressChange(config)
                } else {
                    serverRepository.save(config)
                }
                plexHandler.rememberConnections(config, stored, state)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                fail(SAVE_FAILED_MESSAGE)
                return@launch
            }
            _uiState.value = _uiState.value.copy(isSaving = false, savedSuccessfully = true)
        }
    }

    override fun onCleared() {
        super.onCleared()
        plexHandler.stop()
    }
}
