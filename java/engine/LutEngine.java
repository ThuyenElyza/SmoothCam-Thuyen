package com.smoothcam.liquidglass.engine;

import android.graphics.Bitmap;
import android.opengl.GLES30;

import com.smoothcam.liquidglass.model.LutProfile;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Hardware-accelerated 3D LUT engine supporting built-in photographic color profiles
 * and custom Adobe .cube 3D LUTs for both OpenGL ES 3.0 live preview/video and Bitmap still capture.
 */
public class LutEngine {
    public static final int DEFAULT_LUT_SIZE = 17;

    public static class LutData {
        public final int size;
        public final float[] rgbTable; // size^3 * 3 in [0, 1]

        public LutData(int size, float[] rgbTable) {
            this.size = size;
            this.rgbTable = rgbTable;
        }
    }

    public static LutData buildProfileLut(LutProfile profile, String customCubePath) {
        if (profile == LutProfile.CUSTOM && customCubePath != null && !customCubePath.isEmpty()) {
            try {
                File file = new File(customCubePath);
                if (file.exists() && file.canRead()) {
                    try (FileInputStream fis = new FileInputStream(file)) {
                        LutData parsed = parseCubeLut(fis);
                        if (parsed != null) return parsed;
                    }
                }
            } catch (Exception ignored) {
            }
        }

        int n = DEFAULT_LUT_SIZE;
        float[] table = new float[n * n * n * 3];
        int idx = 0;
        for (int b = 0; b < n; b++) {
            float fb = b / (float) (n - 1);
            for (int g = 0; g < n; g++) {
                float fg = g / (float) (n - 1);
                for (int r = 0; r < n; r++) {
                    float fr = r / (float) (n - 1);
                    float[] graded = gradeSample(fr, fg, fb, profile);
                    table[idx++] = clamp01(graded[0]);
                    table[idx++] = clamp01(graded[1]);
                    table[idx++] = clamp01(graded[2]);
                }
            }
        }
        return new LutData(n, table);
    }

    public static LutData parseCubeLut(InputStream stream) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream))) {
            int size = 0;
            float[] table = null;
            int idx = 0;
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("TITLE")) continue;
                if (line.startsWith("LUT_3D_SIZE")) {
                    String[] parts = line.split("\\s+");
                    if (parts.length >= 2) {
                        size = Integer.parseInt(parts[1]);
                        if (size < 2 || size > 65) return null;
                        table = new float[size * size * size * 3];
                    }
                    continue;
                }
                if (line.startsWith("DOMAIN_MIN") || line.startsWith("DOMAIN_MAX") || line.startsWith("LUT_1D_SIZE")) {
                    continue;
                }
                if (table != null) {
                    String[] parts = line.split("\\s+");
                    if (parts.length >= 3 && idx + 2 < table.length) {
                        table[idx++] = clamp01(Float.parseFloat(parts[0]));
                        table[idx++] = clamp01(Float.parseFloat(parts[1]));
                        table[idx++] = clamp01(Float.parseFloat(parts[2]));
                    }
                }
            }
            if (table != null && idx == table.length) {
                return new LutData(size, table);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static void uploadToGlTexture3D(int tex3dId, LutData lut) {
        if (tex3dId == 0 || lut == null) return;
        int n = lut.size;
        ByteBuffer buf = ByteBuffer.allocateDirect(n * n * n * 3).order(ByteOrder.nativeOrder());
        for (float v : lut.rgbTable) {
            buf.put((byte) Math.round(clamp01(v) * 255f));
        }
        buf.position(0);

        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, tex3dId);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1);
        GLES30.glTexImage3D(
                GLES30.GL_TEXTURE_3D,
                0,
                GLES30.GL_RGB8,
                n, n, n,
                0,
                GLES30.GL_RGB,
                GLES30.GL_UNSIGNED_BYTE,
                buf
        );
    }

    public static Bitmap applyLutToBitmap(Bitmap src, LutData lut, float intensity) {
        if (src == null || lut == null || intensity <= 0.01f) return src;
        int w = src.getWidth();
        int h = src.getHeight();
        int[] pixels = new int[w * h];
        src.getPixels(pixels, 0, w, 0, 0, w, h);

        int n = lut.size;
        float scale = n - 1;
        float[] t = lut.rgbTable;
        float mix = clamp01(intensity);

        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i];
            int a = (p >>> 24) & 0xFF;
            float r = ((p >>> 16) & 0xFF) / 255f;
            float g = ((p >>> 8) & 0xFF) / 255f;
            float b = (p & 0xFF) / 255f;

            float fx = r * scale;
            float fy = g * scale;
            float fz = b * scale;

            int x0 = Math.min(n - 2, Math.max(0, (int) fx));
            int y0 = Math.min(n - 2, Math.max(0, (int) fy));
            int z0 = Math.min(n - 2, Math.max(0, (int) fz));

            float dx = fx - x0;
            float dy = fy - y0;
            float dz = fz - z0;

            int i000 = ((z0 * n + y0) * n + x0) * 3;
            int i100 = i000 + 3;
            int i010 = i000 + n * 3;
            int i110 = i010 + 3;
            int i001 = i000 + n * n * 3;
            int i101 = i001 + 3;
            int i011 = i001 + n * 3;
            int i111 = i011 + 3;

            float nr = trilinear(t, i000, i100, i010, i110, i001, i101, i011, i111, 0, dx, dy, dz);
            float ng = trilinear(t, i000, i100, i010, i110, i001, i101, i011, i111, 1, dx, dy, dz);
            float nb = trilinear(t, i000, i100, i010, i110, i001, i101, i011, i111, 2, dx, dy, dz);

            float outR = r + (nr - r) * mix;
            float outG = g + (ng - g) * mix;
            float outB = b + (nb - b) * mix;

            pixels[i] = (a << 24)
                    | (Math.round(clamp01(outR) * 255f) << 16)
                    | (Math.round(clamp01(outG) * 255f) << 8)
                    | Math.round(clamp01(outB) * 255f);
        }

        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(pixels, 0, w, 0, 0, w, h);
        return out;
    }

    private static float trilinear(float[] t, int i000, int i100, int i010, int i110,
                                   int i001, int i101, int i011, int i111, int c,
                                   float dx, float dy, float dz) {
        float c00 = t[i000 + c] * (1f - dx) + t[i100 + c] * dx;
        float c10 = t[i010 + c] * (1f - dx) + t[i110 + c] * dx;
        float c01 = t[i001 + c] * (1f - dx) + t[i101 + c] * dx;
        float c11 = t[i011 + c] * (1f - dx) + t[i111 + c] * dx;
        float c0 = c00 * (1f - dy) + c10 * dy;
        float c1 = c01 * (1f - dy) + c11 * dy;
        return c0 * (1f - dz) + c1 * dz;
    }

    private static float[] gradeSample(float r, float g, float b, LutProfile profile) {
        float luma = 0.2126f * r + 0.7152f * g + 0.0722f * b;
        switch (profile) {
            case RICH_CONTRAST: {
                float cr = sCurve(r, 0.14f);
                float cg = sCurve(g, 0.14f);
                float cb = sCurve(b, 0.14f);
                return new float[]{cr * 1.01f, cg, cb * 0.99f};
            }
            case VIBRANT: {
                float sat = 1.22f;
                float vr = luma + (r - luma) * sat;
                float vg = luma + (g - luma) * sat;
                float vb = luma + (b - luma) * sat;
                return new float[]{sCurve(vr, 0.08f), sCurve(vg, 0.08f), sCurve(vb, 0.08f)};
            }
            case WARM_AMBER: {
                float wr = sCurve(r * 1.07f + 0.02f, 0.09f);
                float wg = sCurve(g * 1.01f + 0.01f, 0.09f);
                float wb = sCurve(b * 0.88f, 0.09f);
                return new float[]{wr, wg, wb};
            }
            case COOL_MIST: {
                float cr = sCurve(r * 0.91f, 0.06f);
                float cg = sCurve(g * 1.01f + 0.01f, 0.06f);
                float cb = sCurve(b * 1.10f + 0.025f, 0.06f);
                return new float[]{cr, cg, cb};
            }
            case PORTRA_400: {
                float lift = 0.03f;
                float pr = lift + r * 0.97f * 1.05f;
                float pg = lift + g * 0.97f * 1.01f;
                float pb = lift * 0.8f + b * 0.93f;
                float sat = 0.92f;
                float pLuma = 0.299f * pr + 0.587f * pg + 0.114f * pb;
                return new float[]{
                        sCurve(pLuma + (pr - pLuma) * sat, 0.07f),
                        sCurve(pLuma + (pg - pLuma) * sat, 0.07f),
                        sCurve(pLuma + (pb - pLuma) * sat, 0.07f)
                };
            }
            case CINESTILL_800T: {
                float shadowCool = (1f - luma) * 0.06f;
                float highWarm = Math.max(0f, luma - 0.55f) * 0.14f;
                float cr = sCurve(r + highWarm - shadowCool * 0.5f, 0.16f);
                float cg = sCurve(g + shadowCool * 0.15f, 0.16f);
                float cb = sCurve(b + shadowCool * 1.15f - highWarm * 0.4f, 0.16f);
                return new float[]{cr, cg, cb};
            }
            case LEICA_MONO: {
                float bw = sCurve(0.24f * r + 0.62f * g + 0.14f * b, 0.18f);
                return new float[]{bw, bw * 0.995f, bw * 0.985f};
            }
            case NATURAL:
            default: {
                // Subtle natural filmic roll-off without harsh saturation
                return new float[]{sCurve(r, 0.04f), sCurve(g, 0.04f), sCurve(b, 0.04f)};
            }
        }
    }

    private static float sCurve(float x, float strength) {
        float c = clamp01(x);
        float s = c * c * (3f - 2f * c);
        return c + (s - c) * strength;
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
