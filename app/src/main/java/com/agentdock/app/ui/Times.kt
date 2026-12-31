package com.agentdock.app.ui

import android.content.Context
import android.text.format.DateUtils
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** "Just now", "5 minutes ago", "Yesterday". */
internal fun ago(time: Long): String =
    if (System.currentTimeMillis() - time < DateUtils.MINUTE_IN_MILLIS) "Just now" else DateUtils.getRelativeTimeSpanString(time).toString()

/** "today, 7:30 AM", "tomorrow, 7:30 AM", "Sunday, 9:00 PM", or with the date when it is further away. */
internal fun dayAndTime(ctx: Context, time: Long): String {
    val days = ChronoUnit.DAYS.between(LocalDate.now(), Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate())
    val day = when (days) {
        0L -> "today"
        1L -> "tomorrow"
        -1L -> "yesterday"
        else -> DateUtils.formatDateTime(ctx, time, if (days in -6..6) DateUtils.FORMAT_SHOW_WEEKDAY else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)
    }
    return "$day, " + clock(ctx, time)
}

internal fun clock(ctx: Context, time: Long): String = DateUtils.formatDateTime(ctx, time, DateUtils.FORMAT_SHOW_TIME)
