package com.example

import android.content.Context
import com.example.core.AppHost
import com.example.core.CaptureFeedback
import com.example.core.ChromeLauncher
import com.example.core.PermissionStatusProvider
import com.example.core.SessionController
import com.example.core.SessionRepository
import com.example.core.SettingsRepository
import com.example.data.DataStoreSettingsRepository
import com.example.data.RoomSessionRepository
import com.example.data.SessionDatabase
import com.example.platform.ChromePermissionProvider
import com.example.platform.DinoCaptureService
import com.example.platform.DinoSessionCoordinator
import com.example.platform.FeedbackManager

/**
 * Manual dependency-injection container wiring core, vision, data, and platform layers.
 * Implements [AppHost] so platform services never depend directly on Application/Activity classes.
 */
class AppContainer(context: Context) : AppHost {
    private val appContext = context.applicationContext

    val sessionDatabase: SessionDatabase = SessionDatabase.getInstance(appContext)
    val sessionRepository: SessionRepository = RoomSessionRepository(sessionDatabase.sessionDao())
    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(appContext)

    private val chromePermissionProvider = ChromePermissionProvider(appContext)
    val permissionStatusProvider: PermissionStatusProvider = chromePermissionProvider
    override val chromeLauncher: ChromeLauncher = chromePermissionProvider

    val feedbackManager: CaptureFeedback = FeedbackManager(appContext)

    override val sessionController: SessionController = DinoSessionCoordinator(
        sessionRepository = sessionRepository,
        settingsRepository = settingsRepository,
        permissionProvider = permissionStatusProvider,
        feedbackManager = feedbackManager,
    ).also { coord ->
        coord.onReleaseCaptureRequested = {
            DinoCaptureService.sendAction(appContext, DinoCaptureService.ACTION_RELEASE_ONLY)
        }
    }

    override val mainActivityClassName: String = MainActivity::class.java.name
}
