package ru.chehtk.schedule;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

final class ScheduleHeaderGrid extends ViewGroup {
    private final View date, groupHeading, count;
    private final LinearLayout group;
    private final InlineExpansion options;
    private final int gap;
    private int leftWidth, rightWidth, tileHeight, countLeft, countTop;

    ScheduleHeaderGrid(ScheduleUi ui, View date, LinearLayout group, View count) {
        super(ui.context);
        this.date = date;
        this.group = group;
        this.count = count;
        groupHeading = group.getChildAt(0);
        options = group.getChildCount() > 1 ? (InlineExpansion) group.getChildAt(1) : null;
        gap = ui.dp(Bento.M);
        addView(date);
        addView(group);
        addView(count);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int columnsWidth = Math.max(0, width - gap);
        leftWidth = Math.round(columnsWidth * .58f);
        rightWidth = columnsWidth - leftWidth;

        measureWrap(date, leftWidth);
        measureWrap(groupHeading, rightWidth);
        measureWrap(count, rightWidth);
        int headingHeight = groupHeading.getMeasuredHeight();
        int countHeight = count.getMeasuredHeight();
        tileHeight = Math.max(date.getMeasuredHeight(), headingHeight + gap + countHeight);
        int openHeight = tileHeight * 2 + gap;
        float progress = options == null ? 0f : options.progress();
        if (options != null) options.setExpandedHeight(openHeight - headingHeight);
        date.measure(exact(leftWidth), exact(tileHeight));
        group.measure(exact(rightWidth), exact(interpolate(headingHeight, openHeight, progress)));

        float down = Math.min(1f, progress * 2.5f);
        float across = Math.max(0f, (progress - .32f) / .68f);
        countTop = interpolate(headingHeight + gap, tileHeight + gap, down);
        countLeft = interpolate(leftWidth + gap, 0, across);
        int animatedCountHeight = interpolate(countHeight, tileHeight, across);
        count.measure(exact(interpolate(rightWidth, leftWidth, across)), exact(animatedCountHeight));
        int height = Math.max(tileHeight, Math.max(group.getMeasuredHeight(), countTop + animatedCountHeight));
        setMeasuredDimension(width, resolveSize(height, heightSpec));
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        place(date, 0, 0);
        place(group, leftWidth + gap, 0);
        place(count, countLeft, countTop);
    }

    private void place(View child, int start, int top) {
        int width = child.getMeasuredWidth();
        int left = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? getWidth() - start - width : start;
        child.layout(left, top, left + width, top + child.getMeasuredHeight());
    }

    private static void measureWrap(View view, int width) {
        view.measure(exact(width), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
    }

    private static int exact(int size) {
        return MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY);
    }

    private static int interpolate(int from, int to, float progress) {
        return from + Math.round((to - from) * progress);
    }
}
