package ru.chehtk.schedule;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.OverScroller;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;

final class ScheduleOriginalView extends LinearLayout {
    private final ScheduleUi ui;
    private final File file;
    private final boolean pdf;
    private final ExecutorService worker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final FrameLayout surface;
    private ZoomPage preview;
    private ZoomPage outgoingPage;
    private final TextView message;
    private final TextView pageNumber;
    private final LinearLayout pages;
    private final TextView previous;
    private final TextView next;
    private int page;
    private int pageCount;
    private boolean closed;
    private Bundle initialViewport;

    ScheduleOriginalView(ScheduleUi ui, File file, boolean pdf, ExecutorService worker,
                         int initialPage, Bundle initialViewport) {
        super(ui.context);
        this.ui = ui;
        this.file = file;
        this.pdf = pdf;
        this.worker = worker;
        this.initialViewport = initialViewport;
        this.page = initialPage;
        setOrientation(VERTICAL);
        surface = new FrameLayout(ui.context);
        surface.setBackground(ui.rounded(ui.soft, 23, ui.stroke));
        surface.setClipToOutline(true);
        addView(surface, new LayoutParams(-1, 0, 1));
        preview = new ZoomPage(ui, this::swipePage);
        surface.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        message = ui.text("", 15, ui.muted, false);
        message.setGravity(Gravity.CENTER);
        message.setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(24));
        surface.addView(message, new FrameLayout.LayoutParams(-1, -1));

        pages = new LinearLayout(ui.context);
        pages.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams pageParams = new LayoutParams(-1, -2);
        pageParams.topMargin = ui.dp(10);
        addView(pages, pageParams);
        previous = ui.button("‹", false, () -> render(page - 1));
        previous.setContentDescription("Предыдущая страница");
        pages.addView(previous, new LayoutParams(ui.dp(54), -2));
        pageNumber = ui.text("", 14, ui.muted, true);
        pageNumber.setGravity(Gravity.CENTER);
        pages.addView(pageNumber, new LayoutParams(0, -2, 1));
        next = ui.button("›", false, () -> render(page + 1));
        next.setContentDescription("Следующая страница");
        pages.addView(next, new LayoutParams(ui.dp(54), -2));
        pages.setVisibility(GONE);
        render(initialPage);
    }

    int currentPage() {
        return page;
    }

    Bundle viewport() {
        Bundle current = preview.viewport();
        return current == null ? initialViewport : current;
    }

    void close() {
        closed = true;
        clearPageTransition();
        preview.animate().cancel();
        preview.setPage(null, null);
    }

    private void render(int requestedPage) {
        if (pageCount == 0) {
            message.setText("Открываем оригинал…");
            message.setVisibility(VISIBLE);
        }
        previous.setEnabled(false);
        next.setEnabled(false);
        worker.execute(() -> {
            Rendered result;
            try {
                result = pdf ? renderPdf(file, requestedPage) : new Rendered(decodeImage(file), 0, 1);
            } catch (IOException | RuntimeException exception) {
                result = null;
            }
            Rendered ready = result;
            main.post(() -> showPage(ready));
        });
    }

    private void showPage(Rendered result) {
        if (closed) {
            if (result != null) result.bitmap.recycle();
            return;
        }
        if (result == null) {
            message.setText("Не удалось открыть оригинал. Обновите расписание и попробуйте ещё раз.");
            message.setVisibility(VISIBLE);
            updatePageButtons();
            return;
        }
        int direction = Integer.signum(result.index - page);
        boolean firstPage = pageCount == 0;
        page = result.index;
        pageCount = result.count;
        message.setVisibility(GONE);
        if (!firstPage && direction != 0 && surface.getWidth() > 0 && ui.duration(220) > 0) {
            slidePage(result.bitmap, direction);
        } else {
            preview.setPage(result.bitmap, initialViewport);
            if (firstPage && initialViewport == null) ui.animate(preview, ScheduleUi.Motion.ORIGINAL);
        }
        initialViewport = null;
        updatePageButtons();
    }

    private void swipePage(int direction) {
        if (closed || outgoingPage != null) return;
        TextView button = direction > 0 ? next : previous;
        if (button.isEnabled()) render(page + direction);
    }

    private void updatePageButtons() {
        if (pageCount <= 1) return;
        pages.setVisibility(VISIBLE);
        pageNumber.setText((page + 1) + " из " + pageCount);
        previous.setEnabled(page > 0);
        previous.setAlpha(page > 0 ? 1f : .45f);
        next.setEnabled(page + 1 < pageCount);
        next.setAlpha(page + 1 < pageCount ? 1f : .45f);
    }

    private void slidePage(Bitmap bitmap, int direction) {
        clearPageTransition();
        long duration = ui.duration(220);
        float distance = direction * surface.getWidth();
        ZoomPage departing = preview;
        departing.animate().cancel();
        departing.setAlpha(1f);
        departing.setTranslationX(0f);
        departing.setTranslationY(0f);
        departing.setScaleX(1f);
        departing.setScaleY(1f);
        surface.removeView(departing);
        outgoingPage = departing;
        surface.getOverlay().add(departing);
        preview = new ZoomPage(ui, this::swipePage);
        preview.setTranslationX(distance);
        surface.addView(preview, 0, new FrameLayout.LayoutParams(-1, -1));
        preview.setPage(bitmap, null);
        preview.animate().translationX(0f).setDuration(duration).setInterpolator(ScheduleUi.EASE).start();
        departing.animate().translationX(-distance).setDuration(duration).setInterpolator(ScheduleUi.EASE)
                .withEndAction(this::clearPageTransition).start();
    }

    private void clearPageTransition() {
        if (outgoingPage == null) return;
        ZoomPage departing = outgoingPage;
        outgoingPage = null;
        departing.animate().cancel();
        surface.getOverlay().remove(departing);
        departing.setPage(null, null);
    }

    private static Bitmap decodeImage(File file) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 3200) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
        if (bitmap == null) throw new IOException("Image is unreadable");
        return bitmap;
    }

    private static Rendered renderPdf(File file, int requestedPage) throws IOException {
        ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        PdfRenderer renderer;
        try {
            renderer = new PdfRenderer(descriptor);
        } catch (IOException | RuntimeException failure) {
            descriptor.close();
            throw failure;
        }
        try (PdfRenderer document = renderer) {
            int count = document.getPageCount();
            if (count < 1) throw new IOException("PDF has no pages");
            int index = Math.max(0, Math.min(requestedPage, count - 1));
            try (PdfRenderer.Page page = document.openPage(index)) {
                float scale = 2750f / Math.max(page.getWidth(), page.getHeight());
                Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(page.getWidth() * scale)),
                        Math.max(1, Math.round(page.getHeight() * scale)), Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(Color.WHITE);
                Matrix matrix = new Matrix();
                matrix.setScale(scale, scale);
                try {
                    page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                } catch (RuntimeException failure) {
                    bitmap.recycle();
                    throw failure;
                }
                return new Rendered(bitmap, index, count);
            }
        }
    }

    private static final class Rendered {
        final Bitmap bitmap;
        final int index;
        final int count;

        Rendered(Bitmap bitmap, int index, int count) {
            this.bitmap = bitmap;
            this.index = index;
            this.count = count;
        }
    }

    private static final class ZoomPage extends View {
        private final ScaleGestureDetector pinch;
        private final GestureDetector drag;
        private final java.util.function.IntConsumer swipePage;
        private final int swipeThreshold;
        private final OverScroller scroller;
        private final Paint filter = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF target = new RectF();
        private Bitmap bitmap;
        private float fit = 1;
        private float scale = 1;
        private float left;
        private float top;
        private boolean pinching;
        private float touchStartX;
        private float touchStartY;
        private Bundle pendingViewport;

        ZoomPage(ScheduleUi ui, java.util.function.IntConsumer swipePage) {
            super(ui.context);
            this.swipePage = swipePage;
            swipeThreshold = ui.dp(56);
            setContentDescription("Оригинал расписания. Двойное касание увеличивает изображение.");
            setFocusable(true);
            setOnClickListener(v -> zoomAt(scale > fit * 1.1f ? fit : fit * 2.5f,
                    getWidth() / 2f, getHeight() / 2f));
            scroller = new OverScroller(ui.context);
            pinch = new ScaleGestureDetector(ui.context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
                    pinching = true;
                    return bitmap != null;
                }

                @Override public boolean onScale(ScaleGestureDetector detector) {
                    zoomAt(scale * detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                    return true;
                }
            });
            pinch.setQuickScaleEnabled(false);
            drag = new GestureDetector(ui.context, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent event) {
                    scroller.forceFinished(true);
                    return true;
                }

                @Override public boolean onScroll(MotionEvent down, MotionEvent current, float dx, float dy) {
                    if (bitmap != null && !pinching) {
                        left -= dx;
                        top -= dy;
                        constrain();
                        invalidate();
                    }
                    return true;
                }

                @Override public boolean onDoubleTap(MotionEvent tap) {
                    zoomAt(scale > fit * 1.1f ? fit : fit * 2.5f, tap.getX(), tap.getY());
                    return true;
                }

                @Override public boolean onFling(MotionEvent down, MotionEvent up, float vx, float vy) {
                    if (bitmap == null || pinching) return false;
                    int minLeft = Math.min(0, Math.round(getWidth() - bitmap.getWidth() * scale));
                    int minTop = Math.min(0, Math.round(getHeight() - bitmap.getHeight() * scale));
                    scroller.fling(Math.round(left), Math.round(top), (int) vx, (int) vy, minLeft, 0, minTop, 0);
                    postInvalidateOnAnimation();
                    return true;
                }
            });
        }

        void setPage(Bitmap value, Bundle viewport) {
            scroller.forceFinished(true);
            bitmap = value;
            pendingViewport = viewport;
            fitPage();
        }

        Bundle viewport() {
            return pendingViewport == null ? viewport(getWidth(), getHeight()) : pendingViewport;
        }

        private Bundle viewport(int viewportWidth, int viewportHeight) {
            if (bitmap == null || viewportWidth <= 0 || viewportHeight <= 0) return null;
            Bundle state = new Bundle();
            state.putFloat("zoom", scale / fit);
            state.putFloat("centerX", (viewportWidth / 2f - left) / (bitmap.getWidth() * scale));
            state.putFloat("centerY", (viewportHeight / 2f - top) / (bitmap.getHeight() * scale));
            return state;
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            if (pendingViewport == null) pendingViewport = viewport(oldWidth, oldHeight);
            scroller.forceFinished(true);
            fitPage();
        }

        private void fitPage() {
            if (bitmap != null && getWidth() > 0 && getHeight() > 0) {
                fit = Math.min((float) getWidth() / bitmap.getWidth(), (float) getHeight() / bitmap.getHeight());
                Bundle state = pendingViewport;
                pendingViewport = null;
                float zoom = state == null ? 1f : state.getFloat("zoom", 1f);
                float centerX = state == null ? .5f : state.getFloat("centerX", .5f);
                float centerY = state == null ? .5f : state.getFloat("centerY", .5f);
                scale = Math.max(fit, Math.min(fit * 8, fit * zoom));
                left = getWidth() / 2f - centerX * bitmap.getWidth() * scale;
                top = getHeight() / 2f - centerY * bitmap.getHeight() * scale;
                constrain();
            }
            invalidate();
        }

        private void zoomAt(float value, float x, float y) {
            if (bitmap == null) return;
            float next = Math.max(fit, Math.min(fit * 8, value));
            left = x - (x - left) * next / scale;
            top = y - (y - top) * next / scale;
            scale = next;
            constrain();
            invalidate();
        }

        private void constrain() {
            float width = bitmap.getWidth() * scale;
            float height = bitmap.getHeight() * scale;
            left = width <= getWidth() ? (getWidth() - width) / 2f : Math.max(getWidth() - width, Math.min(0, left));
            top = height <= getHeight() ? (getHeight() - height) / 2f : Math.max(getHeight() - height, Math.min(0, top));
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (bitmap == null) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                pinching = false;
                touchStartX = event.getX();
                touchStartY = event.getY();
            } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
                pinching = true;
            }
            pinch.onTouchEvent(event);
            drag.onTouchEvent(event);
            if (action == MotionEvent.ACTION_UP && !pinching && scale <= fit * 1.01f) {
                float dx = event.getX() - touchStartX;
                float dy = event.getY() - touchStartY;
                if (Math.abs(dx) >= swipeThreshold && Math.abs(dx) > 1.5f * Math.abs(dy)) {
                    swipePage.accept(dx < 0 ? 1 : -1);
                }
            }
            return true;
        }

        @Override public void computeScroll() {
            if (bitmap != null && scroller.computeScrollOffset()) {
                left = scroller.getCurrX();
                top = scroller.getCurrY();
                constrain();
                postInvalidateOnAnimation();
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            if (bitmap == null) return;
            target.set(left, top, left + bitmap.getWidth() * scale, top + bitmap.getHeight() * scale);
            canvas.drawBitmap(bitmap, null, target, filter);
        }
    }
}
