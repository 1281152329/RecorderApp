package com.g520.recorder;

/** Shared constants between glasses and recorder — keep in sync */
public class Constants {
    public static final String APP_ID     = "HMuEVMmGApeZpJMcKhniQGM1G5DC5pCFEF8HsYug7XZw";
    public static final String SDK_KEY    = "4F9vvXBkoqCb1pEFQYacn18gEr9tQvsR6qSCUQrPChCv";
    public static final String ACTIVE_KEY = "8551-1249-611L-E88F";

    public static final String ACTION_FACE_FEATURE = "FACE_FEATURE";
    public static final String ACTION_MATCH_RESULT = "MATCH_RESULT";

    /** Face images for registration: /sdcard/recorder_faces/<name>.jpg */
    public static final String FACE_REGISTER_DIR = "/sdcard/recorder_faces";

    public static final float SIMILAR_THRESHOLD = 0.8f;

    /** Cooldown per matched person name (ms) — avoid repeated triggers for same person */
    public static final long ALERT_COOLDOWN_MS = 30_000L;

    /** BLE target device name prefix */
    public static final String BLE_DEVICE_NAME = "G5200";
}
