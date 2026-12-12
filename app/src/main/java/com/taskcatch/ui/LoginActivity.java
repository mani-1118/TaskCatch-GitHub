package com.taskcatch.ui;

import android.os.Bundle;

import com.taskcatch.R;
import com.taskcatch.security.Validator;

public class LoginActivity extends AuthActivity {
    @Override
    protected void onReady(Bundle state) {
        setContentView(R.layout.activity_login);
        click(R.id.submit, v -> {
            String email = input(R.id.email);
            String password = input(R.id.password);
            if (!valid(Validator.email(email))) return;
            if (password.isEmpty()) {
                toast(R.string.error_wrong_password);
                return;
            }
            attempt(() -> app.auth.login(email, password), this::enter);
        });
        click(R.id.register, v -> open(RegisterActivity.class));
        click(R.id.forgot, v -> open(RecoverActivity.class));
    }
}
