package com.smoothcam.liquidglass.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

public class ViewfinderOverlayView extends View {
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint levelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint levelLockedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint facePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint histBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint histLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path histPath = new Path();

    private boolean showGrid = true;
    private boolean showLeveler = true;
    private boolean showHistogram = true;

    private float tiltDeg = 0f;
    private float focusNormX = -1f;
    private float focusNormY = -1f;
    private long focusShowUntilMs = 0L;
    private Rect[] detectedFaces = new Rect[0];
    private int[] histogramBins = new int[32];

    public ViewfinderOverlayView(Context context) {
        super(context);
        init();
    }

    public ViewfinderOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        gridPaint.setColor(Color.parseColor("#44E2ECF5"));
        gridPaint.setStrokeWidth(1.5f);

        levelPaint.setColor(Color.parseColor("#CCF8FAFC"));
        levelPaint.setStrokeWidth(3f);

        levelLockedPaint.setColor(Color.parseColor("#22D3EE"));
        levelLockedPaint.setStrokeWidth(4f);

        focusPaint.setStyle(Paint.Style.STROKE);
        focusPaint.setColor(Color.parseColor("#22D3EE"));
        focusPaint.setStrokeWidth(3.5f);

        facePaint.setStyle(Paint.Style.STROKE);
        facePaint.setColor(Color.parseColor("#CC22D3EE"));
        facePaint.setStrokeWidth(3f);

        histBgPaint.setColor(Color.parseColor("#660B111A"));
        histLinePaint.setStyle(Paint.Style.STROKE);
        histLinePaint.setColor(Color.parseColor("#22D3EE"));
        histLinePaint.setStrokeWidth(3f);

        textPaint.setColor(Color.parseColor("#E2ECF5"));
        textPaint.setTextSize(26f);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setAssistiveFlags(boolean grid, boolean leveler, boolean histogram) {
        this.showGrid = grid;
        this.showLeveler = leveler;
        this.showHistogram = histogram;
        invalidate();
    }

    public void updateTiltAngle(float rollDeg) {
        this.tiltDeg = rollDeg;
        if (showLeveler) invalidate();
    }

    public void showFocusRing(float normX, float normY) {
        this.focusNormX = normX;
        this.focusNormY = normY;
        this.focusShowUntilMs = System.currentTimeMillis() + 1800L;
        invalidate();
    }

    public void updateFaces(Rect[] faces) {
        this.detectedFaces = faces != null ? faces : new Rect[0];
        invalidate();
    }

    public void updateHistogram(int[] bins) {
        if (bins != null && bins.length == 32) {
            this.histogramBins = bins;
            if (showHistogram) postInvalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();

        // 1. Composition 3x3 Grid Guides
        if (showGrid) {
            canvas.drawLine(w / 3f, 0, w / 3f, h, gridPaint);
            canvas.drawLine((w * 2f) / 3f, 0, (w * 2f) / 3f, h, gridPaint);
            canvas.drawLine(0, h / 3f, w, h / 3f, gridPaint);
            canvas.drawLine(0, (h * 2f) / 3f, w, (h * 2f) / 3f, gridPaint);
        }

        // 2. Tilt Leveler (Waterpass)
        if (showLeveler) {
            float cx = w / 2f;
            float cy = h / 2f;
            boolean level = Math.abs(tiltDeg) < 1.5f;
            Paint p = level ? levelLockedPaint : levelPaint;

            canvas.save();
            canvas.rotate(-tiltDeg, cx, cy);
            canvas.drawLine(cx - 110f, cy, cx - 28f, cy, p);
            canvas.drawLine(cx + 28f, cy, cx + 110f, cy, p);
            canvas.restore();

            // Fixed horizontal reference ticks
            canvas.drawLine(cx - 140f, cy, cx - 120f, cy, levelLockedPaint);
            canvas.drawLine(cx + 120f, cy, cx + 140f, cy, levelLockedPaint);
            canvas.drawText(String.format("%+.0f°", tiltDeg), cx, cy + 44f, textPaint);
        }

        // 3. Tap-to-Focus Rack Indicator
        if (System.currentTimeMillis() < focusShowUntilMs && focusNormX >= 0f) {
            float fx = focusNormX * w;
            float fy = focusNormY * h;
            canvas.drawCircle(fx, fy, 52f, focusPaint);
            canvas.drawCircle(fx, fy, 8f, focusPaint);
        }

        // 4. Face Tracking Brackets
        for (Rect r : detectedFaces) {
            float left = Math.max(24f, (r.left / 4000f) * w);
            float top = Math.max(24f, (r.top / 3000f) * h);
            float right = Math.min(w - 24f, (r.right / 4000f) * w);
            float bottom = Math.min(h - 24f, (r.bottom / 3000f) * h);
            canvas.drawRoundRect(new RectF(left, top, right, bottom), 16f, 16f, facePaint);
        }

        // 5. Live Luminance Histogram (Top-Right HUD)
        if (showHistogram) {
            float hw = 220f;
            float hh = 84f;
            float left = w - hw - 32f;
            float top = 220f;
            RectF box = new RectF(left, top, left + hw, top + hh);
            canvas.drawRoundRect(box, 16f, 16f, histBgPaint);

            int maxBin = 1;
            for (int b : histogramBins) {
                if (b > maxBin) maxBin = b;
            }
            histPath.reset();
            for (int i = 0; i < histogramBins.length; i++) {
                float px = left + 12f + (i / 31f) * (hw - 24f);
                float py = top + hh - 10f - (histogramBins[i] / (float) maxBin) * (hh - 24f);
                if (i == 0) histPath.moveTo(px, py);
                else histPath.lineTo(px, py);
            }
            canvas.drawPath(histPath, histLinePaint);
        }
    }
}
