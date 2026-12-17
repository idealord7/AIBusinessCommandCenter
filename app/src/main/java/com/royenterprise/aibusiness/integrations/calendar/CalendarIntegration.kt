package com.royenterprise.aibusiness.integrations.calendar

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Creates follow-up events in Google Calendar (device calendar provider).
 * Uses the primary visible calendar when available.
 */
@Singleton
class CalendarIntegration @Inject constructor(
    @ApplicationContext private val context: Context
) {
    data class CalendarResult(val success: Boolean, val message: String, val eventId: Long? = null)

    fun hasPermission(): Boolean {
        val read = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        val write = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
        return read && write
    }

    fun createFollowUpEvent(
        title: String,
        description: String,
        dueDate: String,
        reminderMinutesBefore: Int = 120
    ): CalendarResult {
        if (!hasPermission()) return CalendarResult(false, "Calendar permission not granted")
        val calendarId = getPrimaryCalendarId() ?: return CalendarResult(false, "No writable calendar found on device")
        val startMillis = parseDateToMillis(dueDate) ?: return CalendarResult(false, "Invalid due date: $dueDate")
        val endMillis = startMillis + 60 * 60 * 1000

        val values = ContentValues().apply {
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DESCRIPTION, description)
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.HAS_ALARM, 1)
        }
        val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: return CalendarResult(false, "Failed to create calendar event")
        val eventId = uri.lastPathSegment?.toLongOrNull()

        if (eventId != null) {
            val reminder = ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, eventId)
                put(CalendarContract.Reminders.MINUTES, reminderMinutesBefore)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            }
            context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, reminder)
        }

        return CalendarResult(true, "Calendar follow-up created", eventId)
    }

    private fun getPrimaryCalendarId(): Long? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL
        )
        val cursor = context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            null,
            null,
            "${CalendarContract.Calendars.IS_PRIMARY} DESC"
        )
        cursor?.use {
            val idIdx = it.getColumnIndex(CalendarContract.Calendars._ID)
            val accessIdx = it.getColumnIndex(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)
            while (it.moveToNext()) {
                val access = if (accessIdx >= 0) it.getInt(accessIdx) else 0
                if (access >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) {
                    return if (idIdx >= 0) it.getLong(idIdx) else null
                }
            }
        }
        return null
    }

    private fun parseDateToMillis(date: String): Long? {
        val formats = listOf("yyyy-MM-dd", "dd/MM/yyyy", "MM/dd/yyyy", "dd-MM-yyyy")
        for (fmt in formats) {
            val parsed = runCatching {
                SimpleDateFormat(fmt, Locale.US).apply { isLenient = false }.parse(date.trim())
            }.getOrNull()
            if (parsed != null) {
                val cal = java.util.Calendar.getInstance().apply {
                    time = parsed
                    set(java.util.Calendar.HOUR_OF_DAY, 10)
                    set(java.util.Calendar.MINUTE, 0)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                }
                return cal.timeInMillis
            }
        }
        return null
    }
}
