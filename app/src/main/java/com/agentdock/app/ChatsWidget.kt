package com.agentdock.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.view.View
import android.widget.RemoteViews
import com.agentdock.app.chat.Doing
import com.agentdock.app.linux.Setup
import kotlin.concurrent.thread

/** The home screen widget: a button for a new chat, and the newest chats with their dots. */
class ChatsWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = refresh(ctx)

    companion object {
        private val ROWS = listOf(Triple(R.id.row1, R.id.dot1, R.id.name1), Triple(R.id.row2, R.id.dot2, R.id.name2), Triple(R.id.row3, R.id.dot3, R.id.name3))
        private val lock = Any()

        fun refresh(ctx: Context) {
            val manager = AppWidgetManager.getInstance(ctx) ?: return
            val name = ComponentName(ctx, ChatsWidget::class.java)
            if (manager.getAppWidgetIds(name).let { it == null || it.isEmpty() }) return
            thread { runCatching { synchronized(lock) { manager.updateAppWidget(name, views(ctx)) } } } // Reads files.
        }

        private fun open(ctx: Context, project: String?, id: String?) =
            PendingIntent.getActivity(ctx, 0, Notices.chatIntent(ctx, project, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        internal fun views(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget)
            v.setOnClickPendingIntent(R.id.fresh, open(ctx, null, null))
            val app = ctx.app
            // With the app lock on, names of chats stay inside the app.
            val hidden = app.settings.lock.value
            val chats = if (hidden || app.linux.setup.value !is Setup.Ready) emptyList() else app.chats.recent(3)
            v.setViewVisibility(R.id.empty, if (chats.isEmpty()) View.VISIBLE else View.GONE)
            v.setTextViewText(R.id.empty, if (hidden) "Names are hidden by the app lock" else "Your chats show up here")
            ROWS.forEachIndexed { i, (row, dot, name) ->
                val c = chats.getOrNull(i)
                v.setViewVisibility(row, if (c == null) View.GONE else View.VISIBLE)
                if (c == null) return@forEachIndexed
                val doing = Doing.of(app.chats.open.value[c.project]?.takeIf { it.id == c.id }?.state?.value, c.id in app.chats.done.value)
                v.setTextViewText(name, c.title)
                v.setTextColor(dot, doing?.colour?.toInt() ?: 0x55888888)
                v.setContentDescription(dot, when (doing) { Doing.WORKING -> "Working"; Doing.WAITING -> "Waiting for you"; Doing.DONE -> "Finished"; null -> "" })
                v.setOnClickPendingIntent(row, open(ctx, c.project, c.id))
            }
            return v
        }
    }
}
