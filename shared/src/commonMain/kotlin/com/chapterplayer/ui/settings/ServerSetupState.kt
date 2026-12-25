package com.chapterplayer.ui.settings

import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.domain.plex.PlexCandidate
import com.chapterplayer.domain.plex.ProbeFailure

// ─────────────────────────────────────────────────────────────────────────────
// Server setup state
// ─────────────────────────────────────────────────────────────────────────────

/** Represents a Plex Media Server the user can connect to, discovered via plex.tv. */
data class PlexServerOption(
    val name: String,
    val url: String,
    val accessToken: String,
    /** Every way to reach the server, in the order to try them; [url] is the first. */
    val candidates: List<PlexCandidate> = emptyList(),
    /** The server's `machineIdentifier` from plex.tv: a probe's answer must name it. */
    val machineId: String? = null
) {
    /** Left out so the access token can never reach a log. */
    override fun toString() = "PlexServerOption(name=$name)"
}

/** Tracks which step of the Plex OAuth flow we're in. */
enum class PlexOAuthStep {
    IDLE,           // Not started — show "Sign in with Plex" button
    AWAITING_AUTH,  // Browser opened, polling for token
    PICKING_SERVER  // Token received, showing server picker dialog
}

data class ServerSetupUiState(
    // Common fields
    val name: String = "",
    val source: ServerSource = ServerSource.ABS,
    val libraryId: String = "",
    val isSaving: Boolean = false,
    val saveError: String? = null,
    val savedSuccessfully: Boolean = false,

    // ABS-only fields
    val baseUrl: String = "",
    val token: String = "",

    // Plex OAuth fields
    val plexOAuthStep: PlexOAuthStep = PlexOAuthStep.IDLE,
    val plexPinId: Long? = null,
    val plexPinCode: String? = null,       // Set when browser should open; cleared after auth
    val plexClientId: String = "",
    val availablePlexServers: List<PlexServerOption> = emptyList(),
    val plexOAuthError: String? = null,
    /** The picked server's connections are being tried; [baseUrl] is set when that ends. */
    val plexCheckingConnection: Boolean = false,
    val plexCandidates: List<PlexCandidate> = emptyList(),
    val plexMachineId: String? = null,
    /** The connection that answered (null when none did, and [baseUrl] is the first one). */
    val plexChosen: PlexCandidate? = null,
    val plexProbeFailures: List<ProbeFailure> = emptyList(),
    /** What to say about the connection, e.g. that the network blocks plex.direct names. */
    val plexConnectionNote: String? = null,

    // ABS add flow (sign in, then choose libraries)
    val abs: AbsSetupState = AbsSetupState(),

    // Jellyfin add flow and Sign in again
    val jellyfin: JellyfinSetupState = JellyfinSetupState(),

    /** Cloudflare Access: the token being asked for, and in edit mode whether one is saved. */
    val accessPrompt: AccessPrompt? = null,
    val accessSaved: Boolean = false,
) {
    /** Left out so a token can never reach a log. */
    override fun toString() = "ServerSetupUiState(source=$source, name=$name, baseUrl=$baseUrl)"
}
