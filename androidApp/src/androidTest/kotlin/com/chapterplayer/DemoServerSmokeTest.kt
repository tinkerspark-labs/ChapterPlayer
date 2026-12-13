package com.chapterplayer

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke test on an emulator (review R2, R41): a fresh install adds the demo server (`tools/demo-server`, run on the host
 * at port 13378; the emulator reaches the host as 10.0.2.2), picks its library, syncs, and Home shows the demo books.
 * The demo library is invented, so nothing real is involved. Run: start the demo server, then
 * `./gradlew :androidApp:connectedDebugAndroidTest` (with `ANDROID_SERIAL` set when more than one device is attached).
 */
@RunWith(AndroidJUnit4::class)
class DemoServerSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val context = instrumentation.targetContext
    private val timeout = 20_000L

    @Test
    fun addingTheDemoServerShowsItsBooksOnHome() {
        // The app starts fresh (a new emulator, or `adb shell pm clear app.tinkerspark.chapterplayer.debug` first: the test runs inside the
        // app's own process, so it cannot clear its own data). The first launch asks about notifications: decline.
        context.startActivity(
            context.packageManager.getLaunchIntentForPackage(context.packageName)!!
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        // The question is a system dialog over the app: while it shows, only it is on screen for UI Automator.
        device.wait(Until.findObject(By.res("com.android.permissioncontroller:id/permission_deny_button")), 15_000)?.click()
        assertNotNull("the welcome page", device.wait(Until.findObject(By.text("Welcome to ChapterPlayer")), timeout))

        // "Add a server" is also the title of the first step on this page: the button is the last one.
        assertNotNull("the Add a server button", device.wait(Until.findObject(By.text("Add a server")), timeout))
        device.findObjects(By.text("Add a server")).last().click()
        click(By.desc("Add server"))

        // The form: display name, address, username and password, in that order (Audiobookshelf is the default type).
        val fields = device.wait(Until.findObjects(By.clazz("android.widget.EditText")), timeout)
        assertEquals("fields on the Add Server form", 4, fields?.size)
        fields!![0].text = "Demo"
        fields[1].text = "http://10.0.2.2:13378"
        fields[2].text = "demo"
        fields[3].text = "demo"
        click(By.text("Sign in"))

        click(By.text("Save")) // the libraries step: the demo's one library is ticked
        assertNotNull("the sync result", device.wait(Until.findObject(By.textContains("8 books")), timeout))

        device.pressBack() // the Servers page, back to Home
        assertNotNull("a demo book on Home", device.wait(Until.findObject(By.textContains("The Lantern Orchard")), timeout))
    }

    private fun click(selector: androidx.test.uiautomator.BySelector) {
        val target = device.wait(Until.findObject(selector), timeout)
        assertNotNull("$selector on screen", target)
        target!!.click()
    }
}
