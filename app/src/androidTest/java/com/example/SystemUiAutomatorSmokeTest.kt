package com.example

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device UI Automator smoke test verifying real OS launch & SystemUI interoperability
 * for TRAISms (`com.traisms.app`). Runs via `:app:connectedDebugAndroidTest` on an emulator
 * or physical device.
 */
@RunWith(AndroidJUnit4::class)
class SystemUiAutomatorSmokeTest {

    @Test
    fun launchesMainActivityAndRendersPackageWindowInSystemUi() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val targetPackage = context.packageName

        device.pressHome()
        val launchIntent = context.packageManager.getLaunchIntentForPackage(targetPackage)
        assertNotNull("Launcher intent must exist for $targetPackage", launchIntent)
        launchIntent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)

        val launched = device.wait(Until.hasObject(By.pkg(targetPackage).depth(0)), 10_000L)
        assertTrue("Expected $targetPackage window to be visible in SystemUI", launched)
    }
}
