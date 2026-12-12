package com.taskcatch.reminder;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.service.notification.StatusBarNotification;
import android.text.format.DateFormat;

import com.taskcatch.R;
import com.taskcatch.data.Task;
import com.taskcatch.data.UserData;
import com.taskcatch.ui.TaskEditActivity;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Locale;

/**
 * Posts Android system notifications when an actionable task is detected from a watched app.
 * Prevents duplicate alerts and offers selectable time suggestions when time is vague.
 */
public final class ApprovalNotifier {
    private static final int ID_OFFSET = 100_000;
    private static final DateTimeFormatter DISPLAY_TIME =
            DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault());

    private ApprovalNotifier() { }

    public static int notificationId(long taskId) {
        return ID_OFFSET + (int) (taskId % 1_000_000L);
    }

    public static void cancel(Context context, long taskId) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(notificationId(taskId));
    }

    public static void notifyCandidate(Context context, UserData userData, Task task) {
        if (task == null || task.id <= 0) return;
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;

        int notifId = notificationId(task.id);
        for (StatusBarNotification active : manager.getActiveNotifications()) {
            if (active.getId() == notifId) return; // already showing
        }

        String channelId = NotificationChannels.ensureApprovalChannel(context, userData, task.userId);
        String summary = buildSummary(context, task);

        Intent editIntent = TaskEditActivity.intent(context, task.id)
                .setData(Uri.parse("taskcatch://review/" + task.id));
        PendingIntent openPending = PendingIntent.getActivity(context, notifId, editIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = new Notification.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.notif_detected_title, task.title))
                .setContentText(summary)
                .setStyle(new Notification.BigTextStyle().bigText(summary))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(openPending);

        if (!task.timeConfirmed && task.suggestedTimes != null && !task.suggestedTimes.isEmpty()) {
            String[] times = task.suggestedTimes.split(",");
            // Offer up to 2 direct suggested time confirmation buttons + Review/Edit (tapping body) + Reject
            if (times.length >= 1 && !times[0].trim().isEmpty()) {
                builder.addAction(pickTimeAction(context, task.id, times[0].trim(), 1));
            }
            if (times.length >= 2 && !times[1].trim().isEmpty()) {
                builder.addAction(pickTimeAction(context, task.id, times[1].trim(), 2));
            }
            builder.addAction(rejectAction(context, task.id));
        } else if (task.needsReview) {
            builder.addAction(new Notification.Action.Builder(null,
                    context.getString(R.string.action_review_edit), openPending).build());
            builder.addAction(rejectAction(context, task.id));
        } else {
            builder.addAction(approveAction(context, task.id));
            builder.addAction(new Notification.Action.Builder(null,
                    context.getString(R.string.action_edit), openPending).build());
            builder.addAction(rejectAction(context, task.id));
        }

        manager.notify(notifId, builder.build());
    }

    private static String buildSummary(Context context, Task task) {
        StringBuilder sb = new StringBuilder();
        if (task.dueAt > 0 && task.timeConfirmed) {
            Date d = new Date(task.dueAt);
            sb.append(DateFormat.getMediumDateFormat(context).format(d))
                    .append(" ")
                    .append(DateFormat.getTimeFormat(context).format(d));
        } else if (task.dueAt > 0) {
            Date d = new Date(task.dueAt);
            sb.append(DateFormat.getMediumDateFormat(context).format(d))
                    .append(" • ").append(context.getString(R.string.time_needs_confirmation));
        } else {
            sb.append(context.getString(R.string.no_date));
        }
        if (!task.suggestedTimes.isEmpty() && !task.timeConfirmed) {
            sb.append("\n").append(context.getString(R.string.suggested_times_prefix))
                    .append(" ").append(formatSuggestions(task.suggestedTimes));
        }
        if (!task.interpretedDateNote.isEmpty()) {
            sb.append("\n").append(task.interpretedDateNote);
        }
        return sb.toString();
    }

    public static String formatSuggestions(String csv) {
        StringBuilder out = new StringBuilder();
        for (String raw : csv.split(",")) {
            String t = raw.trim();
            if (t.isEmpty()) continue;
            if (out.length() > 0) out.append(", ");
            out.append(formatHhmm(t));
        }
        return out.toString();
    }

    public static String formatHhmm(String hhmm) {
        try {
            String[] p = hhmm.split(":");
            return LocalTime.of(Integer.parseInt(p[0]), Integer.parseInt(p[1])).format(DISPLAY_TIME);
        } catch (Exception e) {
            return hhmm;
        }
    }

    private static Notification.Action approveAction(Context context, long taskId) {
        Intent intent = new Intent(context, ApprovalReceiver.class)
                .setAction(ApprovalReceiver.ACTION_APPROVE)
                .setData(Uri.parse("taskcatch://approve/" + taskId))
                .putExtra(ApprovalReceiver.EXTRA_TASK_ID, taskId);
        PendingIntent pending = PendingIntent.getBroadcast(context, (int) (taskId * 10 + 1), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, context.getString(R.string.approve), pending).build();
    }

    private static Notification.Action pickTimeAction(Context context, long taskId, String hhmm, int slot) {
        Intent intent = new Intent(context, ApprovalReceiver.class)
                .setAction(ApprovalReceiver.ACTION_PICK_TIME)
                .setData(Uri.parse("taskcatch://picktime/" + taskId + "/" + slot))
                .putExtra(ApprovalReceiver.EXTRA_TASK_ID, taskId)
                .putExtra(ApprovalReceiver.EXTRA_SUGGESTED_TIME, hhmm);
        PendingIntent pending = PendingIntent.getBroadcast(context, (int) (taskId * 10 + 2 + slot), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, formatHhmm(hhmm), pending).build();
    }

    private static Notification.Action rejectAction(Context context, long taskId) {
        Intent intent = new Intent(context, ApprovalReceiver.class)
                .setAction(ApprovalReceiver.ACTION_REJECT)
                .setData(Uri.parse("taskcatch://reject/" + taskId))
                .putExtra(ApprovalReceiver.EXTRA_TASK_ID, taskId);
        PendingIntent pending = PendingIntent.getBroadcast(context, (int) (taskId * 10 + 9), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, context.getString(R.string.reject), pending).build();
    }
}
