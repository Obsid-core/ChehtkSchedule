package ru.chehtk.schedule;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Debug-only fixture. It exercises the real overlay with a deterministic, local result. */
public final class NeuralRefreshPreviewActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private LinearLayout backdrop;
    private ScheduleUi ui;
    private NeuralRefreshOverlay overlay;
    private Runnable pendingResult;
    private String scenario;
    private long delay;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String requestedScenario = getIntent().getStringExtra("result");
        scenario = requestedScenario == null ? "current" : requestedScenario;
        delay = Math.max(0, getIntent().getIntExtra("delay_ms", 2200));
        boolean light = getIntent().getBooleanExtra("light", false);
        boolean motion = getIntent().getBooleanExtra("motion", true);
        boolean glass = getIntent().getBooleanExtra("glass", true);
        ui = new ScheduleUi(this, light ? 1 : 2,
                (light ? SchedulePalette.BLUE : SchedulePalette.MIDNIGHT).ordinal(), 100, false,
                motion ? 100 : 0, glass);
        root = new FrameLayout(this);
        backdrop = new LinearLayout(this);
        backdrop.setOrientation(LinearLayout.VERTICAL);
        int gutter = ui.dp(16);
        backdrop.setPadding(gutter, gutter, gutter, gutter);
        backdrop.setBackgroundColor(ui.background);
        root.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));

        add(ui.text("Расписание", 27, ui.ink, true), 0);
        add(ui.text("Понедельник · Группа 22/2026", 15, ui.muted, false), 12);
        add(ui.button("Проверить расписание", false, () -> start(scenario)), 12);
        addLesson("08:00 – 08:45", "Математика", "Кабинет 301");
        addLesson("08:50 – 09:35", "Физика", "Кабинет 202");
        addLesson("09:45 – 10:30", "Информатика", "Кабинет 402");
        addLesson("10:45 – 11:30", "История", "Кабинет 105");

        setContentView(root);
        if (state == null) backdrop.post(() -> {
            if (!isFinishing() && backdrop.isShown()) start(scenario);
        });
    }

    private void addLesson(String time, String subject, String room) {
        TextView card = ui.text(time + "\n" + subject + "\n" + room, 16, ui.ink, false);
        card.setBackground(ui.rounded(ui.surface, 18, ui.stroke));
        card.setPadding(ui.dp(15), ui.dp(12), ui.dp(15), ui.dp(12));
        card.setGravity(Gravity.CENTER_VERTICAL);
        add(card, 10);
    }

    private void add(TextView text, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = ui.dp(top);
        backdrop.addView(text, params);
    }

    private void start(String outcome) {
        if (overlay == null) {
            overlay = new NeuralRefreshOverlay(ui, backdrop, () -> start("updated"),
                    this::cancelResult, () -> overlay = null);
            root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        }
        if (!overlay.start() || "checking".equals(outcome)) return;
        pendingResult = () -> {
            pendingResult = null;
            if (overlay == null) return;
            if ("error".equals(outcome)) overlay.error("Сайт колледжа не ответил вовремя.");
            else overlay.complete("updated".equals(outcome));
        };
        handler.postDelayed(pendingResult, delay);
    }

    private void cancelResult() {
        if (pendingResult != null) handler.removeCallbacks(pendingResult);
        pendingResult = null;
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (overlay != null) overlay.cancel();
        else super.onBackPressed();
    }

    @Override protected void onStop() {
        cancelResult();
        if (overlay != null) overlay.closeImmediately();
        super.onStop();
    }
}
