package ru.chehtk.schedule;

import android.content.Context;
import android.content.SharedPreferences;

final class AppSettings {
    static final int SCHEMA_VERSION = 1;
    private static final String SCHEMA = "schema_version";
    private final SharedPreferences values;

    AppSettings(Context context) {
        this(context.getSharedPreferences("schedule_ui", Context.MODE_PRIVATE));
    }

    AppSettings(SharedPreferences values) {
        this.values = values;
        if (values.getInt(SCHEMA, 0) < SCHEMA_VERSION) {
            // The first four palette indices and the existing theme/group keys retain their meanings.
            values.edit().putInt(SCHEMA, SCHEMA_VERSION).apply();
        }
    }

    enum NumberOption {
        MODE("mode", 2, 0, 2),
        PALETTE("palette", SchedulePalette.AMOLED_INDEX, 0, SchedulePalette.values().length - 1),
        TEXT("text_scale", 100, 85, 130),
        SPEED("animation_scale", 100, 0, 150),
        REMINDER("reminder_minutes", 15, 5, 60),
        PERIOD("refresh_minutes", 180, 15, 1440);

        final String key;
        final int fallback;
        final int min;
        final int max;

        NumberOption(String key, int fallback, int min, int max) {
            this.key = key;
            this.fallback = fallback;
            this.min = min;
            this.max = max;
        }

        int validate(int value) {
            return value >= min && value <= max ? value : fallback;
        }
    }

    enum Toggle {
        COMPACT("compact", false),
        HAPTICS("haptics", true),
        GLASS("glass", true),
        COUNTDOWN("countdown", true),
        DIM_PAST("dim_past", true),
        HIGHLIGHT_NEXT("highlight_next", true),
        REFRESH_BUTTON("refresh_button", true),
        NOTIFY_CHANGES("notify_changes", false),
        NOTIFY_LESSONS("notify_lessons", false),
        BACKGROUND("background", true),
        WIFI_ONLY("wifi_only", false);

        final String key;
        final boolean fallback;

        Toggle(String key, boolean fallback) {
            this.key = key;
            this.fallback = fallback;
        }
    }

    int get(NumberOption option) {
        return option.validate(values.getInt(option.key, option.fallback));
    }

    boolean get(Toggle toggle) {
        return values.getBoolean(toggle.key, toggle.fallback);
    }

    void set(NumberOption option, int value) {
        values.edit().putInt(option.key, option.validate(value)).apply();
    }

    void set(Toggle toggle, boolean value) {
        values.edit().putBoolean(toggle.key, value).apply();
    }

    String selectedDate() { return values.getString("selected_date", null); }
    void setSelectedDate(String date) { values.edit().putString("selected_date", date).apply(); }

    String group() { return values.getString("group", null); }
    void setGroup(String group) { values.edit().putString("group", group).apply(); }

    int mode() { return get(NumberOption.MODE) == 1 ? 1 : 2; }
    int palette() { return get(NumberOption.PALETTE); }
    boolean compact() { return get(Toggle.COMPACT); }
    int textScale() { return get(NumberOption.TEXT); }
    int animationScale() { return get(NumberOption.SPEED); }
    boolean glass() { return get(Toggle.GLASS); }
    boolean countdown() { return get(Toggle.COUNTDOWN); }
    boolean dimPast() { return get(Toggle.DIM_PAST); }
    boolean highlightNext() { return get(Toggle.HIGHLIGHT_NEXT); }
    boolean notifyChanges() { return get(Toggle.NOTIFY_CHANGES); }
    boolean notifyLessons() { return get(Toggle.NOTIFY_LESSONS); }
    int reminderMinutes() { return get(NumberOption.REMINDER); }
    int refreshMinutes() { return get(NumberOption.PERIOD); }
    boolean background() { return get(Toggle.BACKGROUND); }
    boolean wifiOnly() { return get(Toggle.WIFI_ONLY); }
}
