package com.taskcatch.ui;

import android.os.Bundle;

import com.taskcatch.R;

/** Shown while the session is checked and the NLP engine warms up. */
public class SplashActivity extends BaseActivity {
    @Override
    protected boolean requiresLogin() { return false; }

    @Override
    protected void onReady(Bundle state) {
        setContentView(R.layout.activity_splash);
        app.auth.extendSession();
        app.run(() -> userId == 0 ? null : app.extractor(userId),
                ignored -> goTo(userId == 0 ? LoginActivity.class : MainActivity.class));
    }
}
