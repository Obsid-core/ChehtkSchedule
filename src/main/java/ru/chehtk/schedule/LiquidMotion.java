package ru.chehtk.schedule;

final class LiquidMotion {
    static final int SETTINGS_OPEN_MS = 350;
    static final int SETTINGS_CLOSE_MS = 320;
    static final int SETTINGS_ROW_RADIUS_DP = 15;
    static final int OVERLAY_ENTER_MS = 350;
    static final int OVERLAY_EXIT_MS = 350;
    static final int NETWORK_SPAWN_MS = 400;
    static final int NETWORK_COLLAPSE_MS = 400;
    static final int ORB_PULSE_MS = 2200;
    static final int RESULT_HOLD_MS = 650;
    static final int ERROR_SETTLE_MS = 240;
    static final int PARTICLE_COUNT = 34;
    static final float CONNECTION_RADIUS_DP = 90f;
    static final int MAX_CONNECTIONS_PER_NODE = 4;
    static final int CONNECTION_UPDATE_MS = 85;
    static final int CONNECTION_FADE_MS = 260;
    static final float BLUR_INTENSITY_DP = 20f;
    // RenderEffect takes a Gaussian radius. A softer kernel keeps card shapes visible.
    static final float BLUR_RENDER_EFFECT_FACTOR = .62f;
    static final float PARTICLE_OPACITY = .63f;
    static final float PARTICLE_SPEED = 1f;
    static final float ORB_SIZE_DP = 72f;
    static final float GLOW_INTENSITY = .60f;
    static final float GLASS_OPACITY = .49f;

    static final Theme LIGHT_THEME_COLORS = new Theme(SchedulePalette.BLUE, .88f, .10f, .62f);
    static final Theme DARK_THEME_COLORS = new Theme(SchedulePalette.MIDNIGHT, 1f, .16f, .88f);

    static final class Theme {
        final SchedulePalette coolPalette;
        final float glassStrength;
        final float lightOpacity;
        final float glowStrength;

        Theme(SchedulePalette coolPalette, float glassStrength, float lightOpacity, float glowStrength) {
            this.coolPalette = coolPalette;
            this.glassStrength = glassStrength;
            this.lightOpacity = lightOpacity;
            this.glowStrength = glowStrength;
        }
    }

    private LiquidMotion() {}

    static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    static float lerp(float from, float to, float progress) {
        return from + (to - from) * progress;
    }

    static float smooth(float progress) {
        float t = clamp(progress);
        return t * t * (3f - 2f * t);
    }
}
