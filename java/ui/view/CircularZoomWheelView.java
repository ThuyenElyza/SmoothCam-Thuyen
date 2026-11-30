package com.smoothcam.liquidglass.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import com.smoothcam.liquidglass.model.CameraSessionState;

public class CircularZoomWheelView extends View {
    public interface OnZoomChangeListener {
        void onZoomChanged(float zoomRatio);
    }

    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float minZoom = 0.6f;
    private float maxZoom = 10.0f;
    private float normalizedProgress = 0.14f; // ~1.0x
    private float lastTickProgress = -1f;
    private CameraSessionState.ZoomCurve zoomCurve = CameraSessionState.ZoomCurve.LOGARITHMIC;
    private OnZoomChangeListener listener;
    private float lastTouchX = 0f;

    public CircularZoomWheelView(Context context) {
        super(context);
        init();
    }

    public CircularZoomWheelView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(3f);
        arcPaint.setColor(Color.parseColor("#66E2ECF5"));

        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setStrokeWidth(2.5f);
        tickPaint.setColor(Color.parseColor("#B3E2ECF5"));

        needlePaint.setStyle(Paint.Style.STROKE);
        needlePaint.setStrokeWidth(6f);
        needlePaint.setStrokeCap(Paint.Cap.ROUND);
        needlePaint.setColor(Color.parseColor("#22D3EE"));

        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(32f);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);
    }

    public void setZoomCurve(CameraSessionState.ZoomCurve curve) {
        this.zoomCurve = curve;
    }

    public void setOnZoomChangeListener(OnZoomChangeListener listener) {
        this.listener = listener;
    }

    public void setZoomRatio(float zoom) {
        float clamped = Math.max(minZoom, Math.min(maxZoom, zoom));
        normalizedProgress = inverseMapCurve((clamped - minZoom) / (maxZoom - minZoom));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        float radius = w * 1.15f;
        float cy = h + radius - 52f;

        canvas.drawCircle(cx, cy, radius, arcPaint);

        int tickCount = 29;
        float offsetShift = (normalizedProgress - 0.5f) * 28f;
        for (int i = -14; i <= 14; i++) {
            double angleRad = Math.toRadians(-90 + (i * 2.2) - (offsetShift * 0.45));
            float inner = (i % 5 == 0) ? radius - 22f : radius - 12f;
            float x1 = cx + (float) Math.cos(angleRad) * inner;
            float y1 = cy + (float) Math.sin(angleRad) * inner;
            float x2 = cx + (float) Math.cos(angleRad) * radius;
            float y2 = cy + (float) Math.sin(angleRad) * radius;
            tickPaint.setAlpha(i % 5 == 0 ? 220 : 110);
            canvas.drawLine(x1, y1, x2, y2, tickPaint);
        }

        canvas.drawLine(cx, cy - radius - 8f, cx, cy - radius + 24f, needlePaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                lastTouchX = event.getX();
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getX() - lastTouchX;
                lastTouchX = event.getX();
                normalizedProgress = Math.max(0f, Math.min(1f, normalizedProgress - dx / (getWidth() * 1.6f)));
                if (Math.abs(normalizedProgress - lastTickProgress) >= 0.03f) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    lastTickProgress = normalizedProgress;
                }
                if (listener != null) {
                    listener.onZoomChanged(computeZoom());
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
        }
        return super.onTouchEvent(event);
    }

    private float computeZoom() {
        float curved;
        switch (zoomCurve) {
            case LINEAR:
                curved = normalizedProgress;
                break;
            case EASE_OUT:
                curved = 1f - (float) Math.pow(1f - normalizedProgress, 2.0);
                break;
            case LOGARITHMIC:
            default:
                curved = (float) Math.pow(normalizedProgress, 1.85);
                break;
        }
        return minZoom + curved * (maxZoom - minZoom);
    }

    private float inverseMapCurve(float linear) {
        float clamped = Math.max(0f, Math.min(1f, linear));
        switch (zoomCurve) {
            case LINEAR:
                return clamped;
            case EASE_OUT:
                return 1f - (float) Math.sqrt(1f - clamped);
            case LOGARITHMIC:
            default:
                return (float) Math.pow(clamped, 1.0 / 1.85);
        }
    }
}
