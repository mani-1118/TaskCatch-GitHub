package com.taskcatch.reminder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.taskcatch.TaskCatchApp;

/** Alarms are lost on reboot, app update and clock changes, so set them again. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        TaskCatchApp app = (TaskCatchApp) context.getApplicationContext();
        long userId = app.auth.currentUserId();
        if (userId != 0) app.taskService.syncReminders(userId, true);
    }
}
