package com.taskcatch.service;

import android.app.Notification;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import com.taskcatch.TaskCatchApp;
import com.taskcatch.data.Task;
import com.taskcatch.reminder.ApprovalNotifier;

/**
 * Reads only notification previews from the apps the signed-in user explicitly selected.
 * Never accesses private app databases. Shows an approval notification when an actionable
 * task is detected; never auto-schedules without user confirmation.
 */
public class CaptureListenerService extends NotificationListenerService {

    @Override
    public void onNotificationPosted(StatusBarNotification posted) {
        if (posted == null || posted.getPackageName().equals(getPackageName())) return;
        Notification notification = posted.getNotification();
        int skip = Notification.FLAG_ONGOING_EVENT | Notification.FLAG_GROUP_SUMMARY
                | Notification.FLAG_FOREGROUND_SERVICE;
        if ((notification.flags & skip) != 0) return;

        Bundle extras = notification.extras;
        if (extras != null) {
            boolean hasPicture = extras.containsKey(Notification.EXTRA_PICTURE)
                    || extras.containsKey("android.picture")
                    || extras.containsKey(Notification.EXTRA_LARGE_ICON)
                    || extras.containsKey("android.largeIcon")
                    || (notification.category != null && notification.category.equals(Notification.CATEGORY_TRANSPORT));
            String textCheck = readableText(extras);
            if (textCheck.isEmpty() || (hasPicture && textCheck.length() < 3)) return;
        }

        String text = readableText(notification.extras);
        if (text.isEmpty()) return;
        String source = posted.getPackageName();
        long receivedAt = posted.getPostTime();
        TaskCatchApp app = (TaskCatchApp) getApplication();
        app.run(() -> {
            long userId = app.auth.currentUserId();
            if (userId == 0 || !app.userData.sources(userId).contains(source)) return null;
            Task detected = app.taskService.capture(userId, source, text, receivedAt, true);
            if (detected != null) {
                ApprovalNotifier.notifyCandidate(app, app.userData, detected);
            }
            return detected;
        }, null);
    }

    /** The newest chat message if the app supplies one, otherwise the expanded or plain text. */
    static String readableText(Bundle extras) {
        if (extras == null) return "";
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages != null && messages.length > 0 && messages[messages.length - 1] instanceof Bundle) {
            CharSequence text = ((Bundle) messages[messages.length - 1]).getCharSequence("text");
            if (text != null) return text.toString().trim();
        }
        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null && lines.length > 0) return lines[lines.length - 1].toString().trim();
        CharSequence body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (body == null) body = extras.getCharSequence(Notification.EXTRA_TEXT);
        String text = body == null ? "" : body.toString().trim();
        // E-mail apps often put the request in the subject, which arrives as the text line.
        CharSequence subject = extras.getCharSequence(Notification.EXTRA_TEXT);
        if (subject != null && !text.contains(subject.toString().trim())) {
            text = subject.toString().trim() + "\n" + text;
        }
        return text;
    }
}
