package com.g520.recorder;

import android.Manifest;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.camera2.CameraCharacteristics;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.arcsoft.face.ErrorInfo;
import com.arcsoft.face.FaceEngine;
import com.arcsoft.face.FaceFeature;
import com.g520.recorder.ble.BleScanActivity;
import com.g520.recorder.ble.RecorderBleManager;
import com.g520.recorder.camera.Camera2Helper;
import com.g520.recorder.faceserver.FaceServer;
import com.g520.recorder.recorder.VideoRecorder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static final String TAG = "RecorderMain";
    private static final int REQ_PERM = 100;
    private static final String[] PERMS = {
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
    };

    // Views
    private TextureView textureView;
    private TextView tvStatus;
    private TextView tvBle;
    private TextView tvFaceDb;
    private TextView tvLastMatch;
    private LinearLayout layoutRecIndicator;
    private View viewRecDot;
    private TextView tvRecTimer;
    private TextView tvAlertMatch;
    private View viewAlertOverlay;
    private Button btnStartRec;
    private Button btnStopRec;
    private Button btnScan;
    private Button btnReload;

    // Camera & Recording
    private Camera2Helper camera2Helper;
    private VideoRecorder videoRecorder;
    private volatile boolean isRecording = false;

    // BLE
    private RecorderBleManager bleManager;
    private final ExecutorService searchExecutor = Executors.newSingleThreadExecutor();

    // Dedup by person name
    private final ConcurrentHashMap<String, Long> alertCooldown = new ConcurrentHashMap<>();

    // Expose BLE manager for BleScanActivity
    private static MainActivity instance;
    public static RecorderBleManager getBleManager() {
        return instance != null ? instance.bleManager : null;
    }

    // Alert auto-hide
    private final Handler alertHideHandler = new Handler(Looper.getMainLooper());
    private Runnable alertHideRunnable;

    // Recording dot pulse animation
    private android.animation.ObjectAnimator pulseAnimator;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        instance = this;
        setContentView(R.layout.activity_main);

        textureView     = findViewById(R.id.textureView);
        tvStatus        = findViewById(R.id.tvStatus);
        tvBle           = findViewById(R.id.tvBle);
        tvFaceDb        = findViewById(R.id.tvFaceDb);
        tvLastMatch     = findViewById(R.id.tvLastMatch);
        layoutRecIndicator = findViewById(R.id.layoutRecIndicator);
        viewRecDot      = findViewById(R.id.viewRecDot);
        tvRecTimer      = findViewById(R.id.tvRecTimer);
        tvAlertMatch    = findViewById(R.id.tvAlertMatch);
        viewAlertOverlay = findViewById(R.id.viewAlertOverlay);
        btnStartRec     = findViewById(R.id.btnStartRec);
        btnStopRec      = findViewById(R.id.btnStopRec);
        btnScan         = findViewById(R.id.btnScan);
        btnReload       = findViewById(R.id.btnReload);

        btnStartRec.setOnClickListener(v -> startRecording("手动录像"));
        btnStopRec.setOnClickListener(v -> stopRecording());
        btnScan.setOnClickListener(v -> {
            startActivity(new Intent(this, BleScanActivity.class));
        });
        btnReload.setOnClickListener(v -> reloadFaceDb());

        updateRecordingUI();

        checkPermissions();
    }

    private void checkPermissions() {
        List<String> missing = new ArrayList<>();
        for (String p : PERMS)
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED)
                missing.add(p);
        if (missing.isEmpty()) init();
        else ActivityCompat.requestPermissions(this, missing.toArray(new String[0]), REQ_PERM);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_PERM) init();
    }

    private void init() {
        // Camera
        initCamera();

        // Video recorder
        initRecorder();

        // BLE
        bleManager = new RecorderBleManager();
        bleManager.addStateListener(new RecorderBleManager.StateListener() {
            @Override public void onConnected(String name) {
                runOnUiThread(() -> { tvBle.setText("BLE: " + name + " 已连接"); tvBle.setTextColor(Color.GREEN); });
            }
            @Override public void onDisconnected() {
                runOnUiThread(() -> { tvBle.setText("BLE: 未连接"); tvBle.setTextColor(Color.RED); });
            }
            @Override public void onScanning(boolean scanning) {
                // Handled by BleScanActivity
            }
            @Override public void onDeviceFound(BluetoothDevice device) {
                // Handled by BleScanActivity
            }
        });
        bleManager.setFeatureListener((trackId, feature) ->
                searchExecutor.submit(() -> handleFeature(trackId, feature)));
        bleManager.init(this);
        bleManager.connectPaired();

        // ArcFace
        tvStatus.setText("引擎初始化...");
        new Thread(() -> {
            int code = FaceEngine.activeOnline(this, Constants.ACTIVE_KEY, Constants.APP_ID, Constants.SDK_KEY);
            if (code != ErrorInfo.MOK && code != ErrorInfo.MERR_ASF_ALREADY_ACTIVATED) {
                runOnUiThread(() -> tvStatus.setText("激活失败: " + code));
                return;
            }
            FaceServer.getInstance().init(this, count -> runOnUiThread(() -> {
                tvStatus.setText("就绪");
                tvStatus.setTextColor(Color.GREEN);
                tvFaceDb.setText("人脸库: " + count + " 人");
            }));
        }).start();
    }

    private boolean cameraInitialized = false;

    private void initCamera() {
        camera2Helper = new Camera2Helper(this, textureView, CameraCharacteristics.LENS_FACING_BACK);
        camera2Helper.setListener(new Camera2Helper.Camera2Listener() {
            @Override public void onCameraOpened() {
                runOnUiThread(() -> Log.i(TAG, "camera opened"));
            }
            @Override public void onCameraError(Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "摄像头错误: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
        camera2Helper.init();
        cameraInitialized = true;
    }

    private void initRecorder() {
        videoRecorder = new VideoRecorder(this, camera2Helper);
        videoRecorder.setListener(new VideoRecorder.VideoRecorderListener() {
            @Override public void onRecordingStarted(String outputPath) {
                Log.i(TAG, "recording started: " + outputPath);
            }
            @Override public void onRecordingStopped(String outputPath) {
                Log.i(TAG, "recording stopped: " + outputPath);
                Toast.makeText(MainActivity.this, "录像已保存", Toast.LENGTH_SHORT).show();
            }
            @Override public void onRecordingError(Exception e) {
                runOnUiThread(() -> {
                    isRecording = false;
                    updateRecordingUI();
                    Toast.makeText(MainActivity.this, "录像错误: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
            @Override public void onDurationUpdate(long seconds) {
                runOnUiThread(() -> updateRecTimer(seconds));
            }
        });
    }

    // ---- Face matching ----

    private void handleFeature(int trackId, FaceFeature feature) {
        String matched = FaceServer.getInstance().search(feature, Constants.SIMILAR_THRESHOLD);

        if (matched != null) {
            Log.i(TAG, "MATCH: " + matched + " trackId=" + trackId);

            // Always send match result back to glasses
            bleManager.sendMatchResult(trackId, matched);

            long now = System.currentTimeMillis();
            Long last = alertCooldown.get(matched);
            boolean cooledDown = (last == null || now - last >= Constants.ALERT_COOLDOWN_MS);

            alertCooldown.put(matched, now);
            // Evict expired entries to prevent unbounded growth
            alertCooldown.entrySet().removeIf(e -> now - e.getValue() > Constants.ALERT_COOLDOWN_MS * 2);

            // Always start recording on match (never stop — recording is continuous)
            if (!isRecording) {
                runOnUiThread(() -> startRecording("识别到在库人员: " + matched));
            }

            // Alert UI only on cooldown boundary (avoid spamming toasts)
            if (cooledDown) {
                runOnUiThread(() -> {
                    tvLastMatch.setText("命中: " + matched);
                    tvLastMatch.setVisibility(View.VISIBLE);
                    showMatchAlert(matched);
                });
            }
        } else {
            Log.d(TAG, "NO_MATCH: trackId=" + trackId);
        }
    }

    // ---- Match alert ----

    private void showMatchAlert(String name) {
        tvAlertMatch.setText("识别到在库人员: " + name);
        tvAlertMatch.setVisibility(View.VISIBLE);

        // Red flash overlay
        viewAlertOverlay.setVisibility(View.VISIBLE);
        viewAlertOverlay.postDelayed(() -> viewAlertOverlay.setVisibility(View.GONE), 500);

        // Auto-hide alert after 5 seconds
        if (alertHideRunnable != null) alertHideHandler.removeCallbacks(alertHideRunnable);
        alertHideRunnable = () -> tvAlertMatch.setVisibility(View.GONE);
        alertHideHandler.postDelayed(alertHideRunnable, 5000);
    }

    // ---- Recording ----

    private void startRecording(String reason) {
        if (isRecording) {
            Log.i(TAG, "already recording, reason=" + reason);
            return;
        }
        Log.i(TAG, "startRecording: " + reason);
        isRecording = true;
        try {
            videoRecorder.startRecording();
            updateRecordingUI();
            Toast.makeText(this, reason, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Log.e(TAG, "startRecording error: " + e.getMessage());
            isRecording = false;
            updateRecordingUI();
        }
    }

    private void stopRecording() {
        if (!isRecording) return;
        isRecording = false;
        videoRecorder.stopRecording();
        Log.i(TAG, "stopRecording");
        updateRecordingUI();
    }

    private void updateRecordingUI() {
        if (isRecording) {
            layoutRecIndicator.setVisibility(View.VISIBLE);
            btnStartRec.setEnabled(false);
            btnStopRec.setEnabled(true);
            // Pulse animation for rec dot
            if (pulseAnimator == null) {
                pulseAnimator = android.animation.ObjectAnimator.ofFloat(viewRecDot, "alpha", 1f, 0.3f);
                pulseAnimator.setDuration(500);
                pulseAnimator.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                pulseAnimator.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            }
            pulseAnimator.start();
        } else {
            layoutRecIndicator.setVisibility(View.GONE);
            btnStartRec.setEnabled(true);
            btnStopRec.setEnabled(false);
            tvRecTimer.setText("REC 00:00:00");
            if (pulseAnimator != null) pulseAnimator.cancel();
        }
    }

    private void updateRecTimer(long seconds) {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        tvRecTimer.setText(String.format(Locale.getDefault(), "REC %02d:%02d:%02d", h, m, s));
    }

    // ---- Face DB reload ----

    private void reloadFaceDb() {
        tvStatus.setText("重新加载人脸库...");
        new Thread(() -> {
            FaceServer.getInstance().loadFromDir(this, Constants.FACE_REGISTER_DIR);
            int count = FaceServer.getInstance().getCount();
            runOnUiThread(() -> {
                tvStatus.setText("就绪");
                tvFaceDb.setText("人脸库: " + count + " 人");
                Toast.makeText(this, "人脸库已更新: " + count + " 人", Toast.LENGTH_SHORT).show();
            });
        }).start();
    }

    // ---- Lifecycle ----

    @Override
    protected void onResume() {
        super.onResume();
        if (cameraInitialized && camera2Helper != null) camera2Helper.start();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isRecording) stopRecording();
        if (camera2Helper != null) camera2Helper.stop();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        instance = null;
        searchExecutor.shutdownNow();
        if (videoRecorder != null) videoRecorder.release();
        if (camera2Helper != null) camera2Helper.release();
        if (bleManager != null) bleManager.release();
        FaceServer.getInstance().release();
    }
}
