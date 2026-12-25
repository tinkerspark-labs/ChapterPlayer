package com.chapterplayer.data.security

import app.tinkerspark.accessgate.AccessToken
import app.tinkerspark.accessgate.AccessTokens
import app.tinkerspark.accessgate.Origin
import app.tinkerspark.accessgate.originOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// The credential store cannot list its keys, so the origins that have a token are listed under this one.
private const val INDEX_KEY = "access:index"

private fun keyOf(origin: Origin) = "access:$origin"

/**
 * The Cloudflare Access service tokens, by origin, in the encrypted [CredentialStore]. Every request asks, so what was
 * read is kept in memory until a token changes.
 */
class AccessTokenStore(private val credentials: CredentialStore) : AccessTokens {
    private val lock = Mutex()
    private var cache: Map<Origin, AccessToken>? = null

    override suspend fun tokenFor(origin: Origin): AccessToken? = all()[origin]

    suspend fun all(): Map<Origin, AccessToken> = lock.withLock {
        // A failed read is not kept: a store that cannot be read yet must be asked again.
        cache ?: load()?.also { cache = it } ?: emptyMap()
    }

    suspend fun put(origin: Origin, token: AccessToken) = lock.withLock {
        credentials.put(keyOf(origin), "${token.clientId}\n${token.clientSecret}")
        writeIndex(index() + origin)
        cache = null
    }

    suspend fun remove(origin: Origin) = lock.withLock {
        credentials.remove(keyOf(origin))
        writeIndex(index() - origin)
        cache = null
    }

    private suspend fun load(): Map<Origin, AccessToken>? = try {
        index().mapNotNull { origin ->
            val lines = credentials.get(keyOf(origin))?.split('\n') ?: return@mapNotNull null
            val token = AccessToken.of(lines.first(), lines.getOrElse(1) { "" }) ?: return@mapNotNull null
            origin to token
        }.toMap()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null // the iOS Keychain before the first unlock: the request goes without, and is asked again
    }

    private suspend fun index(): Set<Origin> =
        credentials.get(INDEX_KEY)?.lines()?.mapNotNull(::originOf)?.toSet().orEmpty()

    private suspend fun writeIndex(origins: Set<Origin>) {
        if (origins.isEmpty()) credentials.remove(INDEX_KEY) else credentials.put(INDEX_KEY, origins.joinToString("\n"))
    }
}
