package com.capture.testreader;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Independent reader that advances one page for each touch on its native Next control. */
public final class TestReaderActivity extends Activity {
    private static final String TAG = "LumiTestReader";
    private static final int[] MARKERS = {0xffa33e63, 0xff855388, 0xff88583d};
    private static final int NEXT_COLOR = 0xff2f8c82;
    private TextView title;
    private TextView detail;
    private View marker;
    private PageMotion motion;
    private int page = 1;
    private int taps;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().setNavigationBarColor(Color.WHITE);

        ReaderLayout layout = new ReaderLayout();
        layout.setBackgroundColor(Color.WHITE);
        title = text(28);
        title.setTypeface(null, Typeface.BOLD);
        layout.place(title, .10f, .10f, .80f, .16f);
        detail = text(19);
        layout.place(detail, .10f, .28f, .71f, .15f);
        marker = new View(this);
        layout.place(marker, .53f, .42f, .27f, .19f);
        if (getIntent().getBooleanExtra("slow_second_page", false)) {
            motion = new PageMotion();
            layout.place(motion, .12f, .44f, .36f, .06f);
        }

        TextView next = text(19);
        next.setText("Next");
        next.setTextColor(Color.WHITE);
        next.setBackgroundColor(NEXT_COLOR);
        next.setOnClickListener(view -> {
            Log.i(TAG, "tap count=" + ++taps + " from=" + page);
            page = Math.min(MARKERS.length, page + 1);
            renderPage();
        });
        layout.place(next, .48f, .74f, .34f, .12f);
        setContentView(layout);
        Log.i(TAG, "reader ready");
        renderPage();
    }

    private void renderPage() {
        title.setText("Reader page " + page);
        detail.setText("Sample document • " + page);
        marker.setBackgroundColor(MARKERS[page - 1]);
        if (page == 2 && motion != null) motion.start();
        Log.i(TAG, "shown page=" + page);
    }

    private final class PageMotion extends View {
        private final Paint paint = new Paint();
        private long startedAt;

        PageMotion() {
            super(TestReaderActivity.this);
            paint.setColor(0xffb37331);
        }

        void start() {
            startedAt = SystemClock.uptimeMillis();
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            long elapsed = SystemClock.uptimeMillis() - startedAt;
            if (startedAt == 0 || elapsed >= 8_000L || page != 2) return;
            float x = (getWidth() * .77f) * (elapsed % 1_730L) / 1_730L;
            canvas.drawRect(x, 0, x + getWidth() * .22f, getHeight(), paint);
            postInvalidateOnAnimation();
        }
    }

    private TextView text(int size) {
        TextView view = new TextView(this);
        view.setGravity(Gravity.CENTER);
        view.setTextSize(size);
        view.setTextColor(0xff292a29);
        return view;
    }

    private final class ReaderLayout extends FrameLayout {
        ReaderLayout() {
            super(TestReaderActivity.this);
        }

        void place(View view, float x, float y, float width, float height) {
            addView(view, new Placement(x, y, width, height));
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int height = MeasureSpec.getSize(heightSpec);
            for (int i = 0; i < getChildCount(); i++) {
                Placement placement = (Placement) getChildAt(i).getLayoutParams();
                placement.leftMargin = Math.round(placement.x * width);
                placement.topMargin = Math.round(placement.y * height);
                placement.width = Math.round(placement.widthRatio * width);
                placement.height = Math.round(placement.heightRatio * height);
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private static final class Placement extends FrameLayout.LayoutParams {
        final float x, y, widthRatio, heightRatio;

        Placement(float x, float y, float widthRatio, float heightRatio) {
            super(0, 0);
            this.x = x;
            this.y = y;
            this.widthRatio = widthRatio;
            this.heightRatio = heightRatio;
        }
    }
}
