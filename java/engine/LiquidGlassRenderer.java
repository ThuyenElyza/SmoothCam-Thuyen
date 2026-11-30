package com.smoothcam.liquidglass.engine;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.view.Surface;

import com.smoothcam.liquidglass.model.CameraMode;
import com.smoothcam.liquidglass.model.CameraSessionState;
import com.smoothcam.liquidglass.model.LutProfile;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.opengles.GL10;

/**
 * OpenGL ES 3.0 hardware-accelerated camera pipeline:
 * - Real-time 3D LUT (GL_TEXTURE_3D) color grading
 * - Gyro EIS + Horizon Lock + XY micro-tremor compensation
 * - Cinematic/Portrait aperture bokeh
 * - Live downsampled FBO backdrop capture for iOS 26 LiquidGlassView overlays
 * - Dual EGLSurface output for 4K ProVideoRecorder & 3.0s LivePhotoEngine
 */
public class LiquidGlassRenderer implements GLSurfaceView.Renderer {
    public interface SurfaceReadyListener {
        void onCameraSurfaceReady(Surface surface);
        void onHistogramSampled(int[] bins32);
        void onBackdropFrameReady(Bitmap downsampledBackdrop);
    }

    private static final int BACKDROP_W = 144;
    private static final int BACKDROP_H = 256;

    private static final float[] QUAD_COORDS = {
            -1f, -1f, 0f, 0f,
             1f, -1f, 1f, 0f,
            -1f,  1f, 0f, 1f,
             1f,  1f, 1f, 1f
    };

    private static final String VERTEX_SHADER =
            "#version 300 es\n" +
            "layout(location = 0) in vec2 aPos;\n" +
            "layout(location = 1) in vec2 aTex;\n" +
            "uniform mat4 uTransformMatrix;\n" +
            "uniform mat4 uHorizonMatrix;\n" +
            "out vec2 vTexCoord;\n" +
            "void main() {\n" +
            "  gl_Position = uHorizonMatrix * vec4(aPos, 0.0, 1.0);\n" +
            "  vTexCoord = (uTransformMatrix * vec4(aTex, 0.0, 1.0)).xy;\n" +
            "}\n";

    private static final String FRAGMENT_SHADER =
            "#version 300 es\n" +
            "#extension GL_OES_EGL_image_external_essl3 : require\n" +
            "precision mediump float;\n" +
            "precision mediump sampler3D;\n" +
            "in vec2 vTexCoord;\n" +
            "uniform samplerExternalOES uCameraTex;\n" +
            "uniform sampler3D uLutTex;\n" +
            "uniform float uLutIntensity;\n" +
            "uniform float uBokehStrength;\n" +
            "uniform vec2 uFocusPoint;\n" +
            "uniform float uTransitionBlur;\n" +
            "out vec4 fragColor;\n" +
            "void main() {\n" +
            "  vec4 base = texture(uCameraTex, vTexCoord);\n" +
            "  float dist = distance(vTexCoord, uFocusPoint);\n" +
            "  float blurRadius = max(uTransitionBlur, smoothstep(0.18, 0.65, dist) * uBokehStrength);\n" +
            "  vec3 accum = base.rgb;\n" +
            "  if (blurRadius > 0.001) {\n" +
            "    vec2 off = vec2(blurRadius * 0.008);\n" +
            "    accum = (base.rgb * 2.0\n" +
            "      + texture(uCameraTex, vTexCoord + vec2(off.x, 0.0)).rgb\n" +
            "      + texture(uCameraTex, vTexCoord - vec2(off.x, 0.0)).rgb\n" +
            "      + texture(uCameraTex, vTexCoord + vec2(0.0, off.y)).rgb\n" +
            "      + texture(uCameraTex, vTexCoord - vec2(0.0, off.y)).rgb) / 6.0;\n" +
            "  }\n" +
            "  vec3 graded = texture(uLutTex, clamp(accum, 0.0, 1.0)).rgb;\n" +
            "  vec3 finalRgb = mix(accum, graded, uLutIntensity);\n" +
            "  fragColor = vec4(finalRgb, 1.0);\n" +
            "}\n";

    private final SurfaceReadyListener listener;
    private final FloatBuffer vertexBuffer;
    private final float[] texMatrix = new float[16];
    private final float[] horizonMatrix = new float[16];

    private int programId;
    private int oesTexId;
    private int lutTex3dId;
    private SurfaceTexture cameraSurfaceTexture;
    private volatile boolean frameAvailable = false;

    private int viewWidth = 1080;
    private int viewHeight = 1920;

    // Downsampled FBO for LiquidGlassView real-time backdrop blur & refraction
    private int backdropFbo = 0;
    private int backdropTex = 0;
    private ByteBuffer backdropPixelBuf;
    private Bitmap backdropBitmap;

    // Dynamic EGL encoder surfaces (ProVideoRecorder & LivePhotoEngine)
    private final Object surfaceLock = new Object();
    private Surface pendingVideoSurface = null;
    private int pendingVideoW = 0;
    private int pendingVideoH = 0;
    private boolean videoSurfaceDirty = false;
    private EGLSurface videoEglSurface = EGL14.EGL_NO_SURFACE;
    private int videoW = 0;
    private int videoH = 0;

    private Surface pendingLiveSurface = null;
    private int pendingLiveW = 0;
    private int pendingLiveH = 0;
    private boolean liveSurfaceDirty = false;
    private EGLSurface liveEglSurface = EGL14.EGL_NO_SURFACE;
    private int liveW = 0;
    private int liveH = 0;

    // Uniforms & render state
    private float horizonAngleDeg = 0f;
    private float eisCropScale = 1.0f;
    private float panOffsetX = 0f;
    private float panOffsetY = 0f;
    private float bokehStrength = 0f;
    private float focusX = 0.5f;
    private float focusY = 0.5f;
    private float transitionBlur = 0f;

    private LutProfile activeLutProfile = LutProfile.NATURAL;
    private String customLutPath = "";
    private float lutIntensity = 0.90f;
    private volatile boolean lutDirty = true;

    private int frameCounter = 0;

    public LiquidGlassRenderer(SurfaceReadyListener listener) {
        this.listener = listener;
        Matrix.setIdentityM(texMatrix, 0);
        Matrix.setIdentityM(horizonMatrix, 0);
        vertexBuffer = ByteBuffer.allocateDirect(QUAD_COORDS.length * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        vertexBuffer.put(QUAD_COORDS).position(0);
        backdropPixelBuf = ByteBuffer.allocateDirect(BACKDROP_W * BACKDROP_H * 4).order(ByteOrder.nativeOrder());
        backdropBitmap = Bitmap.createBitmap(BACKDROP_W, BACKDROP_H, Bitmap.Config.ARGB_8888);
    }

    public void updateRenderParams(CameraSessionState state, float horizonCompDeg, float cropScale,
                                   float panX, float panY) {
        this.horizonAngleDeg = horizonCompDeg;
        this.eisCropScale = cropScale;
        this.panOffsetX = panX;
        this.panOffsetY = panY;

        if (state.activeMode == CameraMode.CINEMATIC || state.activeMode == CameraMode.PORTRAIT) {
            float normalizedAperture = (16.0f - state.virtualAperture) / (16.0f - 1.4f);
            this.bokehStrength = Math.max(0f, Math.min(1f, normalizedAperture)) * (state.aiEngineEnabled ? 1.0f : 0.6f);
        } else {
            this.bokehStrength = 0f;
        }

        boolean lutChanged = state.lutProfile != activeLutProfile
                || (state.customLutPath != null && !state.customLutPath.equals(customLutPath));
        this.activeLutProfile = state.lutProfile;
        this.customLutPath = state.customLutPath != null ? state.customLutPath : "";
        this.lutIntensity = state.lutIntensity;
        if (lutChanged) {
            this.lutDirty = true;
        }
    }

    public void setVideoRecorderSurface(Surface surface, int width, int height) {
        synchronized (surfaceLock) {
            this.pendingVideoSurface = surface;
            this.pendingVideoW = width;
            this.pendingVideoH = height;
            this.videoSurfaceDirty = true;
        }
    }

    public void setLivePhotoSurface(Surface surface, int width, int height) {
        synchronized (surfaceLock) {
            this.pendingLiveSurface = surface;
            this.pendingLiveW = width;
            this.pendingLiveH = height;
            this.liveSurfaceDirty = true;
        }
    }

    public void setFocusPoint(float x, float y) {
        this.focusX = x;
        this.focusY = y;
    }

    public void triggerOpticalModeTransition() {
        this.transitionBlur = 1.0f;
    }

    @Override
    public void onSurfaceCreated(GL10 gl, javax.microedition.khronos.egl.EGLConfig config) {
        int[] textures = new int[2];
        GLES30.glGenTextures(2, textures, 0);
        oesTexId = textures[0];
        lutTex3dId = textures[1];

        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);

        programId = compileProgram(VERTEX_SHADER, FRAGMENT_SHADER);
        initBackdropFbo();
        lutDirty = true;

        cameraSurfaceTexture = new SurfaceTexture(oesTexId);
        cameraSurfaceTexture.setDefaultBufferSize(1920, 1080);
        cameraSurfaceTexture.setOnFrameAvailableListener(st -> frameAvailable = true);
        listener.onCameraSurfaceReady(new Surface(cameraSurfaceTexture));
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        this.viewWidth = Math.max(1, width);
        this.viewHeight = Math.max(1, height);
        GLES30.glViewport(0, 0, viewWidth, viewHeight);
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        if (frameAvailable && cameraSurfaceTexture != null) {
            cameraSurfaceTexture.updateTexImage();
            cameraSurfaceTexture.getTransformMatrix(texMatrix);
            frameAvailable = false;
        }

        if (lutDirty) {
            LutEngine.LutData data = LutEngine.buildProfileLut(activeLutProfile, customLutPath);
            LutEngine.uploadToGlTexture3D(lutTex3dId, data);
            lutDirty = false;
        }

        if (transitionBlur > 0.01f) {
            transitionBlur *= 0.82f;
        } else {
            transitionBlur = 0f;
        }

        Matrix.setIdentityM(horizonMatrix, 0);
        Matrix.translateM(horizonMatrix, 0, panOffsetX, panOffsetY, 0f);
        Matrix.scaleM(horizonMatrix, 0, eisCropScale, eisCropScale, 1f);
        Matrix.rotateM(horizonMatrix, 0, horizonAngleDeg, 0f, 0f, 1f);

        // 1. Render to screen (GLSurfaceView default framebuffer)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glViewport(0, 0, viewWidth, viewHeight);
        drawSceneQuad();

        frameCounter++;

        // 2. Render downsampled backdrop for iOS 26 LiquidGlassView real-time refraction & blur (~25fps)
        if (frameCounter % 2 == 0 && backdropFbo != 0) {
            renderAndReadBackdrop();
        }

        // 3. Sample luminance histogram every 6 frames
        if (frameCounter % 6 == 0) {
            sampleLuminanceHistogram();
        }

        // 4. Render to ProVideoRecorder & LivePhotoEngine EGLSurfaces
        renderEncoderSurfaces();
    }

    private void drawSceneQuad() {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
        GLES30.glUseProgram(programId);

        vertexBuffer.position(0);
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer);

        vertexBuffer.position(2);
        GLES30.glEnableVertexAttribArray(1);
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer);

        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(programId, "uTransformMatrix"), 1, false, texMatrix, 0);
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(programId, "uHorizonMatrix"), 1, false, horizonMatrix, 0);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(programId, "uBokehStrength"), bokehStrength);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(programId, "uFocusPoint"), focusX, focusY);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(programId, "uTransitionBlur"), transitionBlur);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(programId, "uLutIntensity"), lutIntensity);

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(programId, "uCameraTex"), 0);

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex3dId);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(programId, "uLutTex"), 1);

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    private void initBackdropFbo() {
        int[] fbos = new int[1];
        int[] texs = new int[1];
        GLES30.glGenFramebuffers(1, fbos, 0);
        GLES30.glGenTextures(1, texs, 0);
        backdropFbo = fbos[0];
        backdropTex = texs[0];

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, backdropTex);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, BACKDROP_W, BACKDROP_H,
                0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, backdropFbo);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D, backdropTex, 0);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
    }

    private void renderAndReadBackdrop() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, backdropFbo);
        GLES30.glViewport(0, 0, BACKDROP_W, BACKDROP_H);

        // Flip Y for Android Bitmap coordinate system
        float[] flippedHorizon = new float[16];
        System.arraycopy(horizonMatrix, 0, flippedHorizon, 0, 16);
        Matrix.scaleM(flippedHorizon, 0, 1f, -1f, 1f);

        GLES30.glUseProgram(programId);
        vertexBuffer.position(0);
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer);
        vertexBuffer.position(2);
        GLES30.glEnableVertexAttribArray(1);
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer);

        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(programId, "uTransformMatrix"), 1, false, texMatrix, 0);
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(programId, "uHorizonMatrix"), 1, false, flippedHorizon, 0);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(programId, "uBokehStrength"), bokehStrength);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(programId, "uFocusPoint"), focusX, focusY);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(programId, "uTransitionBlur"), transitionBlur);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(programId, "uLutIntensity"), lutIntensity);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);

        backdropPixelBuf.position(0);
        GLES30.glReadPixels(0, 0, BACKDROP_W, BACKDROP_H, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, backdropPixelBuf);
        backdropPixelBuf.position(0);
        backdropBitmap.copyPixelsFromBuffer(backdropPixelBuf);

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        listener.onBackdropFrameReady(backdropBitmap);
    }

    private void renderEncoderSurfaces() {
        EGLDisplay display = EGL14.eglGetCurrentDisplay();
        EGLContext context = EGL14.eglGetCurrentContext();
        EGLSurface drawSurf = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW);
        EGLSurface readSurf = EGL14.eglGetCurrentSurface(EGL14.EGL_READ);
        if (display == EGL14.EGL_NO_DISPLAY || context == EGL14.EGL_NO_CONTEXT) return;

        synchronized (surfaceLock) {
            if (videoSurfaceDirty) {
                if (videoEglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(display, videoEglSurface);
                    videoEglSurface = EGL14.EGL_NO_SURFACE;
                }
                if (pendingVideoSurface != null) {
                    videoEglSurface = createWindowSurface(display, context, pendingVideoSurface);
                    videoW = pendingVideoW;
                    videoH = pendingVideoH;
                }
                videoSurfaceDirty = false;
            }

            if (liveSurfaceDirty) {
                if (liveEglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(display, liveEglSurface);
                    liveEglSurface = EGL14.EGL_NO_SURFACE;
                }
                if (pendingLiveSurface != null) {
                    liveEglSurface = createWindowSurface(display, context, pendingLiveSurface);
                    liveW = pendingLiveW;
                    liveH = pendingLiveH;
                }
                liveSurfaceDirty = false;
            }
        }

        if (videoEglSurface != EGL14.EGL_NO_SURFACE) {
            if (EGL14.eglMakeCurrent(display, videoEglSurface, videoEglSurface, context)) {
                GLES30.glViewport(0, 0, videoW, videoH);
                drawSceneQuad();
                EGL14.eglSwapBuffers(display, videoEglSurface);
            }
        }

        if (liveEglSurface != EGL14.EGL_NO_SURFACE) {
            if (EGL14.eglMakeCurrent(display, liveEglSurface, liveEglSurface, context)) {
                GLES30.glViewport(0, 0, liveW, liveH);
                drawSceneQuad();
                EGL14.eglSwapBuffers(display, liveEglSurface);
            }
        }

        EGL14.eglMakeCurrent(display, drawSurf, readSurf, context);
    }

    private EGLSurface createWindowSurface(EGLDisplay display, EGLContext context, Surface surface) {
        try {
            int[] cfgId = new int[1];
            EGL14.eglQueryContext(display, context, EGL14.EGL_CONFIG_ID, cfgId, 0);
            int[] cfgAttribs = {EGL14.EGL_CONFIG_ID, cfgId[0], EGL14.EGL_NONE};
            EGLConfig[] configs = new EGLConfig[1];
            int[] num = new int[1];
            if (EGL14.eglChooseConfig(display, cfgAttribs, 0, configs, 0, 1, num, 0) && num[0] > 0) {
                int[] surfAttribs = {EGL14.EGL_NONE};
                return EGL14.eglCreateWindowSurface(display, configs[0], surface, surfAttribs, 0);
            }
        } catch (Exception ignored) {
        }
        return EGL14.EGL_NO_SURFACE;
    }

    private void sampleLuminanceHistogram() {
        ByteBuffer pixelBuf = ByteBuffer.allocateDirect(64 * 4);
        GLES30.glReadPixels(viewWidth / 4, viewHeight / 4, 8, 8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixelBuf);
        int[] bins = new int[32];
        for (int i = 0; i < 64; i++) {
            int r = pixelBuf.get(i * 4) & 0xFF;
            int g = pixelBuf.get(i * 4 + 1) & 0xFF;
            int b = pixelBuf.get(i * 4 + 2) & 0xFF;
            int luma = (int) (0.299f * r + 0.587f * g + 0.114f * b);
            int bin = Math.min(31, luma >> 3);
            bins[bin]++;
        }
        listener.onHistogramSampled(bins);
    }

    private int compileProgram(String vs, String fs) {
        int vShader = compileShader(GLES30.GL_VERTEX_SHADER, vs);
        int fShader = compileShader(GLES30.GL_FRAGMENT_SHADER, fs);
        int prog = GLES30.glCreateProgram();
        GLES30.glAttachShader(prog, vShader);
        GLES30.glAttachShader(prog, fShader);
        GLES30.glLinkProgram(prog);
        return prog;
    }

    private int compileShader(int type, String src) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        return s;
    }
}
