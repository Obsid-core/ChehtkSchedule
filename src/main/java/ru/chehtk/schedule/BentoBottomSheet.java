package ru.chehtk.schedule;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class BentoBottomSheet extends Dialog {
    private static final float DIM = .45f, DEPTH = .965f;
    final LinearLayout body;
    final ScrollView scroll;
    private final ScheduleUi ui;
    private final View backdrop;
    private final boolean depth;
    private final LinearLayout panel;
    private ValueAnimator transition;
    private float openness;
    private boolean closing;

    BentoBottomSheet(ScheduleUi ui, View backdrop, boolean depth, String title) {
        super(ui.context);
        this.ui = ui;
        this.backdrop = backdrop;
        this.depth = depth;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setTitle(title);
        setCanceledOnTouchOutside(true);
        panel = new LinearLayout(ui.context);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = ui.rounded(ui.soft, Bento.RADIUS, 0);
        float radius = ui.dp(Bento.RADIUS);
        background.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        panel.setBackground(background);
        panel.setPadding(ui.dp(Bento.XL), 0, ui.dp(Bento.XL), ui.dp(Bento.XL));

        FrameLayout grip = new FrameLayout(ui.context) {
            @Override public boolean performClick() {
                super.performClick();
                return true;
            }
        };
        View handle = new View(ui.context);
        handle.setBackground(ui.rounded(ui.muted, 2, 0));
        grip.addView(handle, new FrameLayout.LayoutParams(ui.dp(32), ui.dp(4), Gravity.CENTER));
        grip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(grip, new LinearLayout.LayoutParams(-1, ui.dp(32)));
        grip.setOnTouchListener(new View.OnTouchListener() {
            private float down;
            private boolean dragging;

            @Override public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        down = event.getRawY();
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float delta = Math.max(0, event.getRawY() - down);
                        if (delta > ViewConfiguration.get(ui.context).getScaledTouchSlop()) {
                            dragging = true;
                            if (transition != null) transition.cancel();
                            update(1f - Math.min(1f, delta / Math.max(1, panel.getHeight())));
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!dragging) view.performClick();
                        if (dragging && event.getRawY() - down > ui.dp(64)) dismiss();
                        else if (dragging) moveTo(1f);
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        if (dragging) moveTo(1f);
                        return true;
                    default:
                        return false;
                }
            }
        });

        LinearLayout caption = new LinearLayout(ui.context);
        caption.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = ui.text(title, 20, ui.ink, true);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        caption.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = ui.text("×", 24, ui.muted, true);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Закрыть");
        Bento.action(ui, close, ui.soft, this::dismiss);
        caption.addView(close, new LinearLayout.LayoutParams(ui.dp(Bento.TARGET), -2));
        panel.addView(caption);

        scroll = new ScrollView(ui.context) {
            @Override protected void onMeasure(int width, int height) {
                int available = MeasureSpec.getSize(height);
                int limit = Math.max(ui.dp(80), (int) (ui.context.getResources()
                        .getDisplayMetrics().heightPixels * .74f));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(Math.min(available, limit), MeasureSpec.AT_MOST));
            }
        };
        scroll.setVerticalScrollBarEnabled(false);
        body = new LinearLayout(ui.context);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        panel.setFocusableInTouchMode(true);
        setContentView(panel);
    }

    @Override public void show() {
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        window.setWindowAnimations(0);
        window.setDimAmount(0f);
        super.show();
        window.setLayout(-1, -2);
        panel.requestFocus();
        if (ui.duration(Bento.SHEET) == 0) {
            update(1f);
        } else {
            panel.setAlpha(0f);
            panel.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    panel.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (!isShowing() || closing) return true;
                    update(0f);
                    moveTo(1f);
                    return true;
                }
            });
        }
    }

    private void update(float fraction) {
        openness = fraction;
        panel.setTranslationY(panel.getHeight() * (1f - fraction));
        panel.setAlpha(1f);
        getWindow().setDimAmount(DIM * fraction);
        if (depth && ui.duration(Bento.SHEET) > 0) {
            float scale = 1f - (1f - DEPTH) * fraction;
            backdrop.setScaleX(scale);
            backdrop.setScaleY(scale);
        }
    }

    private void moveTo(float end) {
        if (transition != null) transition.cancel();
        transition = ValueAnimator.ofFloat(openness, end);
        transition.setInterpolator(ScheduleUi.EASE);
        transition.setDuration(ui.duration(Bento.SHEET));
        transition.addUpdateListener(value -> {
            update((float) value.getAnimatedValue());
            float strength = (float) Math.sin(Math.PI * value.getAnimatedFraction());
            MotionBlur.apply(panel, strength, false);
        });
        transition.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                if (transition == animator) {
                    MotionBlur.clear(panel);
                    if (closing) closeNow();
                }
            }
        });
        transition.start();
    }

    @Override public void dismiss() {
        if (closing || !isShowing()) return;
        if (ui.duration(Bento.SHEET) == 0 || openness == 0f) {
            closeNow();
        } else {
            if (transition != null) transition.cancel();
            closing = true;
            moveTo(0f);
        }
    }

    void closeNow() {
        ValueAnimator running = transition;
        transition = null;
        if (running != null) running.cancel();
        panel.animate().cancel();
        MotionBlur.clear(panel);
        backdrop.setScaleX(1f);
        backdrop.setScaleY(1f);
        super.dismiss();
    }
}
