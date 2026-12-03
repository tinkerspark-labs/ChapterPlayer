package com.chapterplayer.data.remote.plex

import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.remote.plex.dto.PlexResourceDto
import com.chapterplayer.data.remote.plex.dto.connectionCandidates
import com.chapterplayer.data.sync.PlexCandidateLookup
import com.chapterplayer.data.sync.PlexServerConnections

/** The product name and version the app sends to plex.tv. */
const val PLEX_PRODUCT = "ChapterPlayer"
const val PLEX_VERSION = "0.1.0"

/**
 * Finds a saved server among the account's resources on plex.tv (asked with the server's own token) by its address:
 * the resource one of whose ranked connections is the server's current address. Null when none matches.
 */
class PlexTvCandidateLookup(
    private val plexTv: PlexTvApiService,
    private val clientIdentifier: PlexClientIdentifier,
) : PlexCandidateLookup {
    override suspend fun candidatesFor(server: ServerConfig): PlexServerConnections? = candidatesFor(server, null)

    override suspend fun candidatesFor(server: ServerConfig, machineId: String?): PlexServerConnections? {
        val resources = plexTv.getResources(
            token = server.token,
            product = PLEX_PRODUCT,
            version = PLEX_VERSION,
            clientId = clientIdentifier.value,
        )
        return matchingCandidates(server.baseUrl, resources, machineId)
    }
}

/**
 * The machine id and ranked connections of the server in [resources]: the one with [machineId] when that is given and listed (it stays the
 * same machine when its public address changes), else the one that lists [baseUrl] among its connections, or null.
 */
fun matchingCandidates(baseUrl: String, resources: List<PlexResourceDto>, machineId: String? = null): PlexServerConnections? {
    val wanted = baseUrl.trim().trimEnd('/').lowercase()
    val servers = resources
        .filter { it.provides.contains("server") }
        .map { PlexServerConnections(it.clientIdentifier, it.connectionCandidates()) }
    if (!machineId.isNullOrBlank()) {
        servers.firstOrNull { it.machineId == machineId && it.candidates.isNotEmpty() }?.let { return it }
    }
    return servers.firstOrNull { found -> found.candidates.any { it.uri.lowercase() == wanted } }
}
