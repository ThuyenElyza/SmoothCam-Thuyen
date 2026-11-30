package com.smoothcam.liquidglass.model;

import org.json.JSONException;
import org.json.JSONObject;

public class HardwareProfile {
    public enum ProcessingTier {
        AI_FLAGSHIP,
        LITE_BALANCED
    }

    public ProcessingTier processingTier = ProcessingTier.LITE_BALANCED;
    public String deviceModel = "";
    public String androidVersionLabel = "";
    public int apiLevel = 26;
    public int cpuCores = 8;
    public long totalRamMb = 4096;
    public boolean hasGyroscope = false;
    public boolean hasRotationVector = false;
    public boolean hasHardwareOis = false;
    public boolean hasHardwareEis = false;
    public boolean supports4k60 = false;
    public int maxHighSpeedFps = 0; // 0, 120, or 240
    public boolean supportsUltrawide06x = false;
    public boolean supportsTele2x = false;
    public String ultrawideCameraId = "";
    public String mainBackCameraId = "0";
    public String teleCameraId = "";
    public String frontCameraId = "1";
    public boolean agslLiquidGlassReady = false;
    public String hardwareLevelLabel = "LIMITED";
    public long auditTimestampMs = 0L;

    public boolean isAiFlagship() {
        return processingTier == ProcessingTier.AI_FLAGSHIP;
    }

    public String toReportText() {
        StringBuilder sb = new StringBuilder();
        sb.append("=== SMOOTHCAM v5.0 (LIQUID GLASS) HARDWARE AUDIT REPORT ===\n");
        sb.append("Device: ").append(deviceModel).append(" (").append(androidVersionLabel).append(" / API ").append(apiLevel).append(")\n");
        sb.append("Assigned Engine Tier: ").append(processingTier.name()).append("\n");
        sb.append("CPU Cores: ").append(cpuCores).append(" | RAM: ").append(totalRamMb).append(" MB\n");
        sb.append("Camera2 Hardware Level: ").append(hardwareLevelLabel).append("\n");
        sb.append("Optical Stabilization (OIS): ").append(hasHardwareOis ? "SUPPORTED" : "NOT DETECTED").append("\n");
        sb.append("Electronic Stabilization (EIS): ").append(hasHardwareEis ? "SUPPORTED" : "SOFTWARE FALLBACK").append("\n");
        sb.append("Gyroscope / Rotation Vector: ").append(hasGyroscope ? "ACTIVE" : "UNAVAILABLE").append("\n");
        sb.append("4K 60fps Video Encoder: ").append(supports4k60 ? "SUPPORTED" : "4K30 / 1080P60").append("\n");
        sb.append("High-Speed Slo-Mo Sensor: ").append(maxHighSpeedFps > 0 ? maxHighSpeedFps + " FPS" : "STANDARD").append("\n");
        sb.append("Lenses Mapped: 0.6x=").append(supportsUltrawide06x ? ultrawideCameraId : "Digital")
                .append(" | 1x=").append(mainBackCameraId)
                .append(" | 2x=").append(supportsTele2x ? teleCameraId : "Crop")
                .append(" | Front=").append(frontCameraId).append("\n");
        sb.append("AGSL Liquid Glass Shaders: ").append(agslLiquidGlassReady ? "NATIVE API 33+ SDF" : "COMPAT GLES BLUR").append("\n");
        return sb.toString();
    }

    public String toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("processingTier", processingTier.name());
            obj.put("deviceModel", deviceModel);
            obj.put("androidVersionLabel", androidVersionLabel);
            obj.put("apiLevel", apiLevel);
            obj.put("cpuCores", cpuCores);
            obj.put("totalRamMb", totalRamMb);
            obj.put("hasGyroscope", hasGyroscope);
            obj.put("hasRotationVector", hasRotationVector);
            obj.put("hasHardwareOis", hasHardwareOis);
            obj.put("hasHardwareEis", hasHardwareEis);
            obj.put("supports4k60", supports4k60);
            obj.put("maxHighSpeedFps", maxHighSpeedFps);
            obj.put("supportsUltrawide06x", supportsUltrawide06x);
            obj.put("supportsTele2x", supportsTele2x);
            obj.put("ultrawideCameraId", ultrawideCameraId);
            obj.put("mainBackCameraId", mainBackCameraId);
            obj.put("teleCameraId", teleCameraId);
            obj.put("frontCameraId", frontCameraId);
            obj.put("agslLiquidGlassReady", agslLiquidGlassReady);
            obj.put("hardwareLevelLabel", hardwareLevelLabel);
            obj.put("auditTimestampMs", auditTimestampMs);
        } catch (JSONException ignored) {
        }
        return obj.toString();
    }

    public static HardwareProfile fromJson(String raw) {
        HardwareProfile p = new HardwareProfile();
        if (raw == null || raw.isEmpty()) return p;
        try {
            JSONObject obj = new JSONObject(raw);
            String tier = obj.optString("processingTier", ProcessingTier.LITE_BALANCED.name());
            p.processingTier = ProcessingTier.valueOf(tier);
            p.deviceModel = obj.optString("deviceModel", "");
            p.androidVersionLabel = obj.optString("androidVersionLabel", "");
            p.apiLevel = obj.optInt("apiLevel", 26);
            p.cpuCores = obj.optInt("cpuCores", 8);
            p.totalRamMb = obj.optLong("totalRamMb", 4096);
            p.hasGyroscope = obj.optBoolean("hasGyroscope", false);
            p.hasRotationVector = obj.optBoolean("hasRotationVector", false);
            p.hasHardwareOis = obj.optBoolean("hasHardwareOis", false);
            p.hasHardwareEis = obj.optBoolean("hasHardwareEis", false);
            p.supports4k60 = obj.optBoolean("supports4k60", false);
            p.maxHighSpeedFps = obj.optInt("maxHighSpeedFps", 0);
            p.supportsUltrawide06x = obj.optBoolean("supportsUltrawide06x", false);
            p.supportsTele2x = obj.optBoolean("supportsTele2x", false);
            p.ultrawideCameraId = obj.optString("ultrawideCameraId", "");
            p.mainBackCameraId = obj.optString("mainBackCameraId", "0");
            p.teleCameraId = obj.optString("teleCameraId", "");
            p.frontCameraId = obj.optString("frontCameraId", "1");
            p.agslLiquidGlassReady = obj.optBoolean("agslLiquidGlassReady", false);
            p.hardwareLevelLabel = obj.optString("hardwareLevelLabel", "LIMITED");
            p.auditTimestampMs = obj.optLong("auditTimestampMs", 0L);
        } catch (Exception ignored) {
        }
        return p;
    }
}
