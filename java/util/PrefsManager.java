package com.smoothcam.liquidglass.util;

import android.content.Context;
import android.content.SharedPreferences;

import com.smoothcam.liquidglass.model.CameraSessionState;
import com.smoothcam.liquidglass.model.HardwareProfile;
import com.smoothcam.liquidglass.model.LutProfile;
import com.smoothcam.liquidglass.model.StabilizationMode;

public class PrefsManager {
    private static final String PREF_NAME = "smoothcam_v5_prefs";
    private static final String KEY_FIRST_AUDIT_DONE = "first_audit_done";
    private static final String KEY_HW_PROFILE = "hw_profile_json";
    private static final String KEY_TIER_OVERRIDE = "tier_override";
    private static final String KEY_STAB_MODE = "stab_mode";
    private static final String KEY_GLASS_CLARITY = "glass_clarity"; // 0..100
    private static final String KEY_GLASS_CLEAR_MATERIAL = "glass_clear_material";
    private static final String KEY_GRID = "assist_grid";
    private static final String KEY_LEVELER = "assist_leveler";
    private static final String KEY_HISTOGRAM = "assist_histogram";
    private static final String KEY_WATERMARK = "photo_watermark";
    private static final String KEY_ZOOM_CURVE = "zoom_curve";
    private static final String KEY_LOCALE = "app_locale";
    private static final String KEY_LIVE_PHOTO = "live_photo_enabled";
    private static final String KEY_NATURAL_SHARPNESS = "natural_sharpness";
    private static final String KEY_NIGHT_POLICY = "night_policy";
    private static final String KEY_LUT_PROFILE = "lut_profile_id";
    private static final String KEY_CUSTOM_LUT_PATH = "custom_lut_path";
    private static final String KEY_VIDEO_RES = "video_resolution";
    private static final String KEY_VIDEO_FPS = "video_fps";

    private final SharedPreferences prefs;

    public PrefsManager(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public boolean isFirstAuditDone() {
        return prefs.getBoolean(KEY_FIRST_AUDIT_DONE, false);
    }

    public void saveHardwareProfile(HardwareProfile profile) {
        prefs.edit()
                .putBoolean(KEY_FIRST_AUDIT_DONE, true)
                .putString(KEY_HW_PROFILE, profile.toJson())
                .apply();
    }

    public HardwareProfile getHardwareProfile() {
        return HardwareProfile.fromJson(prefs.getString(KEY_HW_PROFILE, ""));
    }

    public void setProcessingTierOverride(String tierName) {
        prefs.edit().putString(KEY_TIER_OVERRIDE, tierName).apply();
    }

    public HardwareProfile.ProcessingTier getEffectiveProcessingTier() {
        String override = prefs.getString(KEY_TIER_OVERRIDE, "");
        if (!override.isEmpty()) {
            try {
                return HardwareProfile.ProcessingTier.valueOf(override);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return getHardwareProfile().processingTier;
    }

    public void setStabilizationMode(StabilizationMode mode) {
        prefs.edit().putString(KEY_STAB_MODE, mode.name()).apply();
    }

    public StabilizationMode getStabilizationMode() {
        try {
            return StabilizationMode.valueOf(prefs.getString(KEY_STAB_MODE, StabilizationMode.OIS_EIS.name()));
        } catch (IllegalArgumentException e) {
            return StabilizationMode.OIS_EIS;
        }
    }

    public void setGlassClarity(int value) {
        prefs.edit().putInt(KEY_GLASS_CLARITY, Math.max(20, Math.min(100, value))).apply();
    }

    public int getGlassClarity() {
        return prefs.getInt(KEY_GLASS_CLARITY, 86);
    }

    public void setGlassClearMaterial(boolean clear) {
        prefs.edit().putBoolean(KEY_GLASS_CLEAR_MATERIAL, clear).apply();
    }

    public boolean isGlassClearMaterial() {
        return prefs.getBoolean(KEY_GLASS_CLEAR_MATERIAL, true);
    }

    public void setShowGrid(boolean show) {
        prefs.edit().putBoolean(KEY_GRID, show).apply();
    }

    public boolean isShowGrid() {
        return prefs.getBoolean(KEY_GRID, true);
    }

    public void setShowLeveler(boolean show) {
        prefs.edit().putBoolean(KEY_LEVELER, show).apply();
    }

    public boolean isShowLeveler() {
        return prefs.getBoolean(KEY_LEVELER, true);
    }

    public void setShowHistogram(boolean show) {
        prefs.edit().putBoolean(KEY_HISTOGRAM, show).apply();
    }

    public boolean isShowHistogram() {
        return prefs.getBoolean(KEY_HISTOGRAM, false);
    }

    public void setWatermarkEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_WATERMARK, enabled).apply();
    }

    public boolean isWatermarkEnabled() {
        return prefs.getBoolean(KEY_WATERMARK, false);
    }

    public void setLivePhotoEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_LIVE_PHOTO, enabled).apply();
    }

    public boolean isLivePhotoEnabled() {
        return prefs.getBoolean(KEY_LIVE_PHOTO, true);
    }

    public void setNaturalSharpnessEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_NATURAL_SHARPNESS, enabled).apply();
    }

    public boolean isNaturalSharpnessEnabled() {
        return prefs.getBoolean(KEY_NATURAL_SHARPNESS, true);
    }

    public void setNightPolicy(CameraSessionState.NightPolicy policy) {
        prefs.edit().putString(KEY_NIGHT_POLICY, policy.name()).apply();
    }

    public CameraSessionState.NightPolicy getNightPolicy() {
        try {
            return CameraSessionState.NightPolicy.valueOf(
                    prefs.getString(KEY_NIGHT_POLICY, CameraSessionState.NightPolicy.AUTO.name()));
        } catch (IllegalArgumentException e) {
            return CameraSessionState.NightPolicy.AUTO;
        }
    }

    public void setLutProfile(LutProfile profile) {
        prefs.edit().putString(KEY_LUT_PROFILE, profile.id).apply();
    }

    public LutProfile getLutProfile() {
        return LutProfile.fromId(prefs.getString(KEY_LUT_PROFILE, LutProfile.NATURAL.id));
    }

    public void setCustomLutPath(String path) {
        prefs.edit().putString(KEY_CUSTOM_LUT_PATH, path != null ? path : "").apply();
    }

    public String getCustomLutPath() {
        return prefs.getString(KEY_CUSTOM_LUT_PATH, "");
    }

    public void setVideoResolution(String res) {
        prefs.edit().putString(KEY_VIDEO_RES, res).apply();
    }

    public String getVideoResolution() {
        return prefs.getString(KEY_VIDEO_RES, "4K");
    }

    public void setVideoFps(int fps) {
        prefs.edit().putInt(KEY_VIDEO_FPS, fps).apply();
    }

    public int getVideoFps(int fallback) {
        return prefs.getInt(KEY_VIDEO_FPS, fallback);
    }

    public void setZoomCurve(CameraSessionState.ZoomCurve curve) {
        prefs.edit().putString(KEY_ZOOM_CURVE, curve.name()).apply();
    }

    public CameraSessionState.ZoomCurve getZoomCurve() {
        try {
            return CameraSessionState.ZoomCurve.valueOf(
                    prefs.getString(KEY_ZOOM_CURVE, CameraSessionState.ZoomCurve.LOGARITHMIC.name()));
        } catch (IllegalArgumentException e) {
            return CameraSessionState.ZoomCurve.LOGARITHMIC;
        }
    }

    public void setLocale(String langTag) {
        prefs.edit().putString(KEY_LOCALE, langTag).apply();
    }

    public String getLocale() {
        return prefs.getString(KEY_LOCALE, "en");
    }
}
