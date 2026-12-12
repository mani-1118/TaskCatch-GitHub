package com.taskcatch.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.TextView;

import com.taskcatch.R;

/** Displays Terms and Conditions or Privacy Policy locally. */
public class LegalActivity extends BaseActivity {
    private static final String MODE = "mode";
    public static final String MODE_TERMS = "terms";
    public static final String MODE_PRIVACY = "privacy";

    public static Intent intent(Context context, String mode) {
        return new Intent(context, LegalActivity.class).putExtra(MODE, mode);
    }

    @Override
    protected boolean requiresLogin() { return false; }

    @Override
    protected void onReady(Bundle state) {
        setContentView(R.layout.activity_legal);
        String mode = getIntent().getStringExtra(MODE);
        boolean privacy = MODE_PRIVACY.equals(mode);
        ((TextView) findViewById(R.id.heading)).setText(
                privacy ? R.string.view_privacy : R.string.view_terms);
        ((TextView) findViewById(R.id.body)).setText(
                privacy ? R.string.privacy_body : R.string.terms_body);
        ((Button) findViewById(R.id.close)).setText(android.R.string.ok);
        click(R.id.close, v -> finish());
    }
}
