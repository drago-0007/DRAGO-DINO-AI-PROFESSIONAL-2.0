package com.example

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.platform.DinoAccessibilityService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented smoke tests run on an Android emulator or physical device.
 * Verifies package identity, strict offline permission posture, launcher wiring,
 * and AccessibilityService manifest discovery/protection.
 */
@RunWith(AndroidJUnit4::class)
class AppLaunchAndNavigationTest {

    @Test
    fun packageIdentityMatchesDragoDinoAi() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.drago.dinoai", ctx.packageName)
    }

    @Test
    fun manifestExcludesInternetAndSystemAlertWindow() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val pm = ctx.packageManager
        val pkgInfo = pm.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        val requested = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse("INTERNET must NOT be declared", Manifest.permission.INTERNET in requested)
        assertFalse(
            "SYSTEM_ALERT_WINDOW must NOT be declared",
            Manifest.permission.SYSTEM_ALERT_WINDOW in requested,
        )
    }

    @Test
    fun launcherIntentResolvesToMainActivity() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val launchIntent = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        assertNotNull("Expected a launchable main activity", launchIntent)
        assertEquals(Intent.ACTION_MAIN, launchIntent!!.action)
    }

    @Test
    fun accessibilityServiceIsExportedWithBindPermission() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val component = ComponentName(ctx, DinoAccessibilityService::class.java)
        val info = ctx.packageManager.getServiceInfo(component, 0)
        assertTrue("AccessibilityService must be exported for OS discovery", info.exported)
        assertEquals(
            Manifest.permission.BIND_ACCESSIBILITY_SERVICE,
            info.permission,
        )
    }
}
