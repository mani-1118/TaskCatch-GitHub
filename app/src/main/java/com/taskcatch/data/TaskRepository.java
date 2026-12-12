package com.taskcatch.data;

import android.content.ContentValues;
import android.database.Cursor;

import com.taskcatch.nlp.Intent;
import com.taskcatch.nlp.Priority;

import java.util.ArrayList;
import java.util.List;

public final class TaskRepository {
    public static final class NotificationRecord {
        public long id;
        public long userId;
        public String source = "";
        public String summary = "";
        public String fingerprint = "";
        public long receivedAt;
        public String actionTaken = "";
        public long taskId;
    }

    private final Database database;

    public TaskRepository(Database database) { this.database = database; }

    /** Inserts or updates, and returns the task id. */
    public long save(Task t) {
        long now = System.currentTimeMillis();
        if (t.createdAt == 0) t.createdAt = now;
        t.updatedAt = now;
        ContentValues v = new ContentValues();
        v.put("user_id", t.userId);
        v.put("title", t.title);
        v.put("message", t.message);
        v.put("source", t.source);
        v.put("category_id", t.categoryId);
        v.put("intent", t.intent == null ? Intent.TASK.name() : t.intent.name());
        v.put("priority", t.priority.name());
        v.put("priority_manual", t.priorityManual ? 1 : 0);
        v.put("priority_reason", t.priorityReason == null ? "" : t.priorityReason);
        v.put("status", t.status.name());
        v.put("due_at", t.dueAt);
        v.put("time_confirmed", t.timeConfirmed ? 1 : 0);
        v.put("needs_review", t.needsReview ? 1 : 0);
        v.put("suggested_times", t.suggestedTimes == null ? "" : t.suggestedTimes);
        v.put("interpreted_date_note", t.interpretedDateNote == null ? "" : t.interpretedDateNote);
        v.put("detected_language", t.detectedLanguage == null ? "English" : t.detectedLanguage);
        v.put("reminder_lead", t.reminderLeadMinutes);
        v.put("reminder_offsets", t.reminderOffsets == null ? "" : t.reminderOffsets);
        v.put("duration_minutes", Math.max(5, t.durationMinutes));
        v.put("calendar_event_id", t.calendarEventId);
        v.put("details", t.details == null ? "" : t.details);
        v.put("fingerprint", t.fingerprint == null ? "" : t.fingerprint);
        v.put("recurrence_rule", t.recurrenceRule == null ? Task.RecurrenceRule.NONE.name() : t.recurrenceRule.name());
        v.put("recurrence_interval", Math.max(1, t.recurrenceInterval));
        v.put("recurrence_days", t.recurrenceDays == null ? "" : t.recurrenceDays);
        v.put("recurrence_paused", t.recurrencePaused ? 1 : 0);
        v.put("recurrence_end_at", t.recurrenceEndAt);
        v.put("parent_task_id", t.parentTaskId);
        v.put("source_received_at", t.sourceReceivedAt);
        v.put("forgotten_dismissed_at", t.forgottenDismissedAt);
        v.put("forgotten_snoozed_until", t.forgottenSnoozedUntil);
        v.put("forgotten_alerted_at", t.forgottenAlertedAt);
        v.put("updated_at", t.updatedAt);

        if (t.id == 0) {
            v.put("created_at", t.createdAt);
            t.id = database.getWritableDatabase().insertOrThrow("tasks", null, v);
        } else {
            database.getWritableDatabase().update("tasks", v, "id=?", args(t.id));
        }
        return t.id;
    }

    /** Returns null when the task does not exist or belongs to someone else. */
    public Task find(long userId, long taskId) {
        List<Task> found = query("user_id=? AND id=?", args(userId, taskId), null);
        return found.isEmpty() ? null : found.get(0);
    }

    public List<Task> allForUser(long userId) {
        return query("user_id=? AND status!=?", args(userId, Task.Status.REJECTED.name()),
                "due_at=0, due_at, created_at DESC");
    }

    public List<Task> byStatus(long userId, Task.Status status) {
        // Undated tasks sort after dated ones.
        return query("user_id=? AND status=?", args(userId, status.name()),
                "due_at=0, due_at, created_at DESC");
    }

    public boolean seenRecently(long userId, String fingerprint, long since) {
        boolean inTasks = !query("user_id=? AND fingerprint=? AND created_at>?",
                args(userId, fingerprint, since), null).isEmpty();
        if (inTasks) return true;
        try (Cursor c = database.getReadableDatabase().rawQuery(
                "SELECT 1 FROM notification_history WHERE user_id=? AND fingerprint=? AND received_at>?",
                args(userId, fingerprint, since))) {
            return c.moveToFirst();
        }
    }

    public long logNotification(long userId, String source, String summary,
                                String fingerprint, long receivedAt, String actionTaken, long taskId) {
        ContentValues v = new ContentValues();
        v.put("user_id", userId);
        v.put("source", source == null ? "" : source);
        v.put("summary", summary == null ? "" : summary);
        v.put("fingerprint", fingerprint == null ? "" : fingerprint);
        v.put("received_at", receivedAt);
        v.put("action_taken", actionTaken == null ? "NOTIFIED" : actionTaken);
        v.put("task_id", taskId);
        return database.getWritableDatabase().insert("notification_history", null, v);
    }

    public void updateNotificationAction(long userId, long taskId, String actionTaken) {
        ContentValues v = new ContentValues();
        v.put("action_taken", actionTaken);
        database.getWritableDatabase().update("notification_history", v,
                "user_id=? AND task_id=?", args(userId, taskId));
    }

    public List<NotificationRecord> recentNotifications(long userId, int limit) {
        List<NotificationRecord> out = new ArrayList<>();
        try (Cursor c = database.getReadableDatabase().rawQuery(
                "SELECT id, user_id, source, summary, fingerprint, received_at, action_taken, task_id "
                        + "FROM notification_history WHERE user_id=? ORDER BY received_at DESC LIMIT ?",
                args(userId, limit))) {
            while (c.moveToNext()) {
                NotificationRecord r = new NotificationRecord();
                r.id = c.getLong(0);
                r.userId = c.getLong(1);
                r.source = c.getString(2);
                r.summary = c.getString(3);
                r.fingerprint = c.getString(4);
                r.receivedAt = c.getLong(5);
                r.actionTaken = c.getString(6);
                r.taskId = c.getLong(7);
                out.add(r);
            }
        }
        return out;
    }

    public void delete(long taskId) {
        database.getWritableDatabase().delete("tasks", "id=?", args(taskId));
    }

    private static String[] args(Object... values) {
        String[] out = new String[values.length];
        for (int i = 0; i < values.length; i++) out[i] = String.valueOf(values[i]);
        return out;
    }

    private List<Task> query(String where, String[] args, String order) {
        List<Task> out = new ArrayList<>();
        try (Cursor c = database.getReadableDatabase().query("tasks", null, where, args, null, null, order)) {
            while (c.moveToNext()) {
                Task t = new Task();
                t.id = c.getLong(c.getColumnIndexOrThrow("id"));
                t.userId = c.getLong(c.getColumnIndexOrThrow("user_id"));
                t.title = c.getString(c.getColumnIndexOrThrow("title"));
                t.message = c.getString(c.getColumnIndexOrThrow("message"));
                t.source = c.getString(c.getColumnIndexOrThrow("source"));
                t.categoryId = c.getLong(c.getColumnIndexOrThrow("category_id"));
                t.intent = safeEnum(Intent.class, c.getString(c.getColumnIndexOrThrow("intent")), Intent.TASK);
                t.priority = safeEnum(Priority.class, c.getString(c.getColumnIndexOrThrow("priority")), Priority.MEDIUM);
                t.priorityManual = c.getInt(c.getColumnIndexOrThrow("priority_manual")) == 1;
                t.priorityReason = c.getString(c.getColumnIndexOrThrow("priority_reason"));
                t.status = safeEnum(Task.Status.class, c.getString(c.getColumnIndexOrThrow("status")), Task.Status.PENDING);
                t.dueAt = c.getLong(c.getColumnIndexOrThrow("due_at"));
                t.timeConfirmed = c.getInt(c.getColumnIndexOrThrow("time_confirmed")) == 1;
                t.needsReview = c.getInt(c.getColumnIndexOrThrow("needs_review")) == 1;
                t.suggestedTimes = c.getString(c.getColumnIndexOrThrow("suggested_times"));
                t.interpretedDateNote = c.getString(c.getColumnIndexOrThrow("interpreted_date_note"));
                t.detectedLanguage = c.getString(c.getColumnIndexOrThrow("detected_language"));
                t.reminderLeadMinutes = c.getInt(c.getColumnIndexOrThrow("reminder_lead"));
                t.reminderOffsets = c.getString(c.getColumnIndexOrThrow("reminder_offsets"));
                t.durationMinutes = c.getInt(c.getColumnIndexOrThrow("duration_minutes"));
                t.calendarEventId = c.getLong(c.getColumnIndexOrThrow("calendar_event_id"));
                t.details = c.getString(c.getColumnIndexOrThrow("details"));
                t.fingerprint = c.getString(c.getColumnIndexOrThrow("fingerprint"));
                t.recurrenceRule = safeEnum(Task.RecurrenceRule.class,
                        c.getString(c.getColumnIndexOrThrow("recurrence_rule")), Task.RecurrenceRule.NONE);
                t.recurrenceInterval = Math.max(1, c.getInt(c.getColumnIndexOrThrow("recurrence_interval")));
                t.recurrenceDays = c.getString(c.getColumnIndexOrThrow("recurrence_days"));
                t.recurrencePaused = c.getInt(c.getColumnIndexOrThrow("recurrence_paused")) == 1;
                t.recurrenceEndAt = c.getLong(c.getColumnIndexOrThrow("recurrence_end_at"));
                t.parentTaskId = c.getLong(c.getColumnIndexOrThrow("parent_task_id"));
                t.sourceReceivedAt = c.getLong(c.getColumnIndexOrThrow("source_received_at"));
                t.forgottenDismissedAt = c.getLong(c.getColumnIndexOrThrow("forgotten_dismissed_at"));
                t.forgottenSnoozedUntil = c.getLong(c.getColumnIndexOrThrow("forgotten_snoozed_until"));
                t.forgottenAlertedAt = c.getLong(c.getColumnIndexOrThrow("forgotten_alerted_at"));
                t.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
                t.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
                out.add(t);
            }
        }
        return out;
    }

    private static <E extends Enum<E>> E safeEnum(Class<E> type, String value, E fallback) {
        if (value == null || value.isEmpty()) return fallback;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
