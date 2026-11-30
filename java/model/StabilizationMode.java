package com.smoothcam.liquidglass.model;

import com.smoothcam.liquidglass.R;

public enum StabilizationMode {
    OFF(R.string.stab_off, 0f),
    OIS_EIS(R.string.stab_ois_eis, 0f),
    CINEMATIC(R.string.stab_cinematic, 14f),
    HORIZON_45(R.string.stab_horizon_45, 45f),
    HORIZON_360(R.string.stab_horizon_360, 180f);

    private final int labelRes;
    private final float maxRollLockDeg;

    StabilizationMode(int labelRes, float maxRollLockDeg) {
        this.labelRes = labelRes;
        this.maxRollLockDeg = maxRollLockDeg;
    }

    public int getLabelRes() {
        return labelRes;
    }

    public float getMaxRollLockDeg() {
        return maxRollLockDeg;
    }
}
