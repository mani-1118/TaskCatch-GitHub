package com.taskcatch.service;

import com.taskcatch.data.Task;
import com.taskcatch.data.TaskRepository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Identifies potentially forgotten tasks from pending/overdue tasks and notification history.
 * Respects dismissals, snoozes, and avoids duplicate flagging.
 */
public final class ForgottenTaskDetector {
    public static final class Candidate {
        public final Task task;
        public final String reason;
        public final long ageDays;

        public Candidate(Task task, String reason, long ageDays) {
            this.task = task;
            this.reason = reason;
            this.ageDays = ageDays;
        }
    }

    private ForgottenTaskDetector() { }

    public static List<Candidate> detect(List<Task> userTasks,
                                         List<TaskRepository.NotificationRecord> history,
                                         long nowMillis,
                                         int pendingThresholdDays,
                                         int overdueThresholdHours) {
        Map<Long, TaskRepository.NotificationRecord> latestNotifByTask = new HashMap<>();
        if (history != null) {
            for (TaskRepository.NotificationRecord rec : history) {
                if (rec.taskId > 0 && !latestNotifByTask.containsKey(rec.taskId)) {
                    latestNotifByTask.put(rec.taskId, rec);
                }
            }
        }

        long pendingMs = TimeUnit.DAYS.toMillis(Math.max(1, pendingThresholdDays));
        long overdueMs = TimeUnit.HOURS.toMillis(Math.max(1, overdueThresholdHours));
        List<Candidate> out = new ArrayList<>();

        for (Task task : userTasks) {
            if (task.status == Task.Status.DONE || task.status == Task.Status.REJECTED) continue;
            // Respect user dismissal unless the task was updated afterwards.
            if (task.forgottenDismissedAt > 0 && task.forgottenDismissedAt >= task.updatedAt) continue;
            if (task.forgottenSnoozedUntil > nowMillis) continue;

            long referenceStart = task.sourceReceivedAt > 0 ? task.sourceReceivedAt : task.createdAt;
            if (referenceStart <= 0) {
                TaskRepository.NotificationRecord rec = latestNotifByTask.get(task.id);
                if (rec != null) referenceStart = rec.receivedAt;
            }
            long ageMs = referenceStart > 0 ? Math.max(0, nowMillis - referenceStart) : 0;
            long ageDays = TimeUnit.MILLISECONDS.toDays(ageMs);

            if (task.status == Task.Status.SCHEDULED && task.dueAt > 0 && nowMillis - task.dueAt >= overdueMs) {
                long overdueHours = TimeUnit.MILLISECONDS.toHours(nowMillis - task.dueAt);
                String reason = overdueHours >= 24
                        ? "Overdue by " + (overdueHours / 24) + " day(s) and still incomplete"
                        : "Overdue by " + overdueHours + " hour(s) and still incomplete";
                out.add(new Candidate(task, reason, Math.max(1, overdueHours / 24)));
            } else if (task.status == Task.Status.PENDING && ageMs >= pendingMs) {
                String origin = task.isCapturedCommitment() ? "Requested in a notification " : "Pending ";
                out.add(new Candidate(task, origin + ageDays + " day(s) ago and still waiting", ageDays));
            } else if (task.status == Task.Status.SCHEDULED && task.dueAt == 0 && ageMs >= pendingMs) {
                out.add(new Candidate(task, "Saved " + ageDays + " day(s) ago without a due date", ageDays));
            }
        }
        return out;
    }
}
