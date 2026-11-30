package com.smoothcam.liquidglass.ui.view;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.Nullable;

/**
 * iOS 26 Liquid Glass Shutter core:
 * - Photo: glossy crystal white disc with spring press scale
 * - Video: crimson circle morphing smoothly into a rounded-square stop button
 * - Night Mode: golden-amber capture progress arc
 */
public class ShutterGlassView extends View {
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF coreRect = new RectF();
    private final RectF arcRect = new RectF();

    private boolean videoMode = false;
    private boolean recording = false;
    private float morphProgress = 0f; // 0 = circle, 1 = rounded square
    private float pressScale = 1.0f;
    private float nightProgress = 0f; // 0..1 when capturing night burst

    public ShutterGlassView(Context context) {
        super(context);
        init();
    }

    public ShutterGlassView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(6f);
        ringPaint.setColor(0xCCF8FAFC);

        corePaint.setStyle(Paint.Style.FILL);
        corePaint.setColor(0xFFF8FAFC);

        progressPaint.setStyle(Paint.Style.STROKE);
        progressPaint.setStrokeWidth(7f);
        progressPaint.setStrokeCap(Paint.Cap.ROUND);
        progressPaint.setColor(0xFFFBBF24);
    }

    public void setVideoMode(boolean videoMode) {
        this.videoMode = videoMode;
        if (!videoMode && recording) {
            setRecording(false);
        } else {
            invalidate();
        }
    }

    public void setRecording(boolean recording) {
        this.recording = recording;
        ValueAnimator anim = ValueAnimator.ofFloat(morphProgress, recording ? 1f : 0f);
        anim.setDuration(220);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            morphProgress = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    public void setNightProgress(float progress01) {
        this.nightProgress = Math.max(0f, Math.min(1f, progress01));
        postInvalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        float cy = h / 2f;
        float outerR = Math.min(w, h) / 2f - 6f;

        canvas.save();
        canvas.scale(pressScale, pressScale, cx, cy);

        // Outer translucent specular ring
        ringPaint.setColor(videoMode ? 0xCCF8FAFC : 0xE6FFFFFF);
        canvas.drawCircle(cx, cy, outerR, ringPaint);

        // Night Mode golden progress arc
        if (nightProgress > 0.01f) {
            arcRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR);
            canvas.drawArc(arcRect, -90f, 360f * nightProgress, false, progressPaint);
        }

        // Inner core: white for Photo/Night, crimson red for Video
        corePaint.setColor(videoMode ? Color.parseColor("#FFEF4444") : Color.parseColor("#FFF8FAFC"));
        float maxInnerR = outerR - 10f;
        float halfSize = maxInnerR * (1f - 0.36f * morphProgress);
        float cornerRadius = halfSize * (1f - 0.62f * morphProgress);

        coreRect.set(cx - halfSize, cy - halfSize, cx + halfSize, cy + halfSize);
        canvas.drawRoundRect(coreRect, cornerRadius, cornerRadius, corePaint);

        canvas.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                animateScale(0.88f);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                animateScale(1.0f);
                break;
        }
        return super.onTouchEvent(event);
    }

    private void animateScale(float target) {
        ValueAnimator anim = ValueAnimator.ofFloat(pressScale, target);
        anim.setDuration(140);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            pressScale = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }
}
