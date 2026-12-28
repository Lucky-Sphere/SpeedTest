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
 * Semicircular speed dial drawn with Canvas.
 * Value scale is logarithmic so both 0.5 Mbps and 90 Mbps are readable.
 */
public class GaugeView extends View {

    private static final float START_ANGLE = 135f;   // bottom-left
    private static final float SWEEP = 270f;         // clockwise through the top to bottom-right
    private static final double MAX_MBPS = 100.0;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint phasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private float value = -1f;            // Mbps, negative = no reading
    private String phase = "READY";
    private int accent1 = 0xFF34D399;
    private int accent2 = 0xFF22D3EE;

    private final float density;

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

    public void setData(float mbps, String phaseLabel, int color1, int color2) {
        this.value = mbps;
        this.phase = phaseLabel;
        this.accent1 = color1;
        this.accent2 = color2;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = Math.round(dp(248));
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();

        float stroke = dp(16);
        float leftRight = dp(16);
        float topSpace = dp(14);
        float diameter = Math.min(w - leftRight * 2, h - topSpace - dp(16));
        float radius = (diameter - stroke) / 2f;
        float cx = w / 2f;
        float cy = topSpace + dp(14) + radius + stroke / 2f + (diameter - stroke) / 2f * 0f;
        // centre the circle between the top margin and the bottom of the view
        cy = (h - dp(10) + topSpace) / 2f;
        oval.set(cx - radius, cy - radius, cx + radius, cy + radius);

        // --- track ---
        trackPaint.setStrokeWidth(stroke);
        canvas.drawArc(oval, START_ANGLE, SWEEP, false, trackPaint);

        // --- small scale ticks (0, 1, 5, 25, 100 Mbps) ---
        tickPaint.setStrokeWidth(dp(1.5f));
        tickTextPaint.setTextSize(dp(9.5f));
        double[] marks = {0.0, 1.0, 5.0, 25.0, 100.0};
        String[] labels = {"0", "1", "5", "25", "100"};
        float tickOuter = radius + stroke / 2f + dp(3);
        float tickInner = tickOuter + dp(5);
        float labelR = tickInner + dp(10);
        for (int i = 0; i < marks.length; i++) {
            double angRad = Math.toRadians(START_ANGLE + SWEEP * fraction(marks[i]));
            float cos = (float) Math.cos(angRad);
            float sin = (float) Math.sin(angRad);
            canvas.drawLine(cx + cos * tickOuter, cy + sin * tickOuter, cx + cos * tickInner, cy + sin * tickInner, tickPaint);
            float lx = cx + cos * labelR;
            float ly = cy + sin * labelR + dp(3.2f);
            canvas.drawText(labels[i], lx, ly, tickTextPaint);
        }

        // --- value arc ---
        if (value > 0f) {
            float f = fraction(Math.min(value, MAX_MBPS));
            float sweep = Math.max(SWEEP * f, 3f);
            arcPaint.setStrokeWidth(stroke);
            arcPaint.setShader(new LinearGradient(
                    cx - radius, cy + radius, cx + radius, cy - radius,
                    new int[]{accent1, accent2}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawArc(oval, START_ANGLE, sweep, false, arcPaint);
            arcPaint.setShader(null);
        }

        // --- centre texts ---
        phasePaint.setTextSize(dp(12f));
        phasePaint.setColor(accent1);
        canvas.drawText(phase, cx, cy - dp(26), phasePaint);

        valuePaint.setTextSize(dp(50f));
        String val = value < 0f ? "—" : (value >= 100f ? String.format(Locale.US, "%.0f", value) : String.format(Locale.US, "%.2f", value));
        canvas.drawText(val, cx, cy + dp(22), valuePaint);

        unitPaint.setTextSize(dp(13f));
        canvas.drawText(phase.equals("PING") ? "latency test" : (phase.equals("READY") ? "Mbps · tap start" : "Mbps"), cx, cy + dp(44), unitPaint);
    }

    private static float fraction(double mbps) {
        if (mbps <= 0) return 0f;
        double f = Math.log10(1.0 + mbps) / Math.log10(1.0 + MAX_MBPS);
        return (float) Math.max(0.0, Math.min(1.0, f));
    }
}
