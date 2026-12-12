package com.taskcatch.reminder;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.format.DateFormat;

import com.taskcatch.R;
import com.taskcatch.TaskCatchApp;
import com.taskcatch.data.Task;
import com.taskcatch.ui.TaskEditActivity;

import java.util.Date;

/** Shows scheduled reminders with Mark Completed, Snooze and Open Task actions. */
public class ReminderReceiver extends BroadcastReceiver {
    static final String TASK_ID = "task";
    private static final String DONE = "com.taskcatch.DONE";
    private static final String SNOOZE = "com.taskcatch.SNOOZE";

    @Override
    public void onReceive(Context context, Intent intent) {
        TaskCatchApp app = (TaskCatchApp) context.getApplicationContext();
        long taskId = intent.getLongExtra(TASK_ID, 0);
        long userId = app.auth.currentUserId();
        Task task = userId == 0 ? null : app.tasks.find(userId, taskId);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        int notificationId = (int) taskId;
        if (task == null || task.status != Task.Status.SCHEDULED || !task.timeConfirmed) return;

        if (DONE.equals(intent.getAction())) {
            app.taskService.complete(task);
            manager.cancel(notificationId);
        } else if (SNOOZE.equals(intent.getAction())) {
            app.reminders.snooze(taskId, app.config.integer("reminder.snooze.minutes"));
            manager.cancel(notificationId);
        } else {
            show(context, app, manager, task, notificationId);
        }
    }

    private void show(Context context, TaskCatchApp app, NotificationManager manager, Task task, int id) {
        String channelId = NotificationChannels.ensureReminderChannel(context, app.userData, task.userId);
        Date due = new Date(task.dueAt);
        String when = DateFormat.getMediumDateFormat(context).format(due) + " "
                + DateFormat.getTimeFormat(context).format(due);
        Intent open = TaskEditActivity.intent(context, task.id)
                .setData(Uri.parse("taskcatch://open/" + task.id));
        PendingIntent openPending = PendingIntent.getActivity(context, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String body = context.getString(R.string.due_at, when);
        if (task.isRecurring()) {
            body += " • " + com.taskcatch.service.RecurrenceEngine.describe(task);
        }

        Notification notification = new Notification.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(task.title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(openPending)
                .addAction(action(context, task.id, DONE, R.string.action_mark_completed, 1))
                .addAction(action(context, task.id, SNOOZE, R.string.action_snooze, 2))
                .addAction(new Notification.Action.Builder(null,
                        context.getString(R.string.action_open_task), openPending).build())
                .build();
        manager.notify(id, notification);
    }

    private Notification.Action action(Context context, long taskId, String action, int label, int salt) {
        Intent intent = new Intent(context, ReminderReceiver.class)
                .setAction(action)
                .setData(Uri.parse("taskcatch://reminder/" + taskId + "/act/" + salt))
                .putExtra(TASK_ID, taskId);
        PendingIntent pending = PendingIntent.getBroadcast(context, (int) (taskId * 10 + salt), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, context.getString(label), pending).build();
    }
}
