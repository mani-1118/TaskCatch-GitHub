package com.taskcatch.calendar;

import android.Manifest;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;

import com.taskcatch.config.Settings;
import com.taskcatch.data.Task;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

/**
 * Google Calendar integration. Events written through Android's Calendar Provider into a
 * Google account's calendar are synced by the phone; no API key or server is involved.
 */
public final class CalendarSync {
    private final Context context;

    public CalendarSync(Context context) { this.context = context; }

    public boolean hasPermission() {
        return context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
                && context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    /** Writable calendars (id to label), Google accounts first. */
    public Map<Long, String> calendars() {
        Map<Long, String> google = new LinkedHashMap<>(), others = new LinkedHashMap<>();
        if (!hasPermission()) return google;
        String[] columns = {CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.ACCOUNT_TYPE};
        String writable = CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + ">="
                + CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR;
        try (Cursor c = context.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI,
                columns, writable, null, null)) {
            while (c != null && c.moveToNext()) {
                ("com.google".equals(c.getString(3)) ? google : others)
                        .put(c.getLong(0), c.getString(1) + " (" + c.getString(2) + ")");
            }
        }
        google.putAll(others);
        return google;
    }

    /** Creates or updates the task's event. Returns the event id, or 0 if there is none. */
    public long save(Task task, long calendarId) {
        if (!hasPermission() || task.dueAt == 0) return task.calendarEventId;
        ContentValues v = new ContentValues();
        v.put(CalendarContract.Events.TITLE, task.title);
        v.put(CalendarContract.Events.DESCRIPTION, task.message);
        v.put(CalendarContract.Events.DTSTART, task.dueAt);
        v.put(CalendarContract.Events.DTEND, end(task));
        v.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().getID());
        if (task.calendarEventId != 0 && context.getContentResolver()
                .update(event(task.calendarEventId), v, null, null) > 0) return task.calendarEventId;
        v.put(CalendarContract.Events.CALENDAR_ID, calendarId);
        Uri created = context.getContentResolver().insert(CalendarContract.Events.CONTENT_URI, v);
        return created == null ? 0 : ContentUris.parseId(created);
    }

    public boolean delete(long eventId) {
        return hasPermission() && context.getContentResolver().delete(event(eventId), null, null) > 0;
    }

    /** Opens the calendar app with the event filled in; needs no permission. */
    public Intent insertIntent(Task task) {
        return new Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, task.title)
                .putExtra(CalendarContract.Events.DESCRIPTION, task.message)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, task.dueAt)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end(task));
    }

    private long end(Task task) {
        Settings config = ((com.taskcatch.TaskCatchApp) context.getApplicationContext()).config;
        return task.dueAt + TimeUnit.MINUTES.toMillis(config.integer("calendar.event.durationMinutes"));
    }

    private static Uri event(long id) {
        return ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id);
    }
}
