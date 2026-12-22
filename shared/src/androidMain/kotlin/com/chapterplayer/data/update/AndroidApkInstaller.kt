package com.chapterplayer.data.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.chapterplayer.domain.update.AvailableUpdate
import com.chapterplayer.domain.update.apkProblem
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

private const val SESSION_FILE = "app.apk"

/** Words for what Android said about an install handed to it; null while it waits for the person (PENDING_USER_ACTION). */
internal fun installEventFor(status: Int, message: String?): InstallEvent? = when (status) {
    PackageInstaller.STATUS_PENDING_USER_ACTION -> null
    PackageInstaller.STATUS_SUCCESS -> InstallEvent.Success
    PackageInstaller.STATUS_FAILURE_ABORTED -> InstallEvent.Aborted
    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> InstallEvent.Failed(
        "This update is signed differently from the installed copy, so Android refused it. Uninstall the app and install the new APK by hand (back up first).",
    )
    PackageInstaller.STATUS_FAILURE_STORAGE -> InstallEvent.Failed("There is not enough space on the phone to install the update.")
    else -> InstallEvent.Failed("The update could not be installed." + (message?.takeIf { it.isNotBlank() }?.let { " Android said: $it" } ?: ""))
}

/**
 * The APK of an update in `cacheDir/updates`, handed to Android's PackageInstaller. A file is reused only when it has the listed
 * size and still reads as this app with a higher version. Android always asks the person to confirm, except on Android 12 and up
 * when this app installed the version being replaced (USER_ACTION_NOT_REQUIRED).
 */
class AndroidApkInstaller(private val context: Context, client: HttpClient) : ApkInstaller {
    override var appVisible = false
    override var onEvent: (InstallEvent) -> Unit = {}

    private val downloader = ApkFileDownloader(client)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir get() = File(context.cacheDir, "updates")
    private fun fileFor(version: String) = File(dir, "ChapterPlayer-$version.apk")

    override fun canInstall() = context.packageManager.canRequestPackageInstalls()

    override fun openInstallPermission() {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override suspend fun fetch(update: AvailableUpdate, onProgress: (Long, Long) -> Unit) {
        val apk = update.apk ?: throw UpdateFailure("This release has no app file to download.")
        val file = fileFor(update.version)
        if (!(file.length() == apk.size && problem(file) == null)) {
            dir.deleteRecursively()
            dir.mkdirs()
            downloader.download(apk, file, onProgress)
        }
        problem(file)?.let {
            file.delete()
            throw UpdateFailure(it)
        }
    }

    override fun commit(update: AvailableUpdate) {
        io.launch {
            try {
                install(fileFor(update.version))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                onEvent(InstallEvent.Failed("The update could not be handed to Android. Try again."))
            }
        }
    }

    /** What the system said; called by [InstallResultReceiver]. */
    fun onResult(intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val event = installEventFor(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        if (event != null) {
            onEvent(event)
            return
        }
        // Android shows its confirm screen only over an app that is in front; otherwise it is offered again next time.
        val confirm = confirmIntent(intent)
        if (appVisible && confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) else onEvent(InstallEvent.NeedsVisibleApp)
    }

    override fun cleanUp(keepVersion: String?) {
        dir.listFiles()?.filter { keepVersion == null || it.name != fileFor(keepVersion).name }?.forEach { it.delete() }
    }

    private fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite(SESSION_FILE, 0, file.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            // The system adds its answer to this intent, so the pending intent must be mutable (and the receiver is not exported).
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val result = PendingIntent.getBroadcast(context, id, Intent(context, InstallResultReceiver::class.java), flags)
            session.commit(result.intentSender)
        }
    }

    private fun problem(file: File): String? {
        val manager = context.packageManager
        val archive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.getPackageArchiveInfo(file.path, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            manager.getPackageArchiveInfo(file.path, 0)
        }
        val own = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            manager.getPackageInfo(context.packageName, 0)
        }
        return apkProblem(archive?.packageName, archive?.let(::versionCodeOf) ?: 0, context.packageName, versionCodeOf(own))
    }

    @Suppress("DEPRECATION")
    private fun versionCodeOf(info: android.content.pm.PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun confirmIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT)
}
