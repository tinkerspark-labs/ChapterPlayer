package com.chapterplayer.data.connectivity

import android.content.Context
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AndroidConnectivityMonitorTest {

    @Test
    fun `everyone watching the network shares one listener and it goes when they leave`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val system = shadowOf(context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
        val monitor = AndroidConnectivityMonitor(context, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        val before = system.networkCallbacks.size

        val watching: List<Job> = List(3) { monitor.isOnline.launchIn(backgroundScope) } +
            List(3) { monitor.currentNetwork.launchIn(backgroundScope) }
        testScheduler.runCurrent()
        assertEquals(before + 2, system.networkCallbacks.size)

        watching.forEach { it.cancel() }
        testScheduler.runCurrent()
        assertEquals(before, system.networkCallbacks.size)
    }
}
