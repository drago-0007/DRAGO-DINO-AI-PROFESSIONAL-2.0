package com.example

import android.app.Application
import com.example.data.DataStoreSettingsRepository
import com.example.data.RoomSessionRepository
import com.example.data.SessionDatabase
import com.example.domain.SessionRepository
import com.example.domain.SettingsRepository
import com.example.platform.ChromePermissionProvider
import com.example.platform.DinoCaptureService
import com.example.platform.DinoSessionCoordinator
import com.example.platform.FeedbackManager

class DragoDinoApplication : Application() {

    lateinit var sessionDatabase: SessionDatabase
        private set
    lateinit var sessionRepository: SessionRepository
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var permissionProvider: ChromePermissionProvider
        private set
    lateinit var feedbackManager: FeedbackManager
        private set
    lateinit var coordinator: DinoSessionCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        sessionDatabase = SessionDatabase.getInstance(this)
        sessionRepository = RoomSessionRepository(sessionDatabase.sessionDao())
        settingsRepository = DataStoreSettingsRepository(this)
        permissionProvider = ChromePermissionProvider(this)
        feedbackManager = FeedbackManager(this)
        coordinator = DinoSessionCoordinator(
            sessionRepository = sessionRepository,
            settingsRepository = settingsRepository,
            permissionProvider = permissionProvider,
            feedbackManager = feedbackManager,
        ).also { coord ->
            coord.onReleaseCaptureRequested = {
                DinoCaptureService.sendAction(this, DinoCaptureService.ACTION_RELEASE_ONLY)
            }
        }
    }
}
