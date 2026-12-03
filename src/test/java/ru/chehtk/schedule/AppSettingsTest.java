package ru.chehtk.schedule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

public final class AppSettingsTest {
    @Test public void defaultsMatchNewInstall() {
        AppSettings state = new AppSettings(preferences(new HashMap<>()));
        assertEquals(2, state.mode());
        assertEquals(SchedulePalette.MIDNIGHT_INDEX, state.palette());
        assertEquals(15, state.reminderMinutes());
        assertEquals(180, state.refreshMinutes());
        assertTrue(state.background());
        assertTrue(state.glass());
        assertFalse(state.notifyLessons());
        assertFalse(state.notifyChanges());
    }

    @Test public void migrationKeepsThemePaletteAndGroupAndFillsMissingValues() {
        Map<String, Object> legacy = new HashMap<>();
        legacy.put("mode", 1);
        legacy.put("palette", 3);
        legacy.put("group", "21/2026");
        AppSettings state = new AppSettings(preferences(legacy));
        assertEquals(1, state.mode());
        assertEquals(3, state.palette());
        assertEquals("21/2026", state.group());
        assertEquals(AppSettings.SCHEMA_VERSION, legacy.get("schema_version"));
        assertTrue(state.highlightNext());
    }

    @Test public void newInstancesReadSavedValuesAndUseSafeNumericBounds() {
        SharedPreferences store = preferences(new HashMap<>());
        AppSettings state = new AppSettings(store);
        state.set(AppSettings.NumberOption.SPEED, 0);
        state.set(AppSettings.NumberOption.PERIOD, 1);
        state.set(AppSettings.Toggle.GLASS, false);
        state.setSelectedDate("2026-12-03");
        AppSettings restarted = new AppSettings(store);
        assertEquals(0, restarted.animationScale());
        assertEquals(180, restarted.refreshMinutes());
        assertEquals("2026-12-03", restarted.selectedDate());
        assertFalse(restarted.glass());
    }

    private static SharedPreferences preferences(Map<String, Object> values) {
        SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                AppSettingsTest.class.getClassLoader(), new Class<?>[]{SharedPreferences.Editor.class},
                (self, method, args) -> {
                    switch (method.getName()) {
                        case "putBoolean":
                        case "putInt":
                        case "putString":
                            values.put((String) args[0], args[1]);
                            return self;
                        case "apply":
                            return null;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
        return (SharedPreferences) Proxy.newProxyInstance(AppSettingsTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (self, method, args) -> {
                    switch (method.getName()) {
                        case "getBoolean":
                        case "getInt":
                        case "getString":
                            return values.getOrDefault((String) args[0], args[1]);
                        case "edit":
                            return editor;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }
}
