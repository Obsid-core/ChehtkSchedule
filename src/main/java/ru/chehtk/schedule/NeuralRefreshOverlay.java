package ru.chehtk.schedule;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

import static ru.chehtk.schedule.LiquidMotion.clamp;
import static ru.chehtk.schedule.LiquidMotion.lerp;
import static ru.chehtk.schedule.LiquidMotion.smooth;

@SuppressLint("ViewConstructor") // Created with the active UI palette and request callbacks.
final class NeuralRefreshOverlay extends FrameLayout {
    enum State { IDLE, ENTERING, CHECKING, COLLAPSING, RESULT, EXITING, ERROR, CANCELLED }

    private static final String CHECKING_TEXT = "Проверяем расписание…";
    private final ScheduleUi ui;
    private final ViewGroup backdrop;
    private final NeuralRefreshScene scene;
    private final LinearLayout status;
    private final TextView message, retry, dismiss;
    private final Runnable onRetry, onCancel, onClosed;
    private final Runnable resultTimeout = this::exit;
    private final Choreographer.FrameCallback frame = ignored -> drawFrame();
    private final long enterMs, exitMs, collapseMs, spawnMs, pulseMs, errorMs;
    private final boolean motion;
    private final boolean glass;
    private int backdropAccessibility, backdropFocusability;
    private View previousFocus;
    private BackdropBlur blur;
    private boolean frameQueued;
    private State state = State.IDLE;
    private long started, phaseStart;
    private float presence, spawn, collapse, pulse, quiet;
    private float fromPresence, fromSpawn, fromPulse;
    private boolean changed;

    NeuralRefreshOverlay(ScheduleUi ui, ViewGroup backdrop, Runnable onRetry, Runnable onCancel, Runnable onClosed) {
        super(ui.context);
        this.ui = ui;
        this.backdrop = backdrop;
        this.onRetry = onRetry;
        this.onCancel = onCancel;
        this.onClosed = onClosed;
        enterMs = ui.duration(LiquidMotion.OVERLAY_ENTER_MS);
        exitMs = ui.duration(LiquidMotion.OVERLAY_EXIT_MS);
        collapseMs = ui.duration(LiquidMotion.NETWORK_COLLAPSE_MS);
        spawnMs = ui.duration(LiquidMotion.NETWORK_SPAWN_MS);
        pulseMs = ui.duration(LiquidMotion.ORB_PULSE_MS);
        errorMs = ui.duration(LiquidMotion.ERROR_SETTLE_MS);
        motion = enterMs > 0;
        glass = ui.glassEnabled;
        setClickable(true);
        setFocusableInTouchMode(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        if (Build.VERSION.SDK_INT >= 28) setAccessibilityPaneTitle("Проверка расписания");
        scene = new NeuralRefreshScene(ui,
                ui.dark ? LiquidMotion.DARK_THEME_COLORS : LiquidMotion.LIGHT_THEME_COLORS);
        addView(scene, new LayoutParams(-1, -1));
        status = new LinearLayout(ui.context);
        status.setOrientation(LinearLayout.VERTICAL);
        status.setGravity(Gravity.CENTER_HORIZONTAL);
        int gutter = ui.dp(22);
        status.setPadding(gutter, 0, gutter, 0);
        message = ui.text(CHECKING_TEXT, 18, ui.ink, true);
        message.setGravity(Gravity.CENTER);
        message.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        status.addView(message, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout actions = new LinearLayout(ui.context);
        actions.setGravity(Gravity.CENTER);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        retry = ui.button("Повторить", true, onRetry);
        retry.setVisibility(GONE);
        dismiss = ui.button("Отменить", false, this::cancel);
        actions.addView(retry, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams dismissParams = new LinearLayout.LayoutParams(-2, -2);
        dismissParams.setMarginStart(ui.dp(8));
        actions.addView(dismiss, dismissParams);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, -2);
        actionsParams.topMargin = ui.dp(8);
        status.addView(actions, actionsParams);
        addView(status, new LayoutParams(-1, -2, Gravity.TOP));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        backdropAccessibility = backdrop.getImportantForAccessibility();
        backdrop.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        backdropFocusability = backdrop.getDescendantFocusability();
        previousFocus = backdrop.findFocus();
        backdrop.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        requestFocus();
        if (Build.VERSION.SDK_INT >= 31 && glass && backdrop.isHardwareAccelerated()) {
            blur = new BackdropBlur(backdrop, ui.dp(LiquidMotion.BLUR_INTENSITY_DP)
                    * LiquidMotion.BLUR_RENDER_EFFECT_FACTOR);
        }
    }

    @Override protected void onDetachedFromWindow() {
        stopFrames();
        if (blur != null) blur.close();
        blur = null;
        enterState(State.IDLE);
        backdrop.setImportantForAccessibility(backdropAccessibility);
        backdrop.setDescendantFocusability(backdropFocusability);
        if (previousFocus != null && previousFocus.isAttachedToWindow()) previousFocus.requestFocus();
        previousFocus = null;
        super.onDetachedFromWindow();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // Keep the sphere fixed when actions appear, with room for larger status text.
        float maximumStatusTop = getHeight() - status.getMeasuredHeight() - ui.dp(38);
        float desiredCenter = getHeight() * .43f;
        float offset = ui.dp(LiquidMotion.ORB_SIZE_DP * .5f + 22f);
        float orbY = Math.max(ui.dp(62), Math.min(desiredCenter, maximumStatusTop - offset));
        int statusTop = Math.round(orbY + offset);
        scene.setCenterY(orbY);
        status.offsetTopAndBottom(statusTop - status.getTop());
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) {
        return true;
    }

    boolean start() {
        if (state != State.IDLE && state != State.ERROR) return false;
        stopFrames();
        started = SystemClock.uptimeMillis();
        fromPresence = presence;
        spawn = collapse = pulse = quiet = 0f;
        scene.reset();
        enterState(motion ? State.ENTERING : State.CHECKING);
        showStatus(CHECKING_TEXT, false, "Отменить");
        presence = motion ? presence : 1f;
        renderFrame(0);
        if (motion) queueFrame();
        return true;
    }

    void complete(boolean changed) {
        if (state != State.ENTERING && state != State.CHECKING) return;
        this.changed = changed;
        if (!motion) {
            showResult();
            return;
        }
        fromPresence = presence;
        fromSpawn = spawn;
        scene.freeze();
        enterState(State.COLLAPSING);
        dismiss.setVisibility(INVISIBLE);
        queueFrame();
    }

    void error(String detail) {
        if (state != State.ENTERING && state != State.CHECKING) return;
        fromPresence = presence;
        fromSpawn = spawn;
        scene.freeze();
        enterState(State.ERROR);
        showStatus(detail, true, "Закрыть");
        if (motion) queueFrame();
        else {
            presence = quiet = 1f;
            renderFrame(0);
        }
    }

    void cancel() {
        switch (state) {
            case ENTERING, CHECKING -> {
                cancelCheck();
                exit();
            }
            case ERROR, COLLAPSING, RESULT -> exit();
            default -> { }
        }
    }

    void closeImmediately() {
        if (state == State.ENTERING || state == State.CHECKING) cancelCheck();
        finish();
    }

    private void cancelCheck() {
        enterState(State.CANCELLED);
        onCancel.run();
    }

    private void exit() {
        if (state == State.IDLE || state == State.EXITING) return;
        removeCallbacks(resultTimeout);
        fromPresence = presence;
        fromSpawn = spawn;
        fromPulse = pulse;
        // An early cancel keeps the existing network geometry as it fades out.
        scene.freeze();
        enterState(State.EXITING);
        if (retry.getVisibility() == VISIBLE) retry.setVisibility(INVISIBLE);
        dismiss.setVisibility(INVISIBLE);
        if (motion) queueFrame();
        else finish();
    }

    private void showResult() {
        enterState(State.RESULT);
        showStatus(changed ? "Расписание обновлено" : "Расписание актуально", false, null);
        postDelayed(resultTimeout, LiquidMotion.RESULT_HOLD_MS);
    }

    private void showStatus(String text, boolean retryable, String dismissLabel) {
        message.setText(text);
        retry.setVisibility(retryable ? VISIBLE : GONE);
        dismiss.setText(dismissLabel);
        dismiss.setVisibility(dismissLabel == null ? INVISIBLE : VISIBLE);
    }

    private void enterState(State next) {
        state = next;
        phaseStart = SystemClock.uptimeMillis();
    }

    private float phase(long now, long duration) {
        return clamp((now - phaseStart) / (float) Math.max(1, duration));
    }

    private void drawFrame() {
        frameQueued = false;
        long now = SystemClock.uptimeMillis();
        float next = 0f;
        boolean continueMotion = true;
        switch (state) {
            case ENTERING -> {
                next = phase(now, enterMs);
                presence = lerp(fromPresence, 1f, smooth(next));
                spawn = smooth((now - started) / (float) Math.max(1, spawnMs));
                if (next >= 1f) enterState(State.CHECKING);
            }
            case CHECKING -> spawn = smooth((now - started)
                    / (float) Math.max(1, spawnMs));
            case COLLAPSING -> {
                next = phase(now, collapseMs);
                presence = lerp(fromPresence, 1f, smooth(next * 1.8f));
                spawn = fromSpawn;
                collapse = next;
                if (next >= 1f) showResult();
            }
            case RESULT -> {
                next = phase(now, collapseMs);
                pulse = next < .24f ? smooth(next / .24f) : 1f - smooth((next - .24f) / .76f);
            }
            case ERROR -> {
                next = phase(now, errorMs);
                quiet = smooth(next);
                spawn = fromSpawn;
                presence = lerp(fromPresence, 1f, quiet);
                continueMotion = next < 1f;
            }
            case EXITING -> {
                next = phase(now, exitMs);
                if (next >= 1f) {
                    finish();
                    return;
                }
                presence = fromPresence * (1f - smooth(next));
                spawn = fromSpawn;
                pulse = fromPulse * (1f - next);
            }
            default -> { return; }
        }
        renderFrame(now - started);
        if (continueMotion) queueFrame();
    }

    private void renderFrame(long elapsed) {
        float time = motion ? elapsed * LiquidMotion.ORB_PULSE_MS
                / (float) Math.max(1, pulseMs) : 0f;
        scene.setFrame(time, presence, spawn, collapse, pulse, quiet);
        status.setAlpha(smooth((presence - .12f) / .75f));
        if (blur != null) blur.update(presence);
    }

    private void queueFrame() {
        if (frameQueued || !isAttachedToWindow()) return;
        frameQueued = true;
        Choreographer.getInstance().postFrameCallback(frame);
    }

    private void stopFrames() {
        if (frameQueued) Choreographer.getInstance().removeFrameCallback(frame);
        frameQueued = false;
        removeCallbacks(resultTimeout);
    }

    private void finish() {
        if (getParent() instanceof FrameLayout host) {
            host.removeView(this);
            onClosed.run();
        }
    }

    @SuppressLint("UseRequiresApi") // The constructor is gated in onAttachedToWindow.
    @android.annotation.TargetApi(31)
    private static final class BackdropBlur {
        private final View view;
        private final WindowManager manager;
        private final Consumer<Boolean> blurAvailability = this::onBlurAvailability;
        private final RenderEffect[] effects = new RenderEffect[13];
        private final float radius;
        private boolean available;
        private float presence;
        private int applied;

        BackdropBlur(View view, float radius) {
            this.view = view;
            this.radius = radius;
            Context context = view.getContext();
            manager = context.getSystemService(WindowManager.class);
            available = manager.isCrossWindowBlurEnabled();
            manager.addCrossWindowBlurEnabledListener(context.getMainExecutor(), blurAvailability);
        }

        private void onBlurAvailability(boolean enabled) {
            available = enabled;
            update(presence);
        }

        void update(float progress) {
            presence = progress;
            int level = available
                    ? Math.round((effects.length - 1) * progress) : 0;
            if (level == applied) return;
            applied = level;
            if (level > 0 && effects[level] == null) {
                float amount = Math.max(.5f, radius * level / (effects.length - 1));
                effects[level] = RenderEffect.createBlurEffect(amount, amount, Shader.TileMode.CLAMP);
            }
            view.setRenderEffect(effects[level]);
        }

        void close() {
            manager.removeCrossWindowBlurEnabledListener(blurAvailability);
            available = false;
            update(0f);
        }
    }
}
