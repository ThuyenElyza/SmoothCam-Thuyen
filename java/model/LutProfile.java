package com.smoothcam.liquidglass.model;

public enum LutProfile {
    NATURAL("natural", "Natural", 0),
    RICH_CONTRAST("rich_contrast", "Rich Contrast", 1),
    VIBRANT("vibrant", "Vibrant", 2),
    WARM_AMBER("warm_amber", "Warm Amber", 3),
    COOL_MIST("cool_mist", "Cool Mist", 4),
    PORTRA_400("portra_400", "Portra 400", 5),
    CINESTILL_800T("cinestill_800t", "Cine 800T", 6),
    LEICA_MONO("leica_mono", "Leica Mono", 7),
    CUSTOM("custom", "Custom .cube", 8);

    public final String id;
    public final String displayName;
    public final int index;

    LutProfile(String id, String displayName, int index) {
        this.id = id;
        this.displayName = displayName;
        this.index = index;
    }

    public static LutProfile fromId(String id) {
        if (id != null) {
            for (LutProfile p : values()) {
                if (p.id.equalsIgnoreCase(id)) return p;
            }
        }
        return NATURAL;
    }
}
