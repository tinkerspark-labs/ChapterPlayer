package com.chapterplayer.data.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

/** Where Android reports an install handed to PackageInstaller; not exported, the pending intent names this class. */
class InstallResultReceiver : BroadcastReceiver(), KoinComponent {
    override fun onReceive(context: Context, intent: Intent) {
        get<AndroidApkInstaller>().onResult(intent)
    }
}
