package com.smoothcam.liquidglass.engine;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

import com.smoothcam.liquidglass.model.StabilizationMode;

/**
 * High-frequency IMU & Gyroscope stabilization engine supporting:
 * - Hardware OIS + EIS
 * - iPhone-level Cinematic Stabilization (velocity-adaptive damping + XY micro-jitter compensation)
 * - Horizon Lock +-45 deg and 360 deg
 */
public class GyroHorizonLockEngine implements SensorEventListener {
    public interface TelemetryListener {
        void onHorizonUpdated(float rawRollDeg, float compensationRollDeg,
                              float pitchDeg, float softEisScale,
                              float panX, float panY);
    }

    private final SensorManager sensorManager;
    private final Sensor rotationSensor;
    private final Sensor gyroSensor;

    private final float[] rotationMatrix = new float[9];
    private final float[] orientationAngles = new float[3];

    private StabilizationMode activeMode = StabilizationMode.OIS_EIS;
    private float smoothedRollDeg = 0f;
    private float smoothedPitchDeg = 0f;
    private float gyroShakeVelocity = 0f;
    private float panX = 0f;
    private float panY = 0f;
    private long lastGyroNs = 0L;
    private TelemetryListener listener;
    private boolean running = false;

    public GyroHorizonLockEngine(Context context) {
        this.sensorManager = (SensorManager) context.getApplicationContext().getSystemService(Context.SENSOR_SERVICE);
        this.rotationSensor = sensorManager != null ? sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) : null;
        this.gyroSensor = sensorManager != null ? sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) : null;
    }

    public void setListener(TelemetryListener listener) {
        this.listener = listener;
    }

    public void setStabilizationMode(StabilizationMode mode) {
        this.activeMode = mode;
        if (mode == StabilizationMode.OFF || mode == StabilizationMode.OIS_EIS) {
            panX = 0f;
            panY = 0f;
        }
    }

    public void start() {
        if (running || sensorManager == null) return;
        if (rotationSensor != null) {
            sensorManager.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_FASTEST);
        }
        if (gyroSensor != null) {
            sensorManager.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_FASTEST);
        }
        lastGyroNs = 0L;
        running = true;
    }

    public void stop() {
        if (!running || sensorManager == null) return;
        sensorManager.unregisterListener(this);
        running = false;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            float wx = event.values[0];
            float wy = event.values[1];
            float wz = event.values[2];
            gyroShakeVelocity = (float) Math.sqrt(wx * wx + wy * wy + wz * wz);

            if (activeMode == StabilizationMode.CINEMATIC && lastGyroNs != 0L) {
                float dt = Math.min(0.05f, (event.timestamp - lastGyroNs) * 1e-9f);
                // Integrate high-frequency hand tremor and decay back to center for smooth panning
                panX = clamp(panX * 0.88f - wy * dt * 0.42f, -0.045f, 0.045f);
                panY = clamp(panY * 0.88f + wx * dt * 0.42f, -0.045f, 0.045f);
            } else {
                panX *= 0.75f;
                panY *= 0.75f;
            }
            lastGyroNs = event.timestamp;
            return;
        }

        if (event.sensor.getType() == Sensor.TYPE_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values);
            SensorManager.getOrientation(rotationMatrix, orientationAngles);

            float rawPitch = (float) Math.toDegrees(orientationAngles[1]);
            float rawRoll = (float) Math.toDegrees(orientationAngles[2]);

            // Velocity-adaptive low-pass filter: steady when still, responsive during intentional pans
            float baseAlpha = activeMode == StabilizationMode.CINEMATIC ? 0.11f : 0.24f;
            float adaptiveAlpha = Math.min(0.42f, baseAlpha + gyroShakeVelocity * 0.04f);
            smoothedRollDeg += adaptiveAlpha * (rawRoll - smoothedRollDeg);
            smoothedPitchDeg += adaptiveAlpha * (rawPitch - smoothedPitchDeg);

            float compensationRoll = 0f;
            float eisCropScale = 1.0f;

            switch (activeMode) {
                case CINEMATIC:
                    compensationRoll = -clamp(smoothedRollDeg * 0.48f, -14f, 14f);
                    eisCropScale = 1.12f + Math.min(0.06f, gyroShakeVelocity * 0.02f);
                    break;
                case HORIZON_45:
                    compensationRoll = -clamp(smoothedRollDeg, -45f, 45f);
                    eisCropScale = 1.24f;
                    break;
                case HORIZON_360:
                    compensationRoll = -smoothedRollDeg;
                    eisCropScale = 1.42f;
                    break;
                case OIS_EIS:
                    compensationRoll = 0f;
                    eisCropScale = 1.05f;
                    break;
                case OFF:
                default:
                    compensationRoll = 0f;
                    eisCropScale = 1.0f;
                    break;
            }

            if (listener != null) {
                listener.onHorizonUpdated(smoothedRollDeg, compensationRoll, smoothedPitchDeg,
                        eisCropScale, panX, panY);
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    private float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }
}
