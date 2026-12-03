package ru.chehtk.schedule;

import android.animation.ValueAnimator;
import android.annotation.TargetApi;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.renderscript.Allocation;
import android.renderscript.Element;
import android.renderscript.RenderScript;
import android.renderscript.ScriptIntrinsicBlur;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Arrays;
import java.util.function.Consumer;

final class ScheduleUi {
    static final String[] MODES = {"Системная", "Светлая", "Тёмная"};
    static final String[] PALETTES = Arrays.stream(SchedulePalette.values())
            .map(palette -> palette.label).toArray(String[]::new);
    static final int[] SWATCHES = Arrays.stream(SchedulePalette.values())
            .mapToInt(palette -> palette.accent).toArray();
    static final int MIDNIGHT = SchedulePalette.MIDNIGHT_INDEX;
    static final PathInterpolator EASE = new PathInterpolator(.2f, .8f, .2f, 1f);
    private static final int GLASS_RADIUS_DP = 24;
    private static final int BLUR_RADIUS_DP = 48;

    final Context context;
    final boolean dark;
    final boolean compact;
    final boolean glassEnabled;
    final int textSizePercent;
    final int animationPercent;
    final int background;
    final int surface;
    final int soft;
    final int stroke;
    final int ink;
    final int muted;
    final SchedulePalette.LessonColors onlineLesson, lunch;
    final int accent;
    final int onAccent;
    final int tint;
    final int warning;
    final int error;
    final int glassSurface;
    final boolean stackedTable;

    ScheduleUi(Context context, int mode, int palette, int textSizePercent, boolean compact,
               int animationPercent, boolean glassEnabled) {
        this.context = context;
        this.compact = compact;
        this.glassEnabled = glassEnabled;
        this.textSizePercent = textSizePercent;
        this.animationPercent = animationPercent;
        int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        dark = mode == 2 || (mode == 0 && night == Configuration.UI_MODE_NIGHT_YES);
        SchedulePalette.Colors colors = SchedulePalette.at(palette).colors(dark);
        background = colors.background;
        surface = colors.surface;
        soft = colors.soft;
        stroke = colors.stroke;
        ink = colors.ink;
        muted = colors.muted;
        onlineLesson = colors.onlineLesson;
        lunch = colors.lunch;
        accent = colors.accent;
        onAccent = colors.onAccent;
        tint = colors.tint;
        warning = colors.warning;
        error = colors.error;
        glassSurface = colors.glassSurface;
        int numberColumnWidth = Math.max(dp(26), textWidth("№", 13, true) + dp(6));
        int timeColumnWidth = Math.max(dp(57), textWidth("00:00 –", 12, false) + dp(4));
        int roomColumnWidth = Math.max(dp(52), textWidth("000/000", 12, false) + dp(4));
        int subjectWidth = Math.max(dp(85), textWidth("Предмет", 14, true) + dp(18));
        int tableWidth = numberColumnWidth + timeColumnWidth + roomColumnWidth + subjectWidth + dp(42);
        stackedTable = dp(context.getResources().getConfiguration().screenWidthDp) < tableWidth;
    }

    int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    int spacing(int value) {
        return dp(compact ? value * .7f : value);
    }

    TextView text(CharSequence text, float size, int color, boolean bold) {
        return text(text, size, color, bold, Typeface.DEFAULT);
    }

    TextView mono(CharSequence text, float size, int color, boolean bold) {
        return text(text, size, color, bold, Typeface.MONOSPACE);
    }

    private TextView text(CharSequence text, float size, int color, boolean bold, Typeface family) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(size * textSizePercent / 100f);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setTypeface(family, bold ? Typeface.BOLD : Typeface.NORMAL);
        return view;
    }

    private int textWidth(String text, float size, boolean bold) {
        return (int) Math.ceil(mono(text, size, ink, bold).getPaint().measureText(text));
    }

    TextView button(CharSequence label, boolean filled, Runnable action) {
        TextView button = text(label, 14, filled ? onAccent : accent, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setPadding(dp(13), spacing(7), dp(13), spacing(7));
        button.setBackground(clickable(filled ? accent : surface, 16, filled ? 0 : stroke));
        button.setFocusable(true);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    GradientDrawable rounded(int fill, float radius, int border) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        if (border != 0) drawable.setStroke(Math.max(1, dp(1)), border);
        return drawable;
    }

    Drawable clickable(int fill, float radius, int border) {
        int impact = fill == accent ? onAccent : accent;
        if (!animationsEnabled()) {
            StateListDrawable states = new StateListDrawable();
            int pressed = mix(fill, impact, dark ? .19f : .12f);
            states.addState(new int[]{android.R.attr.state_pressed}, rounded(pressed, radius, border));
            states.addState(new int[]{android.R.attr.state_focused}, rounded(fill, radius, impact));
            states.addState(new int[0], rounded(fill, radius, border));
            return states;
        }
        int ripple = withAlpha(impact, dark ? 66 : 42);
        return new RippleDrawable(ColorStateList.valueOf(ripple), rounded(fill, radius, border),
                rounded(Color.WHITE, radius, 0));
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00ffffff) | (alpha << 24);
    }

    static int mix(int first, int second, float ratio) {
        return SchedulePalette.mix(first, second, ratio);
    }

    enum Motion {
        SETTINGS(215, 12, 0, 1f, .86f),
        ORIGINAL(240, 0, 8, .985f, .8f),
        DATE(195, 0, 5, 1f, .76f),
        GROUP(170, 6, 0, 1f, .78f),
        LOADING(150, 0, -4, .98f, .7f),
        CONTENT(220, 0, 7, 1f, .78f),
        CARD(195, 0, 4, .98f, .83f),
        STATUS(165, 0, 3, 1f, .7f),
        DELETE(175, 0, -4, .99f, .76f),
        TOGGLE(145, 0, 0, .97f, .86f),
        POPUP(205, 0, 8, .975f, .8f);

        final int millis, x, y;
        final float scale, alpha;

        Motion(int millis, int x, int y, float scale, float alpha) {
            this.millis = millis;
            this.x = x;
            this.y = y;
            this.scale = scale;
            this.alpha = alpha;
        }
    }

    long duration(long millis) {
        if (!animationsEnabled()) return 0;
        return Math.round(millis * 100.0 / animationPercent);
    }

    private boolean animationsEnabled() {
        return animationPercent > 0 && ValueAnimator.areAnimatorsEnabled();
    }

    void animate(View view, Motion motion) {
        animate(view, motion, 0);
    }

    void animate(View view, Motion motion, long delay) {
        view.animate().cancel();
        long duration = duration(motion.millis);
        if (duration == 0) {
            view.setAlpha(1f);
            view.setTranslationX(0f);
            view.setTranslationY(0f);
            view.setScaleX(1f);
            view.setScaleY(1f);
            return;
        }
        if (view.getAlpha() == 1f) {
            view.setAlpha(motion.alpha);
            view.setTranslationX(dp(motion.x) * (view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1));
            view.setTranslationY(dp(motion.y));
            view.setScaleX(motion.scale);
            view.setScaleY(motion.scale);
        }
        view.animate().alpha(1f).translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(duration(delay)).setDuration(duration).setInterpolator(EASE).start();
    }

    Context dialogContext(int theme) {
        ContextThemeWrapper wrapper = new ContextThemeWrapper(context, theme);
        if (textSizePercent != 100) {
            Configuration override = new Configuration();
            override.fontScale = context.getResources().getConfiguration().fontScale * textSizePercent / 100f;
            wrapper.applyOverrideConfiguration(override);
        }
        return wrapper;
    }

    void showDialog(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) window.setWindowAnimations(0);
        dialog.show();
        styleDialog(dialog);
    }

    View blurBehindDialog(FrameLayout root, View backdrop) {
        if (Build.VERSION.SDK_INT >= 31) {
            int radius = dp(16);
            backdrop.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
            return null;
        }
        if (backdrop.getWidth() == 0 || backdrop.getHeight() == 0) return null;
        Bitmap blurred = blurSnapshot(backdrop);
        if (blurred == null) return null;
        ImageView layer = new ImageView(context);
        layer.setScaleType(ImageView.ScaleType.FIT_XY);
        layer.setImageBitmap(blurred);
        layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        return layer;
    }

    void clearDialogBlur(View backdrop) {
        if (Build.VERSION.SDK_INT >= 31) backdrop.setRenderEffect(null);
    }

    @SuppressWarnings("deprecation") // Android 8–11 lack RenderEffect.
    private Bitmap blurSnapshot(View backdrop) {
        float sample = Math.max(4, dp(4));
        int width = Math.max(1, Math.round(backdrop.getWidth() / sample));
        int height = Math.max(1, Math.round(backdrop.getHeight() / sample));
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.scale((float) width / backdrop.getWidth(), (float) height / backdrop.getHeight());
        backdrop.draw(canvas);

        RenderScript script = null;
        try {
            script = RenderScript.createMultiContext(context, RenderScript.ContextType.NORMAL,
                    RenderScript.CREATE_FLAG_NONE, context.getApplicationInfo().targetSdkVersion);
            Allocation input = Allocation.createFromBitmap(script, bitmap);
            Allocation output = Allocation.createTyped(script, input.getType());
            ScriptIntrinsicBlur blur = ScriptIntrinsicBlur.create(script, Element.U8_4(script));
            blur.setRadius(4f);
            blur.setInput(input);
            blur.forEach(output);
            output.copyTo(bitmap);
            return bitmap;
        } catch (RuntimeException unavailable) {
            bitmap.recycle();
            return null;
        } finally {
            if (script != null) script.destroy();
        }
    }

    void styleDialog(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(rounded(surface, GLASS_RADIUS_DP, stroke));
        window.setDimAmount(.38f);
        if (glassEnabled && Build.VERSION.SDK_INT >= 31) {
            styleBlurredWindow(window);
        }
        if (dialog instanceof AlertDialog alert) {
            for (int id : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE,
                    AlertDialog.BUTTON_NEUTRAL}) {
                TextView button = alert.getButton(id);
                if (button != null) {
                    button.setTextColor(accent);
                    button.setMinHeight(dp(48));
                }
            }
        }
        View panel = window.getDecorView().findViewById(android.R.id.content);
        if (panel != null) animate(panel, Motion.POPUP);
    }

    @TargetApi(31)
    private void styleBlurredWindow(Window window) {
        WindowManager manager = context.getSystemService(WindowManager.class);
        if (manager == null) return;
        Consumer<Boolean> onBlurChanged = enabled -> {
            window.setBackgroundBlurRadius(enabled ? dp(BLUR_RADIUS_DP) : 0);
            window.setBackgroundDrawable(rounded(enabled ? withAlpha(surface, 182) : surface,
                    GLASS_RADIUS_DP, stroke));
            window.setDimAmount(enabled ? .48f : .38f);
        };
        View decor = window.getDecorView();
        decor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                manager.addCrossWindowBlurEnabledListener(context.getMainExecutor(), onBlurChanged);
            }

            @Override public void onViewDetachedFromWindow(View view) {
                manager.removeCrossWindowBlurEnabledListener(onBlurChanged);
            }
        });
        if (decor.isAttachedToWindow()) {
            manager.addCrossWindowBlurEnabledListener(context.getMainExecutor(), onBlurChanged);
        }
    }

    static final class Icon extends View {
        static final int CALENDAR = 0, ARCHIVE = 1, SETTINGS = 2, REFRESH = 3,
                LEFT = 4, RIGHT = 5, CHECK = 6, DOWN = 7;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int type;
        private final int iconSize;
        private int color;

        Icon(ScheduleUi ui, int type, int color) {
            super(ui.context);
            this.type = type;
            this.color = color;
            iconSize = ui.dp(22);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.7f);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void color(int value) {
            color = value;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float scale = Math.min(iconSize, Math.min(getWidth(), getHeight())) / 24f;
            canvas.save();
            canvas.translate((getWidth() - 24 * scale) / 2f, (getHeight() - 24 * scale) / 2f);
            canvas.scale(scale, scale);
            if (getLayoutDirection() == LAYOUT_DIRECTION_RTL && (type == LEFT || type == RIGHT)) {
                canvas.scale(-1f, 1f, 12f, 12f);
            }
            paint.setColor(color);
            switch (type) {
                case CALENDAR:
                    canvas.drawRoundRect(3, 5, 21, 21, 4, 4, paint);
                    canvas.drawLine(7.5f, 3, 7.5f, 7, paint);
                    canvas.drawLine(16.5f, 3, 16.5f, 7, paint);
                    canvas.drawLine(3, 10, 21, 10, paint);
                    canvas.drawLine(8, 15, 11, 15, paint);
                    canvas.drawLine(14, 15, 16, 15, paint);
                    break;
                case ARCHIVE:
                    canvas.drawRoundRect(3, 4.5f, 21, 9.5f, 1.5f, 1.5f, paint);
                    path(canvas, 5, 10, 5, 19.5f, 19, 19.5f, 19, 10);
                    canvas.drawLine(10, 13.5f, 14, 13.5f, paint);
                    break;
                case SETTINGS:
                    canvas.drawLine(4, 6, 11, 6, paint);
                    canvas.drawLine(15, 6, 20, 6, paint);
                    canvas.drawCircle(13, 6, 2, paint);
                    canvas.drawLine(4, 12, 6, 12, paint);
                    canvas.drawLine(10, 12, 20, 12, paint);
                    canvas.drawCircle(8, 12, 2, paint);
                    canvas.drawLine(4, 18, 13, 18, paint);
                    canvas.drawLine(17, 18, 20, 18, paint);
                    canvas.drawCircle(15, 18, 2, paint);
                    break;
                case REFRESH:
                    canvas.drawArc(4, 4, 20, 20, 40, 290, false, paint);
                    path(canvas, 20, 4, 20, 10, 14, 10);
                    break;
                case LEFT:
                    path(canvas, 14.5f, 6, 8.5f, 12, 14.5f, 18);
                    break;
                case RIGHT:
                    path(canvas, 9.5f, 6, 15.5f, 12, 9.5f, 18);
                    break;
                case CHECK:
                    path(canvas, 5, 12, 9.5f, 16.5f, 19, 7);
                    break;
                case DOWN:
                    path(canvas, 6, 9.5f, 12, 15.5f, 18, 9.5f);
                    break;
                default:
                    break;
            }
            canvas.restore();
        }

        private void path(Canvas canvas, float... coordinates) {
            path.rewind();
            path.moveTo(coordinates[0], coordinates[1]);
            for (int i = 2; i < coordinates.length; i += 2) {
                path.lineTo(coordinates[i], coordinates[i + 1]);
            }
            canvas.drawPath(path, paint);
        }
    }

    static final class GlassNavigation extends FrameLayout {
        interface OnSelect { void select(int tab); }

        private static final String[] TABS = {"Расписание", "Архив", "Настройки"};
        private final ScheduleUi ui;
        private final Paint glass = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix shineMatrix = new Matrix();
        private final Path panelClip = new Path();
        private final Path lensClip = new Path();
        private final Icon[] icons = new Icon[TABS.length];
        private final TextView[] labels = new TextView[TABS.length];
        private final LinearLayout[] buttons = new LinearLayout[TABS.length];
        private int selected;
        private float position;
        private float sheen = 1;
        private ValueAnimator animator;
        private Shader panelEdge;
        private Shader glassFill;
        private Shader glassEdge;
        private float segment;
        private float normalWidth;
        private float capsuleHeight;
        private View backdrop;
        private BackdropBlur blur;
        private boolean backdropDirty = true;
        private boolean backdropFrozen;
        private final ViewTreeObserver.OnScrollChangedListener onBackdropScroll = this::invalidateBackdrop;
        private final ViewTreeObserver.OnGlobalLayoutListener onBackdropLayout = this::invalidateBackdrop;

        GlassNavigation(ScheduleUi ui, int selected, OnSelect action) {
            super(ui.context);
            this.ui = ui;
            this.selected = selected;
            position = selected;
            setWillNotDraw(false);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), ui.dp(GLASS_RADIUS_DP));
                    outline.setAlpha(.8f);
                }
            });
            setElevation(ui.dp(ui.glassEnabled ? 8 : 3));
            LinearLayout row = new LinearLayout(ui.context);
            row.setMinimumHeight(ui.dp(65));
            row.setPadding(ui.dp(5), ui.dp(7), ui.dp(5), ui.dp(7));
            addView(row, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
            for (int i = 0; i < TABS.length; i++) {
                int tab = i;
                LinearLayout button = new LinearLayout(ui.context);
                button.setOrientation(LinearLayout.VERTICAL);
                button.setGravity(Gravity.CENTER);
                button.setFocusable(true);
                button.setMinimumHeight(ui.dp(48));
                button.setContentDescription(TABS[i]);
                button.setOnClickListener(v -> action.select(tab));
                StateListDrawable focus = new StateListDrawable();
                focus.addState(new int[]{android.R.attr.state_focused},
                        ui.rounded(Color.TRANSPARENT, 18, ui.accent));
                button.setBackground(focus);
                buttons[i] = button;
                Icon icon = new Icon(ui, i, ui.muted);
                icons[i] = icon;
                button.addView(icon, new LinearLayout.LayoutParams(ui.dp(28), ui.dp(27)));
                TextView label = ui.text(TABS[i], 11, ui.muted, true);
                label.setGravity(Gravity.CENTER);
                label.setMaxLines(1);
                label.setEllipsize(TextUtils.TruncateAt.END);
                label.setPadding(ui.dp(7), 0, ui.dp(7), 0);
                int labelSize = Math.round(11 * ui.textSizePercent / 100f);
                label.setAutoSizeTextTypeUniformWithConfiguration(8, Math.max(9, labelSize), 1,
                        TypedValue.COMPLEX_UNIT_SP);
                label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                labels[i] = label;
                button.addView(label, new LinearLayout.LayoutParams(-1, -2));
                row.addView(button, new LinearLayout.LayoutParams(0, -1, 1));
            }
            updateButtons();
        }

        void select(int tab) {
            if (selected == tab) return;
            selected = tab;
            updateButtons();
            if (animator != null) animator.cancel();
            long duration = ui.duration(285);
            if (duration == 0) {
                position = tab;
                sheen = 1;
                setElevation(ui.dp(ui.glassEnabled ? 8 : 3));
                invalidate();
                return;
            }
            TextView label = labels[tab];
            label.setAlpha(0f);
            label.setTranslationY(ui.dp(3));
            label.animate().alpha(1f).translationY(0f).setDuration(ui.duration(190))
                    .setInterpolator(EASE).start();
            float from = position;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(duration);
            animator.setInterpolator(EASE);
            animator.addUpdateListener(value -> {
                sheen = (float) value.getAnimatedValue();
                position = from + (tab - from) * sheen;
                if (ui.glassEnabled) setElevation(ui.dp(8f + 3f * lensStrength()));
                invalidate();
            });
            animator.start();
        }

        private void updateButtons() {
            for (int i = 0; i < buttons.length; i++) {
                boolean active = i == selected;
                buttons[i].setSelected(active);
                icons[i].color(active ? mix(ui.accent, ui.ink, .24f) : ui.ink);
                TextView label = labels[i];
                label.animate().cancel();
                label.setAlpha(1f);
                label.setTranslationY(0f);
                label.setTextColor(ui.ink);
                label.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
            }
        }

        void setBackdrop(View target) {
            backdrop = target;
            invalidateBackdrop();
        }

        void invalidateBackdrop() {
            if (!ui.glassEnabled || Build.VERSION.SDK_INT < 31) return;
            backdropDirty = true;
            invalidate();
        }

        void setBackdropFrozen(boolean frozen) {
            if (backdropFrozen == frozen) return;
            backdropFrozen = frozen;
            if (!frozen) invalidateBackdrop();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (ui.glassEnabled && Build.VERSION.SDK_INT >= 31) {
                ViewTreeObserver observer = getViewTreeObserver();
                observer.addOnScrollChangedListener(onBackdropScroll);
                observer.addOnGlobalLayoutListener(onBackdropLayout);
                backdropDirty = true;
            }
        }

        @Override protected void onDetachedFromWindow() {
            if (animator != null) animator.cancel();
            position = selected;
            sheen = 1;
            if (ui.glassEnabled && Build.VERSION.SDK_INT >= 31) {
                ViewTreeObserver observer = getViewTreeObserver();
                if (observer.isAlive()) {
                    observer.removeOnScrollChangedListener(onBackdropScroll);
                    observer.removeOnGlobalLayoutListener(onBackdropLayout);
                }
                blur = null;
            }
            super.onDetachedFromWindow();
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            if (width <= 0 || height <= 0) return;
            segment = (width - 2f * ui.dp(5)) / TABS.length;
            normalWidth = Math.max(1f, segment - ui.dp(10));
            capsuleHeight = Math.max(1f, height - 2f * ui.dp(7));
            float radius = ui.dp(GLASS_RADIUS_DP);
            panelClip.rewind();
            panelClip.addRoundRect(0, 0, width, height, radius, radius, Path.Direction.CW);
            panelEdge = new LinearGradient(0, 0, width, height,
                    withAlpha(Color.WHITE, ui.dark ? 82 : 235), withAlpha(ui.accent, ui.dark ? 80 : 62),
                    Shader.TileMode.CLAMP);
            int reflection = mix(ui.tint, Color.WHITE, ui.dark ? .07f : .6f);
            glassFill = new LinearGradient(0, 0, normalWidth, capsuleHeight,
                    new int[]{withAlpha(reflection, 237), withAlpha(ui.tint, 216),
                            withAlpha(mix(ui.tint, ui.accent, .10f), 231)},
                    new float[]{0f, .52f, 1f}, Shader.TileMode.CLAMP);
            glassEdge = new LinearGradient(0, 0, normalWidth, capsuleHeight,
                    withAlpha(Color.WHITE, ui.dark ? 104 : 233), withAlpha(ui.accent, 92),
                    Shader.TileMode.CLAMP);
            backdropDirty = true;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (panelEdge == null) return;
            boolean blurred = drawBackdrop(canvas);
            glass.setShader(null);
            glass.setStyle(Paint.Style.FILL);
            glass.setColor(blurred ? withAlpha(ui.glassSurface, 128) : ui.surface);
            canvas.drawPath(panelClip, glass);
            glass.setStyle(Paint.Style.STROKE);
            glass.setStrokeWidth(Math.max(1, ui.dp(1)));
            glass.setColor(ui.stroke);
            if (ui.glassEnabled) glass.setShader(panelEdge);
            canvas.save();
            canvas.clipPath(panelClip);
            canvas.drawPath(panelClip, glass);
            canvas.restore();
            glass.setShader(null);

            float stretch = ui.glassEnabled ? lensStrength() * ui.dp(6) : 0f;
            float logicalPosition = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? TABS.length - 1 - position : position;
            float left = 2f * ui.dp(5) + segment * logicalPosition - stretch;
            float top = ui.dp(7);
            float width = normalWidth + 2f * stretch;
            float radius = Math.min(ui.dp(20), capsuleHeight / 2f);
            if (blurred && stretch > 0 && !backdropFrozen) {
                drawRefractedBackdrop(canvas, left, top, width, radius, stretch);
            }
            shineMatrix.setScale(width / normalWidth, 1);
            shineMatrix.postTranslate(ui.dp(4) * lensStrength(), 0);
            glassFill.setLocalMatrix(shineMatrix);
            glassEdge.setLocalMatrix(shineMatrix);
            canvas.save();
            canvas.translate(left, top);
            glass.setStyle(Paint.Style.FILL);
            glass.setColor(ui.tint);
            if (ui.glassEnabled) glass.setShader(glassFill);
            canvas.drawRoundRect(0, 0, width, capsuleHeight, radius, radius, glass);
            glass.setStyle(Paint.Style.STROKE);
            glass.setStrokeWidth(ui.dp(1));
            glass.setColor(ui.stroke);
            if (ui.glassEnabled) glass.setShader(glassEdge);
            canvas.drawRoundRect(0, 0, width, capsuleHeight, radius, radius, glass);
            glass.setShader(null);
            canvas.restore();
        }

        private float lensStrength() {
            return (float) Math.sin(sheen * Math.PI);
        }

        private boolean drawBackdrop(Canvas canvas) {
            if (!ui.glassEnabled || Build.VERSION.SDK_INT < 31 || !canvas.isHardwareAccelerated()
                    || backdrop == null || !backdrop.isLaidOut()) {
                return false;
            }
            if (backdropFrozen && blur == null) return false;
            if (blur == null) blur = new BackdropBlur(ui.dp(BLUR_RADIUS_DP));
            if (backdropDirty && !backdropFrozen) {
                blur.capture(backdrop, this, ui.background);
                backdropDirty = false;
            }
            canvas.save();
            canvas.clipPath(panelClip);
            blur.draw(canvas);
            canvas.restore();
            return true;
        }

        @TargetApi(31)
        private void drawRefractedBackdrop(Canvas canvas, float left, float top, float width,
                                          float radius, float stretch) {
            lensClip.rewind();
            lensClip.addRoundRect(left, top, left + width, top + capsuleHeight,
                    radius, radius, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(panelClip);
            canvas.clipPath(lensClip);
            float lensScale = 1f + stretch / Math.max(1, width);
            canvas.scale(lensScale, lensScale, left + width / 2f, top + capsuleHeight / 2f);
            blur.draw(canvas);
            canvas.restore();
        }
    }

    @TargetApi(31)
    private static final class BackdropBlur {
        private static final float SAMPLE_SCALE = .5f;
        private final RenderNode display = new RenderNode("Schedule navigation backdrop");
        private final int radius;
        private final int[] sourcePosition = new int[2];
        private final int[] panelPosition = new int[2];

        BackdropBlur(int radius) {
            this.radius = radius;
            float sampledRadius = radius * SAMPLE_SCALE;
            display.setRenderEffect(RenderEffect.createBlurEffect(sampledRadius, sampledRadius, Shader.TileMode.CLAMP));
        }

        void capture(View source, View panel, int background) {
            source.getLocationInWindow(sourcePosition);
            panel.getLocationInWindow(panelPosition);
            int width = Math.round((panel.getWidth() + radius * 2) * SAMPLE_SCALE);
            int height = Math.round((panel.getHeight() + radius * 2) * SAMPLE_SCALE);
            display.setPosition(0, 0, width, height);
            Canvas recording = display.beginRecording();
            try {
                recording.drawColor(background);
                recording.scale(SAMPLE_SCALE, SAMPLE_SCALE);
                recording.translate(sourcePosition[0] - panelPosition[0] + radius,
                        sourcePosition[1] - panelPosition[1] + radius);
                source.draw(recording);
            } finally {
                display.endRecording();
            }
        }

        void draw(Canvas canvas) {
            canvas.save();
            canvas.translate(-radius, -radius);
            canvas.scale(1 / SAMPLE_SCALE, 1 / SAMPLE_SCALE);
            canvas.drawRenderNode(display);
            canvas.restore();
        }
    }
}
