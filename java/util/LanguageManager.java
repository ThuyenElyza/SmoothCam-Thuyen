package com.smoothcam.liquidglass.util;

import android.content.Context;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

public final class LanguageManager {
    private LanguageManager() {
    }

    public static void applySavedLocale(Context context) {
        String lang = new PrefsManager(context).getLocale();
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang));
    }

    public static String toggleLocale(Context context) {
        PrefsManager prefs = new PrefsManager(context);
        String next = "vi".equals(prefs.getLocale()) ? "en" : "vi";
        prefs.setLocale(next);
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(next));
        return next;
    }

    public static void setLocale(Context context, String langTag) {
        PrefsManager prefs = new PrefsManager(context);
        prefs.setLocale(langTag);
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(langTag));
    }
}
