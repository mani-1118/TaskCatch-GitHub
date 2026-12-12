package com.taskcatch.reminder;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.taskcatch.TaskCatchApp;
import com.taskcatch.data.Task;
import com.taskcatch.ui.TaskEditActivity;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * Handles Approve, Pick Suggested Time, and Reject actions from TaskCatch approval notifications.
 */
public class ApprovalReceiver extends BroadcastReceiver {
    public static final String EXTRA_TASK_ID = "task_id";
    public static final String EXTRA_SUGGESTED_TIME = "suggested_time";
    public static final String ACTION_APPROVE = "com.taskcatch.APPROVE_TASK";
    public static final String ACTION_PICK_TIME = "com.taskcatch.APPROVE_PICK_TIME";
    public static final String ACTION_REJECT = "com.taskcatch.REJECT_TASK";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        TaskCatchApp app = (TaskCatchApp) context.getApplicationContext();
        long taskId = intent.getLongExtra(EXTRA_TASK_ID, 0);
        long userId = app.auth.currentUserId();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        int notifId = ApprovalNotifier.notificationId(taskId);

        if (userId == 0 || taskId == 0) {
            if (taskId > 0) manager.cancel(notifId);
            return;
        }

        Task task = app.tasks.find(userId, taskId);
        if (task == null) {
            manager.cancel(notifId);
            return;
        }

        String action = intent.getAction();
        if (ACTION_REJECT.equals(action)) {
            app.taskService.reject(task);
            app.tasks.updateNotificationAction(userId, taskId, "REJECTED");
            manager.cancel(notifId);
        } else if (ACTION_PICK_TIME.equals(action)) {
            String hhmm = intent.getStringExtra(EXTRA_SUGGESTED_TIME);
            if (hhmm != null && !hhmm.isEmpty()) {
                applyTime(task, hhmm);
                task.timeConfirmed = true;
                task.needsReview = false;
                if (task.dueAt > 0 && task.dueAt <= System.currentTimeMillis()) {
                    // Time already passed today; open editor so user picks future date/time.
                    openEditor(context, task.id);
                    return;
                }
                app.taskService.approve(task);
                app.tasks.updateNotificationAction(userId, taskId, "APPROVED_SUGGESTED");
                manager.cancel(notifId);
            }
        } else if (ACTION_APPROVE.equals(action)) {
            // Never confirm a vague or uncertain time silently.
            if (!task.timeConfirmed || task.needsReview
                    || (task.dueAt > 0 && task.dueAt <= System.currentTimeMillis())) {
                openEditor(context, task.id);
                return;
            }
            app.taskService.approve(task);
            app.tasks.updateNotificationAction(userId, taskId, "APPROVED");
            manager.cancel(notifId);
        }
    }

    private static void applyTime(Task task, String hhmm) {
        String[] parts = hhmm.split(":");
        if (parts.length != 2) return;
        LocalTime picked = LocalTime.of(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
        ZoneId zone = ZoneId.systemDefault();
        LocalDate date = task.dueAt > 0
                ? Instant.ofEpochMilli(task.dueAt).atZone(zone).toLocalDate()
                : LocalDate.now(zone);
        long candidate = date.atTime(picked).atZone(zone).toInstant().toEpochMilli();
        if (task.dueAt == 0 && candidate <= System.currentTimeMillis()) {
            candidate = date.plusDays(1).atTime(picked).atZone(zone).toInstant().toEpochMilli();
        }
        task.dueAt = candidate;
    }

    private static void openEditor(Context context, long taskId) {
        Intent edit = TaskEditActivity.intent(context, taskId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        context.startActivity(edit);
    }
}
