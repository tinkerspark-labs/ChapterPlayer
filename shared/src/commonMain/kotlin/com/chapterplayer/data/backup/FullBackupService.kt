package com.chapterplayer.data.backup

import app.tinkerspark.accessgate.AccessToken
import app.tinkerspark.accessgate.originOf
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.chapterplayer.data.local.dao.BackupDao
import com.chapterplayer.data.local.dao.BackupRows
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.security.AccessTokenStore
import com.chapterplayer.data.sync.SyncAllServers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

const val MIN_BACKUP_PASSWORD = 8

@Serializable
private data class BackupServer(
    val id: String,
    val source: ServerSource,
    val name: String,
    val baseUrl: String,
    val token: String,
    val refreshToken: String? = null,
    val libraryId: String? = null,
    val excludedLibraryIds: Set<String> = emptySet(),
) {
    // The default would print both tokens.
    override fun toString() = "BackupServer(id=$id, source=$source)"
}

@Serializable
private data class BackupAccess(val address: String, val clientId: String, val clientSecret: String) {
    // The default would print the token.
    override fun toString() = "BackupAccess"
}

@Serializable
private data class BackupSetting(val key: String, val type: String, val values: List<String>)

@Serializable
private data class FullBackup(
    val version: Int,
    val exportedAt: Long,
    val servers: List<BackupServer>,
    val rows: BackupRows,
    val settings: List<BackupSetting>,
    /** Cloudflare Access tokens by origin; absent in files made before them. */
    val access: List<BackupAccess> = emptyList(),
)

private const val FULL_VERSION = 2
private val FullJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

// These belong to the phone, or to what was downloaded or cached on it.
private val PHONE_ONLY = setOf(
    "download_wifi_only", "download_storage_limit_bytes", "download_location_id", "resume_on_car_connect",
    "battery_prompt_shown", "last_seen_version", "last_update_check_ms", "dismissed_update",
    "found_update", "series_catalog",
)

private fun travels(key: String) = key !in PHONE_ONLY && !key.startsWith("auto_dl_handled:")

/**
 * Version 2 of the backup: servers with their sign-ins, listening history and the person's data, locked with their
 * password. It restores only into an app with no servers, keeping every server's row id, so each stored row still
 * matches. Tokens are inside the locked text only; nothing here logs or puts one in a message.
 */
class FullBackupService(
    private val dao: BackupDao,
    private val servers: ServerRepository,
    private val settings: DataStore<Preferences>,
    private val lock: BackupLock,
    private val sync: SyncAllServers,
    private val scope: CoroutineScope,
    private val access: AccessTokenStore,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    suspend fun export(password: String): String = withContext(Dispatchers.Default) {
        require(password.length >= MIN_BACKUP_PASSWORD) { "Password too short" }
        val backup = FullBackup(
            version = FULL_VERSION,
            exportedAt = now(),
            servers = servers.observeAll().first().map {
                BackupServer(it.id, it.source, it.name, it.baseUrl, it.token, it.refreshToken, it.libraryId, it.excludedLibraryIds)
            },
            rows = dao.read(),
            settings = readSettings(),
            access = access.all().map { (origin, token) ->
                BackupAccess(origin.toString(), token.clientId, token.clientSecret)
            },
        )
        lock.lock(FullJson.encodeToString(FullBackup.serializer(), backup), password)
    }

    suspend fun restore(file: String, password: String): RestoreResult = withContext(Dispatchers.Default) {
        if (servers.observeAll().first().isNotEmpty()) {
            return@withContext RestoreResult.Refused(
                "A full restore only works before any server is added. Remove your servers first, or reinstall the app."
            )
        }
        val text = lock.unlock(file, password)
            ?: return@withContext RestoreResult.Refused("Wrong password, or that is not a ChapterPlayer backup file.")
        val backup = try {
            FullJson.decodeFromString(FullBackup.serializer(), text)
        } catch (_: Exception) {
            return@withContext RestoreResult.Refused("That backup file could not be read.")
        }
        if (backup.version > FULL_VERSION) {
            return@withContext RestoreResult.Refused("This backup was made by a newer ChapterPlayer. Update the app first.")
        }
        // Rows first, in one transaction: a failure there leaves no server, so the restore can be tried again.
        // shortcut: history rows get their old ids back, fine while a restore needs an empty app.
        dao.write(backup.rows)
        // Before the servers: their first sync needs them.
        backup.access
            .mapNotNull { originOf(it.address)?.to(AccessToken.of(it.clientId, it.clientSecret) ?: return@mapNotNull null) }
            .forEach { (origin, token) -> access.put(origin, token) }
        saveServers(backup.servers)
        writeSettings(backup.settings)
        scope.launch { sync.syncAll() }
        val n = backup.servers.size
        RestoreResult.Done(
            "Restored $n server" + (if (n == 1) "" else "s") + " and your history. Books appear as the servers sync; " +
                "a server that shows \"Sign in again\" needs your password once."
        )
    }

    private suspend fun saveServers(list: List<BackupServer>) {
        val saved = mutableListOf<String>()
        try {
            for (s in list) {
                servers.save(
                    ServerConfig(
                        id = s.id, source = s.source, name = s.name, baseUrl = s.baseUrl, token = s.token,
                        libraryId = s.libraryId, refreshToken = s.refreshToken, excludedLibraryIds = s.excludedLibraryIds,
                    )
                )
                saved += s.id
            }
        } catch (e: Throwable) {
            // Half a restore would block the next try.
            withContext(NonCancellable) {
                for (id in saved) try { servers.delete(id) } catch (x: Exception) { if (x is CancellationException) throw x }
            }
            throw e
        }
    }

    private suspend fun readSettings(): List<BackupSetting> =
        settings.data.first().asMap().mapNotNull { (key, value) ->
            if (!travels(key.name)) return@mapNotNull null
            val type = when (value) {
                is Boolean -> "boolean"
                is Int -> "int"
                is Long -> "long"
                is Float -> "float"
                is Double -> "double"
                is String -> "string"
                is Set<*> -> "set"
                else -> return@mapNotNull null
            }
            BackupSetting(key.name, type, if (value is Set<*>) value.map { it.toString() } else listOf(value.toString()))
        }

    private suspend fun writeSettings(list: List<BackupSetting>) {
        settings.edit { p ->
            for (s in list.filter { travels(it.key) }) p.put(s)
        }
    }

    private fun MutablePreferences.put(s: BackupSetting) {
        if (s.type == "set") {
            this[stringSetPreferencesKey(s.key)] = s.values.toSet()
            return
        }
        val v = s.values.singleOrNull() ?: return
        when (s.type) {
            "boolean" -> this[booleanPreferencesKey(s.key)] = v.toBoolean()
            "int" -> v.toIntOrNull()?.let { this[intPreferencesKey(s.key)] = it }
            "long" -> v.toLongOrNull()?.let { this[longPreferencesKey(s.key)] = it }
            "float" -> v.toFloatOrNull()?.let { this[floatPreferencesKey(s.key)] = it }
            "double" -> v.toDoubleOrNull()?.let { this[doublePreferencesKey(s.key)] = it }
            "string" -> this[stringPreferencesKey(s.key)] = v
        }
    }
}
