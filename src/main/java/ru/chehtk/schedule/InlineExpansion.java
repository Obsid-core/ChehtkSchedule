package ru.chehtk.schedule;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.View;
import android.widget.FrameLayout;

import java.util.function.Supplier;

final class InlineExpansion extends FrameLayout {
    private final ScheduleUi ui;
    private final Supplier<View> content;
    private ValueAnimator animation;
    private float fraction;
    private boolean expanded;
    private int expandedHeight = -1;

    InlineExpansion(ScheduleUi ui, Supplier<View> content) {
        super(ui.context);
        this.ui = ui;
        this.content = content;
        setClipChildren(true);
        setVisibility(GONE);
    }

    boolean isExpanded() {
        return expanded;
    }

    float progress() {
        return fraction;
    }

    // The header determines this while measuring its two columns.
    void setExpandedHeight(int height) {
        if (expandedHeight == height) return;
        expandedHeight = height;
        forceLayout();
    }

    void setExpanded(boolean open, boolean animate) {
        if (expanded == open) return;
        expanded = open;
        cancelTransition();
        if (open) {
            if (getChildCount() == 0) addView(content.get(), new LayoutParams(-1, -2));
            setVisibility(VISIBLE);
        }
        setImportantForAccessibility(open ? IMPORTANT_FOR_ACCESSIBILITY_AUTO
                : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        long duration = animate ? ui.duration(Bento.DOCK) : 0;
        if (duration == 0) {
            finish();
            return;
        }
        animation = ValueAnimator.ofFloat(fraction, open ? 1f : 0f);
        animation.setDuration(duration);
        animation.setInterpolator(ScheduleUi.EASE);
        animation.addUpdateListener(value -> {
            fraction = (float) value.getAnimatedValue();
            requestLayout();
            float strength = .55f * (float) Math.sin(Math.PI * value.getAnimatedFraction());
            MotionBlur.apply(this, strength, false);
        });
        animation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) {
                if (animation == animator) finish();
            }
        });
        animation.start();
    }

    @Override protected void onMeasure(int width, int height) {
        int available = expandedHeight < 0 ? MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                : MeasureSpec.makeMeasureSpec(expandedHeight, MeasureSpec.AT_MOST);
        super.onMeasure(width, available);
        int fullHeight = expandedHeight < 0 ? getMeasuredHeight() : expandedHeight;
        setMeasuredDimension(getMeasuredWidthAndState(), resolveSize(
                Math.round(fullHeight * fraction), height));
    }

    @Override protected void onDetachedFromWindow() {
        cancelTransition();
        finish();
        super.onDetachedFromWindow();
    }

    private void cancelTransition() {
        ValueAnimator running = animation;
        animation = null;
        if (running != null) running.cancel();
    }

    private void finish() {
        animation = null;
        fraction = expanded ? 1f : 0f;
        MotionBlur.clear(this);
        if (!expanded) setVisibility(GONE);
        requestLayout();
    }
}
