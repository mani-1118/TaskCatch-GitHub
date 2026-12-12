package com.taskcatch.service;

import com.taskcatch.TaskCatchApp;
import com.taskcatch.data.Task;
import com.taskcatch.data.TaskRepository;
import com.taskcatch.nlp.Category;
import com.taskcatch.nlp.ExtractionResult;
import com.taskcatch.nlp.PriorityEngine;
import com.taskcatch.reminder.ApprovalNotifier;
import com.taskcatch.security.Passwords;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * The one place where a task changes state, so reminders, recurrence, dynamic priority,
 * collision checks, calendar and learning always stay in step with the database.
 */
public final class TaskService {
    private static final String LEAD = "reminder_lead";
    public static final String CALENDAR = "calendar_id";
    public static final String WEEK_END_DAY = "week_end_day";

    private final TaskCatchApp app;

    public TaskService(TaskCatchApp app) { this.app = app; }

    public int defaultLead(long userId) {
        return (int) app.userData.preference(userId, LEAD, app.config.integer("reminder.lead.defaultMinutes"));
    }

    public void setDefaultLead(long userId, int minutes) { app.userData.setPreference(userId, LEAD, minutes); }

    public int weekEndDay(long userId) {
        int fallback = app.config.has("nlp.weekEndDay") ? app.config.integer("nlp.weekEndDay") : 5;
        return (int) app.userData.preference(userId, WEEK_END_DAY, fallback);
    }

    public void setWeekEndDay(long userId, int isoDay) {
        app.userData.setPreference(userId, WEEK_END_DAY, Math.max(1, Math.min(7, isoDay)));
    }

    /** An empty draft for manual entry. */
    public Task newTask(long userId) {
        Task task = new Task();
        task.userId = userId;
        task.reminderLeadMinutes = defaultLead(userId);
        List<Category> cats = app.userData.categories(userId);
        if (!cats.isEmpty()) task.categoryId = cats.get(0).id;
        task.timeConfirmed = true;
        return task;
    }

    /**
     * Analyses a message and stores it as a pending approval candidate (never scheduled without approval).
     *
     * @param requireActionable true for notifications; false when the user submitted the text
     * @return the new task, or null if it was not actionable or already captured
     */
    public Task capture(long userId, String source, String message, long receivedAt,
                        boolean requireActionable) {
        int max = app.config.integer("capture.maxTextLength");
        String text = message.length() > max ? message.substring(0, max) : message;
        String fingerprint = Passwords.sha256(source + '\n' + text.trim().toLowerCase(Locale.ROOT));
        long window = TimeUnit.HOURS.toMillis(app.config.integer("capture.duplicate.windowHours"));
        if (requireActionable && app.tasks.seenRecently(userId, fingerprint,
                System.currentTimeMillis() - window)) return null;

        ZoneId zone = ZoneId.systemDefault();
        ExtractionResult result = app.extractor(userId).analyze(text,
                LocalDateTime.ofInstant(Instant.ofEpochMilli(receivedAt), zone),
                app.userData.categories(userId),
                weekEndDay(userId));
        if (requireActionable && !result.actionable) return null;

        Task task = newTask(userId);
        task.title = result.title;
        task.message = text;
        task.source = source;
        task.intent = result.intent;
        task.priority = result.priority;
        task.priorityReason = result.priorityReason;
        if (result.category != null) task.categoryId = result.category.id;
        if (result.due != null) task.dueAt = result.due.atZone(zone).toInstant().toEpochMilli();
        task.timeConfirmed = result.due == null || result.timeConfirmed;
        task.needsReview = result.needsReview;
        task.suggestedTimes = String.join(",", result.suggestedTimes);
        task.interpretedDateNote = result.interpretedDateNote;
        task.detectedLanguage = result.detectedLanguage;
        task.durationMinutes = result.durationMinutes;
        task.recurrenceRule = parseRecurrence(result.recurrenceRule);
        task.recurrenceInterval = result.recurrenceInterval;
        task.recurrenceDays = result.recurrenceDays;
        task.sourceReceivedAt = receivedAt;
        task.details = String.join("\n", result.entities);
        task.fingerprint = fingerprint;
        app.tasks.save(task);

        if (!source.isEmpty()) {
            app.tasks.logNotification(userId, source, task.title, fingerprint, receivedAt, "NOTIFIED", task.id);
        }
        return task;
    }

    private static Task.RecurrenceRule parseRecurrence(String rule) {
        try {
            return Task.RecurrenceRule.valueOf(rule);
        } catch (Exception e) {
            return Task.RecurrenceRule.NONE;
        }
    }

    /** Saves the task as approved and sets its reminder and calendar event. */
    public void approve(Task task) {
        task.status = Task.Status.SCHEDULED;
        task.needsReview = false;
        if (task.dueAt == 0) task.timeConfirmed = true;
        refreshDynamicPriority(task);
        app.tasks.save(task);
        ApprovalNotifier.cancel(app, task.id);
        app.tasks.updateNotificationAction(task.userId, task.id, "APPROVED");
        app.reminders.schedule(task);

        long calendarId = app.userData.preference(task.userId, CALENDAR, 0);
        if (task.dueAt == 0 || !task.timeConfirmed) {
            removeEvent(task);
            app.tasks.save(task);
        } else if (calendarId != 0) {
            task.calendarEventId = app.calendar.save(task, calendarId);
            app.tasks.save(task);
        }
        learn(task, true);
    }

    public void reject(Task task) {
        ApprovalNotifier.cancel(app, task.id);
        app.tasks.updateNotificationAction(task.userId, task.id, "REJECTED");
        learn(task, false);
        retire(task, Task.Status.REJECTED);
    }

    /** Completes a task and spawns the next occurrence if recurring and active. */
    public Task complete(Task task) {
        ApprovalNotifier.cancel(app, task.id);
        retire(task, Task.Status.DONE);
        if (task.isRecurring() && !task.recurrencePaused) {
            long nextDue = RecurrenceEngine.nextDueMillis(task, task.dueAt);
            if (nextDue > 0) {
                Task next = newTask(task.userId);
                next.title = task.title;
                next.message = task.message;
                next.source = task.source;
                next.categoryId = task.categoryId;
                next.intent = task.intent;
                next.priority = task.priority;
                next.priorityManual = task.priorityManual;
                next.priorityReason = task.priorityReason;
                next.dueAt = nextDue;
                next.timeConfirmed = task.timeConfirmed;
                next.reminderLeadMinutes = task.reminderLeadMinutes;
                next.reminderOffsets = task.reminderOffsets;
                next.durationMinutes = task.durationMinutes;
                next.details = task.details;
                next.recurrenceRule = task.recurrenceRule;
                next.recurrenceInterval = task.recurrenceInterval;
                next.recurrenceDays = task.recurrenceDays;
                next.recurrenceEndAt = task.recurrenceEndAt;
                next.parentTaskId = task.parentTaskId > 0 ? task.parentTaskId : task.id;
                approve(next);
                return next;
            }
        }
        return null;
    }

    public void pauseRecurrence(Task task, boolean paused) {
        task.recurrencePaused = paused;
        app.tasks.save(task);
    }

    public void stopRecurrence(Task task) {
        task.recurrenceRule = Task.RecurrenceRule.NONE;
        task.recurrencePaused = false;
        task.recurrenceDays = "";
        app.tasks.save(task);
    }

    public void dismissForgotten(Task task) {
        task.forgottenDismissedAt = System.currentTimeMillis();
        app.tasks.save(task);
    }

    public void snoozeForgotten(Task task, int hours) {
        task.forgottenSnoozedUntil = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(hours);
        app.tasks.save(task);
    }

    public CollisionDetector.Result checkCollisions(long userId, Task candidate) {
        List<Task> scheduled = app.tasks.byStatus(userId, Task.Status.SCHEDULED);
        return CollisionDetector.detect(candidate, scheduled, System.currentTimeMillis());
    }

    public List<ForgottenTaskDetector.Candidate> detectForgotten(long userId) {
        int pendingDays = app.config.has("forgotten.pendingDays") ? app.config.integer("forgotten.pendingDays") : 2;
        int overdueHours = app.config.has("forgotten.overdueHours") ? app.config.integer("forgotten.overdueHours") : 12;
        List<Task> all = app.tasks.allForUser(userId);
        List<TaskRepository.NotificationRecord> history = app.tasks.recentNotifications(userId, 100);
        return ForgottenTaskDetector.detect(all, history, System.currentTimeMillis(), pendingDays, overdueHours);
    }

    public void refreshDynamicPriorities(long userId) {
        for (Task t : app.tasks.allForUser(userId)) {
            if (t.status == Task.Status.DONE || t.status == Task.Status.REJECTED || t.priorityManual) continue;
            com.taskcatch.nlp.Priority prev = t.priority;
            String prevReason = t.priorityReason == null ? "" : t.priorityReason;
            refreshDynamicPriority(t);
            if (t.priority != prev || !t.priorityReason.equals(prevReason)) {
                app.tasks.save(t);
            }
        }
    }

    private void refreshDynamicPriority(Task task) {
        if (task.priorityManual) {
            if (task.priorityReason == null || task.priorityReason.isEmpty()) {
                task.priorityReason = "Manual priority override";
            }
            return;
        }
        ZoneId zone = ZoneId.systemDefault();
        LocalDateTime now = LocalDateTime.now(zone);
        LocalDateTime due = task.dueAt > 0
                ? LocalDateTime.ofInstant(Instant.ofEpochMilli(task.dueAt), zone) : null;
        LocalDateTime created = task.createdAt > 0
                ? LocalDateTime.ofInstant(Instant.ofEpochMilli(task.createdAt), zone) : null;
        String text = (task.title + " " + task.message).trim();
        PriorityEngine.Evaluation eval = PriorityEngine.evaluate(
                text, now, due, created, app.config, null, null);
        task.priority = eval.priority;
        task.priorityReason = eval.reason;
    }

    private void retire(Task task, Task.Status status) {
        app.reminders.cancel(task.id);
        // A completed event stays in the calendar as history; a rejected one is removed.
        if (status == Task.Status.REJECTED) removeEvent(task);
        task.status = status;
        app.tasks.save(task);
    }

    public void delete(Task task) {
        ApprovalNotifier.cancel(app, task.id);
        app.reminders.cancel(task.id);
        removeEvent(task);
        app.tasks.delete(task.id);
    }

    private void removeEvent(Task task) {
        if (task.calendarEventId != 0 && app.calendar.delete(task.calendarEventId)) task.calendarEventId = 0;
    }

    private void learn(Task task, boolean wanted) {
        if (task.message.isEmpty()) return;
        String category = "";
        for (Category c : app.userData.categories(task.userId)) {
            if (c.id == task.categoryId) category = c.name;
        }
        app.userData.saveFeedback(task.userId, task.message.replace('\n', ' '),
                wanted ? "task" : "none", wanted ? category : "");
        app.retrain();
    }

    /** Sets or clears every alarm for a user (after login, logout or reboot). */
    public void syncReminders(long userId, boolean enabled) {
        for (Task task : app.tasks.byStatus(userId, Task.Status.SCHEDULED)) {
            if (enabled && task.timeConfirmed && task.dueAt > 0) app.reminders.schedule(task);
            else app.reminders.cancel(task.id);
        }
    }
}
