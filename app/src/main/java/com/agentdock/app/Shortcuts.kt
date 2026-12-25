package com.agentdock.app

import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import com.agentdock.app.linux.Setup
import kotlin.concurrent.thread

/** What holding the app's icon offers: a new chat, and the newest ones. */
object Shortcuts {
    private val lock = Any()

    fun refresh(ctx: Context) {
        val app = ctx.app
        thread { runCatching { synchronized(lock) { app.getSystemService(ShortcutManager::class.java).setDynamicShortcuts(list(app)) } } } // Reads files.
    }

    internal fun list(ctx: Context): List<ShortcutInfo> {
        val app = ctx.app
        if (app.linux.setup.value !is Setup.Ready) return emptyList()
        // With the app lock on, names of chats stay inside the app.
        val chats = if (app.settings.lock.value) emptyList() else app.chats.recent(2)
        fun make(id: String, name: String, icon: Int, rank: Int, project: String?, chat: String?) = ShortcutInfo.Builder(ctx, id)
            .setShortLabel(name.ifBlank { "Chat" }).setIcon(Icon.createWithResource(ctx, icon)).setRank(rank).setIntent(Notices.chatIntent(ctx, project, chat)).build()
        return listOf(make("new", "New chat", R.drawable.shortcut_new, 0, null, null)) +
            chats.mapIndexed { i, c -> make("chat$i", c.title, R.drawable.shortcut_chat, i + 1, c.project, c.id) }
    }
}
