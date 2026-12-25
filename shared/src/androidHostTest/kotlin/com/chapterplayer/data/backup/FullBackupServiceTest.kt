package com.chapterplayer.data.backup

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.chapterplayer.data.local.ChapterPlayerDatabase
import com.chapterplayer.data.local.entity.BookMergeEntity
import com.chapterplayer.data.local.entity.BookmarkEntity
import com.chapterplayer.data.local.entity.FavouriteEntity
import com.chapterplayer.data.local.entity.HistoryEntity
import com.chapterplayer.data.local.entity.ImportedListeningDayEntity
import com.chapterplayer.data.local.entity.ImportedListeningItemEntity
import com.chapterplayer.data.local.entity.ListeningImportEntity
import com.chapterplayer.data.local.entity.ListeningLogEntity
import com.chapterplayer.data.local.entity.PendingProgressEntity
import com.chapterplayer.data.local.entity.ProgressEntity
import com.chapterplayer.data.local.entity.UpNextEntity
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.sync.SyncAllServers
import com.chapterplayer.testing.FakeServerList
import com.chapterplayer.testing.InMemoryPreferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import app.tinkerspark.accessgate.AccessToken
import app.tinkerspark.accessgate.originOf
import com.chapterplayer.data.security.AccessTokenStore
import com.chapterplayer.data.security.CredentialStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class FullBackupServiceTest {
    /** A server list that keeps what is saved, and can be told to fail on a given id. */
    private class Servers(start: List<ServerConfig> = emptyList(), var failOn: String? = null) :
        ServerRepository by FakeServerList(start) {
        private val list = FakeServerList(start)
        override fun observeAll() = list.observeAll()
        override suspend fun save(config: ServerConfig) {
            if (config.id == failOn) error("store unavailable")
            list.flow.value = list.flow.value.filterNot { it.id == config.id } + config
        }
        override suspend fun delete(id: String) = list.delete(id)
    }

    private fun database() = Room.inMemoryDatabaseBuilder<ChapterPlayerDatabase>(
        ApplicationProvider.getApplicationContext<Context>(),
    ).setDriver(BundledSQLiteDriver()).build()

    private class Install(val db: ChapterPlayerDatabase, val servers: Servers) {
        val prefs = InMemoryPreferencesDataStore()
        var synced = 0
        private val kept = mutableMapOf<String, String>()
        val access = AccessTokenStore(object : CredentialStore {
            override suspend fun get(serverId: String) = kept[serverId]
            override suspend fun put(serverId: String, token: String) { kept[serverId] = token }
            override suspend fun remove(serverId: String) { kept.remove(serverId) }
        })
        val service = FullBackupService(
            db.backupDao(), servers, prefs, AesBackupLock(rounds = 100_000),
            SyncAllServers { synced++ }, CoroutineScope(Dispatchers.Unconfined), access, { 9L },
        )
    }

    private val server = ServerConfig(
        id = "row-1", source = ServerSource.ABS, name = "Home", baseUrl = "https://abs.example",
        token = "SECRET-ACCESS", refreshToken = "SECRET-REFRESH", libraryId = "lib", excludedLibraryIds = setOf("x"),
    )

    private suspend fun fill(install: Install) {
        with(install.db) {
            progressDao().upsert(ProgressEntity("abs_1", 5_000, 9_000, 77, false))
            pendingProgressDao().upsert(PendingProgressEntity("abs_1", "row-1", 5_000, 9_000, 60, 78, 1))
            historyDao().insert(HistoryEntity(bookId = "abs_1", positionMs = 4_000, recordedAt = 70))
            listeningDao().insertLog(ListeningLogEntity(20, "abs_1", "row-1", "ABS", 30, 45))
            listeningDao().insertImportedDays(listOf(ImportedListeningDayEntity("row-1", 19, 100)))
            listeningDao().insertImportedItems(listOf(ImportedListeningItemEntity("row-1", "abs_1", 100, 0)))
            listeningDao().upsertImport(ListeningImportEntity("row-1", 5))
            bookmarkDao().upsert(BookmarkEntity("abs_1", 12, "row-1", "mark", 6, "SYNCED"))
            favouriteDao().insertAll(listOf(FavouriteEntity("abs_1", 3)))
            upNextDao().insertAll(listOf(UpNextEntity("abs_1", 0, 4)))
            bookMergeDao().upsertAll(listOf(BookMergeEntity("abs_1", "abs_2", "SPLIT")))
        }
        install.prefs.edit {
            it[floatPreferencesKey("book_speed:abs_1")] = 1.5f
            it[booleanPreferencesKey("download_wifi_only")] = false
        }
    }

    @Test
    fun `everything goes into an empty install with the same ids`() = runBlocking {
        val first = Install(database(), Servers(listOf(server)))
        fill(first)
        val file = first.service.export("correct horse")

        assertFalse("SECRET" in file)
        assertFalse("abs.example" in file)

        val second = Install(database(), Servers())
        assertIs<RestoreResult.Done>(second.service.restore(file, "correct horse"))

        assertEquals(listOf(server), second.servers.observeAll().first())
        assertEquals(first.db.backupDao().read(), second.db.backupDao().read())
        assertEquals(1.5f, second.prefs.data.first()[floatPreferencesKey("book_speed:abs_1")])
        // A setting that belongs to the phone does not travel.
        assertNull(second.prefs.data.first()[booleanPreferencesKey("download_wifi_only")])
        assertEquals(1, second.synced)
    }

    @Test
    fun `the access token travels in the locked file`() = runBlocking {
        val origin = originOf("https://abs.example")!!
        val token = AccessToken.of("made-up.access", "SECRET-CLOUDFLARE")!!
        val first = Install(database(), Servers(listOf(server)))
        first.access.put(origin, token)
        val file = first.service.export("correct horse")

        assertFalse("SECRET" in file)
        val second = Install(database(), Servers())
        assertIs<RestoreResult.Done>(second.service.restore(file, "correct horse"))
        assertEquals(mapOf(origin to token), second.access.all())
    }

    @Test
    fun `a file without access tokens still restores`() = runBlocking {
        val lock = AesBackupLock(rounds = 100_000)
        val file = Install(database(), Servers(listOf(server))).service.export("correct horse")
        val older = lock.unlock(file, "correct horse")!!.replace(",\"access\":[]", "")
        assertFalse("\"access\"" in older)

        val second = Install(database(), Servers())
        assertIs<RestoreResult.Done>(second.service.restore(lock.lock(older, "correct horse"), "correct horse"))
        assertTrue(second.access.all().isEmpty())
    }

    @Test
    fun `a wrong password or a short one changes nothing`() = runBlocking {
        val first = Install(database(), Servers(listOf(server)))
        val file = first.service.export("correct horse")

        val second = Install(database(), Servers())
        assertIs<RestoreResult.Refused>(second.service.restore(file, "wrong horse"))
        assertIs<RestoreResult.Refused>(second.service.restore("junk", "correct horse"))
        assertTrue(second.servers.observeAll().first().isEmpty())
        assertTrue(runCatching { first.service.export("short") }.isFailure)
    }

    @Test
    fun `an install with a server is left alone`() = runBlocking {
        val first = Install(database(), Servers(listOf(server)))
        fill(first)
        val file = first.service.export("correct horse")

        val second = Install(database(), Servers(listOf(server.copy(id = "other"))))
        val refused = assertIs<RestoreResult.Refused>(second.service.restore(file, "correct horse"))

        assertTrue("server" in refused.reason)
        assertTrue(second.db.backupDao().read().progress.isEmpty())
    }

    @Test
    fun `a server that cannot be saved leaves no servers so the restore can be tried again`() = runBlocking {
        val first = Install(database(), Servers(listOf(server, server.copy(id = "row-2", name = "Other"))))
        val file = first.service.export("correct horse")

        val second = Install(database(), Servers(failOn = "row-2"))
        assertTrue(runCatching { second.service.restore(file, "correct horse") }.isFailure)

        assertTrue(second.servers.observeAll().first().isEmpty())
    }
}
