package com.chapterplayer.ui.settings

import app.tinkerspark.accessgate.AccessToken
import app.tinkerspark.accessgate.Origin
import app.tinkerspark.accessgate.originOf
import com.chapterplayer.data.security.AccessTokenStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal const val ACCESS_REFUSED_TEXT = "Cloudflare refused that token. Check the Client ID and Client Secret."
internal const val ACCESS_INCOMPLETE_TEXT = "That is not a complete token. Paste both values from Cloudflare."
internal const val ACCESS_NEEDS_HTTPS_TEXT = "Use an https:// address for a server behind Cloudflare Access."

/** The token being asked for. The secret is typed only: a saved one is never read back into a field. */
data class AccessPrompt(
    val origin: Origin,
    val clientId: String = "",
    val clientSecret: String = "",
    val error: String? = null,
) {
    /** Left out so the secret can never reach a log. */
    override fun toString() = "AccessPrompt(origin=$origin)"
}

/** Asks for a Cloudflare Access token when a server needs one, stores it, and carries on with what was being done. */
internal class AccessTokenHandler(
    private val scope: CoroutineScope,
    private val store: AccessTokenStore?,
    private val state: MutableStateFlow<ServerSetupUiState>,
) {
    private var retry: () -> Unit = {}
    private var submitted: Origin? = null

    /** False when tokens cannot be kept here, so the caller says what happened itself. */
    fun ask(origin: Origin, retry: () -> Unit): Boolean {
        if (store == null) return false
        this.retry = retry
        val error = when {
            origin.scheme != "https" -> ACCESS_NEEDS_HTTPS_TEXT
            origin == submitted -> ACCESS_REFUSED_TEXT
            else -> null
        }
        state.update { it.copy(accessPrompt = AccessPrompt(origin, error = error)) }
        return true
    }

    fun onClientIdChanged(value: String) = edit { copy(clientId = value) }
    fun onClientSecretChanged(value: String) = edit { copy(clientSecret = value) }

    fun submit() {
        val prompt = state.value.accessPrompt ?: return
        val tokens = store ?: return
        if (prompt.origin.scheme != "https") return
        val token = AccessToken.of(prompt.clientId, prompt.clientSecret)
        if (token == null) {
            edit { copy(error = ACCESS_INCOMPLETE_TEXT) }
            return
        }
        scope.launch {
            try {
                tokens.put(prompt.origin, token)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                edit { copy(error = SAVE_FAILED_MESSAGE) }
                return@launch
            }
            submitted = prompt.origin
            clear()
            retry()
        }
    }

    fun clear() = state.update { it.copy(accessPrompt = null) }

    /** The first of [addresses] that has a token saved. */
    suspend fun savedAmong(addresses: List<String>): String? =
        addresses.firstOrNull { address -> originOf(address)?.let { store?.tokenFor(it) } != null }

    /** Edit mode: whether a token is saved for any of the server's [addresses]. */
    fun load(addresses: List<String>) {
        scope.launch {
            val saved = savedAmong(addresses) != null
            state.update { it.copy(accessSaved = saved) }
        }
    }

    /** Edit mode: adds or replaces the token without signing in again. */
    fun add(address: String) {
        val origin = originOf(address) ?: return
        submitted = null
        ask(origin) { state.update { it.copy(accessSaved = true) } }
    }

    fun remove(addresses: List<String>) {
        scope.launch {
            try {
                addresses.mapNotNull(::originOf).toSet().forEach { store?.remove(it) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                state.update { it.copy(saveError = SAVE_FAILED_MESSAGE) }
                return@launch
            }
            state.update { it.copy(accessSaved = false) }
        }
    }

    private fun edit(change: AccessPrompt.() -> AccessPrompt) {
        state.update { it.copy(accessPrompt = it.accessPrompt?.change()) }
    }
}
