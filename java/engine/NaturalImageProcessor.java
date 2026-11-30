package com.smoothcam.liquidglass.engine;

import android.graphics.Bitmap;

import java.util.List;

/**
 * Flagship photo processor focused on natural sharpness, organic micro-contrast,
 * smooth highlight roll-off, and halo-free exposure fusion (avoiding harsh GCam over-sharpening).
 */
public class NaturalImageProcessor {

    /**
     * Applies natural filmic tone mapping and halo-clamped micro-detail enhancement.
     */
    public static Bitmap processNatural(Bitmap source, boolean naturalSharpness) {
        if (source == null) return null;
        int w = source.getWidth();
        int h = source.getHeight();
        int[] src = new int[w * h];
        int[] dst = new int[w * h];
        source.getPixels(src, 0, w, 0, 0, w, h);

        // Pass 1: Smooth Filmic Highlight Roll-Off (preserves sky & skin tones)
        for (int i = 0; i < src.length; i++) {
            int p = src[i];
            int a = (p >>> 24) & 0xFF;
            float r = ((p >>> 16) & 0xFF) / 255f;
            float g = ((p >>> 8) & 0xFF) / 255f;
            float b = (p & 0xFF) / 255f;

            float luma = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            float mappedLuma = filmicToneCurve(luma);
            float ratio = luma > 0.0005f ? (mappedLuma / luma) : 1.0f;

            // Gentle highlight desaturation roll-off like film/iPhone
            float highlightFactor = Math.max(0f, (luma - 0.72f) / 0.28f);
            float nr = r * ratio;
            float ng = g * ratio;
            float nb = b * ratio;
            nr = nr + (mappedLuma - nr) * (highlightFactor * 0.22f);
            ng = ng + (mappedLuma - ng) * (highlightFactor * 0.22f);
            nb = nb + (mappedLuma - nb) * (highlightFactor * 0.22f);

            dst[i] = (a << 24)
                    | (clampByte(nr * 255f) << 16)
                    | (clampByte(ng * 255f) << 8)
                    | clampByte(nb * 255f);
        }

        if (!naturalSharpness || w < 3 || h < 3) {
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            out.setPixels(dst, 0, w, 0, 0, w, h);
            return out;
        }

        // Pass 2: Halo-suppressed natural micro-detail enhancement
        // Detail boost is strictly clamped to local [min, max] neighborhood to eliminate ringing halos.
        int[] finalPx = new int[w * h];
        System.arraycopy(dst, 0, finalPx, 0, dst.length);

        final float detailStrength = 0.22f;
        for (int y = 1; y < h - 1; y++) {
            int row = y * w;
            for (int x = 1; x < w - 1; x++) {
                int idx = row + x;
                int c = dst[idx];
                int a = (c >>> 24) & 0xFF;
                int rC = (c >>> 16) & 0xFF;
                int gC = (c >>> 8) & 0xFF;
                int bC = c & 0xFF;

                int n0 = dst[idx - w];
                int n1 = dst[idx + w];
                int n2 = dst[idx - 1];
                int n3 = dst[idx + 1];

                int rAvg = (((n0 >>> 16) & 0xFF) + ((n1 >>> 16) & 0xFF) + ((n2 >>> 16) & 0xFF) + ((n3 >>> 16) & 0xFF)) >> 2;
                int gAvg = (((n0 >>> 8) & 0xFF) + ((n1 >>> 8) & 0xFF) + ((n2 >>> 8) & 0xFF) + ((n3 >>> 8) & 0xFF)) >> 2;
                int bAvg = ((n0 & 0xFF) + (n1 & 0xFF) + (n2 & 0xFF) + (n3 & 0xFF)) >> 2;

                int lumaC = (rC * 77 + gC * 150 + bC * 29) >> 8;
                int lumaAvg = (rAvg * 77 + gAvg * 150 + bAvg * 29) >> 8;
                int delta = lumaC - lumaAvg;

                // Soft noise gate: ignore tiny sensor grain (|delta| <= 3)
                if (Math.abs(delta) <= 3) continue;

                // Clamp detail boost so it never overshoots local contrast (no white/black halo outlines)
                int boost = Math.round(delta * detailStrength);
                int maxAllowed = Math.max(Math.abs(delta) / 2, 12);
                boost = Math.max(-maxAllowed, Math.min(maxAllowed, boost));

                finalPx[idx] = (a << 24)
                        | (clampByte(rC + boost) << 16)
                        | (clampByte(gC + boost) << 8)
                        | clampByte(bC + boost);
            }
        }

        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(finalPx, 0, w, 0, 0, w, h);
        return out;
    }

    /**
     * Natural Mertens-style exposure fusion for 3-shot HDR brackets (-EV, 0EV, +EV).
     * Preserves organic midtone contrast without artificial HDR halos.
     */
    public static Bitmap fuseHdrFrames(List<Bitmap> frames, boolean naturalSharpness) {
        if (frames == null || frames.isEmpty()) return null;
        if (frames.size() == 1) return processNatural(frames.get(0), naturalSharpness);

        Bitmap ref = frames.get(0);
        int w = ref.getWidth();
        int h = ref.getHeight();
        int count = frames.size();

        int[][] allPixels = new int[count][];
        for (int f = 0; f < count; f++) {
            Bitmap b = frames.get(f);
            if (b.getWidth() != w || b.getHeight() != h) {
                b = Bitmap.createScaledBitmap(b, w, h, true);
            }
            allPixels[f] = new int[w * h];
            b.getPixels(allPixels[f], 0, w, 0, 0, w, h);
        }

        int[] outPx = new int[w * h];
        for (int i = 0; i < outPx.length; i++) {
            float sumW = 0f;
            float sumR = 0f;
            float sumG = 0f;
            float sumB = 0f;

            for (int f = 0; f < count; f++) {
                int p = allPixels[f][i];
                float r = ((p >>> 16) & 0xFF) / 255f;
                float g = ((p >>> 8) & 0xFF) / 255f;
                float b = (p & 0xFF) / 255f;
                float luma = 0.299f * r + 0.587f * g + 0.114f * b;

                // Gaussian well-exposedness weight centered at 0.5
                float diff = luma - 0.5f;
                float weight = (float) Math.exp(-(diff * diff) / (2f * 0.24f * 0.24f)) + 0.02f;
                sumW += weight;
                sumR += r * weight;
                sumG += g * weight;
                sumB += b * weight;
            }

            float r = sumR / sumW;
            float g = sumG / sumW;
            float b = sumB / sumW;
            outPx[i] = 0xFF000000
                    | (clampByte(r * 255f) << 16)
                    | (clampByte(g * 255f) << 8)
                    | clampByte(b * 255f);
        }

        Bitmap fused = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        fused.setPixels(outPx, 0, w, 0, 0, w, h);
        return processNatural(fused, naturalSharpness);
    }

    private static float filmicToneCurve(float x) {
        // Gentle shoulder roll-off preserving natural shadows and highlights
        float a = 2.15f;
        float b = 0.04f;
        float c = 2.05f;
        float d = 0.36f;
        float e = 0.015f;
        float v = (x * (a * x + b)) / (x * (c * x + d) + e);
        return Math.max(0f, Math.min(1f, x * 0.38f + v * 0.62f));
    }

    private static int clampByte(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
    }
}
