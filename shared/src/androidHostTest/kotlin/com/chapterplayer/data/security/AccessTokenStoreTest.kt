package com.chapterplayer.data.security

import app.tinkerspark.accessgate.AccessToken
import app.tinkerspark.accessgate.originOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AccessTokenStoreTest {

    private class Credentials(val values: MutableMap<String, String> = mutableMapOf(), var failing: Boolean = false) : CredentialStore {
        override suspend fun get(serverId: String) = if (failing) error("locked") else values[serverId]
        override suspend fun put(serverId: String, token: String) { values[serverId] = token }
        override suspend fun remove(serverId: String) { values.remove(serverId) }
    }

    private val books = originOf("https://books.example.com")!!
    private val other = originOf("https://other.example.com")!!
    private val token = AccessToken.of("abc.access", "s3cret")!!

    @Test
    fun `a stored token is read back for its origin only`() = runTest {
        val credentials = Credentials()
        AccessTokenStore(credentials).put(books, token)

        val reopened = AccessTokenStore(credentials)
        assertEquals(token, reopened.tokenFor(books))
        assertNull(reopened.tokenFor(other))
        assertEquals(mapOf(books to token), reopened.all())
    }

    @Test
    fun `an empty store is read once`() = runTest {
        var reads = 0
        val store = AccessTokenStore(object : CredentialStore {
            override suspend fun get(serverId: String): String? { reads++; return null }
            override suspend fun put(serverId: String, token: String) {}
            override suspend fun remove(serverId: String) {}
        })
        repeat(3) { assertNull(store.tokenFor(books)) }
        assertEquals(1, reads)
    }

    @Test
    fun `removing a token forgets it`() = runTest {
        val credentials = Credentials()
        val store = AccessTokenStore(credentials)
        store.put(books, token)
        store.put(other, token)
        assertEquals(token, store.tokenFor(books))

        store.remove(books)

        assertNull(store.tokenFor(books))
        assertEquals(setOf(other), store.all().keys)
    }

    @Test
    fun `an unreadable store gives no token and is read again later`() = runTest {
        val credentials = Credentials()
        AccessTokenStore(credentials).put(books, token)
        val store = AccessTokenStore(credentials)
        credentials.failing = true
        assertNull(store.tokenFor(books))
        credentials.failing = false
        assertEquals(token, store.tokenFor(books))
    }
}
