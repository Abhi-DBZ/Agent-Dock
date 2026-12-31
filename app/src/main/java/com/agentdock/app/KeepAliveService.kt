package com.agentdock.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.agentdock.app.chat.Ask
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.Words
import com.agentdock.app.data.GitHub

/** Keeps Claude working while the app is in the background or the phone is locked. Runs only while something is open. */
class KeepAliveService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = intent?.getIntExtra(COUNT, 0) ?: 0
        startForeground(ID, Notices.running(this, n, intent?.getBooleanExtra(BUILD, false) == true))
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AgentDock:session")
                .apply { setReferenceCounted(false); acquire(MAX_HOLD_MS) }
            clock.postDelayed(again, AGAIN_MS)
        } else if (app.needsPower()) wake?.acquire(MAX_HOLD_MS)
        return START_NOT_STICKY
    }

    private val clock = Handler(Looper.getMainLooper())
    /** While something is really being done, the time starts over, however long it takes. */
    private val again = object : Runnable {
        override fun run() {
            if (app.needsPower()) wake?.acquire(MAX_HOLD_MS)
            clock.postDelayed(this, AGAIN_MS)
        }
    }

    override fun onDestroy() {
        clock.removeCallbacks(again)
        runCatching { wake?.release() }
        wake = null
        super.onDestroy()
    }

    companion object {
        private const val ID = 1
        private const val COUNT = "count"
        private const val BUILD = "build"
        /** Safety cap: the wake lock lets go after 6 hours without work, even if a session was forgotten. */
        private const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L
        private const val AGAIN_MS = 30 * 60 * 1000L

        fun start(ctx: Context, sessions: Int, build: Boolean = false) {
            runCatching { ctx.startForegroundService(Intent(ctx, KeepAliveService::class.java).putExtra(COUNT, sessions).putExtra(BUILD, build)) }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, KeepAliveService::class.java)) }
    }
}

object Notices {
    private const val RUNNING = "running"
    private const val ATTENTION = "attention"
    private const val ATTENTION_ID = 2
    private const val BUILDS = "builds"
    private const val BUILD_ID = 3

    private fun manager(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

    private fun open(ctx: Context) = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun running(ctx: Context, sessions: Int, build: Boolean = false): Notification {
        manager(ctx).createNotificationChannel(
            NotificationChannel(RUNNING, "Running", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while a session is open"
                setShowBadge(false)
            }
        )
        return Notification.Builder(ctx, RUNNING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (sessions == 0) (if (build) "Waiting for GitHub's build" else "Setting up") else if (sessions == 1) "Claude is working" else "Claude is working in $sessions places")
            .setContentText("AgentDock keeps running in the background")
            .setOngoing(true)
            .setContentIntent(open(ctx))
            .build()
    }

    private fun channel(ctx: Context) = manager(ctx).createNotificationChannel(
        NotificationChannel(ATTENTION, "Claude needs you", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "When Claude finishes or asks for permission while you are in another app"
        }
    )

    private fun plain(ctx: Context, title: String, text: String) = Notification.Builder(ctx, ATTENTION)
        .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text).setAutoCancel(true)

    /** A terminal wants attention. */
    fun bell(ctx: Context, name: String) {
        channel(ctx)
        manager(ctx).notify(ATTENTION_ID, plain(ctx, "Claude is waiting for you", name).setContentIntent(open(ctx)).build())
    }

    /**
     * A chat finished or waits for an answer; each chat has its own notice. A request shows what it is about and can be
     * answered here, but a locked phone shows only that something waits, and with the app lock on that is all it ever says.
     */
    fun attention(ctx: Context, chat: Chat, finished: Boolean) {
        channel(ctx)
        val locked = ctx.app.settings.lock.value
        val where = if (Chats.isQuick(chat.project)) "Tap to open the chat" else chat.project
        val title = if (finished) "Claude is done" else "Claude is waiting for you"
        val ask = chat.state.value.asks.firstOrNull().takeIf { !finished && !locked }
        val b = plain(ctx, title, where).setContentIntent(PendingIntent.getActivity(ctx, 0, chatIntent(ctx, chat.project, chat.id), FLAGS))
        if (ask != null) {
            val risks = Words.risks(ask).joinToString("") { it.title + (if (it.about.isEmpty()) "" else ": ${it.about}") + "\n" }
            val what = (risks + Words.detail(ask.tool, ask.input)).take(600)
            b.setContentTitle(Words.ask(ask)).setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(plain(ctx, title, where).build())
            if (what.isNotBlank()) b.setContentText(what).setStyle(Notification.BigTextStyle().bigText(what))
            // Questions and plans need more than yes or no. A change to a file isn't shown here, so it is looked at in the app.
            if (what.isNotBlank() && !ask.isQuestion && !ask.isPlan) {
                b.addAction(action(ctx, chat, ask, "Allow", true)).addAction(action(ctx, chat, ask, "Don't allow", false))
            }
        }
        manager(ctx).notify(chat.id, ATTENTION_ID, b.build())
    }

    /** GitHub has finished building something that was pushed from here. Tapping it opens the build's page. */
    fun build(ctx: Context, o: GitHub.Outcome) {
        manager(ctx).createNotificationChannel(NotificationChannel(BUILDS, "GitHub builds", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "When a build is done after a push"
        })
        val page = if (o.url.startsWith("https://github.com/")) PendingIntent.getActivity(ctx, 0, Intent(Intent.ACTION_VIEW, Uri.parse(o.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS) else open(ctx)
        manager(ctx).notify(o.repo, BUILD_ID, Notification.Builder(ctx, BUILDS).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(when (o.state) { "success" -> "Build passed"; "cancelled" -> "Build was cancelled"; else -> "Build failed" })
            .setContentText(if (ctx.app.settings.lock.value) "Tap for details" else "${o.repo}, branch ${o.branch}. Tap for details")
            .setAutoCancel(true).setContentIntent(page).build())
    }

    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private fun action(ctx: Context, chat: Chat, ask: Ask, text: String, yes: Boolean) = Notification.Action.Builder(null, text,
        PendingIntent.getBroadcast(ctx, 0, Intent(ctx, AnswerReceiver::class.java)
            .setData(Uri.fromParts("agentdock", "answer/${chat.id}/$yes", ask.id)), FLAGS)
    ).apply { if (Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(true) }.build()

    /** Opens one chat; without [project], a new one. */
    fun chatIntent(ctx: Context, project: String?, id: String?): Intent = Intent(ctx, MainActivity::class.java)
        .setAction(MainActivity.SHOW_CHAT).setData(Uri.parse("agentdock:chat/${project ?: "new"}/${id.orEmpty()}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun clear(ctx: Context, chatId: String) = manager(ctx).cancel(chatId, ATTENTION_ID)

    fun clearAttention(ctx: Context) = manager(ctx).activeNotifications.filter { it.id == ATTENTION_ID }.forEach { manager(ctx).cancel(it.tag, it.id) }
}

/** The Allow and Don't allow buttons of a notice. An answer only counts for the very request that was shown. */
class AnswerReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val (_, chatId, yes) = intent.data?.schemeSpecificPart?.split('/')?.takeIf { it.size == 3 } ?: return
        val chat = ctx.app.chats.open.value.values.firstOrNull { it.id == chatId }
        val ask = chat?.state?.value?.asks?.firstOrNull { it.id == intent.data?.fragment }
        if (chat != null && ask != null) if (yes == "true") chat.allow(ask) else chat.deny(ask) else Notices.clear(ctx, chatId)
    }
}
