package com.example

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.domain.AppError
import com.example.domain.ErrorCode
import com.example.platform.DinoAccessibilityService
import com.example.platform.DinoCaptureService
import com.example.presentation.AboutScreen
import com.example.presentation.ControlScreen
import com.example.presentation.HistoryScreen
import com.example.presentation.HomeScreen
import com.example.presentation.MainViewModel
import com.example.presentation.OnboardingScreen
import com.example.presentation.SettingsScreen
import com.example.ui.theme.DragoDinoTheme
import kotlinx.coroutines.launch

private const val ROUTE_HOME = "home"
private const val ROUTE_CONTROL = "control"
private const val ROUTE_HISTORY = "history"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_ABOUT = "about"

private data class NavDestinationItem(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        val app = application as DragoDinoApplication
        MainViewModel.Factory(
            coordinator = app.coordinator,
            sessionRepository = app.sessionRepository,
            settingsRepository = app.settingsRepository,
            permissionProvider = app.permissionProvider,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DragoDinoTheme {
                DragoDinoApp(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        DinoAccessibilityService.markAppEnteredForeground()
        viewModel.refreshPermissions()
    }
}

@Composable
private fun DragoDinoApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val settingsLoaded by viewModel.settingsLoaded.collectAsStateWithLifecycle()
    val snapshot by viewModel.controlSnapshot.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val historyState by viewModel.historyState.collectAsStateWithLifecycle()

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            DinoCaptureService.startCapture(context, result.resultCode, data)
        } else {
            viewModel.coordinator.onProjectionDenied()
        }
        viewModel.refreshPermissions()
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshPermissions()
    }

    fun copyDiagnostics() {
        val error = snapshot.activeError ?: AppError(
            code = ErrorCode.GAME_NOT_DETECTED,
            diagnosticNote = snapshot.lastDetection?.diagnosticReason ?: snapshot.lastEventMessage,
        )
        val report = error.toSafeDiagnosticReport(
            appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            androidApiLevel = Build.VERSION.SDK_INT,
            engineState = snapshot.engineState,
            controlMode = snapshot.controlMode,
        )
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("DRAGO DINO AI Diagnostics", report))
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.control_diagnostics_copied))
        }
    }

    if (!settingsLoaded) {
        Box(modifier = Modifier.fillMaxSize())
        return
    }

    if (!settings.onboardingCompleted) {
        OnboardingScreen(
            reducedMotion = settings.reducedMotion,
            onComplete = { viewModel.completeOnboarding() },
        )
        return
    }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_HOME

    val destinations = remember {
        listOf(
            NavDestinationItem(ROUTE_HOME, R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
            NavDestinationItem(ROUTE_CONTROL, R.string.nav_control, Icons.Filled.Tune, Icons.Outlined.Tune, "nav_control"),
            NavDestinationItem(ROUTE_HISTORY, R.string.nav_history, Icons.Filled.History, Icons.Outlined.History, "nav_history"),
            NavDestinationItem(ROUTE_SETTINGS, R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings"),
            NavDestinationItem(ROUTE_ABOUT, R.string.nav_about, Icons.Filled.Info, Icons.Outlined.Info, "nav_about"),
        )
    }

    fun navigateTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun startProjectionRequest() {
        viewModel.coordinator.beginSessionStartup()
        val mgr = context.getSystemService(MediaProjectionManager::class.java)
        if (mgr == null) {
            viewModel.coordinator.onCaptureError(ErrorCode.UNSUPPORTED_ANDROID, "MediaProjectionManager unavailable")
            return
        }
        runCatching {
            projectionLauncher.launch(mgr.createScreenCaptureIntent())
        }.onFailure {
            viewModel.coordinator.onCaptureError(ErrorCode.UNSUPPORTED_ANDROID, "Screen capture consent unavailable")
        }
    }

    fun emergencyStop() {
        DinoCaptureService.sendAction(context, DinoCaptureService.ACTION_STOP)
        viewModel.coordinator.stopSession(reasonMessage = "Stopped via Emergency Stop")
        viewModel.refreshPermissions()
    }

    LaunchedEffect(snapshot.engineState) {
        viewModel.refreshPermissions()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        val navHost: @Composable (Modifier) -> Unit = { mod ->
            NavHost(
                navController = navController,
                startDestination = ROUTE_HOME,
                modifier = mod,
            ) {
                composable(ROUTE_HOME) {
                    HomeScreen(
                        snapshot = snapshot,
                        permissions = permissions,
                        onOpenControl = { navigateTo(ROUTE_CONTROL) },
                        onEmergencyStop = ::emergencyStop,
                        onOpenChrome = {
                            if (!viewModel.permissionProvider.openChrome()) {
                                scope.launch {
                                    snackbarHostState.showSnackbar(context.getString(R.string.home_chrome_launch_failed))
                                }
                            }
                        },
                        onOpenAccessibilitySettings = { viewModel.permissionProvider.openAccessibilitySettings() },
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.permissionProvider.openNotificationSettings()
                            }
                        },
                        onCopyDiagnostics = ::copyDiagnostics,
                        onDismissError = { viewModel.dismissError() },
                    )
                }
                composable(ROUTE_CONTROL) {
                    ControlScreen(
                        snapshot = snapshot,
                        permissions = permissions,
                        onRequestStartSession = ::startProjectionRequest,
                        onPause = {
                            DinoCaptureService.sendAction(context, DinoCaptureService.ACTION_PAUSE)
                            viewModel.coordinator.pauseSession("Paused by user")
                        },
                        onResume = {
                            DinoCaptureService.sendAction(context, DinoCaptureService.ACTION_RESUME)
                            viewModel.coordinator.resumeSession()
                        },
                        onEmergencyStop = ::emergencyStop,
                        onCopyDiagnostics = ::copyDiagnostics,
                        onDismissError = { viewModel.dismissError() },
                    )
                }
                composable(ROUTE_HISTORY) {
                    HistoryScreen(
                        state = historyState,
                        onRetry = { viewModel.retryHistory() },
                        onClearHistory = {
                            viewModel.clearHistory()
                            scope.launch {
                                snackbarHostState.showSnackbar(context.getString(R.string.history_cleared_snackbar))
                            }
                        },
                    )
                }
                composable(ROUTE_SETTINGS) {
                    SettingsScreen(
                        settings = settings,
                        onSensitivityChange = viewModel::updateSensitivity,
                        onAutoRestartChange = viewModel::updateAutoRestart,
                        onForceManualAssistChange = viewModel::updateForceManualAssist,
                        onMinCooldownChange = viewModel::updateMinCooldownMs,
                        onSoundChange = viewModel::updateSoundEnabled,
                        onHapticsChange = viewModel::updateHapticsEnabled,
                        onReducedMotionChange = viewModel::updateReducedMotion,
                        onOpenAccessibilitySettings = { viewModel.permissionProvider.openAccessibilitySettings() },
                        onOpenNotificationSettings = { viewModel.permissionProvider.openNotificationSettings() },
                        onOpenAppInfo = { viewModel.permissionProvider.openAppInfo() },
                        onResetSettingsOnly = {
                            viewModel.resetSettingsOnly()
                            scope.launch {
                                snackbarHostState.showSnackbar(context.getString(R.string.settings_reset_done))
                            }
                        },
                        onReplayOnboarding = viewModel::replayOnboarding,
                    )
                }
                composable(ROUTE_ABOUT) {
                    AboutScreen()
                }
            }
        }

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        destinations.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = null,
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
                                modifier = Modifier.testTag(item.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            if (useRail) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
                    ) {
                        destinations.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = null,
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
                                modifier = Modifier.testTag(item.testTag),
                            )
                        }
                    }
                    navHost(Modifier.weight(1f).fillMaxSize())
                }
            } else {
                navHost(Modifier.fillMaxSize().padding(innerPadding))
            }
        }
    }
}
