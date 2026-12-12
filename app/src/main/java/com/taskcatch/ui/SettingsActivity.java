package com.taskcatch.ui;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.AdapterView;
import android.widget.CheckBox;
import android.widget.Spinner;
import android.widget.TextView;

import com.taskcatch.R;
import com.taskcatch.reminder.NotificationChannels;
import com.taskcatch.service.TaskService;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/** Notification sounds, permissions, calendar, scheduling conventions, legal & account. */
public class SettingsActivity extends BaseActivity {
    private static final int[] WEEK_END_ISO = {5, 6, 7};
    private static final String[] LANGUAGES = {
            "English", "Hindi (हिन्दी)", "Telugu (తెలుగు)", "Tamil (தமிழ்)",
            "Kannada (ಕನ್ನಡ)", "Malayalam (മലയാളം)", "Bengali (বাংলা)", "Marathi (मराठी)"
    };
    private static final String[] LANGUAGE_CODES = {
            "en", "hi", "te", "ta", "kn", "ml", "bn", "mr"
    };

    @Override
    protected void onReady(Bundle state) {
        setContentView(R.layout.activity_settings);
        ((TextView) findViewById(R.id.account)).setText(app.auth.displayName(userId));

        click(R.id.access, v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        click(R.id.notify, v -> startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
        click(R.id.exact, v -> {
            if (Build.VERSION.SDK_INT >= 31) {
                startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + getPackageName())));
            }
        });
        click(R.id.calendar_permission, v -> requestPermissions(new String[]{
                Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR}, 1));

        setupSoundControls();

        click(R.id.terms_btn, v -> startActivity(LegalActivity.intent(this, LegalActivity.MODE_TERMS)));
        click(R.id.privacy_btn, v -> startActivity(LegalActivity.intent(this, LegalActivity.MODE_PRIVACY)));
        click(R.id.profile_btn, v -> open(ProfileActivity.class));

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

    private void setupSoundControls() {
        String appSound = app.userData.textPreference(userId, NotificationChannels.PREF_APPROVAL_SOUND, "chime");
        int appIdx = findSoundIndex(NotificationChannels.APPROVAL_SOUNDS, appSound);
        Spinner appSpinner = fill(R.id.approval_sound, NotificationChannels.APPROVAL_SOUNDS, appIdx);
        onPick(appSpinner, pos -> {
            String key = NotificationChannels.APPROVAL_SOUNDS.get(pos).key;
            app.userData.setTextPreference(userId, NotificationChannels.PREF_APPROVAL_SOUND, key);
            NotificationChannels.ensureApprovalChannel(this, app.userData, userId);
        });
        click(R.id.preview_approval_sound, v -> {
            String key = NotificationChannels.APPROVAL_SOUNDS.get(appSpinner.getSelectedItemPosition()).key;
            if (!NotificationChannels.preview(this, NotificationChannels.APPROVAL_SOUNDS, key)) {
                toast(R.string.sound_silenced);
            }
        });

        String remSound = app.userData.textPreference(userId, NotificationChannels.PREF_REMINDER_SOUND, "bell");
        int remIdx = findSoundIndex(NotificationChannels.REMINDER_SOUNDS, remSound);
        Spinner remSpinner = fill(R.id.reminder_sound, NotificationChannels.REMINDER_SOUNDS, remIdx);
        onPick(remSpinner, pos -> {
            String key = NotificationChannels.REMINDER_SOUNDS.get(pos).key;
            app.userData.setTextPreference(userId, NotificationChannels.PREF_REMINDER_SOUND, key);
            NotificationChannels.ensureReminderChannel(this, app.userData, userId);
        });
        click(R.id.preview_reminder_sound, v -> {
            String key = NotificationChannels.REMINDER_SOUNDS.get(remSpinner.getSelectedItemPosition()).key;
            if (!NotificationChannels.preview(this, NotificationChannels.REMINDER_SOUNDS, key)) {
                toast(R.string.sound_silenced);
            }
        });

        CheckBox muteApp = findViewById(R.id.mute_approval);
        muteApp.setChecked(app.userData.preference(userId, NotificationChannels.PREF_APPROVAL_MUTED, 0) == 1);
        muteApp.setOnCheckedChangeListener((b, checked) -> {
            app.userData.setPreference(userId, NotificationChannels.PREF_APPROVAL_MUTED, checked ? 1 : 0);
            NotificationChannels.ensureApprovalChannel(this, app.userData, userId);
        });

        CheckBox muteRem = findViewById(R.id.mute_reminder);
        muteRem.setChecked(app.userData.preference(userId, NotificationChannels.PREF_REMINDER_MUTED, 0) == 1);
        muteRem.setOnCheckedChangeListener((b, checked) -> {
            app.userData.setPreference(userId, NotificationChannels.PREF_REMINDER_MUTED, checked ? 1 : 0);
            NotificationChannels.ensureReminderChannel(this, app.userData, userId);
        });

        CheckBox vibrate = findViewById(R.id.enable_vibration);
        vibrate.setChecked(app.userData.preference(userId, NotificationChannels.PREF_VIBRATE, 1) == 1);
        vibrate.setOnCheckedChangeListener((b, checked) -> {
            app.userData.setPreference(userId, NotificationChannels.PREF_VIBRATE, checked ? 1 : 0);
            NotificationChannels.ensureApprovalChannel(this, app.userData, userId);
            NotificationChannels.ensureReminderChannel(this, app.userData, userId);
        });
    }

    private static int findSoundIndex(List<NotificationChannels.SoundOption> options, String key) {
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).key.equals(key)) return i;
        }
        return 0;
    }

    @Override
    protected void onPause() {
        super.onPause();
        NotificationChannels.stopPreview();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (app.auth.currentUserId() != 0) refresh();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        refresh();
    }

    private void refresh() {
        status(R.id.access_status, hasNotificationAccess(), R.string.access_on, R.string.access_off);
        status(R.id.notify_status, remindersAllowed(), R.string.notify_on, R.string.notify_off);
        status(R.id.exact_status, app.reminders.canBeExact(), R.string.exact_on, R.string.exact_off);
        findViewById(R.id.exact).setVisibility(app.reminders.canBeExact() ? View.GONE : View.VISIBLE);
        app.taskService.syncReminders(userId, true);

        findViewById(R.id.calendar_permission)
                .setVisibility(app.calendar.hasPermission() ? View.GONE : View.VISIBLE);
        Map<Long, String> calendars = app.calendar.calendars();
        List<Long> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        ids.add(0L);
        names.add(getString(R.string.calendar_off));
        ids.addAll(calendars.keySet());
        names.addAll(calendars.values());
        Spinner calendar = fill(R.id.calendar, names,
                ids.indexOf(app.userData.preference(userId, TaskService.CALENDAR, 0)));
        if (app.calendar.hasPermission()) {
            onPick(calendar, i -> app.userData.setPreference(userId, TaskService.CALENDAR, ids.get(i)));
        }

        int current = app.taskService.defaultLead(userId);
        List<Integer> leads = leadChoices(current);
        onPick(fill(R.id.lead, leadLabels(leads), leads.indexOf(current)),
                i -> app.taskService.setDefaultLead(userId, leads.get(i)));

        int weekEnd = app.taskService.weekEndDay(userId);
        int weekEndIdx = 0;
        for (int i = 0; i < WEEK_END_ISO.length; i++) {
            if (WEEK_END_ISO[i] == weekEnd) weekEndIdx = i;
        }
        onPick(fill(R.id.week_end, Arrays.asList(getResources().getStringArray(R.array.week_end_choices)), weekEndIdx),
                i -> app.taskService.setWeekEndDay(userId, WEEK_END_ISO[i]));

        String currentLang = app.userData.textPreference(userId, "app_locale", "en");
        int langIdx = 0;
        for (int i = 0; i < LANGUAGE_CODES.length; i++) {
            if (LANGUAGE_CODES[i].equals(currentLang)) {
                langIdx = i;
                break;
            }
        }
        Spinner langSpinner = fill(R.id.app_language_spinner, Arrays.asList(LANGUAGES), langIdx);
        onPick(langSpinner, i -> {
            String code = LANGUAGE_CODES[i];
            app.userData.setTextPreference(userId, "app_locale", code);
            recreate();
        });
    }

    private void status(int id, boolean ok, int on, int off) {
        ((TextView) findViewById(id)).setText(ok ? on : off);
    }

    private static void onPick(Spinner spinner, IntConsumer action) {
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            private boolean first = true;
            @Override public void onItemSelected(AdapterView<?> p, View v, int position, long id) {
                if (first) {
                    first = false;
                    return;
                }
                action.accept(position);
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
    }
}
