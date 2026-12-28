package com.luckysphere.speedtest;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import java.util.Locale;

/**
 * Circular speed dial drawn with Canvas.
 * Value scale is logarithmic so both 0.5 Mbps and 90 Mbps are readable.
 * The arc eases toward each new reading; while a phase is active but has no
 * reading yet, a comet travels around the track to signal activity.
 */
public class GaugeView extends View {

    private static final float START_ANGLE = 135f;   // bottom-left
    private static final float SWEEP = 270f;         // clockwise through the top to bottom-right
    private static final double MAX_MBPS = 100.0;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint phasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private float targetValue = -1f;      // Mbps, negative = no reading
    private float shownValue = 0f;        // eased value currently drawn
    private boolean animateValue = false;
    private String phase = "READY";
    private int accent1 = 0xFF34D399;
    private int accent2 = 0xFF22D3EE;
    private boolean active = false;       // a test is running
    private long activeSinceNs = 0L;
    private boolean looping = false;
    private long lastFrameNs = 0L;

    private final float density;

    private final Runnable frame = new Runnable() {
        @Override
        public void run() {
            looping = false;
            long now = System.nanoTime();
            float dt = lastFrameNs == 0L ? 0.016f : Math.min(0.05f, (now - lastFrameNs) / 1e9f);
            lastFrameNs = now;

            boolean easing = false;
            if (animateValue && targetValue >= 0f) {
                if (phase.equals("PING")) {
                    shownValue = 0f;
                    animateValue = false;
                } else {
                    float diff = targetValue - shownValue;
                    if (Math.abs(diff) > Math.max(0.004f, targetValue * 0.002f)) {
                        // exponential ease, frame-rate independent
                        float k = 1f - (float) Math.exp(-dt * 10.5f);
                        shownValue += diff * k;
                        easing = true;
                    } else {
                        shownValue = targetValue;
                        animateValue = false;
                    }
                }
            }

            if (easing || active) {
                invalidate();
                schedule();
            } else {
                lastFrameNs = 0L;
            }
        }
    };

    public GaugeView(Context context) {
        this(context, null);
    }

    public GaugeView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setColor(0xFF1A2740);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);

        glowPaint.setStyle(Paint.Style.FILL);

        phasePaint.setTextAlign(Paint.Align.CENTER);
        phasePaint.setTypeface(Typeface.DEFAULT_BOLD);
        phasePaint.setLetterSpacing(0.16f);

        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        valuePaint.setColor(0xFFF8FAFC);

        unitPaint.setTextAlign(Paint.Align.CENTER);
        unitPaint.setColor(0xFF8FA0BC);

        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setColor(0xFF2A3A58);
        tickPaint.setStrokeCap(Paint.Cap.ROUND);

        tickTextPaint.setTextAlign(Paint.Align.CENTER);
        tickTextPaint.setColor(0xFF5F7292);
    }

    private float dp(float v) {
        return v * density;
    }

    private void schedule() {
        if (!looping) {
            looping = true;
            postOnAnimation(frame);
        }
    }

    /** Called with a new reading. A negative value means "no reading yet". */
    public void setData(float mbps, String phaseLabel, int color1, int color2) {
        boolean phaseChanged = !phase.equals(phaseLabel);
        this.targetValue = mbps;
        this.phase = phaseLabel;
        this.accent1 = color1;
        this.accent2 = color2;
        if (mbps < 0f) {
            shownValue = 0f;
            animateValue = false;
        } else {
            if (phaseChanged) shownValue = 0f; // let the arc sweep up from zero for a new phase
            animateValue = true;
        }
        lastFrameNs = 0L;
        schedule();
        invalidate();
    }

    /** Toggles the live animation (pulsing dot / comet) while a test runs. */
    public void setActive(boolean running) {
        if (running && !active) activeSinceNs = System.nanoTime();
        this.active = running;
        lastFrameNs = 0L;
        schedule();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = Math.round(dp(212));
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        looping = false;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();

        float stroke = dp(13);
        float cx = w / 2f;
        float cy = h / 2f - dp(2);
        // leave room for ticks and their labels outside the arc (esp. at the top)
        float radiusByHeight = (cy - dp(25)) - stroke / 2f;
        float radiusByWidth = (w / 2f - dp(16)) - stroke / 2f;
        float radius = Math.max(dp(36), Math.min(radiusByHeight, radiusByWidth));
        oval.set(cx - radius, cy - radius, cx + radius, cy + radius);

        // --- track ---
        trackPaint.setStrokeWidth(stroke);
        canvas.drawArc(oval, START_ANGLE, SWEEP, false, trackPaint);

        // --- scale ticks (0, 1, 5, 25, 100 Mbps, log scale) ---
        tickPaint.setStrokeWidth(dp(1.4f));
        tickTextPaint.setTextSize(dp(8.8f));
        double[] marks = {0.0, 1.0, 5.0, 25.0, 100.0};
        String[] labels = {"0", "1", "5", "25", "100"};
        float tickOuter = radius + stroke / 2f + dp(3);
        float tickInner = tickOuter + dp(4);
        float labelR = tickInner + dp(8.5f);
        for (int i = 0; i < marks.length; i++) {
            double angRad = Math.toRadians(START_ANGLE + SWEEP * fraction(marks[i]));
            float cos = (float) Math.cos(angRad);
            float sin = (float) Math.sin(angRad);
            canvas.drawLine(cx + cos * tickOuter, cy + sin * tickOuter,
                    cx + cos * tickInner, cy + sin * tickInner, tickPaint);
            float lx = cx + cos * labelR;
            float ly = cy + sin * labelR + dp(3f);
            canvas.drawText(labels[i], lx, ly, tickTextPaint);
        }

        boolean waiting = targetValue < 0f;
        boolean busyPhase = phase.equals("PING") || phase.equals("DOWNLOAD") || phase.equals("UPLOAD");

        // --- value arc (eased) ---
        if (!waiting && shownValue > 0f && !phase.equals("PING")) {
            float f = fraction(Math.min(shownValue, MAX_MBPS));
            float sweep = Math.max(SWEEP * f, 2.5f);
            arcPaint.setStrokeWidth(stroke);
            arcPaint.setShader(new LinearGradient(
                    cx - radius, cy + radius, cx + radius, cy - radius,
                    new int[]{accent1, accent2}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawArc(oval, START_ANGLE, sweep, false, arcPaint);
            arcPaint.setShader(null);

            // soft glow just outside the arc while the gauge is live
            if (active) {
                glowPaint.setStyle(Paint.Style.STROKE);
                glowPaint.setStrokeWidth(dp(2f));
                glowPaint.setStrokeCap(Paint.Cap.ROUND);
                glowPaint.setColor(withAlpha(accent2, 70));
                canvas.drawArc(oval, START_ANGLE, sweep, false, glowPaint);
                glowPaint.setStyle(Paint.Style.FILL);
            }

            // bright dot riding the head of the arc while testing
            if (active) {
                double endRad = Math.toRadians(START_ANGLE + sweep);
                float ex = cx + (float) Math.cos(endRad) * radius;
                float ey = cy + (float) Math.sin(endRad) * radius;
                float pulse = 0.5f + 0.5f * (float) Math.sin((System.nanoTime() - activeSinceNs) / 1e9 * 5.0);
                glowPaint.setColor(withAlpha(accent2, (int) (45 + 70 * pulse)));
                canvas.drawCircle(ex, ey, dp(11f + 4f * pulse), glowPaint);
                glowPaint.setColor(0xFFFFFFFF);
                canvas.drawCircle(ex, ey, dp(2.8f), glowPaint);
            }
        }

        // --- comet while waiting for the first reading in a phase ---
        if (active && busyPhase && waiting) {
            float t = (System.nanoTime() - activeSinceNs) / 1e9f;
            float pos = (t % 1.35f) / 1.35f;              // 0..1 loop
            float eased = pos * pos * (3f - 2f * pos);      // ease in-out
            float head = START_ANGLE + SWEEP * eased;
            arcPaint.setStrokeWidth(stroke);
            arcPaint.setShader(new LinearGradient(cx - radius, cy, cx + radius, cy,
                    new int[]{withAlpha(accent1, 30), accent2}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawArc(oval, head - 58f, 58f, false, arcPaint);
            arcPaint.setShader(null);

            double headRad = Math.toRadians(head);
            float hx = cx + (float) Math.cos(headRad) * radius;
            float hy = cy + (float) Math.sin(headRad) * radius;
            glowPaint.setColor(withAlpha(accent2, 80));
            canvas.drawCircle(hx, hy, dp(9f), glowPaint);
            glowPaint.setColor(0xFFFFFFFF);
            canvas.drawCircle(hx, hy, dp(2.6f), glowPaint);
        }

        // --- centre texts ---
        phasePaint.setTextSize(dp(11f));
        phasePaint.setColor(accent1);
        canvas.drawText(phase, cx, cy - dp(25), phasePaint);

        valuePaint.setTextSize(dp(42f));
        String val;
        if (phase.equals("PING") || waiting) {
            val = "—";
        } else if (shownValue >= 100f) {
            val = String.format(Locale.US, "%.0f", shownValue);
        } else {
            val = String.format(Locale.US, "%.2f", shownValue);
        }
        canvas.drawText(val, cx, cy + dp(17), valuePaint);

        unitPaint.setTextSize(dp(11.5f));
        String unit;
        if (phase.equals("PING")) unit = "measuring latency";
        else if (phase.equals("READY")) unit = "Mbps · tap start";
        else unit = "Mbps";
        canvas.drawText(unit, cx, cy + dp(38), unitPaint);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static float fraction(double mbps) {
        if (mbps <= 0) return 0f;
        double f = Math.log10(1.0 + mbps) / Math.log10(1.0 + MAX_MBPS);
        return (float) Math.max(0.0, Math.min(1.0, f));
    }
}
