package com.agentdock.app.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.agentdock.app.app
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime

/** Something Claude does by itself. [days] are 1 (Monday) to 7 (Sunday); [mode] is the way of working. */
data class Task(val id: String, val name: String, val prompt: String, val hour: Int, val minute: Int, val days: Set<Int>, val mode: String, val on: Boolean = true) {
    /** The first time after [now], or null when no day is chosen. */
    fun next(now: ZonedDateTime): ZonedDateTime? = (0L..7L).map { now.toLocalDate().plusDays(it).atTime(hour, minute).atZone(now.zone) }
        .firstOrNull { it.isAfter(now) && it.dayOfWeek.value in days }

    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("prompt", prompt).put("hour", hour).put("minute", minute)
        .put("days", JSONArray(days.sorted())).put("mode", mode).put("on", on)

    companion object {
        fun list(text: String?): List<Task> = runCatching {
            val a = JSONArray(text ?: "[]")
            (0 until a.length()).map(a::getJSONObject).map { j ->
                val d = j.getJSONArray("days")
                Task(j.getString("id"), j.getString("name"), j.getString("prompt"), j.getInt("hour").coerceIn(0, 23), j.getInt("minute").coerceIn(0, 59),
                    (0 until d.length()).map(d::getInt).toSet(), j.getString("mode"), j.optBoolean("on", true))
            }
        }.getOrDefault(emptyList())
    }
}

/** The scheduled tasks. Android's alarm clock wakes the app; a phone that is off at that time skips the task. */
class Schedules(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("schedules", Context.MODE_PRIVATE)
    private val _tasks = MutableStateFlow(Task.list(prefs.getString("tasks", null)))
    val tasks: StateFlow<List<Task>> = _tasks

    fun save(t: Task) = store(_tasks.value.filter { it.id != t.id } + t)
    fun delete(id: String) = store(_tasks.value.filter { it.id != id })
    fun store(list: List<Task>) {
        _tasks.value.forEach { alarms()?.cancel(intent(it.id)) }
        _tasks.value = list.sortedBy { it.hour * 60 + it.minute }
        prefs.edit().putString("tasks", JSONArray(_tasks.value.map { it.json() }).toString()).apply()
        arm()
    }

    /** Sets the next alarm of every task. */
    fun arm() = _tasks.value.filter { it.on }.forEach { t ->
        val at = t.next(ZonedDateTime.now()) ?: return@forEach
        runCatching { alarms()?.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), intent(t.id)) }
    }

    private fun alarms() = ctx.getSystemService(AlarmManager::class.java)
    private fun intent(id: String) = PendingIntent.getBroadcast(ctx, 0, Intent(ctx, ScheduleReceiver::class.java).setData(Uri.parse("agentdock:task/$id")),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

/** Hears the alarms, and sets them again after a restart, an update or a changed clock. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.app
        val id = intent.data?.takeIf { it.scheme == "agentdock" }?.schemeSpecificPart?.removePrefix("task/")
        app.schedules.tasks.value.firstOrNull { it.id == id && it.on }?.let(app::runTask)
        app.schedules.arm()
    }
}
