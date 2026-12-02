package ru.chehtk.schedule;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

final class ScheduleUi {
    static final String[] MODES = {"Системная", "Светлая", "Тёмная"};
    static final String[] PALETTES = {"Шалфей", "Лаванда", "Голубая", "Персик"};
    static final int[] SWATCHES = {0xffa4cbb6, 0xffc7b9ee, 0xffa6c8ed, 0xffedbda7};
    private static final int[] LIGHT_ACCENTS = {0xff356450, 0xff5d478e, 0xff335b86, 0xff86503c};
    private static final int[] DARK_ACCENTS = {0xffafdbc0, 0xffd5c6fd, 0xffb7d6fa, 0xffffcdb4};
    private static final int[] LIGHT_BACKGROUNDS = {0xfff0f5f2, 0xfff5f2f8, 0xffeff4f9, 0xfff9f2ee};
    private static final int[] DARK_BACKGROUNDS = {0xff191f1d, 0xff211d28, 0xff1a2027, 0xff251e1d};
    static final PathInterpolator EASE = new PathInterpolator(.2f, .8f, .2f, 1f);

    final Context context;
    final boolean dark;
    final int background;
    final int surface;
    final int soft;
    final int stroke;
    final int ink;
    final int muted;
    final int accent;
    final int tint;
    final int warning;
    final int numberColumnWidth;
    final int timeColumnWidth;
    final int roomColumnWidth;
    final boolean stackedTable;

    ScheduleUi(Context context, int mode, int palette) {
        this.context = context;
        int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        dark = mode == 2 || (mode == 0 && night == Configuration.UI_MODE_NIGHT_YES);
        background = dark ? DARK_BACKGROUNDS[palette] : LIGHT_BACKGROUNDS[palette];
        accent = dark ? DARK_ACCENTS[palette] : LIGHT_ACCENTS[palette];
        surface = dark ? mix(background, Color.WHITE, .062f) : 0xfffdfdfd;
        soft = dark ? mix(surface, accent, .10f) : mix(surface, SWATCHES[palette], .19f);
        stroke = mix(surface, dark ? Color.WHITE : accent, dark ? .15f : .16f);
        ink = dark ? 0xfff5f3f5 : 0xff232530;
        muted = dark ? 0xffcac5d0 : 0xff5f5e6b;
        tint = dark ? mix(surface, accent, .21f) : mix(surface, SWATCHES[palette], .33f);
        warning = dark ? 0xffffd6aa : 0xff7d4a2d;
        numberColumnWidth = Math.max(dp(26), textWidth("№", 13, true) + dp(6));
        timeColumnWidth = Math.max(dp(57), textWidth("00:00 –", 12, false) + dp(4));
        roomColumnWidth = Math.max(dp(52), textWidth("000/000", 12, false) + dp(4));
        int subjectWidth = Math.max(dp(85), textWidth("Предмет", 14, true) + dp(18));
        int tableWidth = numberColumnWidth + timeColumnWidth + roomColumnWidth + subjectWidth + dp(42);
        stackedTable = dp(context.getResources().getConfiguration().screenWidthDp) < tableWidth;
    }

    int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    TextView text(CharSequence text, float size, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private int textWidth(String text, float size, boolean bold) {
        return (int) Math.ceil(text(text, size, ink, bold).getPaint().measureText(text));
    }

    TextView button(CharSequence label, boolean filled, Runnable action) {
        TextView button = text(label, 14, accent, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setPadding(dp(13), dp(7), dp(13), dp(7));
        button.setBackground(clickable(filled ? tint : surface, 16, filled ? 0 : stroke));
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
        int ripple = withAlpha(accent, dark ? 66 : 42);
        return new RippleDrawable(ColorStateList.valueOf(ripple), rounded(fill, radius, border),
                rounded(Color.WHITE, radius, 0));
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00ffffff) | (alpha << 24);
    }

    static int mix(int first, int second, float ratio) {
        float rest = 1 - ratio;
        return Color.rgb(Math.round(Color.red(first) * rest + Color.red(second) * ratio),
                Math.round(Color.green(first) * rest + Color.green(second) * ratio),
                Math.round(Color.blue(first) * rest + Color.blue(second) * ratio));
    }

    static final class Icon extends View {
        static final int CALENDAR = 0, ARCHIVE = 1, SETTINGS = 2, REFRESH = 3,
                LEFT = 4, RIGHT = 5, FILE = 6, CHECK = 7, DOWN = 8;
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
                case FILE:
                    path(canvas, 6, 3, 14, 3, 19, 8, 19, 21, 5, 21, 5, 4, 6, 3);
                    path(canvas, 14, 3, 14, 8, 19, 8);
                    canvas.drawLine(8, 13, 16, 13, paint);
                    canvas.drawLine(8, 16, 14, 16, paint);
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
        private final Icon[] icons = new Icon[TABS.length];
        private final TextView[] labels = new TextView[TABS.length];
        private final LinearLayout[] buttons = new LinearLayout[TABS.length];
        private int selected;
        private float position;
        private float sheen = 1;
        private ValueAnimator animator;
        private Shader glassFill;
        private Shader glassEdge;
        private float segment;
        private float normalWidth;
        private float capsuleHeight;

        GlassNavigation(ScheduleUi ui, int selected, OnSelect action) {
            super(ui.context);
            this.ui = ui;
            this.selected = selected;
            position = selected;
            setWillNotDraw(false);
            setBackground(ui.rounded(ui.surface, 28, ui.stroke));
            setElevation(ui.dp(7));
            LinearLayout row = new LinearLayout(ui.context);
            row.setMinimumHeight(ui.dp(65));
            row.setPadding(ui.dp(5), ui.dp(7), ui.dp(5), ui.dp(7));
            addView(row, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
            for (int i = 0; i < TABS.length; i++) {
                int tab = i;
                LinearLayout button = new LinearLayout(ui.context);
                button.setOrientation(LinearLayout.VERTICAL);
                button.setGravity(Gravity.CENTER);
                button.setBackground(ui.clickable(Color.TRANSPARENT, 24, 0));
                button.setFocusable(true);
                button.setContentDescription(TABS[i]);
                button.setOnClickListener(v -> action.select(tab));
                buttons[i] = button;
                Icon icon = new Icon(ui, i, ui.muted);
                icons[i] = icon;
                button.addView(icon, new LinearLayout.LayoutParams(ui.dp(28), ui.dp(27)));
                TextView label = ui.text(TABS[i], 11, ui.muted, true);
                label.setGravity(Gravity.CENTER);
                label.setMaxLines(2);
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
            float from = position;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(330);
            animator.setInterpolator(EASE);
            animator.addUpdateListener(value -> {
                sheen = (float) value.getAnimatedValue();
                position = from + (tab - from) * sheen;
                invalidate();
            });
            animator.start();
            Icon icon = icons[tab];
            icon.animate().cancel();
            icon.setScaleX(.88f);
            icon.setScaleY(.88f);
            icon.setRotation(tab == Icon.SETTINGS ? -10 : -5);
            icon.animate().scaleX(1.10f).scaleY(1.10f).rotation(0).setDuration(210)
                    .setInterpolator(EASE).withEndAction(() -> icon.animate()
                            .scaleX(1f).scaleY(1f).setDuration(130).start()).start();
        }

        private void updateButtons() {
            for (int i = 0; i < buttons.length; i++) {
                boolean active = i == selected;
                buttons[i].setSelected(active);
                icons[i].color(active ? ui.accent : ui.muted);
                labels[i].setTextColor(active ? ui.accent : ui.muted);
            }
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            segment = (width - 2f * ui.dp(5)) / TABS.length;
            normalWidth = Math.max(1f, segment - ui.dp(10));
            capsuleHeight = Math.max(1f, height - 2f * ui.dp(7));
            int reflection = mix(ui.tint, Color.WHITE, ui.dark ? .15f : .69f);
            glassFill = new LinearGradient(0, 0, normalWidth, capsuleHeight,
                    new int[]{reflection, ui.tint, mix(ui.tint, ui.accent, ui.dark ? .17f : .10f)},
                    new float[]{0f, .52f, 1f}, Shader.TileMode.CLAMP);
            glassEdge = new LinearGradient(0, 0, normalWidth, capsuleHeight,
                    withAlpha(Color.WHITE, ui.dark ? 104 : 233), withAlpha(ui.accent, 92),
                    Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float stretch = (float) Math.sin(sheen * Math.PI) * ui.dp(7);
            float left = 2f * ui.dp(5) + segment * position - stretch;
            float width = normalWidth + 2f * stretch;
            float radius = capsuleHeight / 2f;
            shineMatrix.setScale(width / normalWidth, 1);
            glassFill.setLocalMatrix(shineMatrix);
            glassEdge.setLocalMatrix(shineMatrix);
            canvas.save();
            canvas.translate(left, ui.dp(7));
            glass.setStyle(Paint.Style.FILL);
            glass.setShader(glassFill);
            canvas.drawRoundRect(0, 0, width, capsuleHeight, radius, radius, glass);
            glass.setStyle(Paint.Style.STROKE);
            glass.setStrokeWidth(ui.dp(1));
            glass.setShader(glassEdge);
            canvas.drawRoundRect(0, 0, width, capsuleHeight, radius, radius, glass);
            glass.setShader(null);
            canvas.restore();
        }
    }
}
