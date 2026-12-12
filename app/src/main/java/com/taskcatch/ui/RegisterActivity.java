package com.taskcatch.ui;

import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.CheckBox;
import android.widget.TextView;

import com.taskcatch.R;
import com.taskcatch.auth.AuthService;
import com.taskcatch.security.Validator;

public class RegisterActivity extends AuthActivity {
    @Override
    protected void onReady(Bundle state) {
        setContentView(R.layout.activity_register);
        int minLength = app.config.integer("auth.password.minLength");
        ((TextView) findViewById(R.id.rules)).setText(getString(R.string.password_rules, minLength));
        click(R.id.view_terms, v -> startActivity(LegalActivity.intent(this, LegalActivity.MODE_TERMS)));
        click(R.id.view_privacy, v -> startActivity(LegalActivity.intent(this, LegalActivity.MODE_PRIVACY)));

        click(R.id.submit, v -> {
            String name = input(R.id.name), email = input(R.id.email);
            String password = input(R.id.password), confirm = input(R.id.confirm);
            if (!valid(Validator.registration(name, email, password, confirm, minLength))) return;
            CheckBox accepted = findViewById(R.id.accept_legal);
            if (!accepted.isChecked()) {
                toast(R.string.error_accept_legal);
                return;
            }
            long acceptedAt = System.currentTimeMillis();
            StringBuilder recoveryCode = new StringBuilder();
            attempt(() -> {
                AuthService.Result result = app.auth.register(
                        name, email, password, app.defaultCategories(), recoveryCode, acceptedAt);
                return result == AuthService.Result.OK ? app.auth.login(email, password) : result;
            }, () -> new AlertDialog.Builder(this)
                    .setTitle(R.string.recovery_title)
                    .setMessage(getString(R.string.recovery_message, recoveryCode))
                    .setCancelable(false)
                    .setPositiveButton(R.string.recovery_saved, (dialog, which) -> enter())
                    .show());
        });
    }
}
