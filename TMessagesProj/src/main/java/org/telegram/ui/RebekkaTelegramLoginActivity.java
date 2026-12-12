package org.telegram.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.WindowManager;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.RebekkaTelegramLogin;

/** Narrow, no-history recipient of the PKCE-bound, one-use Rebekka handoff. */
public final class RebekkaTelegramLoginActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        Intent intent = getIntent();
        if (savedInstanceState != null || intent == null || !Intent.ACTION_VIEW.equals(intent.getAction()) || intent.getData() == null) {
            finish(); return;
        }
        String callback = intent.getData().toString();
        intent.setData(null); // Never retain the handoff in an Activity recreation bundle.
        try {
            ApplicationLoader.postInitApplication();
            RebekkaTelegramLogin.handleCallback(this, callback);
        } catch (Exception ignored) { finish(); }
    }
}
