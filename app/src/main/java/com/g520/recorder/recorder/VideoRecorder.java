package com.g520.recorder.recorder;

import android.content.Context;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;

import com.g520.recorder.camera.Camera2Helper;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class VideoRecorder {

    private static final String TAG = "VideoRecorder";
    private static final int VIDEO_BITRATE = 5_000_000;
    private static final int VIDEO_FPS = 30;

    private final Context context;
    private final Camera2Helper camera2Helper;
    private MediaRecorder mediaRecorder;
    private boolean recording;
    private String currentOutputPath;
    private long recordingStartTimeMs;
    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private Runnable timerRunnable;
    private VideoRecorderListener listener;

    public interface VideoRecorderListener {
        void onRecordingStarted(String outputPath);
        void onRecordingStopped(String outputPath);
        void onRecordingError(Exception e);
        void onDurationUpdate(long seconds);
    }

    public VideoRecorder(Context context, Camera2Helper camera2Helper) {
        this.context = context;
        this.camera2Helper = camera2Helper;
    }

    public void setListener(VideoRecorderListener listener) {
        this.listener = listener;
    }

    public boolean isRecording() {
        return recording;
    }

    public void startRecording() {
        if (recording) return;
        try {
            setupMediaRecorder();
            Surface recorderSurface = mediaRecorder.getSurface();
            Surface previewSurface = new Surface(camera2Helper.getPreviewSurfaceTexture());
            camera2Helper.createSession(previewSurface, recorderSurface);
            mediaRecorder.start();
            recording = true;
            recordingStartTimeMs = System.currentTimeMillis();
            startTimer();
            if (listener != null) listener.onRecordingStarted(currentOutputPath);
            Log.i(TAG, "recording started: " + currentOutputPath);
        } catch (Exception e) {
            Log.e(TAG, "startRecording failed", e);
            releaseMediaRecorder();
            if (listener != null) listener.onRecordingError(e);
        }
    }

    public void stopRecording() {
        if (!recording) return;
        recording = false;
        stopTimer();
        try {
            mediaRecorder.stop();
        } catch (Exception e) {
            Log.e(TAG, "mediaRecorder.stop failed", e);
        }
        releaseMediaRecorder();
        Surface previewSurface = new Surface(camera2Helper.getPreviewSurfaceTexture());
        camera2Helper.createSession(previewSurface);
        String path = currentOutputPath;
        currentOutputPath = null;
        if (listener != null) listener.onRecordingStopped(path);
        Log.i(TAG, "recording stopped: " + path);
    }

    public void release() {
        if (recording) stopRecording();
    }

    private void setupMediaRecorder() throws IOException {
        mediaRecorder = new MediaRecorder();
        // No audio — G520 MIC is often occupied by system noise reduction
        mediaRecorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        mediaRecorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        mediaRecorder.setVideoEncodingBitRate(VIDEO_BITRATE);
        mediaRecorder.setVideoFrameRate(VIDEO_FPS);

        Camera2Helper cam = camera2Helper;
        if (cam.getPreviewSize() != null) {
            mediaRecorder.setVideoSize(cam.getPreviewSize().getWidth(), cam.getPreviewSize().getHeight());
        } else {
            mediaRecorder.setVideoSize(1920, 1080);
        }
        mediaRecorder.setOrientationHint(90);

        File dir = getRecordingDir();
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
        currentOutputPath = new File(dir, "REC_" + timestamp + ".mp4").getAbsolutePath();
        mediaRecorder.setOutputFile(currentOutputPath);
        mediaRecorder.prepare();
    }

    private File getRecordingDir() {
        File dir = new File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES), "RecorderApp");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private void releaseMediaRecorder() {
        if (mediaRecorder != null) {
            try { mediaRecorder.reset(); } catch (Exception ignored) {}
            try { mediaRecorder.release(); } catch (Exception ignored) {}
            mediaRecorder = null;
        }
    }

    private void startTimer() {
        timerRunnable = new Runnable() {
            @Override public void run() {
                if (!recording) return;
                long elapsed = (System.currentTimeMillis() - recordingStartTimeMs) / 1000;
                if (listener != null) listener.onDurationUpdate(elapsed);
                timerHandler.postDelayed(this, 1000);
            }
        };
        timerHandler.post(timerRunnable);
    }

    private void stopTimer() {
        if (timerRunnable != null) {
            timerHandler.removeCallbacks(timerRunnable);
            timerRunnable = null;
        }
    }
}
