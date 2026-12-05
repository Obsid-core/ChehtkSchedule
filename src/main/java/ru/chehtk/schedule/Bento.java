package ru.chehtk.schedule;

import android.animation.ValueAnimator;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Bento {
    static final int BACKGROUND = 0xff000000, SURFACE = 0xff151517, NESTED = 0xff222225;
    static final int PRESSED = 0xff29292f, INK = 0xfff5f5f5, MUTED = 0xff99999f;
    static final int LAVENDER = 0xffb6a0f4, DIVIDER = 0xff303034, COMPLETED = 0xff85858d;
    static final int CREDIT = 0xffe9bd7e, EXAM = 0xfff39b87, MINT = 0xff8ed5b5, ERROR = 0xffef858d;
    static final int XS = 4, S = 8, M = 12, L = 16, XL = 20, XXL = 24, XXXL = 32;
    static final int RADIUS = 16, TARGET = 48, DOCK_HEIGHT = 80;
    static final int PRESS = 180, DOCK = 320, TRANSITION = 380, SHEET = 450, STAGGER = 70;

    private Bento() {}

    static int dockHeight(ScheduleUi ui) {
        return Math.max(DOCK_HEIGHT, Math.round(36 + 32 * ui.textSizePercent / 100f
                * ui.context.getResources().getConfiguration().fontScale));
    }

    static LinearLayout card(ScheduleUi ui, boolean nested) {
        LinearLayout card = new LinearLayout(ui.context);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = ui.dp(nested ? L : ui.compact ? L : XL);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(ui.rounded(nested ? ui.soft : ui.surface, RADIUS, 0));
        return card;
    }

    static void action(ScheduleUi ui, View view, int fill, Runnable click) {
        view.setMinimumHeight(ui.dp(TARGET));
        view.setFocusable(true);
        view.setBackground(ui.clickable(fill, RADIUS, 0));
        view.setOnClickListener(v -> click.run());
        view.setStateListAnimator(null);
        if (ui.duration(PRESS) == 0) return;
        android.animation.StateListAnimator states = new android.animation.StateListAnimator();
        states.addState(new int[]{android.R.attr.state_pressed}, scale(ui, .98f));
        states.addState(new int[0], scale(ui, 1f));
        view.setStateListAnimator(states);
    }

    private static android.animation.ObjectAnimator scale(ScheduleUi ui, float end) {
        android.animation.ObjectAnimator animator = android.animation.ObjectAnimator.ofPropertyValuesHolder(
                (View) null, android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, end),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, end));
        animator.setDuration(ui.duration(PRESS));
        animator.setInterpolator(ScheduleUi.EASE);
        return animator;
    }

    static LinearLayout pair(ScheduleUi ui, View left, View right, boolean stacked) {
        LinearLayout row = new LinearLayout(ui.context);
        row.setBaselineAligned(false);
        if (stacked) {
            row.setOrientation(LinearLayout.VERTICAL);
            row.addView(left, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(-1, -2);
            second.topMargin = ui.dp(M);
            row.addView(right, second);
        } else {
            LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, -1, 1);
            first.setMarginEnd(ui.dp(M));
            row.addView(left, first);
            row.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
        }
        return row;
    }

    static boolean stack(ScheduleUi ui, float width) {
        return ui.context.getResources().getConfiguration().screenWidthDp < width
                * Math.max(1f, ui.context.getResources().getConfiguration().fontScale * ui.textSizePercent / 100f);
    }

    static TextView digits(ScheduleUi ui, String value, int size, int color) {
        TextView text = ui.text(value, size, color, true);
        text.setFontFeatureSettings("tnum");
        return text;
    }

    static View dot(ScheduleUi ui, int color, int size) {
        View dot = new View(ui.context);
        dot.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(size), ui.dp(size)));
        dot.setBackground(ui.rounded(color, size / 2f, 0));
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return dot;
    }

    static final class Progress extends View {
        private final ScheduleUi ui;
        private final android.graphics.Paint paint = new android.graphics.Paint(3);
        private ValueAnimator animation;
        private float fraction;
        private float target = -1;

        Progress(ScheduleUi ui) {
            super(ui.context);
            this.ui = ui;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void update(float next) {
            if (next == target) return;
            boolean initial = target < 0;
            target = next;
            if (animation != null) animation.cancel();
            if (initial || !isShown() || ui.duration(SHEET) == 0) {
                fraction = next;
                invalidate();
                return;
            }
            animation = ValueAnimator.ofFloat(fraction, next);
            animation.setDuration(ui.duration(SHEET));
            animation.setInterpolator(ScheduleUi.EASE);
            animation.addUpdateListener(value -> {
                fraction = (float) value.getAnimatedValue();
                invalidate();
            });
            animation.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (animation != null) animation.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            float radius = getHeight() / 2f;
            paint.setColor(ui.stroke);
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), radius, radius, paint);
            paint.setColor(ui.accent);
            canvas.drawRoundRect(0, 0, getWidth() * fraction, getHeight(), radius, radius, paint);
        }
    }
}
