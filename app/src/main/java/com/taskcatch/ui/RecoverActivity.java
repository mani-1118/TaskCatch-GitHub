package com.taskcatch.ui;

import android.os.Bundle;

import com.taskcatch.R;
import com.taskcatch.security.Validator;

public class RecoverActivity extends AuthActivity {
    @Override
    protected void onReady(Bundle state) {
        setContentView(R.layout.activity_recover);
        click(R.id.submit, v -> {
            String email = input(R.id.email), code = input(R.id.code), password = input(R.id.password);
            if (!valid(Validator.email(email))) return;
            if (!valid(Validator.password(password, input(R.id.confirm),
                    app.config.integer("auth.password.minLength")))) return;
            attempt(() -> app.auth.recover(email, code, password), this::enter);
        });
    }
}
