package com.smoothcam.liquidglass.model;

import com.smoothcam.liquidglass.R;

public enum CameraMode {
    TIMELAPSE(R.string.mode_timelapse, true),
    SLOMO(R.string.mode_slomo, true),
    CINEMATIC(R.string.mode_cinematic, true),
    VIDEO(R.string.mode_video, true),
    PHOTO(R.string.mode_photo, false),
    NIGHT(R.string.mode_night, false),
    PORTRAIT(R.string.mode_portrait, false),
    PRO(R.string.mode_pro, false),
    FILTER(R.string.mode_filter, false);

    private final int titleRes;
    private final boolean defaultVideoPipeline;

    CameraMode(int titleRes, boolean defaultVideoPipeline) {
        this.titleRes = titleRes;
        this.defaultVideoPipeline = defaultVideoPipeline;
    }

    public int getTitleRes() {
        return titleRes;
    }

    public boolean isDefaultVideoPipeline() {
        return defaultVideoPipeline;
    }
}
