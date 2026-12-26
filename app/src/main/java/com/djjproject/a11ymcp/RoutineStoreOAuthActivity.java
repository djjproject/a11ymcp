package com.djjproject.a11ymcp;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/**
 * Transparent deep-link receiver for GitHub OAuth redirect callback:
 * a11ymcp://oauth/callback?code=...&state=...
 */
public class RoutineStoreOAuthActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        Uri uri = intent != null ? intent.getData() : null;
        if (uri != null) {
            RoutineStoreHelper.handleOAuthCallbackAsync(getApplicationContext(), uri);
        }
        try {
            Intent back = new Intent(this, MainActivity.class);
            back.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(back);
        } catch (Throwable ignored) {
        }
        finish();
    }
}
