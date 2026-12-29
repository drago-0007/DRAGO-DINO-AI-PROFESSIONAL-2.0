package com.example

import android.app.Application
import com.example.core.AppHost
import com.example.core.ChromeLauncher
import com.example.core.SessionController

class DragoDinoApplication : Application(), AppHost {

    lateinit var container: AppContainer
        private set

    override val sessionController: SessionController
        get() = container.sessionController

    override val chromeLauncher: ChromeLauncher
        get() = container.chromeLauncher

    override val mainActivityClassName: String
        get() = container.mainActivityClassName

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
