package com.g520.recorder;

/** Shared constants between glasses and recorder — keep in sync */
public class Constants {
    public static final String APP_ID     = "9FLAZULrdpTKJHdGHfnhw1TAV3DRL7EReHZQM7aFVACx";
    public static final String SDK_KEY    = "skDXJxD34oq9h2pZUDH9LzVUyKwR7S6TyWTqbEvHiqA";
    public static final String ACTIVE_KEY = "8551-1248-911Z-EQRX";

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
