package com.taskcatch.ui;

import com.taskcatch.R;
import com.taskcatch.auth.AuthService;

import java.util.concurrent.Callable;

/** Common handling for the account screens. */
abstract class AuthActivity extends BaseActivity {
    @Override
    protected boolean requiresLogin() { return false; }

    /** Runs a slow account operation with the button disabled. */
    protected void attempt(Callable<AuthService.Result> work, Runnable onSuccess) {
        findViewById(R.id.submit).setEnabled(false);
        app.run(work, result -> {
            if (isFinishing() || isDestroyed()) return;
            findViewById(R.id.submit).setEnabled(true);
            if (result == AuthService.Result.OK) onSuccess.run();
            else toast(message(result));
        });
    }

    protected void enter() {
        app.run(() -> {
            app.taskService.syncReminders(app.auth.currentUserId(), true);
            return null;
        }, ignored -> goTo(MainActivity.class));
    }

    private static int message(AuthService.Result result) {
        if (result == null) return R.string.error_generic;
        switch (result) {
            case DUPLICATE: return R.string.error_duplicate;
            case NO_ACCOUNT: return R.string.error_no_account;
            case WRONG_PASSWORD: return R.string.error_wrong_password;
            case WRONG_CODE: return R.string.error_wrong_code;
            case LOCKED: return R.string.error_locked;
            default: return R.string.error_generic;
        }
    }
}
