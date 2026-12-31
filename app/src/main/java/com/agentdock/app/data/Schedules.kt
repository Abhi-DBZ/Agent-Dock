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

/** How the last time of a task went. [time] is when it ran, or when it should have if [missed]. The chat it made is [chat] in [project]. */
data class LastRun(val time: Long, val missed: Boolean, val project: String = "", val chat: String = "")

/** The scheduled tasks. Android's alarm clock wakes the app; a phone that is off at that time skips the task, which is then shown as missed. */
class Schedules(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("schedules", Context.MODE_PRIVATE)
    private val _tasks = MutableStateFlow(Task.list(prefs.getString("tasks", null)))
    val tasks: StateFlow<List<Task>> = _tasks

    private val _last = MutableStateFlow(runCatching {
        JSONObject(prefs.getString("last", null) ?: "{}").let { o -> o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { LastRun(it.getLong("time"), it.getBoolean("missed"), it.optString("project"), it.optString("chat")) } } }
    }.getOrDefault(emptyMap()))
    /** By the id of the task. */
    val last: StateFlow<Map<String, LastRun>> = _last

    /** When the alarm of each task is set for. */
    private val due: MutableMap<String, Long> = runCatching { JSONObject(prefs.getString("due", null) ?: "{}").let { o -> o.keys().asSequence().associateWith(o::getLong) } }.getOrDefault(emptyMap()).toMutableMap()

    fun save(t: Task) = store(_tasks.value.filter { it.id != t.id } + t)
    fun delete(id: String) = store(_tasks.value.filter { it.id != id })
    @Synchronized fun store(list: List<Task>) {
        val before = _tasks.value.associateBy { it.id }
        _tasks.value.forEach { alarms()?.cancel(intent(it.id)) }
        _tasks.value = list.sortedBy { it.hour * 60 + it.minute }
        // One that was changed or switched off starts over, so its old time doesn't count as missed.
        for (t in list) before[t.id]?.let { b -> if (!t.on || !b.on || t.hour != b.hour || t.minute != b.minute || t.days != b.days) due -= t.id }
        val ids = list.map { it.id }.toSet()
        due.keys.retainAll(ids)
        _last.value = _last.value.filterKeys { it in ids }
        prefs.edit().putString("tasks", JSONArray(_tasks.value.map { it.json() }).toString()).apply()
        arm()
    }

    /** Sets the next alarm of every task, and notes which ones passed unheard. */
    @Synchronized fun arm(now: ZonedDateTime = ZonedDateTime.now()) {
        val time = now.toInstant().toEpochMilli()
        for (t in _tasks.value.filter { it.on }) {
            val was = due[t.id]
            // An alarm can come a little late. Setting it for the next time now would lose it.
            val late = was != null && was <= time && time - was < LATE_MS
            if (was != null && was <= time && !late) _last.value += t.id to LastRun(was, missed = true)
            val at = if (late) was!! else t.next(now)?.toInstant()?.toEpochMilli() ?: continue
            due[t.id] = at
            runCatching { alarms()?.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(t.id)) }
        }
        keep()
    }

    /** The task whose alarm just came, or null when it has run already. */
    @Synchronized fun claim(id: String, now: Long = System.currentTimeMillis()): Task? {
        val t = _tasks.value.firstOrNull { it.id == id && it.on } ?: return null
        // The same alarm may come twice when the app was started by it.
        if ((due[id] ?: 0) > now + EARLY_MS) return null
        due -= id
        return t
    }

    /** Notes how a task went. */
    @Synchronized fun ran(id: String, run: LastRun) {
        if (_tasks.value.none { it.id == id }) return
        _last.value += id to run
        keep()
    }

    private fun keep() = prefs.edit().putString("due", JSONObject(due.toMap()).toString())
        .putString("last", JSONObject().apply { _last.value.forEach { (k, r) -> put(k, JSONObject().put("time", r.time).put("missed", r.missed).put("project", r.project).put("chat", r.chat)) } }.toString()).apply()

    private fun alarms() = ctx.getSystemService(AlarmManager::class.java)
    private fun intent(id: String) = PendingIntent.getBroadcast(ctx, 0, Intent(ctx, ScheduleReceiver::class.java).setData(Uri.parse("agentdock:task/$id")),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private companion object {
        /** How late an alarm may be and still count. */
        const val LATE_MS = 15 * 60_000L
        const val EARLY_MS = 30_000L
    }
}

/** Hears the alarms, and sets them again after a restart, an update or a changed clock. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.app
        val id = intent.data?.takeIf { it.scheme == "agentdock" }?.schemeSpecificPart?.removePrefix("task/")
        id?.let(app.schedules::claim)?.let(app::runTask)
        app.schedules.arm()
    }
}
