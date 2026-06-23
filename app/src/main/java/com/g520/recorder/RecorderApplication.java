package com.g520.recorder;

import android.app.Application;

public class RecorderApplication extends Application {
    private static RecorderApplication instance;
    @Override public void onCreate() { super.onCreate(); instance = this; }
    public static RecorderApplication get() { return instance; }
}
