package com.flaccuesplitter.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.flaccuesplitter.app.FlacCueSplitterApp
import com.flaccuesplitter.app.MainActivity
import com.flaccuesplitter.app.R
import com.flaccuesplitter.app.data.SplitJobPhase
import com.flaccuesplitter.app.data.SplitJobState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SplitForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runningJob: Job? = null
    private var lastNotifyMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = (application as FlacCueSplitterApp).container.splitJobController
        when (intent?.action) {
            ACTION_CANCEL -> {
                controller.requestCancel()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val initial = buildProgressNotification(controller.state.value)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        initial,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                } else {
                    startForeground(NOTIFICATION_ID, initial)
                }

                if (runningJob?.isActive != true) {
                    runningJob = scope.launch {
                        controller.executePending { state ->
                            val now = System.currentTimeMillis()
                            if (state.phase != SplitJobPhase.RUNNING || now - lastNotifyMs >= 250L) {
                                lastNotifyMs = now
                                updateNotification(state)
                            }
                        }
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        postCompletionNotification(controller.state.value)
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(state: SplitJobState) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildProgressNotification(state))
    }

    private fun postCompletionNotification(state: SplitJobState) {
        val manager = getSystemService(NotificationManager::class.java)
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = when (state.phase) {
            SplitJobPhase.FINISHED -> getString(R.string.notif_done_title)
            SplitJobPhase.CANCELLED -> getString(R.string.notif_cancelled_title)
            else -> getString(R.string.notif_failed_title)
        }
        val text = getString(
            R.string.notif_done_summary,
            state.succeededCount,
            state.failedCount,
            state.skippedCount,
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(DONE_NOTIFICATION_ID, notif) }
    }

    private fun buildProgressNotification(state: SplitJobState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SplitForegroundService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val percent = (state.overallProgress * 100).toInt().coerceIn(0, 100)
        val title = if (state.currentAlbumName.isNotBlank()) {
            getString(R.string.notif_splitting_album, state.currentAlbumName)
        } else {
            getString(R.string.notif_splitting_title)
        }
        val content = state.currentTrackName.ifBlank {
            "${state.completedTracks}/${state.totalTracks}"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(content)
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.action_cancel),
                cancelIntent,
            )
            .build()
    }

    companion object {
        const val ACTION_START = "com.flaccuesplitter.app.action.START_SPLIT"
        const val ACTION_CANCEL = "com.flaccuesplitter.app.action.CANCEL_SPLIT"
        private const val CHANNEL_ID = "split_progress_channel"
        private const val NOTIFICATION_ID = 1001
        private const val DONE_NOTIFICATION_ID = 1002
    }
}
