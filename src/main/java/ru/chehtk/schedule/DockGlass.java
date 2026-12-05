package ru.chehtk.schedule;

import android.annotation.TargetApi;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

final class DockGlass {
    private final ScheduleUi ui;
    private final View source;
    private final View dock;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outer = new Path();
    private final RectF plate = new RectF();
    private Shader tint, rim;
    private Object capture;
    private boolean dirty = true;

    DockGlass(ScheduleUi ui, View source, View dock) {
        this.ui = ui;
        this.source = source;
        this.dock = dock;
    }

    void sizeChanged(int width, int height) {
        if (width <= 0 || height <= 0) return;
        float radius = ui.dp(22);
        plate.set(0, 0, width, height);
        outer.rewind();
        outer.addRoundRect(plate, radius, radius, Path.Direction.CW);
        int top = ScheduleUi.mix(ui.surface, Color.WHITE, ui.dark ? .15f : .65f);
        int bottom = ScheduleUi.mix(ui.surface, ui.accent, ui.dark ? .10f : .14f);
        tint = new LinearGradient(0, 0, 0, height, ScheduleUi.withAlpha(top, ui.dark ? 166 : 210),
                ScheduleUi.withAlpha(bottom, ui.dark ? 200 : 226), Shader.TileMode.CLAMP);
        rim = new LinearGradient(0, 0, width * .7f, height,
                new int[]{ScheduleUi.withAlpha(Color.WHITE, 175), ScheduleUi.withAlpha(ui.accent, 38),
                        ScheduleUi.withAlpha(Color.WHITE, 100)}, null, Shader.TileMode.CLAMP);
        invalidate();
    }

    void invalidate() {
        dirty = true;
        dock.invalidate();
    }

    void draw(Canvas canvas) {
        if (tint == null) return;
        canvas.save();
        canvas.clipPath(outer);
        boolean backdrop = Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated() && source.isLaidOut();
        if (backdrop) drawBackdrop(canvas);
        else canvas.drawColor(ui.surface);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(tint);
        canvas.drawRect(plate, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setShader(rim);
        paint.setStrokeWidth(ui.dp(2));
        canvas.drawPath(outer, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
    }

    @TargetApi(31)
    private void drawBackdrop(Canvas canvas) {
        if (capture == null) capture = new Capture(ui.dp(12));
        Capture image = (Capture) capture;
        if (dirty) {
            image.record(source, dock, ui.background);
            dirty = false;
        }
        image.draw(canvas);
    }

    @TargetApi(31)
    private static final class Capture {
        private static final float SAMPLE = .5f;
        private final RenderNode node = new RenderNode("Dock backdrop");
        private final int radius;
        private final int[] sourcePos = new int[2], dockPos = new int[2];

        Capture(int radius) {
            this.radius = radius;
            float blur = radius * SAMPLE;
            node.setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP));
        }

        void record(View source, View dock, int background) {
            source.getLocationInWindow(sourcePos);
            dock.getLocationInWindow(dockPos);
            node.setPosition(0, 0, Math.round((dock.getWidth() + radius * 2) * SAMPLE),
                    Math.round((dock.getHeight() + radius * 2) * SAMPLE));
            Canvas canvas = node.beginRecording();
            try {
                canvas.drawColor(background);
                canvas.scale(SAMPLE, SAMPLE);
                canvas.translate(sourcePos[0] - dockPos[0] + radius,
                        sourcePos[1] - dockPos[1] + dock.getTranslationY() + radius);
                source.draw(canvas);
            } finally {
                node.endRecording();
            }
        }

        void draw(Canvas canvas) {
            canvas.save();
            canvas.translate(-radius, -radius);
            canvas.scale(1f / SAMPLE, 1f / SAMPLE);
            canvas.drawRenderNode(node);
            canvas.restore();
        }
    }
}
