package ru.chehtk.schedule;

import android.annotation.TargetApi;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

final class MotionBlur {
    private MotionBlur() {}

    static void apply(View view, float strength, boolean horizontal) {
        if (Build.VERSION.SDK_INT >= 31 && view.isHardwareAccelerated()) {
            Api31.apply(view, Math.min(3, Math.round(Math.abs(strength) * 3)), horizontal);
        }
    }

    static void clear(View view) {
        if (Build.VERSION.SDK_INT >= 31) Api31.clear(view);
    }

    @TargetApi(31)
    private static final class Api31 {
        static final RenderEffect[][] EFFECTS = new RenderEffect[2][4];

        static void apply(View view, int level, boolean horizontal) {
            int axis = horizontal ? 0 : 1;
            if (level != 0 && EFFECTS[axis][level] == null) {
                float across = .5f * level;
                float along = 2.5f * level;
                EFFECTS[axis][level] = RenderEffect.createBlurEffect(horizontal ? along : across,
                        horizontal ? across : along, Shader.TileMode.CLAMP);
            }
            view.setRenderEffect(EFFECTS[axis][level]);
        }

        static void clear(View view) {
            view.setRenderEffect(null);
        }
    }
}
