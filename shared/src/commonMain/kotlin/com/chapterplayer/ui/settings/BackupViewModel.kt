package com.chapterplayer.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chapterplayer.data.backup.BackupService
import com.chapterplayer.data.backup.FullBackupService
import com.chapterplayer.data.backup.RestoreResult
import com.chapterplayer.ui.components.BackupDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** What the Back up and restore page shows. */
data class BackupUiState(
    val busy: Boolean = false,
    /** The last result in words (an import's summary or why it did not happen); null before any. */
    val message: String? = null,
    /** A backup file's name to ask the system to create, once the locked text is ready; null otherwise. */
    val createFile: String? = null,
    /** A backup file has been read and waits for its password. */
    val askRestorePassword: Boolean = false,
    /** The message is about a backup file, so it shows beside the file buttons. */
    val aboutFile: Boolean = false,
)

/** Settings, Back up and restore (review R27): builds the backup text and reads one back. */
class BackupViewModel(private val service: BackupService, private val full: FullBackupService) : ViewModel() {
    // The locked text waiting for its file, and a picked file's text waiting for its password.
    private var toWrite: String? = null
    private var picked: String? = null

    private val _state = MutableStateFlow(BackupUiState())
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    /** Builds the backup text and hands it to [onReady]; says so on the page when it cannot be built. */
    fun export(onReady: (String) -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null, aboutFile = false) }
        viewModelScope.launch {
            val text = try {
                service.export()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                null
            }
            _state.update { it.copy(busy = false, message = if (text == null) "The backup could not be made." else null) }
            if (text != null) onReady(text)
        }
    }

    /** Puts the pasted backup [text] back and shows what happened. */
    fun restore(text: String) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null, aboutFile = false) }
        viewModelScope.launch {
            val message = try {
                when (val result = service.restore(text)) {
                    is RestoreResult.Done -> result.summary
                    is RestoreResult.Refused -> result.reason
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                "The backup could not be restored."
            }
            _state.update { it.copy(busy = false, message = message) }
        }
    }

    /** Builds the locked backup; [BackupUiState.createFile] then asks for where to put it. */
    fun saveFile(password: String) = busyWhile("The backup could not be made.") {
        toWrite = full.export(password)
        _state.update { it.copy(createFile = "chapterplayer-${Clock.System.now().toString().take(10)}.cpbackup") }
        null
    }

    fun createFileAsked() = _state.update { it.copy(createFile = null) }

    fun fileCreated(document: BackupDocument?) {
        val text = toWrite
        toWrite = null
        if (document == null) return
        busyWhile(SAVE_FAILED) { if (text != null && document.write(text)) "Backup saved." else SAVE_FAILED }
    }

    fun fileOpened(document: BackupDocument?) {
        if (document == null) return
        busyWhile("That file could not be read.") {
            picked = document.read()
            if (picked == null) return@busyWhile "That file could not be read."
            _state.update { it.copy(askRestorePassword = true) }
            null
        }
    }

    fun restoreFile(password: String) {
        val file = picked ?: return
        restoreCancelled()
        busyWhile("The backup could not be restored.") {
            when (val result = full.restore(file, password)) {
                is RestoreResult.Done -> result.summary
                is RestoreResult.Refused -> result.reason
            }
        }
    }

    fun restoreCancelled() {
        picked = null
        _state.update { it.copy(askRestorePassword = false) }
    }

    /** Runs [work] with the page busy and shows what it returns; [failed] when it throws. */
    private fun busyWhile(failed: String, work: suspend () -> String?) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null, aboutFile = true) }
        viewModelScope.launch {
            val message = try {
                work()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                failed
            }
            _state.update { it.copy(busy = false, message = message) }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private companion object {
        // A document that was lost with the app's process (the text is not kept on disk) ends here too.
        const val SAVE_FAILED = "The backup could not be saved. Delete the empty file and try again."
    }
}
