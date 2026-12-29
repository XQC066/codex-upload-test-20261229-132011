package com.chaoxing.mobile;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

public final class MockReviewActivity extends Activity {
    private static final int INK = Color.rgb(44, 44, 44);
    private static final int BLUE = Color.rgb(64, 147, 235);
    private static final int TITLE_BACKDROP = Color.rgb(232, 241, 251);
    private static final int ANSWER_BACKDROP = Color.rgb(239, 230, 249);
    private static final int SPINNER_COLOR = Color.rgb(127, 152, 169);
    private static final String TAG = "MockChaoxingReview";
    private static final int TOTAL = 500;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView[] options = new TextView[4];
    private ReviewLayout page;
    private TextView title;
    private TextView counter;
    private TextView questionBody;
    private TextView review;
    private TextView next;
    private Spinner spinner;
    private View renderedMarker;
    private String scenario;
    private int question;
    private int taps;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().setNavigationBarColor(Color.WHITE);
        createPage();
        setup(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if ("restore".equals(intent.getStringExtra("control"))) {
            handler.removeCallbacksAndMessages(null);
            showLoaded();
        } else if (!"keep".equals(intent.getStringExtra("control"))) {
            setup(intent);
        }
    }

    private void setup(Intent intent) {
        handler.removeCallbacksAndMessages(null);
        scenario = intent.getStringExtra("scenario");
        if (scenario == null) scenario = "fast";
        next.setImportantForAccessibility("coordinate".equals(scenario)
                ? View.IMPORTANT_FOR_ACCESSIBILITY_NO : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        question = intent.getIntExtra("question", "last".equals(scenario) ? 500 : 353);
        taps = 0;
        title.setVisibility(View.VISIBLE);
        review.setVisibility("no-answer".equals(scenario) ? View.GONE : View.VISIBLE);
        updateCounter();
        Log.i(TAG, "ready scenario=" + scenario + " question=" + question);
        if ("loading-start".equals(scenario)) {
            showBlank(true);
            handler.postDelayed(this::showLoaded, 4500);
        } else {
            showLoaded();
        }
    }

    private void createPage() {
        page = new ReviewLayout(this);
        page.setBackgroundColor(Color.WHITE);
        title = text("考试详情", 20);
        title.setGravity(Gravity.CENTER);
        title.setBackgroundColor(TITLE_BACKDROP);
        page.place(title, 0.12f, 0.02f, 0.76f, 0.07f);
        counter = text("", 17);
        counter.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        page.place(counter, 0.29f, 0.105f, 0.19f, 0.044f);
        View progress = new View(this);
        progress.setBackground(rounded(BLUE, 12));
        page.place(progress, 0.49f, 0.126f, 0.18f, 0.009f);
        View line = new View(this);
        line.setBackgroundColor(Color.rgb(243, 244, 245));
        page.place(line, 0, 0.156f, 1, 0.009f);

        questionBody = text("", 17);
        page.place(questionBody, 0.04f, 0.179f, 0.93f, 0.10f);
        renderedMarker = new View(this);
        renderedMarker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        page.place(renderedMarker, 0.87f, 0.226f, 0.047f, 0.025f);
        for (int index = 0; index < options.length; index++) {
            options[index] = text("", 17);
            page.place(options[index], 0.04f, 0.285f + 0.081f * index, 0.93f, 0.06f);
        }
        review = text("我的答案：  ×", 17);
        review.setPadding(dp(14), dp(14), dp(14), dp(14));
        GradientDrawable border = rounded(ANSWER_BACKDROP, 3);
        border.setStroke(dp(1), Color.rgb(226, 227, 228));
        review.setBackground(border);
        page.place(review, 0.04f, 0.635f, 0.92f, 0.115f);
        TextView knowledge = text("知识点\n复数的运算", 17);
        page.place(knowledge, 0.04f, 0.788f, 0.72f, 0.11f);

        TextView previous = text("上一题", 17);
        previous.setTextColor(BLUE);
        previous.setGravity(Gravity.CENTER);
        page.place(previous, 0.04f, 0.929f, 0.21f, 0.055f);
        next = text("下一题", 17);
        next.setTextColor(Color.WHITE);
        next.setBackground(rounded(BLUE, 5));
        next.setGravity(Gravity.CENTER);
        next.setOnClickListener(view -> onNext());
        page.place(next, 0.32f, 0.929f, 0.64f, 0.055f);
        spinner = new Spinner(this);
        spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        page.place(spinner, 0.46f, 0.495f, 0.08f, 0.064f);
        setContentView(page);
    }

    private void onNext() {
        taps++;
        Log.i(TAG, "tap count=" + taps + " from=" + question);
        if (("no-flip".equals(scenario) && taps == 1) || question >= TOTAL) return;
        handler.removeCallbacksAndMessages(null);
        question += "jump".equals(scenario) ? 2 : 1;
        question = Math.min(question, TOTAL);
        updateCounter();
        if ("answer-disappears".equals(scenario)) review.setVisibility(View.GONE);
        if ("title-transient".equals(scenario)) {
            title.setVisibility(View.GONE);
            handler.postDelayed(() -> title.setVisibility(View.VISIBLE), 6000);
        }
        if (("blank".equals(scenario) || "spinner-timeout".equals(scenario)
                || "unknown-load".equals(scenario) || "switch".equals(scenario)) && question == TOTAL - 1) {
            showBlank(true);
            if ("blank".equals(scenario)) handler.postDelayed(() -> showBlank(false), 950);
        } else if ("delayed".equals(scenario) || "stop".equals(scenario)) {
            showBlank(true);
            if ("delayed".equals(scenario)) handler.postDelayed(this::showLoaded, 3200);
        } else if ("unknown-stable".equals(scenario) && question == TOTAL - 1) {
            // The counter and body are both indistinguishable here.
        } else if ("retry".equals(scenario) && question == TOTAL - 1) {
            showBlank(false);
            questionBody.setText("加载失败，请重试");
        } else {
            showLoaded();
        }
    }

    private void updateCounter() {
        boolean missing = "unknown".equals(scenario) || ("ocr-unanchored".equals(scenario) && question == TOTAL - 2)
                || (question == TOTAL - 1
                && ("unknown-once".equals(scenario) || "unknown-stable".equals(scenario) || "unknown-load".equals(scenario)));
        boolean wrongOcr = ("ocr-bad".equals(scenario) || "ocr-unanchored".equals(scenario)) && question == TOTAL - 1;
        counter.setImportantForAccessibility("ocr".equals(scenario) || wrongOcr
                ? View.IMPORTANT_FOR_ACCESSIBILITY_NO : View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        if (missing) counter.setText("");
        else counter.setText((wrongOcr ? question - 4 : question) + "/" + TOTAL);
        next.setEnabled(question < TOTAL);
    }

    private void showBlank(boolean loading) {
        questionBody.setText(question + ". （单选题）");
        for (int index = 0; index < options.length; index++) {
            options[index].setText(String.valueOf((char) ('A' + index)) + ".");
        }
        spinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        renderedMarker.setVisibility(View.GONE);
        Log.i(TAG, "blank question=" + question + " spinner=" + loading);
    }

    private void showLoaded() {
        String[] stems = {"下列各式中哪一个满足等式？", "选择下列条件所对应的复数。", "计算这个复数的模并选择结果。",
                "比较实部与虚部后选出正确结论。"};
        String[] prefixes = {"实部等于", "虚部可以写为", "在第一象限得到", "模长和辐角分别为"};
        int variant = question % stems.length;
        questionBody.setText(question + ". （单选题）\n" + stems[variant]);
        for (int index = 0; index < options.length; index++) {
            options[index].setText((char) ('A' + index) + ".   " + prefixes[(index + variant) % prefixes.length]
                    + (question + index * 7) + " 和 " + (question - index));
        }
        spinner.setVisibility(View.GONE);
        renderedMarker.setBackgroundColor(Color.rgb(20 + 28 * ((question >> 6) & 7),
                20 + 28 * ((question >> 3) & 7), 20 + 28 * (question & 7)));
        renderedMarker.setVisibility(View.VISIBLE);
        Log.i(TAG, "loaded question=" + question);
    }

    private TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(INK);
        view.setTextSize(size);
        return view;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private int dp(int amount) {
        return Math.round(amount * getResources().getDisplayMetrics().density);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private static final class ReviewLayout extends FrameLayout {
        private static final class Position extends FrameLayout.LayoutParams {
            final float left, top, widthFraction, heightFraction;

            Position(float left, float top, float width, float height) {
                super(0, 0);
                this.left = left;
                this.top = top;
                widthFraction = width;
                heightFraction = height;
            }
        }

        ReviewLayout(Context context) { super(context); }

        void place(View view, float left, float top, float width, float height) {
            addView(view, new Position(left, top, width, height));
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int height = MeasureSpec.getSize(heightSpec);
            for (int index = 0; index < getChildCount(); index++) {
                Position pos = (Position) getChildAt(index).getLayoutParams();
                pos.width = Math.round(width * pos.widthFraction);
                pos.height = Math.round(height * pos.heightFraction);
                pos.leftMargin = Math.round(width * pos.left);
                pos.topMargin = Math.round(height * pos.top);
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private static final class Spinner extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();

        Spinner(Context context) { super(context); }

        @Override protected void onDraw(Canvas canvas) {
            float size = Math.min(getWidth(), getHeight()) * 0.66f;
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            bounds.set(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2);
            paint.setColor(SPINNER_COLOR);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(size * 0.10f);
            float angle = (SystemClock.uptimeMillis() % 1100) * 360f / 1100;
            canvas.drawArc(bounds, angle, 270, false, paint);
            if (isShown()) postInvalidateOnAnimation();
        }
    }
}
