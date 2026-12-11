package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.BatteryOptimizationHelper
import com.example.data.sms.SmsNotificationHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** Graceful behaviour on non-Pixel phones: blocked notifications, OEM autostart, maps without a maps app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NonPixelFallbacksRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun blockedNotificationsAreDetected() {
        SmsNotificationHelper(context) // creates the channels
        assertFalse(SmsNotificationHelper.areMessageNotificationsBlocked(context))

        val nm = context.getSystemService(NotificationManager::class.java)
        Shadows.shadowOf(nm).setNotificationsEnabled(false)
        assertTrue(SmsNotificationHelper.areMessageNotificationsBlocked(context))
    }

    @Test
    fun autostartButtonOnlyForMakersWithAutostartManagers() {
        for (maker in listOf("Xiaomi", "POCO", "OPPO", "realme", "OnePlus", "vivo", "samsung")) {
            assertTrue(maker, BatteryOptimizationHelper.hasOemAutostartSetting(maker))
        }
        assertFalse(BatteryOptimizationHelper.hasOemAutostartSetting("Google"))
        assertFalse(BatteryOptimizationHelper.hasOemAutostartSetting("motorola"))
    }

    @Test
    fun mapsWebFallbackKeepsThePlace() {
        assertEquals("MG Road, Bengaluru", AppIntegrationHelper.mapsWebFallbackQuery("geo:0,0?q=MG%20Road%2C%20Bengaluru"))
        assertEquals("12.97,77.59", AppIntegrationHelper.mapsWebFallbackQuery("geo:12.97,77.59"))
        assertNull(AppIntegrationHelper.mapsWebFallbackQuery("geo:0,0"))
        assertNull(AppIntegrationHelper.mapsWebFallbackQuery("https://maps.google.com/?q=x"))
    }
}
