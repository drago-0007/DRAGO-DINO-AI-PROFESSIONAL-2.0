package com.example

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.platform.ChromeLaunchResult
import com.example.platform.ChromePermissionProvider
import com.example.platform.DinoAccessibilityService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChromePermissionProviderTest {

    @Test
    fun `openChromeDino returns CHROME_NOT_INSTALLED honestly when Chrome is absent`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = ChromePermissionProvider(context)
        assertEquals(ChromeLaunchResult.CHROME_NOT_INSTALLED, provider.openChromeDino())
    }

    @Test
    fun `snapshot distinguishes accessibility setting enabled from live service bound`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expectedComponent = ComponentName(context, DinoAccessibilityService::class.java).flattenToString()
        Settings.Secure.putString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            expectedComponent,
        )

        val provider = ChromePermissionProvider(context)
        val snap = provider.snapshot(projectionActive = false)
        assertTrue(snap.accessibilityEnabled)
        assertFalse(snap.accessibilityConnected)
    }

    @Test
    fun `chrome dino url constant matches official Chrome Dino route`() {
        assertEquals("chrome://dino", ChromePermissionProvider.CHROME_DINO_URL)
    }
}
