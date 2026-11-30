package com.smoothcam.liquidglass.ui;

import android.view.View;

import com.example.liquidglass.GlassMaterial;
import com.example.liquidglass.LiquidGlassView;

/**
 * Configures LiquidGlassView instances with Apple iOS 26 Liquid Glass optics:
 * real-time light refraction, glossy specular edge highlights, subtle chromatic aberration,
 * frosted crystal depth, and adaptive dynamic background blur.
 */
public final class LiquidGlassHelper {
    private LiquidGlassHelper() {
    }

    public static void applyIos26Optics(LiquidGlassView glass, View backdropSource,
                                        int clarityPercent, boolean clearMaterial,
                                        boolean highQuality, boolean interactivePill) {
        if (glass == null) return;
        if (backdropSource != null) {
            glass.setBackdropSource(backdropSource);
        }
        glass.setEnableDynamicBackground(true);
        glass.setEnableBackdropBlur(true);
        glass.setEnableChromaticAberration(true);
        glass.setEnableChromaticDispersion(true);
        glass.setEnableEdgeHighlight(true);
        glass.setEnableSensorHighlight(true);
        glass.setEnableAdaptiveTint(true);
        glass.setAdaptiveLensScale(true);
        glass.setHighQualityBlur(highQuality);
        glass.setEnablePressEffect(interactivePill);

        float clarityNorm = Math.max(0.25f, Math.min(1.0f, clarityPercent / 100f));
        glass.setMaterial(clearMaterial ? GlassMaterial.CLEAR : GlassMaterial.REGULAR);
        glass.setBlurAmount(clearMaterial ? (16f + (1f - clarityNorm) * 14f) : (22f + (1f - clarityNorm) * 16f));
        glass.setSaturation(1.22f);
        glass.setAberrationIntensity(0.28f);
        glass.setDispersionStrength(0.32f);
        glass.setEdgeHighlightBorderWidth(1.5f);
        glass.setEdgeHighlightOpacity(0.90f);
        glass.setElasticity(interactivePill ? 0.24f : 0.14f);
        glass.setAlpha(0.88f + clarityNorm * 0.12f);
    }
}
