package ru.chehtk.schedule;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import static ru.chehtk.schedule.LiquidMotion.lerp;
import static ru.chehtk.schedule.LiquidMotion.smooth;

final class SettingsContainerTransform {
    private final FrameLayout host;
    private final ScheduleUi ui;
    private final int[] hostLocation = new int[2];
    private final int[] rowLocation = new int[2];
    private View outgoing, incoming, list, detail, row;
    private Plate plate;
    private ValueAnimator animator;
    private ViewTreeObserver.OnPreDrawListener preDraw;
    private Runnable onFinished;
    private boolean opening;
    private float expansion;

    SettingsContainerTransform(FrameLayout host, ScheduleUi ui) {
        this.host = host;
        this.ui = ui;
    }

    boolean isRunning() {
        return outgoing != null;
    }

    boolean isOpening() {
        return isRunning() && opening;
    }

    View listView() {
        return list;
    }

    void reverseOpening() {
        View previous = outgoing;
        outgoing = incoming;
        incoming = previous;
        opening = false;
        if (preDraw != null) {
            finish();
            return;
        }
        stopAnimator();
        long duration = Math.round(ui.duration(LiquidMotion.SETTINGS_CLOSE_MS) * expansion);
        if (duration == 0) {
            finish();
        } else {
            animate(expansion, 0f, duration);
        }
    }

    void start(View outgoing, View incoming, View row, boolean opening, Runnable onFinished) {
        this.outgoing = outgoing;
        this.incoming = incoming;
        this.list = opening ? outgoing : incoming;
        this.detail = opening ? incoming : outgoing;
        this.row = row;
        this.opening = opening;
        this.onFinished = onFinished;
        expansion = opening ? 0f : 1f;
        long duration = ui.duration(opening ? LiquidMotion.SETTINGS_OPEN_MS : LiquidMotion.SETTINGS_CLOSE_MS);
        if (duration == 0 || !host.isLaidOut()) {
            finish();
            return;
        }
        outgoing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        incoming.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        incoming.setAlpha(0f);
        preDraw = () -> {
            removePreDraw();
            begin(duration);
            return true;
        };
        host.getViewTreeObserver().addOnPreDrawListener(preDraw);
    }

    private void begin(long duration) {
        Rect bounds = new Rect();
        boolean shared = row != null && row.isAttachedToWindow() && row.isShown()
                && row.getLocalVisibleRect(bounds) && !bounds.isEmpty();
        if (shared) {
            host.getLocationInWindow(hostLocation);
            row.getLocationInWindow(rowLocation);
            int x = rowLocation[0] - hostLocation[0];
            int y = rowLocation[1] - hostLocation[1];
            bounds.offset(x, y);
            plate = new Plate(bounds, x, y);
            host.addView(plate, new FrameLayout.LayoutParams(-1, -1));
            // Added during pre-draw so the destination has already restored its scroll position.
            plate.layout(0, 0, host.getWidth(), host.getHeight());
            list.setAlpha(1f);
            detail.bringToFront();
            row.setAlpha(0f);
        } else {
            incoming.bringToFront();
        }

        animate(expansion, opening ? 1f : 0f, duration);
    }

    private void animate(float from, float to, long duration) {
        animator = ValueAnimator.ofFloat(from, to);
        animator.setDuration(duration);
        animator.setInterpolator(ScheduleUi.EASE);
        animator.addUpdateListener(value -> drawFrame((float) value.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator ended) {
                if (ended == animator) finish();
            }
        });
        drawFrame(from);
        animator.start();
    }

    private void drawFrame(float expanded) {
        expansion = expanded;
        if (plate == null) {
            list.setAlpha(1f - expanded);
            detail.setAlpha(expanded);
            return;
        }

        plate.update(expanded);
        list.setAlpha(1f - smooth(expanded / .86f));
        detail.setClipBounds(plate.contentClip);
        detail.setAlpha(smooth((expanded - .18f) / .77f));
    }

    void finish() {
        if (!isRunning()) return;
        removePreDraw();
        stopAnimator();
        if (plate != null) {
            host.removeView(plate);
            plate = null;
        }
        if (row != null) row.setAlpha(1f);
        detail.setClipBounds(null);
        View focused = outgoing.findFocus();
        host.removeView(outgoing);
        incoming.bringToFront();
        incoming.setAlpha(1f);
        incoming.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if (!opening && row != null && focused != null) row.requestFocus();
        Runnable finished = onFinished;
        outgoing = incoming = row = detail = list = null;
        onFinished = null;
        finished.run();
    }

    private void stopAnimator() {
        ValueAnimator running = animator;
        animator = null;
        if (running != null) running.cancel();
    }

    private void removePreDraw() {
        if (preDraw == null) return;
        ViewTreeObserver observer = host.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnPreDrawListener(preDraw);
        preDraw = null;
    }

    private final class Plate extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect origin;
        private final int rowX, rowY;
        private final RectF rect = new RectF();
        private final Rect contentClip = new Rect();
        private float radius, rowAlpha, expanded;

        Plate(Rect origin, int rowX, int rowY) {
            super(host.getContext());
            this.origin = origin;
            this.rowX = rowX;
            this.rowY = rowY;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void update(float progress) {
            expanded = progress;
            rect.set(lerp(origin.left, 0, progress), lerp(origin.top, 0, progress),
                    lerp(origin.right, host.getWidth(), progress),
                    lerp(origin.bottom, host.getHeight(), progress));
            rect.roundOut(contentClip);
            radius = ui.dp(LiquidMotion.SETTINGS_ROW_RADIUS_DP) * (1f - progress);
            rowAlpha = 1f - smooth(progress / .48f);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(SchedulePalette.mix(ui.surface, ui.background, expanded));
            paint.setAlpha(Math.round(255 * lerp(1f, .32f, expanded)));
            canvas.drawRoundRect(rect, radius, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ui.dp(1));
            paint.setColor(ui.stroke);
            paint.setAlpha(Math.round(255 * (1f - expanded)));
            canvas.drawRoundRect(rect, radius, radius, paint);
            if (rowAlpha > 0 && row instanceof ViewGroup source) {
                int save = canvas.saveLayerAlpha(origin.left, origin.top, origin.right, origin.bottom,
                        Math.round(255 * rowAlpha));
                canvas.clipRect(origin);
                for (int i = 0; i < source.getChildCount(); i++) {
                    View child = source.getChildAt(i);
                    int position = canvas.save();
                    canvas.translate(rowX + child.getLeft(), rowY + child.getTop());
                    child.draw(canvas);
                    canvas.restoreToCount(position);
                }
                canvas.restoreToCount(save);
            }
        }
    }
}
