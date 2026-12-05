package ru.chehtk.schedule;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

final class HeaderMetric extends ViewGroup {
    private final TextView label, footer;
    private final MetricNumber number;
    private final View calendarIcon;
    private final int gap, minimumNumberHeight, iconSize;

    HeaderMetric(ScheduleUi ui, String title, String value, String footerText) {
        super(ui.context);
        int padding = ui.dp(ui.compact ? Bento.L : Bento.XL);
        setPadding(padding, padding, padding, padding);
        setBackground(ui.rounded(ui.surface, Bento.RADIUS, 0));
        label = ui.text(title, 14, ui.muted, false);
        label.setGravity(Gravity.CENTER);
        footer = footerText == null ? null : ui.text(footerText, 16, ui.ink, false);
        if (footer != null) footer.setGravity(Gravity.CENTER);
        calendarIcon = footer == null ? null : new ScheduleUi.Icon(ui, ScheduleUi.Icon.CALENDAR, ui.muted);
        iconSize = ui.dp(16);
        gap = ui.dp(Bento.XS);
        minimumNumberHeight = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                (footer == null ? 32 : 56) * ui.textSizePercent / 100f,
                getResources().getDisplayMetrics()));
        number = new MetricNumber(ui, value, minimumNumberHeight);
        addView(label);
        if (calendarIcon != null) addView(calendarIcon);
        addView(number);
        if (footer != null) addView(footer);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int contentWidth = Math.max(0, width - getPaddingLeft() - getPaddingRight());
        int innerWidth = MeasureSpec.makeMeasureSpec(contentWidth, MeasureSpec.EXACTLY);
        int wrapHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        label.measure(innerWidth, wrapHeight);
        int reserved = getPaddingTop() + label.getMeasuredHeight() + gap + getPaddingBottom();
        if (footer != null) {
            footer.measure(innerWidth, wrapHeight);
            int iconSpec = MeasureSpec.makeMeasureSpec(iconSize, MeasureSpec.EXACTLY);
            calendarIcon.measure(iconSpec, iconSpec);
            reserved += footer.getMeasuredHeight() + gap;
        }
        int height = resolveSize(Math.max(getSuggestedMinimumHeight(), reserved + minimumNumberHeight), heightSpec);
        number.measure(innerWidth, MeasureSpec.makeMeasureSpec(Math.max(0, height - reserved), MeasureSpec.EXACTLY));
        setMeasuredDimension(width, height);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        place(label, getPaddingTop());
        place(number, label.getBottom() + gap);
        if (footer != null) {
            place(footer, getHeight() - getPaddingBottom() - footer.getMeasuredHeight());
            layoutCalendarIcon();
        }
    }

    private void layoutCalendarIcon() {
        int textWidth = (int) Math.ceil(label.getPaint().measureText(label.getText().toString()));
        boolean fits = label.getLineCount() == 1 && (label.getWidth() - textWidth) / 2 >= iconSize + gap;
        if (!fits) {
            calendarIcon.layout(0, 0, 0, 0);
            return;
        }
        int left = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? label.getRight() - iconSize : label.getLeft();
        int top = (label.getTop() + label.getBottom() - iconSize) / 2;
        calendarIcon.layout(left, top, left + iconSize, top + iconSize);
    }

    private void place(View child, int top) {
        int left = getPaddingLeft();
        child.layout(left, top, left + child.getMeasuredWidth(), top + child.getMeasuredHeight());
    }

    private static final class MetricNumber extends TextView {
        private final String value;
        private final TextPaint paint;
        private final Rect ink = new Rect();
        private final float scaleLimit;

        MetricNumber(ScheduleUi ui, String value, int minimumNumberHeight) {
            super(ui.context);
            this.value = value;
            setText(value);
            setTextColor(ui.ink);
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            setFontFeatureSettings("tnum");
            paint = new TextPaint(getPaint());
            paint.setColor(ui.ink);
            paint.setTextSize(128f);
            paint.getTextBounds(value, 0, value.length(), ink);
            scaleLimit = "—".equals(value) ? minimumNumberHeight / 128f : Float.POSITIVE_INFINITY;
        }

        @Override protected void onDraw(Canvas canvas) {
            if (ink.isEmpty() || getWidth() == 0 || getHeight() == 0) return;
            float scale = Math.min(scaleLimit, Math.min(getWidth() / (float) ink.width(),
                    getHeight() / (float) ink.height()));
            canvas.save();
            canvas.translate(getWidth() / 2f, getHeight() / 2f);
            canvas.scale(scale, scale);
            canvas.drawText(value, -ink.exactCenterX(), -ink.exactCenterY(), paint);
            canvas.restore();
        }
    }
}
