package com.taskcatch.reminder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import com.taskcatch.data.Task;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class ReminderScheduler {
    private static final int MAX_SLOTS = 12;

    private final Context context;
    private final AlarmManager alarms;

    public ReminderScheduler(Context context) {
        this.context = context;
        this.alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
    }

    /** Android 12+ lets the user switch exact alarms off. */
    public boolean canBeExact() {
        return Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms();
    }

    /**
     * Schedules notifications ONLY for approved (SCHEDULED) tasks with confirmed times.
     * Supports single lead time, multiple advance offsets, "on the day", and "daily until due date".
     * Priority alone never triggers reminders.
     */
    public void schedule(Task task) {
        cancel(task.id);
        if (task.status != Task.Status.SCHEDULED || task.dueAt <= 0 || !task.timeConfirmed) {
            return;
        }
        long now = System.currentTimeMillis();
        if (task.dueAt <= now) return;

        Set<Long> triggerTimes = computeTriggerTimes(task, now);
        int slot = 0;
        for (long at : triggerTimes) {
            if (slot >= MAX_SLOTS) break;
            setAlarm(task.id, slot++, at);
        }
    }

    private Set<Long> computeTriggerTimes(Task task, long now) {
        Set<Long> times = new LinkedHashSet<>();
        boolean hasCustomOffsets = task.reminderOffsets != null && !task.reminderOffsets.trim().isEmpty();
        if (!hasCustomOffsets) {
            long at = task.dueAt - TimeUnit.MINUTES.toMillis(task.reminderLeadMinutes);
            times.add(at > now ? at : task.dueAt);
            return times;
        }

        ZoneId zone = ZoneId.systemDefault();
        for (String token : task.reminderOffsets.split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) continue;
            if ("ON_THE_DAY".equalsIgnoreCase(trimmed)) {
                LocalDate dueDate = Instant.ofEpochMilli(task.dueAt).atZone(zone).toLocalDate();
                long morning = dueDate.atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli();
                if (morning > now && morning <= task.dueAt) times.add(morning);
                else times.add(task.dueAt);
            } else if ("DAILY_UNTIL".equalsIgnoreCase(trimmed)) {
                LocalDate today = LocalDate.now(zone);
                LocalDate dueDate = Instant.ofEpochMilli(task.dueAt).atZone(zone).toLocalDate();
                LocalTime remindTime = LocalTime.of(9, 0);
                for (LocalDate d = today; !d.isAfter(dueDate) && times.size() < MAX_SLOTS - 1; d = d.plusDays(1)) {
                    long t = d.atTime(remindTime).atZone(zone).toInstant().toEpochMilli();
                    if (t > now && t <= task.dueAt) times.add(t);
                }
            } else {
                try {
                    int mins = Integer.parseInt(trimmed);
                    long at = task.dueAt - TimeUnit.MINUTES.toMillis(Math.max(0, mins));
                    if (at > now) times.add(at);
                } catch (NumberFormatException ignored) { }
            }
        }
        if (times.isEmpty()) {
            long at = task.dueAt - TimeUnit.MINUTES.toMillis(task.reminderLeadMinutes);
            times.add(at > now ? at : task.dueAt);
        }
        return times;
    }

    public void snooze(long taskId, int minutes) {
        setAlarm(taskId, 0, System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(minutes));
    }

    private void setAlarm(long taskId, int slot, long at) {
        PendingIntent pi = pending(taskId, slot);
        if (canBeExact()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    public void cancel(long taskId) {
        for (int slot = 0; slot < MAX_SLOTS; slot++) {
            alarms.cancel(pending(taskId, slot));
        }
    }

    private PendingIntent pending(long taskId, int slot) {
        Intent intent = new Intent(context, ReminderReceiver.class)
                .setData(Uri.parse("taskcatch://reminder/" + taskId + "/" + slot))
                .putExtra(ReminderReceiver.TASK_ID, taskId);
        return PendingIntent.getBroadcast(context, (int) (taskId * 100 + slot), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
