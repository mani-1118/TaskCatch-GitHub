package com.taskcatch.ui;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.Toast;

import com.taskcatch.R;
import com.taskcatch.TaskCatchApp;
import com.taskcatch.security.Validator;
import com.taskcatch.service.CaptureListenerService;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shared screen behaviour. Every screen requires a signed-in user unless it overrides
 * {@link #requiresLogin()}, so new screens are protected by default.
 */
public abstract class BaseActivity extends Activity {
    protected TaskCatchApp app;
    protected long userId;

    @Override
    protected void attachBaseContext(Context newBase) {
        TaskCatchApp app = (TaskCatchApp) newBase.getApplicationContext();
        long uid = app != null && app.auth != null ? app.auth.currentUserId() : 0;
        String lang = uid != 0 ? app.userData.textPreference(uid, "app_locale", "en") : "en";
        Context context = updateLocale(newBase, lang);
        super.attachBaseContext(context);
    }

    private static Context updateLocale(Context context, String languageCode) {
        Locale locale = new Locale(languageCode);
        Locale.setDefault(locale);
        android.content.res.Configuration config = new android.content.res.Configuration(context.getResources().getConfiguration());
        config.setLocale(locale);
        return context.createConfigurationContext(config);
    }

    protected boolean requiresLogin() { return true; }

    @Override
    protected final void onCreate(Bundle state) {
        super.onCreate(state);
        app = (TaskCatchApp) getApplication();
        userId = app.auth.currentUserId();
        if (requiresLogin() && userId == 0) {
            goTo(LoginActivity.class);
            return;
        }
        onReady(state);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (requiresLogin() && app.auth.currentUserId() == 0) goTo(LoginActivity.class);
    }

    protected abstract void onReady(Bundle state);

    /** Opens a screen and clears the back stack. */
    protected void goTo(Class<? extends Activity> screen) {
        startActivity(new Intent(this, screen)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }

    protected void open(Class<? extends Activity> screen) { startActivity(new Intent(this, screen)); }

    protected void click(int id, View.OnClickListener listener) { findViewById(id).setOnClickListener(listener); }

    protected String input(int id) { return ((EditText) findViewById(id)).getText().toString(); }

    protected void toast(int message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    protected <T> Spinner fill(int id, List<T> items, int selected) {
        Spinner spinner = findViewById(id);
        ArrayAdapter<T> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(Math.max(0, selected));
        return spinner;
    }

    /** Reminder lead-time choices from configuration, plus the current value if it is not listed. */
    protected List<Integer> leadChoices(int current) {
        List<Integer> out = new ArrayList<>();
        for (String choice : app.config.list("reminder.lead.choices")) out.add(Integer.parseInt(choice));
        if (!out.contains(current)) out.add(current);
        return out;
    }

    protected List<String> leadLabels(List<Integer> minutes) {
        List<String> out = new ArrayList<>();
        for (int m : minutes) {
            if (m == 0) out.add(getString(R.string.at_due));
            else if (m % 1440 == 0) out.add(getResources().getQuantityString(R.plurals.days_before, m / 1440, m / 1440));
            else if (m % 60 == 0) out.add(getResources().getQuantityString(R.plurals.hours_before, m / 60, m / 60));
            else out.add(getResources().getQuantityString(R.plurals.minutes_before, m, m));
        }
        return out;
    }

    protected boolean hasNotificationAccess() {
        String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        String own = new ComponentName(this, CaptureListenerService.class).flattenToString();
        return enabled != null && (":" + enabled + ":").contains(":" + own + ":");
    }

    protected boolean remindersAllowed() {
        return getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    /** Shows the message for a form problem; returns true when there was none. */
    protected boolean valid(Validator.Problem problem) {
        if (problem == null) return true;
        switch (problem) {
            case NAME_REQUIRED: toast(R.string.error_name); break;
            case EMAIL_INVALID: toast(R.string.error_email); break;
            case PASSWORD_WEAK: toast(R.string.error_password_weak); break;
            default: toast(R.string.error_password_mismatch);
        }
        return false;
    }
}
