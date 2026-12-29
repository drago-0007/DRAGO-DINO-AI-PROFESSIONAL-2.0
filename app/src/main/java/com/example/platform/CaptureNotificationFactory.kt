package com.example.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.R
import com.example.core.EngineState

/**
 * Builds the foreground MediaProjection notification and channel without
 * importing concrete Activity classes from the app root layer.
 */
internal object CaptureNotificationFactory {

    private const val REQ_OPEN_APP = 10
    private const val REQ_TOGGLE = 11
    private const val REQ_STOP = 12

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                DinoCaptureService.CHANNEL_ID,
                context.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    fun build(
        context: Context,
        state: EngineState,
        mainActivityClassName: String?,
    ): Notification {
        val titleRes = when (state) {
            EngineState.RUNNING -> R.string.notification_title_running
            EngineState.PAUSED -> R.string.notification_title_paused
            EngineState.WAITING_FOR_CHROME -> R.string.notification_title_waiting
            else -> R.string.notification_title_calibrating
        }

        val launchIntent = if (!mainActivityClassName.isNullOrBlank()) {
            Intent().setClassName(context, mainActivityClassName).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        } else {
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            } ?: Intent()
        }

        val openAppIntent = PendingIntent.getActivity(
            context,
            REQ_OPEN_APP,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = PendingIntent.getService(
            context,
            REQ_STOP,
            Intent(context, DinoCaptureService::class.java).setAction(DinoCaptureService.ACTION_EMERGENCY_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val toggleAction = if (state == EngineState.PAUSED) {
            val resumeIntent = PendingIntent.getService(
                context,
                REQ_TOGGLE,
                Intent(context, DinoCaptureService::class.java).setAction(DinoCaptureService.ACTION_RESUME),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            NotificationCompat.Action(0, context.getString(R.string.notification_action_resume), resumeIntent)
        } else {
            val pauseIntent = PendingIntent.getService(
                context,
                REQ_TOGGLE,
                Intent(context, DinoCaptureService::class.java).setAction(DinoCaptureService.ACTION_PAUSE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            NotificationCompat.Action(0, context.getString(R.string.notification_action_pause), pauseIntent)
        }

        return NotificationCompat.Builder(context, DinoCaptureService.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_demon_castle_monochrome)
            .setContentTitle(context.getString(titleRes))
            .setContentText(context.getString(R.string.notification_body_local))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(toggleAction)
            .addAction(0, context.getString(R.string.notification_action_stop), stopIntent)
            .build()
    }
}
