package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import java.util.Locale;

/** UI language preference: follow the system, or force Korean / English. */
public final class AppLanguage {
    public static final String SYSTEM = "system";
    public static final String KOREAN = "ko";
    public static final String ENGLISH = "en";

    private static final String PREFS = "a11y_mcp_ui";
    private static final String KEY = "ui_language";

    private AppLanguage() {
    }

    public static String get(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String value = sp.getString(KEY, SYSTEM);
        if (KOREAN.equals(value) || ENGLISH.equals(value)) return value;
        return SYSTEM;
    }

    public static void set(Context ctx, String language) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, language)
                .apply();
    }

    public static Context wrap(Context base) {
        String language = get(base);
        if (SYSTEM.equals(language)) return base;
        Locale locale = new Locale(language);
        Locale.setDefault(locale);
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocale(locale);
        return base.createConfigurationContext(config);
    }
}
