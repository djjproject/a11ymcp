package com.djjproject.a11ymcp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Transparent trampoline activity for pinned home-screen automation shortcuts.
 * Forwards execution to McpBridgeService and finishes immediately.
 */
public class AutomationShortcutActivity extends Activity {
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        String autoId = intent != null ? intent.getStringExtra(McpBridgeService.EXTRA_AUTOMATION_ID) : null;
        if (autoId == null || autoId.trim().isEmpty()) {
            Toast.makeText(this, getString(R.string.shortcut_invalid), Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        AutomationStore.Routine routine = AutomationStore.getById(this, autoId.trim());
        if (routine == null) {
            Toast.makeText(this, getString(R.string.shortcut_deleted), Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        Intent svc = new Intent(this, McpBridgeService.class);
        svc.setAction(McpBridgeService.ACTION_RUN_AUTOMATION);
        svc.putExtra(McpBridgeService.EXTRA_AUTOMATION_ID, routine.id);
        startForegroundService(svc);
        Toast.makeText(this, getString(R.string.shortcut_running_fmt, routine.name), Toast.LENGTH_SHORT).show();
        finish();
    }
}
