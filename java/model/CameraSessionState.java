package com.smoothcam.liquidglass.model;

public class CameraSessionState {
    public enum AspectRatio {
        RATIO_4_3("4:3"),
        RATIO_16_9("16:9"),
        RATIO_1_1("1:1"),
        RATIO_FULL("Full");

        public final String label;
        AspectRatio(String label) { this.label = label; }
    }

    public enum NightPolicy {
        AUTO("Auto"),
        ON("On"),
        OFF("Off");

        public final String label;
        NightPolicy(String label) { this.label = label; }
    }

    public enum ZoomCurve {
        LINEAR,
        LOGARITHMIC,
        EASE_OUT
    }

    public CameraMode activeMode = CameraMode.PHOTO;
    public boolean usingFrontCamera = false;
    public float zoomRatio = 1.0f;
    public ZoomCurve zoomCurve = ZoomCurve.LOGARITHMIC;

    public StabilizationMode stabilizationMode = StabilizationMode.OIS_EIS;
    public boolean flashEnabled = false;

    // Photo & Flagship Processing controls
    public AspectRatio aspectRatio = AspectRatio.RATIO_4_3;
    public boolean hdr3ShotAuto = true;
    public boolean naturalSharpness = true;
    public boolean livePhotoEnabled = true;
    public NightPolicy nightPolicy = NightPolicy.AUTO;
    public boolean lowLightDetected = false;
    public float nightCaptureDurationSec = 1.5f;
    public boolean liquidGlassWatermark = false;

    // Video controls (24 / 30 / 60 fps, up to 4K high-bitrate)
    public String videoResolution = "4K"; // 1080p, 4K
    public int videoFps = 60; // 24, 30, 60
    public int videoBitrateMbps = 55; // 4K default high bitrate

    // Time-Lapse controls
    public int timeLapseSpeed = 10; // 2, 5, 10, 15, 30, 60

    // Slo-Mo controls
    public int sloMoFps = 240; // 120 or 240

    // Cinematic & Portrait controls
    public float virtualAperture = 1.8f; // f/1.4 to f/16.0
    public boolean aiEngineEnabled = true;

    // Pro manual controls (Photo & Video)
    public boolean proTargetVideo = false;
    public int manualIso = 400;
    public long manualShutterNs = 4_000_000L; // 1/250s
    public int manualEvSteps = 0;
    public int manualWbKelvin = 5500;
    public float manualFocusDistance = 0.0f; // 0 = continuous AF, >0 = manual diopters

    // Real-Time 3D LUT / Photographic Profile
    public LutProfile lutProfile = LutProfile.NATURAL;
    public float lutIntensity = 0.90f;
    public String customLutPath = "";

    // Assistive tools
    public boolean showGrid = true;
    public boolean showLeveler = true;
    public boolean showHistogram = false;
    public boolean afAeLocked = false;
}
