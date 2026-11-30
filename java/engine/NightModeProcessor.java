package com.smoothcam.liquidglass.engine;

import android.graphics.Bitmap;

import java.util.List;

/**
 * Multi-frame Night Mode processor:
 * 1. Translational block alignment to compensate handheld shake.
 * 2. Robust ghost-rejecting temporal frame stacking for clean SNR gain.
 * 3. Smart edge-preserving chroma/shadow denoising + natural low-light lift.
 */
public class NightModeProcessor {

    public static Bitmap processNightStack(List<Bitmap> burstFrames, boolean naturalSharpness) {
        if (burstFrames == null || burstFrames.isEmpty()) return null;
        if (burstFrames.size() == 1) {
            return NaturalImageProcessor.processNatural(applySmartShadowDenoise(burstFrames.get(0)), naturalSharpness);
        }

        Bitmap base = burstFrames.get(0);
        int w = base.getWidth();
        int h = base.getHeight();
        int frameCount = burstFrames.size();

        int[][] framePixels = new int[frameCount][];
        int[][] offsets = new int[frameCount][2]; // dx, dy

        framePixels[0] = new int[w * h];
        base.getPixels(framePixels[0], 0, w, 0, 0, w, h);

        for (int f = 1; f < frameCount; f++) {
            Bitmap b = burstFrames.get(f);
            if (b.getWidth() != w || b.getHeight() != h) {
                b = Bitmap.createScaledBitmap(b, w, h, true);
            }
            framePixels[f] = new int[w * h];
            b.getPixels(framePixels[f], 0, w, 0, 0, w, h);
            offsets[f] = estimateAlignmentOffset(framePixels[0], framePixels[f], w, h);
        }

        int[] stacked = new int[w * h];
        final float ghostThreshold = 34f; // Rejects moving subjects to prevent double-ghosting

        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int idx = row + x;
                int refP = framePixels[0][idx];
                int refR = (refP >>> 16) & 0xFF;
                int refG = (refP >>> 8) & 0xFF;
                int refB = refP & 0xFF;
                int refLuma = (refR * 77 + refG * 150 + refB * 29) >> 8;

                float sumW = 1.0f;
                float sumR = refR;
                float sumG = refG;
                float sumB = refB;

                for (int f = 1; f < frameCount; f++) {
                    int sx = Math.max(0, Math.min(w - 1, x + offsets[f][0]));
                    int sy = Math.max(0, Math.min(h - 1, y + offsets[f][1]));
                    int p = framePixels[f][sy * w + sx];
                    int r = (p >>> 16) & 0xFF;
                    int g = (p >>> 8) & 0xFF;
                    int b = p & 0xFF;
                    int luma = (r * 77 + g * 150 + b * 29) >> 8;

                    float diff = Math.abs(luma - refLuma);
                    if (diff < ghostThreshold) {
                        float wgt = 1.0f - (diff / ghostThreshold) * 0.65f;
                        sumW += wgt;
                        sumR += r * wgt;
                        sumG += g * wgt;
                        sumB += b * wgt;
                    }
                }

                float avgR = sumR / sumW;
                float avgG = sumG / sumW;
                float avgB = sumB / sumW;

                // Gentle low-light shadow lift without blowing out streetlamps/highlights
                float nr = liftNightTone(avgR / 255f) * 255f;
                float ng = liftNightTone(avgG / 255f) * 255f;
                float nb = liftNightTone(avgB / 255f) * 255f;

                stacked[idx] = 0xFF000000
                        | (clampByte(nr) << 16)
                        | (clampByte(ng) << 8)
                        | clampByte(nb);
            }
        }

        Bitmap stackedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        stackedBmp.setPixels(stacked, 0, w, 0, 0, w, h);
        Bitmap denoised = applySmartShadowDenoise(stackedBmp);
        return NaturalImageProcessor.processNatural(denoised, naturalSharpness);
    }

    /**
     * Coarse-to-fine grid search over [-12, +12] px in center patch for handheld alignment.
     */
    private static int[] estimateAlignmentOffset(int[] ref, int[] target, int w, int h) {
        int startX = w / 3;
        int endX = (w * 2) / 3;
        int startY = h / 3;
        int endY = (h * 2) / 3;
        int step = Math.max(4, Math.min(w, h) / 140);

        int bestDx = 0;
        int bestDy = 0;
        long bestSad = Long.MAX_VALUE;

        for (int dy = -12; dy <= 12; dy += 2) {
            for (int dx = -12; dx <= 12; dx += 2) {
                long sad = 0;
                for (int y = startY; y < endY; y += step) {
                    int ty = Math.max(0, Math.min(h - 1, y + dy));
                    for (int x = startX; x < endX; x += step) {
                        int tx = Math.max(0, Math.min(w - 1, x + dx));
                        int p0 = ref[y * w + x];
                        int p1 = target[ty * w + tx];
                        int l0 = (((p0 >>> 16) & 0xFF) * 77 + ((p0 >>> 8) & 0xFF) * 150 + (p0 & 0xFF) * 29) >> 8;
                        int l1 = (((p1 >>> 16) & 0xFF) * 77 + ((p1 >>> 8) & 0xFF) * 150 + (p1 & 0xFF) * 29) >> 8;
                        sad += Math.abs(l0 - l1);
                    }
                }
                if (sad < bestSad) {
                    bestSad = sad;
                    bestDx = dx;
                    bestDy = dy;
                }
            }
        }
        return new int[]{bestDx, bestDy};
    }

    /**
     * Edge-preserving bilateral chroma & shadow noise reduction.
     * Smooths chroma blotches in dark areas while keeping luma edges crisp.
     */
    private static Bitmap applySmartShadowDenoise(Bitmap src) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w < 5 || h < 5) return src;

        int[] px = new int[w * h];
        int[] out = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        System.arraycopy(px, 0, out, 0, px.length);

        for (int y = 1; y < h - 1; y++) {
            int row = y * w;
            for (int x = 1; x < w - 1; x++) {
                int idx = row + x;
                int c = px[idx];
                int r0 = (c >>> 16) & 0xFF;
                int g0 = (c >>> 8) & 0xFF;
                int b0 = c & 0xFF;
                int luma0 = (r0 * 77 + g0 * 150 + b0 * 29) >> 8;

                // Apply stronger denoising in shadows (luma < 95), minimal in bright areas
                if (luma0 > 110) continue;

                float sumW = 1f;
                float sumR = r0;
                float sumG = g0;
                float sumB = b0;

                int[] neighbors = {
                        px[idx - w - 1], px[idx - w], px[idx - w + 1],
                        px[idx - 1],                  px[idx + 1],
                        px[idx + w - 1], px[idx + w], px[idx + w + 1]
                };

                for (int np : neighbors) {
                    int nr = (np >>> 16) & 0xFF;
                    int ng = (np >>> 8) & 0xFF;
                    int nb = np & 0xFF;
                    int nLuma = (nr * 77 + ng * 150 + nb * 29) >> 8;
                    int diff = Math.abs(nLuma - luma0);
                    if (diff < 24) {
                        float wgt = (24 - diff) / 24f;
                        sumW += wgt;
                        sumR += nr * wgt;
                        sumG += ng * wgt;
                        sumB += nb * wgt;
                    }
                }

                out[idx] = 0xFF000000
                        | (clampByte(sumR / sumW) << 16)
                        | (clampByte(sumG / sumW) << 8)
                        | clampByte(sumB / sumW);
            }
        }

        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        bmp.setPixels(out, 0, w, 0, 0, w, h);
        return bmp;
    }

    private static float liftNightTone(float x) {
        // Soft shadow boost + highlight protection
        float c = Math.max(0f, Math.min(1f, x));
        return (float) (c + 0.16 * Math.pow(1.0 - c, 2.2) * Math.sqrt(c));
    }

    private static int clampByte(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
    }
}
