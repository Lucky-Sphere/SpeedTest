package com.luckysphere.speedtest;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Lightweight live throughput graph for a single phase (one instance for download,
 * one for upload). Samples are stored in memory only and plotted on a scrolling
 * 8 second window while the phase is live; once finished the whole phase is shown.
 */
public class GraphView extends View {

    private static final float WINDOW_SEC = 8f;

    private static class Sample {
        float t;
        float mbps;

        Sample(float t, float mbps) {
            this.t = t;
            this.mbps = mbps;
        }
    }

    private final ArrayList<Sample> samples = new ArrayList<>();
    private long startNs;
    private volatile boolean started = false;
    private volatile boolean active = false;
    private volatile float finishSpan = 0f;
    private volatile float maxMbps = 0f;
    private volatile int seriesColor = 0xFF34D399;
    private volatile String placeholder = "Throughput appears here";

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint placeholderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scalePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final Path fillPath = new Path();

    private final float density;

    public GraphView(Context context) {
        this(context, null);
    }

    public GraphView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(dp(1f));
        gridPaint.setColor(0x12FFFFFF);
        gridPaint.setPathEffect(new DashPathEffect(new float[]{dp(2f), dp(4f)}, 0f));

        placeholderPaint.setTextAlign(Paint.Align.CENTER);
        placeholderPaint.setTextSize(dp(11.5f));
        placeholderPaint.setColor(0x8093A4C0);

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2.6f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        linePaint.setAntiAlias(true);

        fillPaint.setStyle(Paint.Style.FILL);

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setAntiAlias(true);

        labelPaint.setTextSize(dp(10f));
        labelPaint.setColor(0xFF5F7292);

        scalePaint.setTextSize(dp(11f));
        scalePaint.setColor(0xFF8FA0BC);
        scalePaint.setFakeBoldText(true);
    }

    private float dp(float v) {
        return v * density;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    /** Text shown while the graph has no samples yet. */
    public void setPlaceholder(String text) {
        placeholder = text;
        postInvalidate();
    }

    /** Wipes the graph (idle state). */
    public void reset() {
        synchronized (samples) {
            samples.clear();
        }
        started = false;
        active = false;
        finishSpan = 0f;
        maxMbps = 0f;
        postInvalidate();
    }

    /** Starts a new timeline at t = 0 and makes the graph live. */
    public void begin(int color) {
        synchronized (samples) {
            samples.clear();
        }
        seriesColor = color;
        startNs = System.nanoTime();
        started = true;
        active = true;
        finishSpan = 0f;
        maxMbps = 0f;
        postInvalidate();
    }

    public float elapsed() {
        return started ? (System.nanoTime() - startNs) / 1e9f : 0f;
    }

    /** Appends a live sample (Mbps) at the current elapsed time. */
    public void add(float mbps) {
        if (!started) return;
        float t = elapsed();
        if (Float.isNaN(mbps) || mbps < 0f) mbps = 0f;
        synchronized (samples) {
            samples.add(new Sample(t, mbps));
            if (t > finishSpan) finishSpan = t;
            if (mbps > maxMbps) maxMbps = mbps;
        }
        postInvalidate();
    }

    /** Freezes the graph; the full phase stays visible. */
    public void finish() {
        active = false;
        synchronized (samples) {
            if (!samples.isEmpty()) {
                float last = samples.get(samples.size() - 1).t;
                if (last > finishSpan) finishSpan = last;
            }
        }
        postInvalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED || h <= 0) {
            h = Math.round(dp(150));
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float padL = dp(6), padR = dp(6), padTop = dp(24), padBottom = dp(20);
        float plotL = padL, plotR = w - padR, plotT = padTop, plotB = h - padBottom;
        float plotW = plotR - plotL, plotH = plotB - plotT;

        // --- grid ---
        for (int i = 0; i < 4; i++) {
            float y = plotT + plotH * i / 3f;
            canvas.drawLine(plotL, y, plotR, y, gridPaint);
        }

        // --- timeline domain ---
        float xMin, xMax;
        if (!started) {
            xMin = 0f;
            xMax = WINDOW_SEC;
        } else if (active) {
            float now = Math.min(elapsed(), WINDOW_SEC * 20f);
            xMax = Math.max(WINDOW_SEC, now);
            xMin = xMax - WINDOW_SEC;
        } else {
            xMin = 0f;
            xMax = Math.max(2f, finishSpan * 1.03f);
        }
        float span = Math.max(0.001f, xMax - xMin);

        int count;
        synchronized (samples) {
            count = samples.size();
        }

        // --- empty state ---
        if (count == 0) {
            canvas.drawLine(plotL, (plotT + plotB) / 2f, plotR, (plotT + plotB) / 2f, gridPaint);
            canvas.drawText(placeholder, (plotL + plotR) / 2f,
                    (plotT + plotB) / 2f + dp(4f), placeholderPaint);
            if (active) postInvalidateOnAnimation();
            return;
        }

        // --- scale ---
        float yMax = Math.max(4f, niceCeil(maxMbps * 1.12f));
        String yLabel = yMax >= 1000f
                ? trimNum(yMax / 1000f) + " Gbps"
                : trimNum(yMax) + " Mbps";
        canvas.drawText(yLabel, plotL + dp(2f), plotT - dp(7f), scalePaint);

        float nowSec = started ? elapsed() : 0f;
        long nowNs = System.nanoTime();

        // --- series ---
        synchronized (samples) {
            linePath.reset();
            fillPath.reset();
            boolean has = false;
            float lastX = 0f, lastY = 0f;
            int points = 0;
            float prevT = -1f;
            for (int i = 0; i < count; i++) {
                Sample s = samples.get(i);
                if (s.t < xMin - 0.3f) continue;
                if (prevT >= 0f && s.t < prevT) continue; // keep x monotonic
                float x = plotL + (s.t - xMin) / span * plotW;
                if (x < plotL) x = plotL;
                if (x > plotR) x = plotR;
                float y = plotB - Math.max(0f, Math.min(1f, s.mbps / yMax)) * plotH;
                if (!has) {
                    linePath.moveTo(x, y);
                    fillPath.moveTo(x, plotB);
                    fillPath.lineTo(x, y);
                    has = true;
                } else {
                    linePath.lineTo(x, y);
                    fillPath.lineTo(x, y);
                }
                lastX = x;
                lastY = y;
                points++;
                prevT = s.t;
            }
            if (has) {
                int color = seriesColor;
                // soft gradient area under the line
                fillPath.lineTo(lastX, plotB);
                fillPath.close();
                fillPaint.setShader(new LinearGradient(0f, plotT, 0f, plotB,
                        withAlpha(color, 85), withAlpha(color, 2), Shader.TileMode.CLAMP));
                canvas.drawPath(fillPath, fillPaint);
                fillPaint.setShader(null);

                if (points > 1) {
                    linePaint.setColor(color);
                    canvas.drawPath(linePath, linePaint);
                }

                // glowing head dot: pulses while live, solid once finished
                float pulse = 0.5f + 0.5f * (float) Math.sin(nowNs / 1e9 * 5.5);
                if (active) {
                    dotPaint.setColor(withAlpha(color, (int) (45 + 65 * pulse)));
                    canvas.drawCircle(lastX, lastY, dp(10f + 4f * pulse), dotPaint);
                }
                dotPaint.setColor(color);
                canvas.drawCircle(lastX, lastY, dp(3.6f), dotPaint);
                dotPaint.setColor(0xFFFFFFFF);
                canvas.drawCircle(lastX, lastY, dp(1.5f), dotPaint);
            }
        }

        // --- time labels ---
        labelPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(fmtSec(xMin), plotL, h - dp(4f), labelPaint);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(fmtSec((xMin + xMax) / 2f), (plotL + plotR) / 2f, h - dp(4f), labelPaint);
        labelPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(fmtSec(xMax), plotR, h - dp(4f), labelPaint);

        if (active) postInvalidateOnAnimation();
    }

    private static String fmtSec(float s) {
        if (Math.abs(s - Math.rint(s)) < 0.05f) return String.format(Locale.US, "%.0fs", s);
        return String.format(Locale.US, "%.1fs", s);
    }

    private static String trimNum(float v) {
        if (v >= 100f || Math.abs(v - Math.rint(v)) < 0.05f) return String.format(Locale.US, "%.0f", v);
        return String.format(Locale.US, "%.1f", v);
    }

    /** Smallest "nice" number (1, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10 × 10^n) >= v. */
    private static float niceCeil(float v) {
        if (v <= 0f) return 1f;
        double exp = Math.floor(Math.log10(v));
        double base = Math.pow(10, exp);
        double f = v / base;
        double[] steps = {1, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10};
        double best = 10;
        for (double s : steps) {
            if (f <= s + 1e-6) {
                best = s;
                break;
            }
        }
        return (float) (best * base);
    }
}
