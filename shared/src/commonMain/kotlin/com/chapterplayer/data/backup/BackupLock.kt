package com.chapterplayer.data.backup

/** Locks the full backup with the person's password. Android only for now. */
interface BackupLock {
    /** [text] as a locked file's content. */
    fun lock(text: String, password: String): String

    /** The text inside [file], or null when the password is wrong or the file is damaged or not one of ours. */
    fun unlock(file: String, password: String): String?
}

/** For a platform with no file backup; its screen offers no file buttons. */
object NoBackupLock : BackupLock {
    override fun lock(text: String, password: String): String = error("File backup is not available here")
    override fun unlock(file: String, password: String): String? = null
}
