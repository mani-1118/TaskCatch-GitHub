package com.taskcatch.data;

import com.taskcatch.nlp.Intent;
import com.taskcatch.nlp.Priority;

public final class Task {
    public enum Status { PENDING, SCHEDULED, DONE, REJECTED }

    public enum RecurrenceRule { NONE, DAILY, WEEKDAYS, WEEKLY, MONTHLY, CUSTOM }

    public long id;
    public long userId;
    public String title = "";
    /** The original message, empty for tasks typed by hand. */
    public String message = "";
    /** Package name of the app it came from, empty for manual entry. */
    public String source = "";
    public long categoryId;
    public Intent intent = Intent.TASK;
    public Priority priority = Priority.MEDIUM;
    public boolean priorityManual;
    public String priorityReason = "";
    public Status status = Status.PENDING;
    /** Epoch milliseconds; 0 when the task has no date. */
    public long dueAt;
    /** False when a vague time like "in the evening" needs explicit user confirmation. */
    public boolean timeConfirmed = true;
    public boolean needsReview;
    /** Comma-separated HH:mm suggestions, e.g. "16:00,17:00,18:00". */
    public String suggestedTimes = "";
    public String interpretedDateNote = "";
    public String detectedLanguage = "English";
    public int reminderLeadMinutes;
    /** Comma-separated advance offsets in minutes, plus optional "DAILY_UNTIL". */
    public String reminderOffsets = "";
    public int durationMinutes = 30;
    public long calendarEventId;
    /** One entity per line. */
    public String details = "";
    public String fingerprint = "";

    public RecurrenceRule recurrenceRule = RecurrenceRule.NONE;
    public int recurrenceInterval = 1;
    /** Comma-separated ISO day-of-week numbers (1=Mon..7=Sun). */
    public String recurrenceDays = "";
    public boolean recurrencePaused;
    public long recurrenceEndAt;
    public long parentTaskId;

    public long sourceReceivedAt;
    public long forgottenDismissedAt;
    public long forgottenSnoozedUntil;
    public long forgottenAlertedAt;
    public long createdAt;
    public long updatedAt;

    public boolean isRecurring() {
        return recurrenceRule != null && recurrenceRule != RecurrenceRule.NONE;
    }

    public boolean isCapturedCommitment() {
        return !source.isEmpty() || !message.isEmpty();
    }
}
