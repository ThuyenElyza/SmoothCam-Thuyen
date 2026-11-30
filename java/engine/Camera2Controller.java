package com.smoothcam.liquidglass.engine;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.Face;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.RggbChannelVector;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Range;
import android.util.Size;
import android.view.Surface;

import androidx.annotation.NonNull;

import com.smoothcam.liquidglass.model.CameraMode;
import com.smoothcam.liquidglass.model.CameraSessionState;
import com.smoothcam.liquidglass.model.HardwareProfile;
import com.smoothcam.liquidglass.model.StabilizationMode;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Flagship Camera2 controller with:
 * - Hardware OIS + EIS / Cinematic stabilization
 * - Smooth optical/digital zoom transitions and continuous AF tracking
 * - Multi-frame Night Mode burst stacking
 * - Natural 3-Shot HDR exposure fusion & halo-free sharpness
 * - High-bitrate 4K (24/30/60fps) ProVideoRecorder + Slo-Mo 120/240fps + Time-Lapse
 */
public class Camera2Controller {
    public interface CameraCallbacks {
        void onCameraOpened(String cameraId, Size previewSize);
        void onFacesDetected(Rect[] normalizedFaces);
        void onLowLightChanged(boolean lowLight);
        void onNightBurstProgress(int captured, int total);
        void onPhotoCaptured(Bitmap bitmap, int iso, long exposureNs, float aperture);
        void onVideoSaved(File outputFile, CameraMode mode);
        void onError(String message);
    }

    private enum PendingCaptureKind {
        NONE, SINGLE, HDR_3SHOT, NIGHT_5SHOT
    }

    private final Context context;
    private final CameraManager cameraManager;
    private final HardwareProfile hardwareProfile;
    private final CameraCallbacks callbacks;
    private final ExecutorService imageProcessExecutor = Executors.newSingleThreadExecutor();

    private HandlerThread bgThread;
    private Handler bgHandler;

    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private CaptureRequest.Builder previewRequestBuilder;
    private ImageReader jpegImageReader;
    private MediaRecorder mediaRecorder;

    private Surface previewSurface;
    private String activeCameraId = "0";
    private CameraCharacteristics activeCharacteristics;
    private Rect activeSensorArray = new Rect(0, 0, 4000, 3000);
    private int sensorOrientation = 90;
    private boolean isRecording = false;
    private File pendingVideoFile;

    private CameraSessionState currentState = new CameraSessionState();
    private boolean lastLowLightState = false;

    // Multi-frame burst accumulator
    private final List<Bitmap> burstBuffer = new ArrayList<>();
    private PendingCaptureKind pendingCaptureKind = PendingCaptureKind.NONE;
    private int expectedBurstCount = 0;

    public Camera2Controller(Context context, HardwareProfile profile, CameraCallbacks callbacks) {
        this.context = context.getApplicationContext();
        this.cameraManager = (CameraManager) this.context.getSystemService(Context.CAMERA_SERVICE);
        this.hardwareProfile = profile;
        this.callbacks = callbacks;
    }

    public void startBackgroundThread() {
        if (bgThread == null) {
            bgThread = new HandlerThread("SmoothCam2Thread");
            bgThread.start();
            bgHandler = new Handler(bgThread.getLooper());
        }
    }

    public void stopBackgroundThread() {
        if (bgThread != null) {
            bgThread.quitSafely();
            try {
                bgThread.join();
            } catch (InterruptedException ignored) {
            }
            bgThread = null;
            bgHandler = null;
        }
    }

    public void setPreviewSurface(Surface surface) {
        this.previewSurface = surface;
    }

    public void updateState(CameraSessionState state) {
        this.currentState = state;
        applyRealtimeParameters();
    }

    @SuppressLint("MissingPermission")
    public void openCamera(String cameraId) {
        closeCamera();
        this.activeCameraId = cameraId;
        try {
            activeCharacteristics = cameraManager.getCameraCharacteristics(cameraId);
            Rect array = activeCharacteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            if (array != null) activeSensorArray = array;
            Integer orient = activeCharacteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            if (orient != null) sensorOrientation = orient;

            jpegImageReader = ImageReader.newInstance(4000, 3000, ImageFormat.JPEG, 6);
            jpegImageReader.setOnImageAvailableListener(reader -> {
                try (Image image = reader.acquireNextImage()) {
                    if (image == null) return;
                    ByteBuffer buffer = image.getPlanes()[0].getBuffer();
                    byte[] bytes = new byte[buffer.remaining()];
                    buffer.get(bytes);
                    Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (bmp != null) {
                        handleDecodedCaptureFrame(rotateIfNeeded(bmp));
                    }
                }
            }, bgHandler);

            cameraManager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(@NonNull CameraDevice camera) {
                    cameraDevice = camera;
                    createCaptureSession();
                    callbacks.onCameraOpened(cameraId, new Size(1920, 1080));
                }

                @Override
                public void onDisconnected(@NonNull CameraDevice camera) {
                    camera.close();
                    cameraDevice = null;
                }

                @Override
                public void onError(@NonNull CameraDevice camera, int error) {
                    camera.close();
                    cameraDevice = null;
                    callbacks.onError("Camera2 error code: " + error);
                }
            }, bgHandler);
        } catch (CameraAccessException e) {
            callbacks.onError(e.getMessage());
        }
    }

    private Bitmap rotateIfNeeded(Bitmap bmp) {
        int rot = currentState.usingFrontCamera ? 270 : 90;
        if (sensorOrientation == 0) return bmp;
        Matrix m = new Matrix();
        m.postRotate(rot);
        if (currentState.usingFrontCamera) {
            m.postScale(-1f, 1f);
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
    }

    private void handleDecodedCaptureFrame(Bitmap frame) {
        synchronized (burstBuffer) {
            if (pendingCaptureKind == PendingCaptureKind.SINGLE || pendingCaptureKind == PendingCaptureKind.NONE) {
                pendingCaptureKind = PendingCaptureKind.NONE;
                imageProcessExecutor.execute(() -> {
                    Bitmap processed = NaturalImageProcessor.processNatural(frame, currentState.naturalSharpness);
                    LutEngine.LutData lut = LutEngine.buildProfileLut(currentState.lutProfile, currentState.customLutPath);
                    Bitmap graded = LutEngine.applyLutToBitmap(processed, lut, currentState.lutIntensity);
                    callbacks.onPhotoCaptured(graded, currentState.manualIso,
                            currentState.manualShutterNs, currentState.virtualAperture);
                });
                return;
            }

            burstBuffer.add(frame);
            int count = burstBuffer.size();
            if (pendingCaptureKind == PendingCaptureKind.NIGHT_5SHOT) {
                callbacks.onNightBurstProgress(count, expectedBurstCount);
            }

            if (count >= expectedBurstCount) {
                PendingCaptureKind kind = pendingCaptureKind;
                List<Bitmap> frames = new ArrayList<>(burstBuffer);
                burstBuffer.clear();
                pendingCaptureKind = PendingCaptureKind.NONE;

                imageProcessExecutor.execute(() -> {
                    Bitmap result = (kind == PendingCaptureKind.NIGHT_5SHOT)
                            ? NightModeProcessor.processNightStack(frames, currentState.naturalSharpness)
                            : NaturalImageProcessor.fuseHdrFrames(frames, currentState.naturalSharpness);
                    LutEngine.LutData lut = LutEngine.buildProfileLut(currentState.lutProfile, currentState.customLutPath);
                    Bitmap graded = LutEngine.applyLutToBitmap(result, lut, currentState.lutIntensity);
                    callbacks.onPhotoCaptured(graded, currentState.manualIso,
                            currentState.manualShutterNs, currentState.virtualAperture);
                });
            }
        }
    }

    public void switchLensForZoom(float targetZoom) {
        String targetId = hardwareProfile.mainBackCameraId;
        if (currentState.usingFrontCamera) {
            targetId = hardwareProfile.frontCameraId;
        } else if (targetZoom < 0.85f && hardwareProfile.supportsUltrawide06x && !hardwareProfile.ultrawideCameraId.isEmpty()) {
            targetId = hardwareProfile.ultrawideCameraId;
        } else if (targetZoom >= 2.0f && hardwareProfile.supportsTele2x && !hardwareProfile.teleCameraId.isEmpty()) {
            targetId = hardwareProfile.teleCameraId;
        }

        if (!targetId.equals(activeCameraId)) {
            currentState.zoomRatio = targetZoom;
            openCamera(targetId);
        } else {
            currentState.zoomRatio = targetZoom;
            applyRealtimeParameters();
        }
    }

    private void createCaptureSession() {
        if (cameraDevice == null || previewSurface == null) return;
        try {
            int template = currentState.activeMode.isDefaultVideoPipeline()
                    ? CameraDevice.TEMPLATE_RECORD
                    : CameraDevice.TEMPLATE_PREVIEW;
            previewRequestBuilder = cameraDevice.createCaptureRequest(template);
            previewRequestBuilder.addTarget(previewSurface);

            List<Surface> outputs = new ArrayList<>();
            outputs.add(previewSurface);
            if (jpegImageReader != null) {
                outputs.add(jpegImageReader.getSurface());
            }

            cameraDevice.createCaptureSession(outputs, new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(@NonNull CameraCaptureSession session) {
                    captureSession = session;
                    applyRealtimeParameters();
                }

                @Override
                public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                    callbacks.onError("Camera2 session configure failed");
                }
            }, bgHandler);
        } catch (CameraAccessException e) {
            callbacks.onError(e.getMessage());
        }
    }

    public void applyRealtimeParameters() {
        if (captureSession == null || previewRequestBuilder == null) return;
        try {
            // 1. Hardware OIS + EIS / Preview Stabilization
            boolean enableStab = currentState.stabilizationMode != StabilizationMode.OFF;
            if (isOisSupported()) {
                previewRequestBuilder.set(
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                        enableStab
                                ? CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
                                : CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF
                );
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && enableStab) {
                previewRequestBuilder.set(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
                );
            } else if (isEisSupported()) {
                previewRequestBuilder.set(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        enableStab
                                ? CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                                : CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
                );
            }

            // 2. Natural Sharpness: avoid harsh HAL over-sharpening
            if (currentState.naturalSharpness) {
                previewRequestBuilder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF);
                previewRequestBuilder.set(CaptureRequest.NOISE_REDUCTION_MODE,
                        CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY);
            } else {
                previewRequestBuilder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST);
            }

            // 3. Face tracking
            boolean trackFaces = currentState.activeMode == CameraMode.CINEMATIC
                    || currentState.activeMode == CameraMode.PORTRAIT
                    || currentState.activeMode == CameraMode.PHOTO;
            previewRequestBuilder.set(
                    CaptureRequest.STATISTICS_FACE_DETECT_MODE,
                    trackFaces
                            ? CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE
                            : CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
            );

            // 4. Smooth Zoom Ratio (API 30+) or Crop Region fallback
            float zoom = Math.max(0.6f, currentState.zoomRatio);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                previewRequestBuilder.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom);
            } else {
                float scale = Math.max(1.0f, zoom);
                int cx = activeSensorArray.centerX();
                int cy = activeSensorArray.centerY();
                int halfW = (int) (activeSensorArray.width() / (2f * scale));
                int halfH = (int) (activeSensorArray.height() / (2f * scale));
                previewRequestBuilder.set(CaptureRequest.SCALER_CROP_REGION,
                        new Rect(cx - halfW, cy - halfH, cx + halfW, cy + halfH));
            }

            // 5. Pro Manual vs Continuous Auto Exposure & Tracking Autofocus
            if (currentState.activeMode == CameraMode.PRO) {
                previewRequestBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
                previewRequestBuilder.set(CaptureRequest.SENSOR_SENSITIVITY, currentState.manualIso);
                previewRequestBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, currentState.manualShutterNs);
                previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF);
                previewRequestBuilder.set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
                previewRequestBuilder.set(CaptureRequest.COLOR_CORRECTION_GAINS, kelvinToRggb(currentState.manualWbKelvin));
                if (currentState.manualFocusDistance > 0f) {
                    previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
                    previewRequestBuilder.set(CaptureRequest.LENS_FOCUS_DISTANCE, currentState.manualFocusDistance);
                } else {
                    previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE,
                            currentState.proTargetVideo
                                    ? CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                                    : CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                }
            } else {
                previewRequestBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                previewRequestBuilder.set(CaptureRequest.CONTROL_AE_LOCK, currentState.afAeLocked);
                previewRequestBuilder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, currentState.manualEvSteps);
                previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
                previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE,
                        currentState.activeMode.isDefaultVideoPipeline()
                                ? CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                                : CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            }

            // 6. Flash Torch
            previewRequestBuilder.set(CaptureRequest.FLASH_MODE,
                    currentState.flashEnabled ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);

            // 7. Target FPS Range (24 / 30 / 60 fps)
            int fps = currentState.activeMode == CameraMode.VIDEO || currentState.activeMode == CameraMode.CINEMATIC
                    ? currentState.videoFps : 30;
            previewRequestBuilder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                    new Range<>(Math.min(24, fps), fps));

            captureSession.setRepeatingRequest(previewRequestBuilder.build(), new CameraCaptureSession.CaptureCallback() {
                @Override
                public void onCaptureCompleted(@NonNull CameraCaptureSession session,
                                               @NonNull CaptureRequest request,
                                               @NonNull TotalCaptureResult result) {
                    Face[] faces = result.get(CaptureResult.STATISTICS_FACES);
                    if (faces != null && faces.length > 0) {
                        Rect[] rects = new Rect[faces.length];
                        for (int i = 0; i < faces.length; i++) {
                            rects[i] = faces[i].getBounds();
                        }
                        callbacks.onFacesDetected(rects);
                    } else {
                        callbacks.onFacesDetected(new Rect[0]);
                    }

                    Integer iso = result.get(CaptureResult.SENSOR_SENSITIVITY);
                    Long exp = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
                    boolean lowLight = (iso != null && iso >= 800) || (exp != null && exp >= 25_000_000L);
                    if (lowLight != lastLowLightState) {
                        lastLowLightState = lowLight;
                        callbacks.onLowLightChanged(lowLight);
                    }
                }
            }, bgHandler);
        } catch (CameraAccessException e) {
            callbacks.onError(e.getMessage());
        }
    }

    public void triggerTapFocus(float normX, float normY) {
        if (captureSession == null || previewRequestBuilder == null) return;
        try {
            int x = (int) (normX * activeSensorArray.width());
            int y = (int) (normY * activeSensorArray.height());
            int size = 160;
            Rect focusRect = new Rect(
                    Math.max(0, x - size),
                    Math.max(0, y - size),
                    Math.min(activeSensorArray.width(), x + size),
                    Math.min(activeSensorArray.height(), y + size)
            );
            MeteringRectangle[] regions = new MeteringRectangle[]{
                    new MeteringRectangle(focusRect, MeteringRectangle.METERING_WEIGHT_MAX)
            };
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, regions);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, regions);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
            captureSession.capture(previewRequestBuilder.build(), null, bgHandler);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
            applyRealtimeParameters();
        } catch (CameraAccessException ignored) {
        }
    }

    public void capturePhotoSmart() {
        if (cameraDevice == null || captureSession == null || jpegImageReader == null) return;
        boolean useNight = currentState.activeMode == CameraMode.NIGHT
                || (currentState.activeMode == CameraMode.PHOTO
                    && currentState.nightPolicy != CameraSessionState.NightPolicy.OFF
                    && (currentState.nightPolicy == CameraSessionState.NightPolicy.ON || currentState.lowLightDetected));

        if (useNight) {
            captureNightBurst(5);
        } else if (currentState.hdr3ShotAuto && currentState.activeMode == CameraMode.PHOTO) {
            captureHdrBurst();
        } else {
            captureSingleStill();
        }
    }

    private void captureSingleStill() {
        try {
            synchronized (burstBuffer) {
                burstBuffer.clear();
                pendingCaptureKind = PendingCaptureKind.SINGLE;
                expectedBurstCount = 1;
            }
            CaptureRequest.Builder still = createConfiguredStillBuilder(0);
            captureSession.capture(still.build(), null, bgHandler);
        } catch (CameraAccessException e) {
            callbacks.onError(e.getMessage());
        }
    }

    private void captureHdrBurst() {
        try {
            synchronized (burstBuffer) {
                burstBuffer.clear();
                pendingCaptureKind = PendingCaptureKind.HDR_3SHOT;
                expectedBurstCount = 3;
            }
            int[] evBrackets = {-3, 0, 3};
            List<CaptureRequest> burst = new ArrayList<>();
            for (int ev : evBrackets) {
                burst.add(createConfiguredStillBuilder(ev).build());
            }
            captureSession.captureBurst(burst, null, bgHandler);
        } catch (CameraAccessException e) {
            callbacks.onError(e.getMessage());
        }
    }

    private void captureNightBurst(int frameCount) {
        try {
            synchronized (burstBuffer) {
                burstBuffer.clear();
                pendingCaptureKind = PendingCaptureKind.NIGHT_5SHOT;
                expectedBurstCount = frameCount;
            }
            List<CaptureRequest> burst = new ArrayList<>();
            // Frame 0: -1 EV highlight anchor; Frames 1..N-1: +1 EV bright shadow frames
            burst.add(createConfiguredStillBuilder(-2).build());
            for (int i = 1; i < frameCount; i++) {
                burst.add(createConfiguredStillBuilder(2).build());
            }
            captureSession.captureBurst(burst, null, bgHandler);
        } catch (CameraAccessException e) {
            callbacks.onError(e.getMessage());
        }
    }

    private CaptureRequest.Builder createConfiguredStillBuilder(int evCompensation) throws CameraAccessException {
        CaptureRequest.Builder b = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
        b.addTarget(jpegImageReader.getSurface());
        b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, evCompensation);
        if (isOisSupported()) {
            b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON);
        }
        if (currentState.naturalSharpness) {
            b.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF);
            b.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY);
        }
        if (currentState.flashEnabled) {
            b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_SINGLE);
        }
        return b;
    }

    /**
     * Used for Slo-Mo (120/240fps) and Time-Lapse (MediaRecorder direct pipeline).
     * Standard 4K/1080p Pro Video uses ProVideoRecorder via GPU EGLSurface.
     */
    public void startVideoRecording(File outputFile) {
        if (cameraDevice == null || isRecording) return;
        this.pendingVideoFile = outputFile;
        try {
            setupMediaRecorder(outputFile);
            Surface recorderSurface = mediaRecorder.getSurface();
            List<Surface> surfaces = Arrays.asList(previewSurface, recorderSurface);

            if (currentState.activeMode == CameraMode.SLOMO && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                cameraDevice.createConstrainedHighSpeedCaptureSession(surfaces, new CameraCaptureSession.StateCallback() {
                    @Override
                    public void onConfigured(@NonNull CameraCaptureSession session) {
                        captureSession = session;
                        try {
                            CaptureRequest.Builder hsBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                            hsBuilder.addTarget(previewSurface);
                            hsBuilder.addTarget(recorderSurface);
                            int targetFps = currentState.sloMoFps == 240 ? 240 : 120;
                            hsBuilder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(targetFps, targetFps));
                            CameraConstrainedHighSpeedCaptureSession hsSession = (CameraConstrainedHighSpeedCaptureSession) session;
                            hsSession.setRepeatingBurst(hsSession.createHighSpeedRequestList(hsBuilder.build()), null, bgHandler);
                            mediaRecorder.start();
                            isRecording = true;
                        } catch (CameraAccessException e) {
                            callbacks.onError(e.getMessage());
                        }
                    }

                    @Override
                    public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                        callbacks.onError("High-speed Slo-Mo session failed");
                    }
                }, bgHandler);
            } else {
                cameraDevice.createCaptureSession(surfaces, new CameraCaptureSession.StateCallback() {
                    @Override
                    public void onConfigured(@NonNull CameraCaptureSession session) {
                        captureSession = session;
                        try {
                            previewRequestBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                            previewRequestBuilder.addTarget(previewSurface);
                            previewRequestBuilder.addTarget(recorderSurface);
                            applyRealtimeParameters();
                            mediaRecorder.start();
                            isRecording = true;
                        } catch (CameraAccessException e) {
                            callbacks.onError(e.getMessage());
                        }
                    }

                    @Override
                    public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                        callbacks.onError("Video recording session failed");
                    }
                }, bgHandler);
            }
        } catch (IOException | CameraAccessException e) {
            callbacks.onError(e.getMessage());
        }
    }

    public void stopVideoRecording() {
        if (!isRecording) return;
        try {
            mediaRecorder.stop();
        } catch (RuntimeException ignored) {
        }
        mediaRecorder.reset();
        mediaRecorder.release();
        mediaRecorder = null;
        isRecording = false;
        if (pendingVideoFile != null) {
            callbacks.onVideoSaved(pendingVideoFile, currentState.activeMode);
        }
        createCaptureSession();
    }

    private void setupMediaRecorder(File outputFile) throws IOException {
        mediaRecorder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? new MediaRecorder(context)
                : new MediaRecorder();
        boolean isTimeLapse = currentState.activeMode == CameraMode.TIMELAPSE;
        boolean isSloMo = currentState.activeMode == CameraMode.SLOMO;

        if (!isTimeLapse && !isSloMo) {
            mediaRecorder.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
        }
        mediaRecorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        mediaRecorder.setOutputFile(outputFile.getAbsolutePath());

        int width = 1920;
        int height = 1080;
        int bitrate = 24_000_000;
        if ("4K".equals(currentState.videoResolution) && !isSloMo) {
            width = 3840;
            height = 2160;
            bitrate = currentState.videoBitrateMbps * 1_000_000;
        }

        mediaRecorder.setVideoEncodingBitRate(bitrate);
        mediaRecorder.setVideoFrameRate(isSloMo ? currentState.sloMoFps : currentState.videoFps);
        mediaRecorder.setVideoSize(width, height);
        mediaRecorder.setVideoEncoder(MediaRecorder.VideoEncoder.HEVC);

        if (!isTimeLapse && !isSloMo) {
            mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            mediaRecorder.setAudioEncodingBitRate(192_000);
            mediaRecorder.setAudioSamplingRate(48_000);
        }

        if (isTimeLapse) {
            double captureRate = Math.max(0.5, 30.0 / currentState.timeLapseSpeed);
            mediaRecorder.setCaptureRate(captureRate);
        }

        mediaRecorder.prepare();
    }

    private boolean isOisSupported() {
        if (activeCharacteristics == null) return false;
        int[] modes = activeCharacteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION);
        if (modes == null) return false;
        for (int m : modes) {
            if (m == CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON) return true;
        }
        return false;
    }

    private boolean isEisSupported() {
        if (activeCharacteristics == null) return false;
        int[] modes = activeCharacteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES);
        if (modes == null) return false;
        for (int m : modes) {
            if (m == CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON) return true;
        }
        return false;
    }

    private RggbChannelVector kelvinToRggb(int kelvin) {
        float t = Math.max(2000, Math.min(8000, kelvin)) / 1000f;
        float r = t < 5.5f ? 1.5f + (5.5f - t) * 0.28f : 1.5f - (t - 5.5f) * 0.14f;
        float b = t > 5.5f ? 1.4f + (t - 5.5f) * 0.30f : 1.4f - (5.5f - t) * 0.22f;
        return new RggbChannelVector(Math.max(0.8f, r), 1.0f, 1.0f, Math.max(0.8f, b));
    }

    public boolean isRecording() {
        return isRecording;
    }

    public void closeCamera() {
        if (captureSession != null) {
            captureSession.close();
            captureSession = null;
        }
        if (cameraDevice != null) {
            cameraDevice.close();
            cameraDevice = null;
        }
        if (jpegImageReader != null) {
            jpegImageReader.close();
            jpegImageReader = null;
        }
    }
}
