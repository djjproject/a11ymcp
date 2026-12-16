package com.djjproject.a11ymcp;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.InputMethod;
import android.annotation.TargetApi;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.SurroundingText;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

/**
 * Android 13+ (API 33) AccessibilityService.InputMethod editor for
 * Compose / WebView / custom canvas editors that do not expose EditText in the UI tree.
 */
@TargetApi(33)
public final class ImeEditor extends InputMethod {
    private static final long SETTLE_MS = 150L;
    private static final int MAX_TEXT_LEN = 4096;
    private static final int SURROUNDING_LEN = 4096;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile EditorInfo activeEditorInfo = null;

    public ImeEditor(AccessibilityService service) {
        super(service);
    }

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        this.activeEditorInfo = attribute;
    }

    @Override
    public void onFinishInput() {
        super.onFinishInput();
        this.activeEditorInfo = null;
    }

    public JSONObject setText(String text, boolean append, boolean submit) {
        JSONObject out = new JSONObject();
        try {
            if (Build.VERSION.SDK_INT < 33) {
                out.put("ok", false);
                out.put("error_code", "unsupported_android_version");
                out.put("error", "ime_fallback requires Android 13+ (API 33)");
                return out;
            }
            String val = text != null ? text : "";
            if (val.length() > MAX_TEXT_LEN) {
                out.put("ok", false);
                out.put("error_code", "text_too_long");
                out.put("error", "Text exceeds max 4096 UTF-16 code units");
                return out;
            }

            EditorInfo ei = getCurrentInputEditorInfo();
            if (ei == null) ei = activeEditorInfo;
            if (ei == null) {
                out.put("ok", false);
                out.put("error_code", "no_active_editor");
                out.put("error", "No active IME input session; tap the input field first.");
                return out;
            }
            if (isPasswordField(ei.inputType)) {
                out.put("ok", false);
                out.put("error_code", "password_field_blocked");
                out.put("error", "ime_fallback is blocked on password fields.");
                return out;
            }

            InputMethod.AccessibilityInputConnection ic = getCurrentInputConnection();
            if (ic == null) {
                out.put("ok", false);
                out.put("error_code", "no_input_connection");
                out.put("error", "AccessibilityInputConnection is unavailable.");
                return out;
            }

            if (!append) {
                runOnMainSync(() -> {
                    ic.performContextMenuAction(android.R.id.selectAll);
                });
                sleepQuiet(SETTLE_MS);
                String before = readFullText(ic);
                if (before != null && !before.isEmpty()) {
                    runOnMainSync(() -> {
                        ic.performContextMenuAction(android.R.id.selectAll);
                        ic.commitText("", 1, null);
                    });
                    sleepQuiet(SETTLE_MS);
                }
            } else {
                String cur = readFullText(ic);
                if (cur != null) {
                    int end = cur.length();
                    runOnMainSync(() -> ic.setSelection(end, end));
                    sleepQuiet(60L);
                }
            }

            runOnMainSync(() -> ic.commitText(val, 1, null));
            sleepQuiet(SETTLE_MS);

            String after = readFullText(ic);
            boolean matches;
            String outcome;
            if (after == null) {
                matches = false;
                outcome = "unknown";
            } else if (!append) {
                matches = val.equals(after);
                outcome = matches ? "verified" : "unknown";
            } else {
                matches = after.endsWith(val);
                outcome = matches ? "verified" : "unknown";
            }

            if (submit) {
                int action = (ei.imeOptions & EditorInfo.IME_MASK_ACTION);
                if (action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED) {
                    action = EditorInfo.IME_ACTION_DONE;
                }
                final int finalAction = action;
                runOnMainSync(() -> ic.performEditorAction(finalAction));
            }

            out.put("ok", true);
            out.put("method", "ime_fallback");
            out.put("outcome", outcome);
            out.put("value_matches", matches);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private String readFullText(InputMethod.AccessibilityInputConnection ic) {
        AtomicReference<String> ref = new AtomicReference<>(null);
        runOnMainSync(() -> {
            try {
                SurroundingText st = ic.getSurroundingText(SURROUNDING_LEN, SURROUNDING_LEN, 0);
                if (st != null && st.getText() != null) {
                    ref.set(st.getText().toString());
                }
            } catch (Throwable ignored) {
            }
        });
        return ref.get();
    }

    private void runOnMainSync(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        mainHandler.post(() -> {
            try {
                r.run();
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean isPasswordField(int inputType) {
        int cls = inputType & InputType.TYPE_MASK_CLASS;
        int var = inputType & InputType.TYPE_MASK_VARIATION;
        if (cls == InputType.TYPE_CLASS_TEXT) {
            return var == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || var == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || var == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD;
        }
        if (cls == InputType.TYPE_CLASS_NUMBER) {
            return var == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        }
        return false;
    }
}
