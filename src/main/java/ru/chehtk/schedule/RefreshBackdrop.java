package ru.chehtk.schedule;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;

import java.util.concurrent.ForkJoinPool;
import java.util.function.Consumer;

final class RefreshBackdrop {
    private static final int SAMPLE = 5;
    private final ScheduleUi ui;
    private final View source;
    private final ImageView image;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable capture = this::capture;
    private final boolean enabled;
    private Object blurSetting;
    private Bitmap snapshot;
    private boolean attached, allowed, pending;
    private float opacity;

    RefreshBackdrop(ScheduleUi ui, View source, boolean enabled) {
        this.ui = ui;
        this.source = source;
        this.enabled = enabled;
        image = new ImageView(ui.context);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        image.setAlpha(0f);
    }

    View view() {
        return image;
    }

    void attach() {
        attached = true;
        if (!enabled) return;
        if (Build.VERSION.SDK_INT >= 31) {
            blurSetting = new BlurSetting(source, this::allow);
        } else {
            allow(true);
        }
    }

    void update(float progress) {
        opacity = progress;
        if (snapshot != null && allowed) image.setAlpha(progress);
    }

    void detach() {
        attached = false;
        if (Build.VERSION.SDK_INT >= 31 && blurSetting != null) ((BlurSetting) blurSetting).close();
        blurSetting = null;
        main.removeCallbacks(capture);
        image.setImageDrawable(null);
        snapshot = null;
    }

    private void allow(boolean enabled) {
        allowed = enabled;
        image.setAlpha(allowed ? opacity : 0f);
        if (attached && allowed && snapshot == null && !pending) main.post(capture);
    }

    private void capture() {
        if (!attached || !allowed || pending || snapshot != null || source.getWidth() == 0 || source.getHeight() == 0) return;
        int width = Math.max(1, source.getWidth() / SAMPLE);
        int height = Math.max(1, source.getHeight() / SAMPLE);
        Bitmap sample = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(sample);
        canvas.drawColor(ui.background);
        canvas.scale((float) width / source.getWidth(), (float) height / source.getHeight());
        try {
            source.draw(canvas);
        } catch (RuntimeException unavailable) {
            sample.recycle();
            return;
        }
        pending = true;
        int radius = Math.min(24, Math.max(1, Math.round(ui.dp(LiquidMotion.BLUR_INTENSITY_DP)
                * LiquidMotion.BLUR_RENDER_EFFECT_FACTOR / SAMPLE)));
        ForkJoinPool.commonPool().execute(() -> {
            blur(sample, radius);
            main.post(() -> {
                pending = false;
                if (!attached) {
                    sample.recycle();
                    return;
                }
                snapshot = sample;
                image.setImageBitmap(snapshot);
                image.setAlpha(allowed ? opacity : 0f);
            });
        });
    }

    private static void blur(Bitmap bitmap, int radius) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height], buffer = new int[pixels.length];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        for (int pass = 0; pass < 2; pass++) {
            blurAxis(pixels, buffer, width, height, 1, width, radius);
            blurAxis(buffer, pixels, height, width, width, 1, radius);
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
    }

    private static void blurAxis(int[] input, int[] output, int length, int lines, int step, int stride, int radius) {
        int kernel = 2 * radius + 1;
        // Pack channel sums into separate 16-bit lanes.
        for (int line = 0; line < lines; line++) {
            int offset = line * stride;
            long total = 0;
            for (int k = -radius; k <= radius; k++) {
                total += channels(input[offset + Math.min(length - 1, Math.max(0, k)) * step]);
            }
            for (int position = 0; position < length; position++) {
                int red = (int) (total >>> 32) / kernel;
                int green = ((int) (total >>> 16) & 0xffff) / kernel;
                int blue = ((int) total & 0xffff) / kernel;
                output[offset + position * step] = 0xff000000 | red << 16 | green << 8 | blue;
                int leaving = Math.max(0, position - radius);
                int entering = Math.min(length - 1, position + radius + 1);
                total += channels(input[offset + entering * step]) - channels(input[offset + leaving * step]);
            }
        }
    }

    private static long channels(int rgb) {
        return ((long) (rgb >>> 16 & 0xff) << 32) | ((long) (rgb >>> 8 & 0xff) << 16) | (rgb & 0xff);
    }

    @TargetApi(31)
    private static final class BlurSetting {
        private final WindowManager manager;
        private final Consumer<Boolean> changed;

        BlurSetting(View source, Consumer<Boolean> changed) {
            manager = source.getContext().getSystemService(WindowManager.class);
            this.changed = changed;
            if (manager != null) {
                changed.accept(manager.isCrossWindowBlurEnabled());
                manager.addCrossWindowBlurEnabledListener(source.getContext().getMainExecutor(), changed);
            }
        }

        void close() {
            if (manager != null) manager.removeCrossWindowBlurEnabledListener(changed);
        }
    }
}
