package com.taskcatch.ui;

import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.TextView;

import com.taskcatch.R;
import com.taskcatch.auth.AuthService;
import com.taskcatch.data.Task;
import com.taskcatch.security.Validator;

import java.util.List;
import java.util.Locale;

/** User profile details, editing, password change, and account logout/deletion. */
public class ProfileActivity extends BaseActivity {
    @Override
    protected void onReady(Bundle state) {
        setContentView(R.layout.activity_profile);
        int minLength = app.config.integer("auth.password.minLength");
        ((TextView) findViewById(R.id.password_rules)).setText(getString(R.string.password_rules, minLength));
        loadProfile();

        click(R.id.save_profile, v -> {
            String name = input(R.id.edit_name);
            String email = input(R.id.edit_email);
            String bio = input(R.id.edit_bio);
            if (name.trim().isEmpty()) {
                toast(R.string.error_name);
                return;
            }
            if (!valid(Validator.email(email))) return;
            app.run(() -> app.auth.updateProfile(userId, name, email, bio), res -> {
                if (res == AuthService.Result.OK) {
                    toast(R.string.profile_updated);
                    loadProfile();
                } else if (res == AuthService.Result.DUPLICATE) {
                    toast(R.string.error_duplicate);
                } else {
                    toast(R.string.error_generic);
                }
            });
        });

        click(R.id.save_password, v -> {
            String current = input(R.id.current_password);
            String next = input(R.id.new_password);
            String confirm = input(R.id.confirm_password);
            if (current.isEmpty()) {
                toast(R.string.error_wrong_password);
                return;
            }
            if (!valid(Validator.password(next, confirm, minLength))) return;
            app.run(() -> app.auth.changePassword(userId, current, next), res -> {
                if (res == AuthService.Result.OK) {
                    toast(R.string.password_updated);
                    ((TextView) findViewById(R.id.current_password)).setText("");
                    ((TextView) findViewById(R.id.new_password)).setText("");
                    ((TextView) findViewById(R.id.confirm_password)).setText("");
                } else if (res == AuthService.Result.WRONG_PASSWORD) {
                    toast(R.string.error_wrong_password);
                } else {
                    toast(R.string.error_generic);
                }
            });
        });

        click(R.id.logout, v -> {
            app.taskService.syncReminders(userId, false);
            app.auth.logout();
            goTo(LoginActivity.class);
        });

        click(R.id.delete_account, v -> new AlertDialog.Builder(this)
                .setMessage(R.string.delete_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (d, which) -> {
                    app.taskService.syncReminders(userId, false);
                    app.auth.deleteAccount(userId);
                    app.retrain();
                    goTo(LoginActivity.class);
                })
                .show());
    }

    private void loadProfile() {
        AuthService.UserProfile profile = app.auth.profile(userId);
        if (profile == null) {
            goTo(LoginActivity.class);
            return;
        }
        ((TextView) findViewById(R.id.profile_name)).setText(profile.name);
        ((TextView) findViewById(R.id.profile_email)).setText(profile.email);
        ((TextView) findViewById(R.id.avatar_initials)).setText(initials(profile.name));
        ((TextView) findViewById(R.id.edit_name)).setText(profile.name);
        ((TextView) findViewById(R.id.edit_email)).setText(profile.email);
        ((TextView) findViewById(R.id.edit_bio)).setText(profile.bio);

        List<Task> all = app.tasks.allForUser(userId);
        int scheduled = 0, done = 0, review = 0;
        for (Task t : all) {
            if (t.status == Task.Status.SCHEDULED) scheduled++;
            else if (t.status == Task.Status.DONE) done++;
            else if (t.status == Task.Status.PENDING) review++;
        }
        ((TextView) findViewById(R.id.profile_stats)).setText(String.format(Locale.getDefault(),
                "%d Scheduled  •  %d Completed  •  %d Needs Review", scheduled, done, review));
    }

    private static String initials(String name) {
        if (name == null || name.trim().isEmpty()) return "?";
        String[] parts = name.trim().split("\\s+");
        if (parts.length == 1) return parts[0].substring(0, 1).toUpperCase(Locale.ROOT);
        return (parts[0].substring(0, 1) + parts[parts.length - 1].substring(0, 1)).toUpperCase(Locale.ROOT);
    }
}
