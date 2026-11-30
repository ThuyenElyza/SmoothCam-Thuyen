package com.smoothcam.liquidglass.ui.view;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

/**
 * Hidden-under-GLSurfaceView mirror that exposes the live OpenGL camera frame
 * to all LiquidGlassView overlays via Canvas draw, enabling real-time refraction,
 * frosted blur, chromatic dispersion, and adaptive luminance tinting over Camera2.
 */
public class BackdropMirrorView extends View {
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect srcRect = new Rect();
    private final Rect dstRect = new Rect();
    private volatile Bitmap currentFrame;

    public BackdropMirrorView(Context context) {
        super(context);
    }

    public BackdropMirrorView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public void updateFrame(Bitmap frame) {
        this.currentFrame = frame;
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Bitmap bmp = currentFrame;
        if (bmp != null && !bmp.isRecycled()) {
            srcRect.set(0, 0, bmp.getWidth(), bmp.getHeight());
            dstRect.set(0, 0, getWidth(), getHeight());
            canvas.drawBitmap(bmp, srcRect, dstRect, paint);
        } else {
            canvas.drawColor(0xFF0A0E16);
        }
    }
}
