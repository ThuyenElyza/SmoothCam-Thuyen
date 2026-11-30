package com.smoothcam.liquidglass.ui;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.liquidglass.LiquidGlassView;
import com.smoothcam.liquidglass.R;
import com.smoothcam.liquidglass.engine.Camera2Controller;
import com.smoothcam.liquidglass.engine.GyroHorizonLockEngine;
import com.smoothcam.liquidglass.engine.LibraryMediaStore;
import com.smoothcam.liquidglass.engine.LiquidGlassRenderer;
import com.smoothcam.liquidglass.model.CameraMode;
import com.smoothcam.liquidglass.model.CameraSessionState;
import com.smoothcam.liquidglass.model.HardwareProfile;
import com.smoothcam.liquidglass.model.StabilizationMode;
import com.smoothcam.liquidglass.ui.view.CircularZoomWheelView;
import com.smoothcam.liquidglass.ui.view.ViewfinderOverlayView;
import com.smoothcam.liquidglass.util.LanguageManager;
import com.smoothcam.liquidglass.util.PrefsManager;

import java.io.File;
import java.util.List;
import java.util.Locale;

public class CameraMainActivity extends AppCompatActivity {
    private PrefsManager prefs;
    private HardwareProfile hardwareProfile;
    private final CameraSessionState sessionState = new CameraSessionState();

    private GLSurfaceView glViewfinder;
    private ViewfinderOverlayView overlayView;
    private LiquidGlassRenderer glRenderer;
    private Camera2Controller camera2;
    private GyroHorizonLockEngine gyroEngine;

    private TextView txtModeBadge;
    private TextView txtZoomBadge;
    private TextView txtApertureValue;
    private TextView txtProReadout;
    private TextView txtRecTimer;
    private Button btnStabCycle;
    private Button btnFlash;
    private Button btnHdr;
    private Button btnLangToggle;
    private Button btnShutter;
    private ImageButton btnSwitchCam;
    private ImageView imgLibraryThumb;
    private CircularZoomWheelView zoomWheel;

    private LinearLayout modeSubPanel;
    private LinearLayout panelTimeLapse;
    private LinearLayout panelSloMo;
    private LinearLayout panelCinematic;
    private LinearLayout panelVideo;
    private LinearLayout panelPhoto;
    private LinearLayout panelPro;
    private LinearLayout panelFilter;
    private LinearLayout modeCarouselContainer;

    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private long recordStartMs = 0L;

    @SuppressLint("ClickableViewAccessibility")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        LanguageManager.applySavedLocale(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_camera_main);

        prefs = new PrefsManager(this);
        hardwareProfile = prefs.getHardwareProfile();
        syncStateFromPrefs();

        bindViews();
        setupGlAndCamera();
        setupModeCarousel();
        setupTopAndSideControls();
        setupModeSubControls();
        refreshLibraryThumb();
        selectMode(CameraMode.PHOTO);
    }

    private void syncStateFromPrefs() {
        sessionState.stabilizationMode = prefs.getStabilizationMode();
        sessionState.showGrid = prefs.isShowGrid();
        sessionState.showLeveler = prefs.isShowLeveler();
        sessionState.showHistogram = prefs.isShowHistogram();
        sessionState.liquidGlassWatermark = prefs.isWatermarkEnabled();
        sessionState.zoomCurve = prefs.getZoomCurve();
        sessionState.aiEngineEnabled = prefs.getEffectiveProcessingTier() == HardwareProfile.ProcessingTier.AI_FLAGSHIP;
        sessionState.videoFps = hardwareProfile.supports4k60 ? 60 : 30;
        sessionState.sloMoFps = hardwareProfile.maxHighSpeedFps >= 240 ? 240 : 120;
    }

    private void bindViews() {
        glViewfinder = findViewById(R.id.glViewfinder);
        overlayView = findViewById(R.id.viewfinderOverlay);
        txtModeBadge = findViewById(R.id.txtModeBadge);
        txtZoomBadge = findViewById(R.id.txtZoomBadge);
        txtApertureValue = findViewById(R.id.txtApertureValue);
        txtProReadout = findViewById(R.id.txtProReadout);
        txtRecTimer = findViewById(R.id.txtRecTimer);
        btnStabCycle = findViewById(R.id.btnStabCycle);
        btnFlash = findViewById(R.id.btnFlash);
        btnHdr = findViewById(R.id.btnHdr);
        btnLangToggle = findViewById(R.id.btnLangToggle);
        btnShutter = findViewById(R.id.btnShutter);
        btnSwitchCam = findViewById(R.id.btnSwitchCam);
        imgLibraryThumb = findViewById(R.id.imgLibraryThumb);
        zoomWheel = findViewById(R.id.circularZoomWheel);

        modeSubPanel = findViewById(R.id.modeSubPanel);
        panelTimeLapse = findViewById(R.id.panelTimeLapse);
        panelSloMo = findViewById(R.id.panelSloMo);
        panelCinematic = findViewById(R.id.panelCinematic);
        panelVideo = findViewById(R.id.panelVideo);
        panelPhoto = findViewById(R.id.panelPhoto);
        panelPro = findViewById(R.id.panelPro);
        panelFilter = findViewById(R.id.panelFilter);
        modeCarouselContainer = findViewById(R.id.modeCarouselContainer);

        overlayView.setAssistiveFlags(sessionState.showGrid, sessionState.showLeveler, sessionState.showHistogram);
        zoomWheel.setZoomCurve(sessionState.zoomCurve);
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupGlAndCamera() {
        camera2 = new Camera2Controller(this, hardwareProfile, new Camera2Controller.CameraCallbacks() {
            @Override
            public void onCameraOpened(String cameraId, Size previewSize) {
            }

            @Override
            public void onFacesDetected(Rect[] normalizedFaces) {
                runOnUiThread(() -> overlayView.updateFaces(normalizedFaces));
            }

            @Override
            public void onPhotoCaptured(Bitmap bitmap, int iso, long exposureNs, float aperture) {
                String meta = String.format(Locale.US, "%.1fx • ISO %d • f/%.1f",
                        sessionState.zoomRatio, iso, aperture);
                Uri saved = LibraryMediaStore.savePhoto(CameraMainActivity.this, bitmap,
                        sessionState.liquidGlassWatermark, meta);
                runOnUiThread(() -> {
                    if (saved != null) {
                        imgLibraryThumb.setImageURI(saved);
                    }
                    Toast.makeText(CameraMainActivity.this, R.string.toast_photo_saved, Toast.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onVideoSaved(File outputFile, CameraMode mode) {
                LibraryMediaStore.saveVideoFile(CameraMainActivity.this, outputFile, "SC_" + mode.name());
                runOnUiThread(() -> {
                    refreshLibraryThumb();
                    Toast.makeText(CameraMainActivity.this, R.string.toast_video_saved, Toast.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> Toast.makeText(CameraMainActivity.this, message, Toast.LENGTH_SHORT).show());
            }
        });

        glRenderer = new LiquidGlassRenderer(new LiquidGlassRenderer.SurfaceReadyListener() {
            @Override
            public void onCameraSurfaceReady(Surface surface) {
                camera2.setPreviewSurface(surface);
                camera2.openCamera(hardwareProfile.mainBackCameraId);
            }

            @Override
            public void onHistogramSampled(int[] bins32) {
                overlayView.updateHistogram(bins32);
            }
        });

        glViewfinder.setEGLContextClientVersion(3);
        glViewfinder.setRenderer(glRenderer);
        glViewfinder.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);

        glViewfinder.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                float nx = event.getX() / Math.max(1f, v.getWidth());
                float ny = event.getY() / Math.max(1f, v.getHeight());
                overlayView.showFocusRing(nx, ny);
                glRenderer.setFocusPoint(nx, ny);
                camera2.triggerTapFocus(nx, ny);
                return true;
            }
            return false;
        });

        gyroEngine = new GyroHorizonLockEngine(this);
        gyroEngine.setStabilizationMode(sessionState.stabilizationMode);
        gyroEngine.setListener((rawRollDeg, compRollDeg, pitchDeg, softEisScale) -> {
            overlayView.updateTiltAngle(rawRollDeg);
            glRenderer.updateRenderParams(sessionState, compRollDeg, softEisScale);
        });
    }

    private void setupTopAndSideControls() {
        updateStabButtonText();
        btnStabCycle.setOnClickListener(v -> {
            StabilizationMode[] modes = StabilizationMode.values();
            int nextIdx = (sessionState.stabilizationMode.ordinal() + 1) % modes.length;
            sessionState.stabilizationMode = modes[nextIdx];
            prefs.setStabilizationMode(sessionState.stabilizationMode);
            gyroEngine.setStabilizationMode(sessionState.stabilizationMode);
            camera2.updateState(sessionState);
            updateStabButtonText();
        });

        btnFlash.setOnClickListener(v -> {
            sessionState.flashEnabled = !sessionState.flashEnabled;
            btnFlash.setText(sessionState.flashEnabled ? R.string.flash_on : R.string.flash_off);
            camera2.updateState(sessionState);
        });

        btnHdr.setOnClickListener(v -> {
            sessionState.hdr3ShotAuto = !sessionState.hdr3ShotAuto;
            btnHdr.setText(sessionState.hdr3ShotAuto ? R.string.hdr_auto : R.string.hdr_off);
        });

        btnLangToggle.setText("vi".equals(prefs.getLocale()) ? "VI" : "EN");
        btnLangToggle.setOnClickListener(v -> {
            String next = LanguageManager.toggleLocale(this);
            btnLangToggle.setText("vi".equals(next) ? "VI" : "EN");
            recreate();
        });

        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));

        findViewById(R.id.btnUpdates).setOnClickListener(v ->
                startActivity(new Intent(this, UpdateCenterActivity.class)));

        findViewById(R.id.btnLibraryCard).setOnClickListener(v ->
                startActivity(new Intent(this, GalleryLibraryActivity.class)));

        btnSwitchCam.setOnClickListener(v -> {
            glRenderer.triggerOpticalModeTransition();
            sessionState.usingFrontCamera = !sessionState.usingFrontCamera;
            camera2.openCamera(sessionState.usingFrontCamera
                    ? hardwareProfile.frontCameraId
                    : hardwareProfile.mainBackCameraId);
        });

        // 0.6x / 1x / 2x Lens Buttons
        findViewById(R.id.btnLens06x).setOnClickListener(v -> setZoom(0.6f));
        findViewById(R.id.btnLens1x).setOnClickListener(v -> setZoom(1.0f));
        findViewById(R.id.btnLens2x).setOnClickListener(v -> setZoom(2.0f));

        zoomWheel.setOnZoomChangeListener(zoom -> {
            sessionState.zoomRatio = zoom;
            txtZoomBadge.setText(String.format(Locale.US, "%.1fx", zoom));
            camera2.switchLensForZoom(zoom);
        });

        btnShutter.setOnClickListener(v -> handleShutterPress());
    }

    private void setZoom(float zoom) {
        sessionState.zoomRatio = zoom;
        zoomWheel.setZoomRatio(zoom);
        txtZoomBadge.setText(String.format(Locale.US, "%.1fx", zoom));
        camera2.switchLensForZoom(zoom);
    }

    private void handleShutterPress() {
        btnShutter.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        boolean isVideoMode = sessionState.activeMode.isDefaultVideoPipeline()
                || (sessionState.activeMode == CameraMode.PRO && sessionState.proTargetVideo);

        if (isVideoMode) {
            if (camera2.isRecording()) {
                camera2.stopVideoRecording();
                txtRecTimer.setVisibility(View.GONE);
                timerHandler.removeCallbacksAndMessages(null);
            } else {
                File tmp = new File(getCacheDir(), "smoothcam_rec_" + System.currentTimeMillis() + ".mp4");
                camera2.startVideoRecording(tmp);
                recordStartMs = System.currentTimeMillis();
                txtRecTimer.setVisibility(View.VISIBLE);
                startRecTimerTick();
            }
        } else {
            camera2.capturePhotoWithHdr();
        }
    }

    private void startRecTimerTick() {
        timerHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!camera2.isRecording()) return;
                long sec = (System.currentTimeMillis() - recordStartMs) / 1000L;
                txtRecTimer.setText(String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60));
                timerHandler.postDelayed(this, 500);
            }
        }, 500);
    }

    private void setupModeCarousel() {
        modeCarouselContainer.removeAllViews();
        for (CameraMode mode : CameraMode.values()) {
            Button btn = new Button(this, null, 0, android.R.style.Widget_DeviceDefault_Button_Borderless);
            btn.setText(mode.getTitleRes());
            btn.setTextSize(13f);
            btn.setAllCaps(false);
            btn.setTag(mode);
            btn.setPadding(28, 12, 28, 12);
            btn.setOnClickListener(v -> selectMode(mode));
            modeCarouselContainer.addView(btn);
        }
    }

    private void selectMode(CameraMode mode) {
        if (sessionState.activeMode != mode) {
            glRenderer.triggerOpticalModeTransition();
        }
        sessionState.activeMode = mode;
        txtModeBadge.setText(mode.getTitleRes());
        camera2.updateState(sessionState);
        glRenderer.updateRenderParams(sessionState, 0f, 1.0f);

        for (int i = 0; i < modeCarouselContainer.getChildCount(); i++) {
            Button b = (Button) modeCarouselContainer.getChildAt(i);
            boolean active = b.getTag() == mode;
            b.setTextColor(getColor(active ? R.color.sc_cyan_accent : R.color.sc_silver_muted));
        }

        panelTimeLapse.setVisibility(mode == CameraMode.TIMELAPSE ? View.VISIBLE : View.GONE);
        panelSloMo.setVisibility(mode == CameraMode.SLOMO ? View.VISIBLE : View.GONE);
        panelCinematic.setVisibility(mode == CameraMode.CINEMATIC || mode == CameraMode.PORTRAIT ? View.VISIBLE : View.GONE);
        panelVideo.setVisibility(mode == CameraMode.VIDEO ? View.VISIBLE : View.GONE);
        panelPhoto.setVisibility(mode == CameraMode.PHOTO ? View.VISIBLE : View.GONE);
        panelPro.setVisibility(mode == CameraMode.PRO ? View.VISIBLE : View.GONE);
        panelFilter.setVisibility(mode == CameraMode.FILTER ? View.VISIBLE : View.GONE);
    }

    private void setupModeSubControls() {
        // Time-Lapse speed buttons
        int[] tlIds = {R.id.btnTl2x, R.id.btnTl5x, R.id.btnTl10x, R.id.btnTl15x, R.id.btnTl30x, R.id.btnTl60x};
        int[] tlSpeeds = {2, 5, 10, 15, 30, 60};
        for (int i = 0; i < tlIds.length; i++) {
            int speed = tlSpeeds[i];
            findViewById(tlIds[i]).setOnClickListener(v -> {
                sessionState.timeLapseSpeed = speed;
                txtModeBadge.setText(getString(R.string.mode_timelapse) + " • " + speed + "x");
            });
        }

        // Slo-Mo 120 / 240 FPS
        findViewById(R.id.btnSloMo120).setOnClickListener(v -> {
            sessionState.sloMoFps = 120;
            txtModeBadge.setText("120 FPS");
        });
        findViewById(R.id.btnSloMo240).setOnClickListener(v -> {
            sessionState.sloMoFps = 240;
            txtModeBadge.setText("240 FPS");
        });

        // Cinematic & Portrait Virtual Aperture (f/1.4 - f/16.0)
        SeekBar seekAperture = findViewById(R.id.seekAperture);
        seekAperture.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                sessionState.virtualAperture = 1.4f + (progress / 100f) * (16.0f - 1.4f);
                txtApertureValue.setText(String.format(Locale.US, "f/%.1f", sessionState.virtualAperture));
                glRenderer.updateRenderParams(sessionState, 0f, 1.0f);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        // Video 720p / 1080p / 4K + FPS
        findViewById(R.id.btnRes1080).setOnClickListener(v -> {
            sessionState.videoResolution = "1080p";
            txtModeBadge.setText("1080p • " + sessionState.videoFps + " FPS");
        });
        findViewById(R.id.btnRes4K).setOnClickListener(v -> {
            sessionState.videoResolution = "4K";
            txtModeBadge.setText("4K • " + sessionState.videoFps + " FPS");
        });

        // Photo Aspect Ratios (4:3, 16:9, 1:1, Full)
        findViewById(R.id.btnRatio43).setOnClickListener(v -> setPhotoRatio(CameraSessionState.AspectRatio.RATIO_4_3));
        findViewById(R.id.btnRatio169).setOnClickListener(v -> setPhotoRatio(CameraSessionState.AspectRatio.RATIO_16_9));
        findViewById(R.id.btnRatio11).setOnClickListener(v -> setPhotoRatio(CameraSessionState.AspectRatio.RATIO_1_1));
        findViewById(R.id.btnRatioFull).setOnClickListener(v -> setPhotoRatio(CameraSessionState.AspectRatio.RATIO_FULL));

        // Pro Manual ISO & Shutter
        SeekBar seekIso = findViewById(R.id.seekProIso);
        seekIso.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                sessionState.manualIso = 100 + progress * 31;
                updateProReadout();
                camera2.updateState(sessionState);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        findViewById(R.id.btnProPhotoVideo).setOnClickListener(v -> {
            sessionState.proTargetVideo = !sessionState.proTargetVideo;
            ((Button) v).setText(sessionState.proTargetVideo ? R.string.pro_target_video : R.string.pro_target_photo);
        });

        // Color Filters
        findViewById(R.id.btnFilterAuth).setOnClickListener(v -> setFilter(CameraSessionState.FilterPreset.AUTHENTIC));
        findViewById(R.id.btnFilterWarm).setOnClickListener(v -> setFilter(CameraSessionState.FilterPreset.WARM_SUNSET));
        findViewById(R.id.btnFilterCool).setOnClickListener(v -> setFilter(CameraSessionState.FilterPreset.COOL_GLASS));
        findViewById(R.id.btnFilterFilm).setOnClickListener(v -> setFilter(CameraSessionState.FilterPreset.CLASSIC_FILM));
    }

    private void setPhotoRatio(CameraSessionState.AspectRatio ratio) {
        sessionState.aspectRatio = ratio;
        txtModeBadge.setText(getString(R.string.mode_photo) + " • " + ratio.label);
    }

    private void setFilter(CameraSessionState.FilterPreset preset) {
        sessionState.filterPreset = preset;
        txtModeBadge.setText(preset.label);
        glRenderer.updateRenderParams(sessionState, 0f, 1.0f);
    }

    private void updateProReadout() {
        txtProReadout.setText(String.format(Locale.US, "ISO %d • 1/250s • %dK",
                sessionState.manualIso, sessionState.manualWbKelvin));
    }

    private void updateStabButtonText() {
        btnStabCycle.setText(sessionState.stabilizationMode.getLabelRes());
    }

    private void refreshLibraryThumb() {
        List<LibraryMediaStore.MediaItem> list = LibraryMediaStore.querySmoothCamMedia(this);
        if (!list.isEmpty()) {
            imgLibraryThumb.setImageURI(list.get(0).uri);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncStateFromPrefs();
        overlayView.setAssistiveFlags(sessionState.showGrid, sessionState.showLeveler, sessionState.showHistogram);
        zoomWheel.setZoomCurve(sessionState.zoomCurve);
        glViewfinder.onResume();
        camera2.startBackgroundThread();
        gyroEngine.start();

        LiquidGlassView topBar = findViewById(R.id.glassTopBar);
        topBar.setAlpha(prefs.getGlassClarity() / 100f);
    }

    @Override
    protected void onPause() {
        gyroEngine.stop();
        camera2.closeCamera();
        camera2.stopBackgroundThread();
        glViewfinder.onPause();
        super.onPause();
    }
}
