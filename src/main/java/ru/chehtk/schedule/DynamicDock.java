package ru.chehtk.schedule;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.IntConsumer;

final class DynamicDock extends FrameLayout {
    private static final String[] LABELS = {"Расписание", "Архив", "Настройки"};
    private static final int[] ICONS = {ScheduleUi.Icon.CALENDAR, ScheduleUi.Icon.ARCHIVE, ScheduleUi.Icon.SETTINGS};
    private final ScheduleUi ui;
    private final DockGlass glass;
    private final LinearLayout[] items = new LinearLayout[LABELS.length];
    private final ScheduleUi.Icon[] icons = new ScheduleUi.Icon[LABELS.length];
    private final TextView[] labels = new TextView[LABELS.length];
    private final View indicator;
    private ValueAnimator selection;
    private float indicatorCenter;
    private int selected = -1;
    private boolean hidden;

    DynamicDock(ScheduleUi ui, View backdrop, int initial, IntConsumer click) {
        super(ui.context);
        this.ui = ui;
        glass = new DockGlass(ui, backdrop, this);
        setWillNotDraw(false);
        LinearLayout row = new LinearLayout(ui.context);
        row.setBaselineAligned(false);
        addView(row, new LayoutParams(-1, -1));
        for (int i = 0; i < items.length; i++) {
            int index = i;
            LinearLayout item = items[i] = new LinearLayout(ui.context);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(ui.dp(Bento.XS), 0, ui.dp(Bento.XS), ui.dp(Bento.S));
            Bento.action(ui, item, Color.TRANSPARENT, () -> click.accept(index));
            item.setContentDescription(LABELS[i]);
            icons[i] = new ScheduleUi.Icon(ui, ICONS[i], ui.muted);
            item.addView(icons[i], new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
            TextView label = labels[i] = ui.text(LABELS[i], 12, ui.accent, true);
            label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(label, new LinearLayout.LayoutParams(-1, -2));
            row.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
        }
        indicator = new View(ui.context);
        indicator.setBackground(ui.rounded(ui.accent, 2, 0));
        indicator.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams indicatorParams = new LayoutParams(ui.dp(22), ui.dp(3), Gravity.BOTTOM | Gravity.START);
        indicatorParams.bottomMargin = ui.dp(Bento.S);
        addView(indicator, indicatorParams);
        select(initial);
    }

    void select(int next) {
        if (next == selected) return;
        if (selection != null) selection.cancel();
        long duration = selected < 0 || !isLaidOut() ? 0 : ui.duration(Bento.DOCK);
        selected = next;
        float[] from = new float[items.length];
        for (int i = 0; i < items.length; i++) {
            from[i] = ((LinearLayout.LayoutParams) items[i].getLayoutParams()).weight;
            items[i].setSelected(i == next);
            ScheduleUi.Icon icon = icons[i];
            icon.animate().cancel();
            icon.setScaleX(1f);
            icon.setScaleY(1f);
            icon.setTranslationY(0f);
            if (i == next && duration > 0) {
                icon.animate().scaleX(1.12f).scaleY(1.12f).translationY(-ui.dp(2))
                        .setDuration(ui.duration(85)).setInterpolator(ScheduleUi.EASE)
                        .withEndAction(() -> icon.animate().scaleX(1f).scaleY(1f).translationY(0f)
                                .setDuration(ui.duration(145)).setInterpolator(ScheduleUi.EASE).start())
                        .start();
            }
            labels[i].animate().cancel();
            labels[i].setVisibility(i == next ? VISIBLE : GONE);
            labels[i].setAlpha(duration > 0 ? 0f : 1f);
            if (i == next && duration > 0) labels[i].animate().alpha(1f).setDuration(duration)
                    .setInterpolator(ScheduleUi.EASE).start();
        }
        if (duration == 0) {
            updateWeights(from, 1f);
            return;
        }
        selection = ValueAnimator.ofFloat(0f, 1f);
        selection.setDuration(duration);
        selection.setInterpolator(ScheduleUi.EASE);
        selection.addUpdateListener(value -> updateWeights(from, (float) value.getAnimatedValue()));
        selection.start();
    }

    private void updateWeights(float[] from, float fraction) {
        for (int i = 0; i < items.length; i++) {
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) items[i].getLayoutParams();
            float target = i == selected ? 2.2f : 1f;
            params.weight = from[i] + fraction * (target - from[i]);
            items[i].setLayoutParams(params);
        }
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        glass.sizeChanged(width, height);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        glass.draw(canvas);
    }

    void invalidateBackdrop() {
        glass.invalidate();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        float center = (items[selected].getLeft() + items[selected].getRight()) / 2f;
        if (indicatorCenter == center) return;
        indicatorCenter = center;
        indicator.animate().cancel();
        indicator.setTranslationX(center - indicator.getLeft() - indicator.getWidth() / 2f);
    }

    void hide(boolean hide, boolean immediate) {
        if (hide == hidden && !immediate) return;
        hidden = hide;
        animate().cancel();
        setImportantForAccessibility(hide ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        // Once hidden, no part of the dock remains available to intercept input.
        long duration = immediate ? 0 : ui.duration(Bento.DOCK);
        float offset = ui.dp(Bento.dockHeight(ui) + Bento.M);
        if (!hide) {
            setVisibility(VISIBLE);
            invalidateBackdrop();
        }
        if (duration == 0) {
            setTranslationY(hide ? offset : 0f);
            setAlpha(hide ? 0f : 1f);
            if (hide) setVisibility(INVISIBLE);
        } else {
            animate().translationY(hide ? offset : 0f).alpha(hide ? 0f : 1f).setDuration(duration)
                    .setInterpolator(ScheduleUi.EASE).withEndAction(() -> {
                        if (hidden) setVisibility(INVISIBLE);
                    }).start();
        }
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        return !hidden && super.dispatchTouchEvent(event);
    }
}
