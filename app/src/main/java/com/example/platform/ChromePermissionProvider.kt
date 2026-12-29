package com.example.platform

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.example.domain.PermissionSnapshot
import com.example.domain.PermissionStatusProvider

enum class ChromeLaunchResult {
    OPENED_DINO_INTENT,
    OPENED_CHROME_HOME_ONLY,
    CHROME_NOT_INSTALLED,
    LAUNCH_FAILED,
}

class ChromePermissionProvider(
    private val context: Context,
) : PermissionStatusProvider {

    override fun snapshot(projectionActive: Boolean): PermissionSnapshot {
        val chromePkg = findInstalledChromePackage()
        val serviceBound = DinoAccessibilityService.isConnected.value
        val accessibilitySettingOn = isAccessibilityServiceEnabled()
        val notifGranted = isNotificationPermissionGranted()
        val supportedLayout = isSupportedScreenLayout()
        return PermissionSnapshot(
            chromeInstalled = chromePkg != null,
            chromePackageName = chromePkg,
            accessibilityEnabled = accessibilitySettingOn,
            accessibilityConnected = serviceBound,
            overlayPermissionGranted = canDrawOverlays(),
            notificationGranted = notifGranted,
            projectionActive = projectionActive,
            chromeInForeground = DinoAccessibilityService.isChromeForeground.value,
            serviceAvailable = isAccessibilityServiceDeclared(),
            androidApiSupported = true, // minSdk = 24 guarantees API >= N
            supportedScreenLayout = supportedLayout,
        )
    }

    private fun isAccessibilityServiceDeclared(): Boolean = runCatching {
        val component = ComponentName(context, DinoAccessibilityService::class.java)
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getServiceInfo(component, PackageManager.ComponentInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getServiceInfo(component, 0)
        }
        true
    }.getOrDefault(false)

    fun canDrawOverlays(): Boolean = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    private fun isSupportedScreenLayout(): Boolean {
        val wm = context.getSystemService(WindowManager::class.java) ?: return true
        val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay?.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
        if (w < 320 || h < 320) return false
        val aspect = w.toFloat() / h.toFloat()
        return aspect in 0.35f..3.2f
    }

    fun findInstalledChromePackage(): String? {
        val pm = context.packageManager
        for (pkg in DinoAccessibilityService.CHROME_PACKAGES) {
            val installed = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
            }.isSuccess
            if (installed) return pkg
        }
        return null
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val expected = ComponentName(context, DinoAccessibilityService::class.java).flattenToString()
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(enabledServices) }
        while (splitter.hasNext()) {
            if (splitter.next().equals(expected, ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    private fun isNotificationPermissionGranted(): Boolean {
        val systemEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (!systemEnabled) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    /**
     * Attempts to launch Google Chrome directly at chrome://dino.
     * Note: Chrome Mobile versions may block external apps from opening internal chrome:// URLs.
     * Falls back to Chrome's main launcher activity and returns an honest ChromeLaunchResult.
     */
    fun openChromeDino(): ChromeLaunchResult {
        val pkg = findInstalledChromePackage() ?: return ChromeLaunchResult.CHROME_NOT_INSTALLED
        val dinoIntent = Intent(Intent.ACTION_VIEW, CHROME_DINO_URL.toUri()).apply {
            setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openedDino = runCatching {
            context.startActivity(dinoIntent)
            true
        }.getOrDefault(false)
        if (openedDino) {
            return ChromeLaunchResult.OPENED_DINO_INTENT
        }
        return if (openChrome()) {
            ChromeLaunchResult.OPENED_CHROME_HOME_ONLY
        } else {
            ChromeLaunchResult.LAUNCH_FAILED
        }
    }

    fun openChrome(): Boolean {
        val pkg = findInstalledChromePackage() ?: return false
        return runCatching {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: return false
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    fun openAccessibilitySettings(): Boolean = runCatching {
        context.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        true
    }.getOrDefault(false)

    fun openNotificationSettings(): Boolean = runCatching {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    fun openAppInfo(): Boolean = runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        true
    }.getOrDefault(false)

    fun copyChromeDinoUrl(): Boolean = runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return false
        cm.setPrimaryClip(ClipData.newPlainText("Chrome Dino URL", CHROME_DINO_URL))
        true
    }.getOrDefault(false)

    companion object {
        const val CHROME_DINO_URL = "chrome://dino"
    }
}
