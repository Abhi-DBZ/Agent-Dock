package com.agentdock.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager

/** Keeps Claude working while the app is in the background or the phone is locked. Runs only while something is open. */
class KeepAliveService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = intent?.getIntExtra(COUNT, 0) ?: 0
        startForeground(ID, Notices.running(this, n))
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AgentDock:session")
                .apply { setReferenceCounted(false); acquire(MAX_HOLD_MS) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { wake?.release() }
        wake = null
        super.onDestroy()
    }

    companion object {
        private const val ID = 1
        private const val COUNT = "count"
        /** Safety cap: the wake lock lets go after 6 hours even if a session was forgotten. */
        private const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L

        fun start(ctx: Context, sessions: Int) {
            runCatching { ctx.startForegroundService(Intent(ctx, KeepAliveService::class.java).putExtra(COUNT, sessions)) }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, KeepAliveService::class.java)) }
    }
}

object Notices {
    private const val RUNNING = "running"
    private const val ATTENTION = "attention"
    private const val ATTENTION_ID = 2

    private fun manager(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

    private fun open(ctx: Context) = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun running(ctx: Context, sessions: Int): Notification {
        manager(ctx).createNotificationChannel(
            NotificationChannel(RUNNING, "Running", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while a session is open"
                setShowBadge(false)
            }
        )
        return Notification.Builder(ctx, RUNNING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (sessions == 0) "Setting up" else if (sessions == 1) "Claude is working" else "Claude is working in $sessions places")
            .setContentText("AgentDock keeps running in the background")
            .setOngoing(true)
            .setContentIntent(open(ctx))
            .build()
    }

    /** Claude finished or is waiting for an answer. Says only which project, never what was written. */
    fun attention(ctx: Context, project: String, finished: Boolean) {
        manager(ctx).createNotificationChannel(
            NotificationChannel(ATTENTION, "Claude needs you", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "When Claude finishes or asks for permission while you are in another app"
            }
        )
        manager(ctx).notify(
            ATTENTION_ID,
            Notification.Builder(ctx, ATTENTION)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(if (finished) "Claude is done" else "Claude is waiting for you")
                .setContentText(project)
                .setAutoCancel(true)
                .setContentIntent(open(ctx))
                .build(),
        )
    }

    fun clearAttention(ctx: Context) = manager(ctx).cancel(ATTENTION_ID)
}
