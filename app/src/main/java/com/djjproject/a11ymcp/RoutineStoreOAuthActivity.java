package com.djjproject.a11ymcp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/**
 * Transparent deep-link receiver for Routine Store links:
 * - a11ymcp://oauth/callback?code=...&state=... (GitHub OAuth redirect)
 * - a11ymcp://store/routine/<id> (Open specific routine in Routine Store)
 */
public class RoutineStoreOAuthActivity extends Activity {
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    public static final String EXTRA_OPEN_STORE_ROUTINE_ID = "open_store_routine_id";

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
        String openRoutineId = null;
        if (uri != null) {
            String host = uri.getHost() != null ? uri.getHost() : "";
            if ("oauth".equalsIgnoreCase(host)) {
                RoutineStoreHelper.handleOAuthCallbackAsync(getApplicationContext(), uri);
            } else if ("store".equalsIgnoreCase(host)) {
                String path = uri.getPath() != null ? uri.getPath() : "";
                if (path.startsWith("/routine/")) {
                    String id = path.substring("/routine/".length()).replaceAll("/+$", "").trim();
                    if (!id.isEmpty()) {
                        openRoutineId = id;
                    }
                }
            }
        }
        try {
            Intent back = new Intent(this, MainActivity.class);
            back.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (openRoutineId != null) {
                back.putExtra(EXTRA_OPEN_STORE_ROUTINE_ID, openRoutineId);
            }
            startActivity(back);
        } catch (Throwable ignored) {
        }
        finish();
    }
}
