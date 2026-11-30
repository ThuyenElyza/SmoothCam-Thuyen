package com.smoothcam.liquidglass.engine;

import android.app.ActivityManager;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Range;
import android.util.Size;

import com.smoothcam.liquidglass.model.HardwareProfile;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class HardwareAuditEngine {
    public interface AuditListener {
        void onStageProgress(int stageIndex, int percent, String detail);
        void onAuditCompleted(HardwareProfile profile);
    }

    private final Context context;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public HardwareAuditEngine(Context context) {
        this.context = context.getApplicationContext();
    }

    public void runAudit(AuditListener listener) {
        executor.execute(() -> {
            HardwareProfile profile = new HardwareProfile();
            profile.deviceModel = Build.MANUFACTURER + " " + Build.MODEL;
            profile.androidVersionLabel = "Android " + Build.VERSION.RELEASE;
            profile.apiLevel = Build.VERSION.SDK_INT;
            profile.agslLiquidGlassReady = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
            profile.auditTimestampMs = System.currentTimeMillis();

            // Stage 1: Processor & Graphics
            profile.cpuCores = Runtime.getRuntime().availableProcessors();
            notifyProgress(listener, 0, 25, profile.cpuCores + " Cores • " +
                    (profile.agslLiquidGlassReady ? "AGSL SDF Ready" : "GLES Compat"));
            sleepQuiet(220);

            // Stage 2: RAM & Memory Budget
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo memInfo = new ActivityManager.MemoryInfo();
            if (am != null) {
                am.getMemoryInfo(memInfo);
                profile.totalRamMb = memInfo.totalMem / (1024L * 1024L);
            }
            notifyProgress(listener, 1, 50, profile.totalRamMb + " MB RAM");
            sleepQuiet(220);

            // Stage 3: Motion & Gyro Sensors
            SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
            if (sm != null) {
                profile.hasGyroscope = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null;
                profile.hasRotationVector = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null;
            }
            notifyProgress(listener, 2, 75, profile.hasGyroscope ? "Gyro + Rotation Vector Active" : "Accelerometer Only");
            sleepQuiet(220);

            // Stage 4: Video Encoders & Camera2 Lenses
            inspectCamera2AndEncoders(profile);
            boolean flagshipHardware = profile.totalRamMb >= 6000
                    && profile.cpuCores >= 8
                    && (profile.supports4k60 || profile.hasHardwareOis)
                    && !"LEGACY".equals(profile.hardwareLevelLabel);
            profile.processingTier = flagshipHardware
                    ? HardwareProfile.ProcessingTier.AI_FLAGSHIP
                    : HardwareProfile.ProcessingTier.LITE_BALANCED;

            notifyProgress(listener, 3, 100, profile.isAiFlagship() ? "AI Flagship Mode" : "Lite Power-Saving Mode");
            sleepQuiet(180);

            mainHandler.post(() -> listener.onAuditCompleted(profile));
        });
    }

    private void inspectCamera2AndEncoders(HardwareProfile profile) {
        CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        if (cm != null) {
            try {
                float minFocalLength = Float.MAX_VALUE;
                float maxFocalLength = 0f;

                for (String camId : cm.getCameraIdList()) {
                    CameraCharacteristics chars = cm.getCameraCharacteristics(camId);
                    Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
                    if (facing == null) continue;

                    if (facing == CameraCharacteristics.LENS_FACING_FRONT) {
                        profile.frontCameraId = camId;
                        continue;
                    }

                    if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                        Integer hwLevel = chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
                        profile.hardwareLevelLabel = mapHardwareLevel(hwLevel);

                        int[] oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION);
                        if (oisModes != null) {
                            for (int m : oisModes) {
                                if (m == CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON) {
                                    profile.hasHardwareOis = true;
                                }
                            }
                        }

                        int[] eisModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES);
                        if (eisModes != null) {
                            for (int m : eisModes) {
                                if (m == CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON) {
                                    profile.hasHardwareEis = true;
                                }
                            }
                        }

                        float[] focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                        if (focalLengths != null && focalLengths.length > 0) {
                            float f = focalLengths[0];
                            if (f < minFocalLength) {
                                minFocalLength = f;
                                if (f <= 2.4f) {
                                    profile.supportsUltrawide06x = true;
                                    profile.ultrawideCameraId = camId;
                                }
                            }
                            if (f > maxFocalLength) {
                                maxFocalLength = f;
                                if (f >= 6.5f) {
                                    profile.supportsTele2x = true;
                                    profile.teleCameraId = camId;
                                }
                            }
                        }

                        StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                        if (map != null) {
                            Size[] videoSizes = map.getOutputSizes(MediaRecorder.class);
                            if (videoSizes != null) {
                                for (Size s : videoSizes) {
                                    if (s.getWidth() >= 3840 && s.getHeight() >= 2160) {
                                        long minDurationNs = map.getOutputMinFrameDuration(MediaRecorder.class, s);
                                        if (minDurationNs > 0 && (1_000_000_000.0 / minDurationNs) >= 58.0) {
                                            profile.supports4k60 = true;
                                        }
                                    }
                                }
                            }
                            Range<Integer>[] hsRanges = map.getHighSpeedVideoFpsRanges();
                            if (hsRanges != null) {
                                for (Range<Integer> r : hsRanges) {
                                    if (r.getUpper() >= 240) {
                                        profile.maxHighSpeedFps = 240;
                                    } else if (r.getUpper() >= 120 && profile.maxHighSpeedFps < 120) {
                                        profile.maxHighSpeedFps = 120;
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }

        // Verify HEVC / H.264 4K encoder availability
        try {
            MediaCodecList codecList = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
            boolean hasHevc = false;
            for (MediaCodecInfo info : codecList.getCodecInfos()) {
                if (!info.isEncoder()) continue;
                for (String type : info.getSupportedTypes()) {
                    if ("video/hevc".equalsIgnoreCase(type)) {
                        hasHevc = true;
                        break;
                    }
                }
            }
            if (!hasHevc) {
                profile.supports4k60 = false;
            }
        } catch (Exception ignored) {
        }
    }

    private String mapHardwareLevel(Integer level) {
        if (level == null) return "LIMITED";
        switch (level) {
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3:
                return "LEVEL_3";
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL:
                return "FULL";
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED:
                return "LIMITED";
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL:
                return "EXTERNAL";
            default:
                return "LEGACY";
        }
    }

    private void notifyProgress(AuditListener listener, int stage, int pct, String detail) {
        mainHandler.post(() -> listener.onStageProgress(stage, pct, detail));
    }

    private void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
