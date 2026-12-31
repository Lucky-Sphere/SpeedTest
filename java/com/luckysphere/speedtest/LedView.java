package com.luckysphere.speedtest;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/**
 * Small round indicator light. Off: dim socket. On: coloured LED with a soft radial glow
 * that fades to zero exactly at the view edge, so no square clipping box is visible.
 * Drawn directly on the canvas, no bitmap or XML resources.
 */
public class LedView extends View {

    private int color = 0xFF34D399;
    private boolean lit = false;

    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    public LedView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        rimPaint.setStyle(Paint.Style.STROKE);
    }

    private float dp(float v) {
        return v * density;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    /** Sets the light colour and whether it is lit (off = dark socket). */
    public void setLight(int color, boolean lit) {
        this.color = color;
        this.lit = lit;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int s = Math.round(dp(28));
        setMeasuredDimension(resolveSize(s, widthMeasureSpec), resolveSize(s, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float half = Math.min(getWidth(), getHeight()) * 0.5f;
        float r = half * 0.56f;   // LED body radius

        if (lit) {
            // halo fades to fully transparent right at the view edge
            glowPaint.setShader(new RadialGradient(cx, cy, half,
                    new int[]{withAlpha(color, 0x99), withAlpha(color, 0x3D), withAlpha(color, 0)},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, half, glowPaint);

            // LED body
            bodyPaint.setColor(color);
            canvas.drawCircle(cx, cy, r, bodyPaint);

            // bright rim
            rimPaint.setStrokeWidth(dp(1f));
            rimPaint.setColor(withAlpha(color, 0xCC));
            canvas.drawCircle(cx, cy, r + dp(1f), rimPaint);

            // specular highlight
            shinePaint.setColor(0x99FFFFFF);
            canvas.drawCircle(cx - r * 0.30f, cy - r * 0.32f, r * 0.30f, shinePaint);
        } else {
            bodyPaint.setColor(0xFF1B2740);
            canvas.drawCircle(cx, cy, r, bodyPaint);

            rimPaint.setStrokeWidth(dp(1.2f));
            rimPaint.setColor(0xFF33415C);
            canvas.drawCircle(cx, cy, r + dp(1f), rimPaint);

            shinePaint.setColor(0x14FFFFFF);
            canvas.drawCircle(cx - r * 0.30f, cy - r * 0.32f, r * 0.30f, shinePaint);
        }
    }
}
