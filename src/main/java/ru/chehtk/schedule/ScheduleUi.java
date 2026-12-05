package ru.chehtk.schedule;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

import java.util.Arrays;

final class ScheduleUi {
    static final String[] MODES = {"Светлая", "Тёмная"};
    static final String[] PALETTES = Arrays.stream(SchedulePalette.values())
            .map(palette -> palette.label).toArray(String[]::new);
    static final int[] SWATCHES = Arrays.stream(SchedulePalette.values())
            .mapToInt(palette -> palette.accent).toArray();
    static final PathInterpolator EASE = new PathInterpolator(.22f, .75f, .22f, 1f);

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
    final int completed, breakInk, credit, exam;

    ScheduleUi(Context context, int mode, int palette, int textSizePercent, boolean compact,
               int animationPercent, boolean glassEnabled) {
        this.context = context;
        this.compact = compact;
        this.glassEnabled = glassEnabled;
        this.textSizePercent = textSizePercent;
        this.animationPercent = animationPercent;
        dark = mode != 1;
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
        completed = SchedulePalette.readable(Bento.COMPLETED, ink, surface, soft);
        breakInk = SchedulePalette.readable(Bento.MINT, ink, background, surface);
        credit = SchedulePalette.readable(Bento.CREDIT, ink, soft);
        exam = SchedulePalette.readable(Bento.EXAM, ink, soft);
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

    private TextView text(CharSequence text, float size, int color, boolean bold, Typeface family) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(size * textSizePercent / 100f);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setTypeface(bold ? Typeface.create(family == Typeface.MONOSPACE ? "monospace" : "sans-serif-medium",
                Typeface.NORMAL) : family);
        float line = size >= 48 ? 56 : size >= 32 ? 40 : size >= 24 ? 32 : size >= 20 ? 28
                : size >= 16 ? 24 : size >= 13 ? 20 : 16;
        int linePx = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                line * textSizePercent / 100f, context.getResources().getDisplayMetrics()));
        if (Build.VERSION.SDK_INT >= 28) view.setLineHeight(linePx);
        else view.setLineSpacing(linePx - view.getPaint().getFontSpacing(), 1f);
        return view;
    }

    TextView button(CharSequence label, boolean filled, Runnable action) {
        TextView button = text(label, 14, filled ? onAccent : accent, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setPadding(dp(13), spacing(7), dp(13), spacing(7));
        button.setBackground(clickable(filled ? accent : surface, Bento.RADIUS, 0));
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
            int pressed = fill == surface && surface == Bento.SURFACE ? Bento.PRESSED
                    : fill == Color.TRANSPARENT ? withAlpha(ink, 28)
                    : mix(fill, fill == accent ? onAccent : ink, dark ? .09f : .07f);
            states.addState(new int[]{android.R.attr.state_pressed}, rounded(pressed, radius, border));
            states.addState(new int[]{android.R.attr.state_focused}, rounded(fill, radius, impact));
            states.addState(new int[0], rounded(fill, radius, border));
            return states;
        }
        int ripple = withAlpha(fill == accent ? onAccent : ink, dark ? 26 : 20);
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
        SETTINGS(190, 0, 0, 1f, .72f),
        ORIGINAL(220, 0, 0, 1f, .45f),
        DATE(210, 0, 4, 1f, .38f),
        GROUP(165, 0, 0, 1f, .45f),
        CONTENT(190, 0, 0, 1f, .68f),
        CARD(Bento.TRANSITION, 0, Bento.M, 1f, 0f),
        STATUS(165, 0, 0, 1f, .6f),
        DELETE(175, 0, -4, .99f, .76f),
        TOGGLE(145, 0, 0, 1f, .86f);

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

    static final class Icon extends View {
        static final int CALENDAR = 0, ARCHIVE = 1, SETTINGS = 2, REFRESH = 3,
                LEFT = 4, RIGHT = 5, CHECK = 6, DOWN = 7, DOCUMENT = 8, CLOCK = 9,
                MORE = 10, BREAK = 11, ROOM = 12, INFO = 13, BELL = 14, CLOSE = 15;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int type;
        private final int iconSize;
        private final int color;

        Icon(ScheduleUi ui, int type, int color) {
            super(ui.context);
            this.type = type;
            this.color = color;
            iconSize = ui.dp(24);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.7f);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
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
                case DOCUMENT:
                    path(canvas, 6, 3, 14, 3, 19, 8, 19, 21, 6, 21, 6, 3);
                    path(canvas, 14, 3, 14, 8, 19, 8);
                    canvas.drawLine(9, 13, 16, 13, paint);
                    canvas.drawLine(9, 17, 16, 17, paint);
                    break;
                case CLOCK:
                    canvas.drawCircle(12, 12, 9, paint);
                    path(canvas, 12, 7, 12, 12, 16, 14);
                    break;
                case MORE:
                    for (int x = 5; x <= 19; x += 7) canvas.drawCircle(x, 12, .8f, paint);
                    break;
                case BREAK:
                    path(canvas, 4, 7, 4, 12, 7, 15, 13, 15, 16, 12, 16, 7, 4, 7);
                    canvas.drawArc(13, 7, 21, 13, -90, 180, false, paint);
                    canvas.drawLine(3, 19, 20, 19, paint);
                    break;
                case ROOM:
                    canvas.drawRoundRect(4, 5, 20, 17, 2, 2, paint);
                    canvas.drawLine(9, 21, 15, 21, paint);
                    canvas.drawLine(12, 17, 12, 21, paint);
                    break;
                case INFO:
                    canvas.drawCircle(12, 12, 9, paint);
                    canvas.drawCircle(12, 8, .35f, paint);
                    canvas.drawLine(12, 11, 12, 16, paint);
                    break;
                case CLOSE:
                    canvas.drawLine(6, 6, 18, 18, paint);
                    canvas.drawLine(18, 6, 6, 18, paint);
                    break;
                case BELL:
                    path(canvas, 5, 16, 7, 13, 7, 9, 9, 6, 15, 6, 17, 9, 17, 13, 19, 16, 5, 16);
                    canvas.drawLine(10, 20, 14, 20, paint);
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
}
