package ru.chehtk.schedule;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

final class ScheduleSearchDialog {
    private final ScheduleUi ui;
    private final FrameLayout root;
    private final View surface;
    private final Dialog dialog;
    private final TextView message;
    private final FrameLayout badge;
    private final View.OnLayoutChangeListener applyBlurOnLayout;
    private View backdrop;
    private ValueAnimator ripple;
    private boolean blurred;

    ScheduleSearchDialog(ScheduleUi ui, int theme, FrameLayout root, View surface, String detail) {
        this.ui = ui;
        this.root = root;
        this.surface = surface;
        dialog = new Dialog(ui.dialogContext(theme));
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setTitle("Поиск расписания");
        dialog.setCanceledOnTouchOutside(false);

        LinearLayout panel = new LinearLayout(root.getContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(ui.dp(22), ui.dp(22), ui.dp(22), ui.dp(22));

        badge = new FrameLayout(root.getContext());
        badge.setBackground(ui.clickable(ui.tint, 26, 0));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ScheduleUi.Icon icon = new ScheduleUi.Icon(ui, ScheduleUi.Icon.REFRESH, ui.accent);
        badge.addView(icon, new FrameLayout.LayoutParams(ui.dp(25), ui.dp(25), Gravity.CENTER));
        panel.addView(badge, new LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)));

        TextView title = ui.text("Проверяем расписание", 18, ui.ink, true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = ui.dp(12);
        panel.addView(title, titleParams);
        message = ui.text(detail, 14, ui.muted, false);
        message.setGravity(Gravity.CENTER);
        message.setMinLines(2);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(-1, -2);
        detailParams.topMargin = ui.dp(6);
        panel.addView(message, detailParams);
        dialog.setContentView(panel);

        applyBlurOnLayout = new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                                 int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (right <= left || bottom <= top) return;
                surface.removeOnLayoutChangeListener(this);
                if (dialog.isShowing()) applyBlur();
            }
        };
        if (surface.isLaidOut()) applyBlur();
        else surface.addOnLayoutChangeListener(applyBlurOnLayout);
        dialog.setOnDismissListener(ignored -> clearEffects());
        ui.showDialog(dialog);
        Window window = dialog.getWindow();
        int width = root.getResources().getConfiguration().screenWidthDp;
        if (window != null) window.setLayout(ui.dp(Math.min(320, width - 32)), -2);
        startRipple();
    }

    void setDetail(String detail) {
        if (!TextUtils.equals(message.getText(), detail)) message.setText(detail);
    }

    void dismiss() {
        dialog.setOnDismissListener(null);
        dialog.dismiss();
        clearEffects();
    }

    private void applyBlur() {
        backdrop = ui.blurBehindDialog(root, surface);
        blurred = true;
    }

    private void startRipple() {
        long duration = ui.duration(1150);
        if (duration == 0) return;
        ripple = ValueAnimator.ofFloat(0f, 1f);
        ripple.setDuration(duration);
        ripple.setInterpolator(new LinearInterpolator());
        ripple.setRepeatCount(ValueAnimator.INFINITE);
        ripple.addUpdateListener(animation -> {
            boolean pressed = animation.getAnimatedFraction() < .24f;
            if (badge.isPressed() != pressed) badge.setPressed(pressed);
        });
        ripple.start();
    }

    private void clearEffects() {
        surface.removeOnLayoutChangeListener(applyBlurOnLayout);
        if (ripple != null) {
            ripple.cancel();
            ripple = null;
            badge.setPressed(false);
        }
        if (blurred) {
            ui.clearDialogBlur(surface);
            blurred = false;
        }
        if (backdrop != null) {
            root.removeView(backdrop);
            backdrop = null;
        }
    }
}
