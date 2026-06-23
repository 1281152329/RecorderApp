package com.g520.recorder.ble;

import android.bluetooth.BluetoothDevice;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.g520.recorder.Constants;
import com.g520.recorder.MainActivity;
import com.g520.recorder.R;

public class BleScanActivity extends AppCompatActivity {

    private static final String TAG = "BleScan";
    private static final long SCAN_TIMEOUT_MS = 15_000L;

    private RecorderBleManager bleManager;
    private BleDeviceAdapter adapter;
    private Handler mainHandler = new Handler(Looper.getMainLooper());

    // Views
    private TextView tvConnStatus, tvDeviceInfo;
    private Button btnScan, btnDisconnect;
    private ProgressBar progressScan;
    private RecyclerView rvDevices;
    private LinearLayout layoutEmpty;

    private boolean scanning = false;
    private Runnable scanTimeoutRunnable;

    private final RecorderBleManager.StateListener stateListener = new RecorderBleManager.StateListener() {
        @Override
        public void onConnected(String name) {
            runOnUiThread(() -> updateConnectedUI(name));
        }

        @Override
        public void onDisconnected() {
            runOnUiThread(() -> updateDisconnectedUI());
        }

        @Override
        public void onScanning(boolean isScanning) {
            runOnUiThread(() -> updateScanningUI(isScanning));
        }

        @Override
        public void onDeviceFound(BluetoothDevice device) {
            runOnUiThread(() -> {
                adapter.addOrUpdate(device, -80);
                layoutEmpty.setVisibility(View.GONE);
                rvDevices.setVisibility(View.VISIBLE);
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ble_scan);

        tvConnStatus = findViewById(R.id.tvConnStatus);
        tvDeviceInfo = findViewById(R.id.tvDeviceInfo);
        btnScan = findViewById(R.id.btnScan);
        btnDisconnect = findViewById(R.id.btnDisconnect);
        progressScan = findViewById(R.id.progressScan);
        rvDevices = findViewById(R.id.rvDevices);
        layoutEmpty = findViewById(R.id.layoutEmpty);

        ImageButton btnBack = findViewById(R.id.btnBack);
        btnBack.setOnClickListener(v -> finish());

        // Setup RecyclerView
        adapter = new BleDeviceAdapter();
        rvDevices.setLayoutManager(new LinearLayoutManager(this));
        rvDevices.setAdapter(adapter);
        adapter.setOnConnectClickListener(this::onDeviceConnect);

        // Get BLE manager from MainActivity
        bleManager = MainActivity.getBleManager();
        if (bleManager == null) {
            tvConnStatus.setText("BLE未初始化");
            tvConnStatus.setTextColor(0xFFF44336);
            return;
        }

        bleManager.addStateListener(stateListener);

        btnScan.setOnClickListener(v -> {
            if (scanning) {
                stopScan();
            } else {
                startScan();
            }
        });

        btnDisconnect.setOnClickListener(v -> {
            bleManager.release();
            bleManager.init(this);
            updateDisconnectedUI();
        });

        // Show current state
        if (bleManager.isConnected()) {
            String name = bleManager.getConnectedDeviceName();
            updateConnectedUI(name != null ? name : Constants.BLE_DEVICE_NAME);
        } else {
            updateDisconnectedUI();
        }
    }

    private void startScan() {
        if (scanning) return;
        scanning = true;
        adapter.clear();
        layoutEmpty.setVisibility(View.GONE);
        rvDevices.setVisibility(View.VISIBLE);
        bleManager.startScan();
        updateScanningUI(true);

        scanTimeoutRunnable = () -> {
            if (scanning) stopScan();
        };
        mainHandler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS);
    }

    private void stopScan() {
        scanning = false;
        bleManager.stopScan();
        updateScanningUI(false);
        if (scanTimeoutRunnable != null) {
            mainHandler.removeCallbacks(scanTimeoutRunnable);
            scanTimeoutRunnable = null;
        }
        if (adapter.getItemCount() == 0) {
            layoutEmpty.setVisibility(View.VISIBLE);
            rvDevices.setVisibility(View.GONE);
        }
    }

    private void onDeviceConnect(BluetoothDevice device) {
        Log.i(TAG, "Connecting to: " + device.getName() + " " + device.getAddress());
        stopScan();
        tvConnStatus.setText("正在连接 " + (device.getName() != null ? device.getName() : device.getAddress()) + "...");
        tvConnStatus.setTextColor(0xFFFF9800);
        tvConnStatus.setCompoundDrawablesWithIntrinsicBounds(
                android.R.drawable.presence_invisible, 0, 0, 0);
        adapter.setConnectedAddress(device.getAddress());
        bleManager.connect(device);
    }

    private void updateConnectedUI(String name) {
        tvConnStatus.setText("已连接: " + name);
        tvConnStatus.setTextColor(0xFF4CAF50);
        tvConnStatus.setCompoundDrawablesWithIntrinsicBounds(
                android.R.drawable.presence_online, 0, 0, 0);
        tvDeviceInfo.setVisibility(View.VISIBLE);
        tvDeviceInfo.setText("眼镜设备 " + name + " 已就绪");
        btnDisconnect.setVisibility(View.VISIBLE);
        btnScan.setEnabled(false);
        btnScan.setText("已连接");
        adapter.setConnectedAddress(bleManager.getConnectedDeviceAddress());
    }

    private void updateDisconnectedUI() {
        tvConnStatus.setText("未连接");
        tvConnStatus.setTextColor(0xFF666666);
        tvConnStatus.setCompoundDrawablesWithIntrinsicBounds(
                android.R.drawable.presence_offline, 0, 0, 0);
        tvDeviceInfo.setVisibility(View.GONE);
        btnDisconnect.setVisibility(View.GONE);
        btnScan.setEnabled(true);
        btnScan.setText("扫描");
        adapter.setConnectedAddress(null);
    }

    private void updateScanningUI(boolean isScanning) {
        scanning = isScanning;
        progressScan.setVisibility(isScanning ? View.VISIBLE : View.GONE);
        btnScan.setText(isScanning ? "停止扫描" : "扫描");
        if (isScanning) {
            tvConnStatus.setText("正在扫描眼镜设备...");
            tvConnStatus.setTextColor(0xFF1976D2);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (bleManager != null) {
            bleManager.removeStateListener(stateListener);
        }
        if (scanTimeoutRunnable != null) {
            mainHandler.removeCallbacks(scanTimeoutRunnable);
        }
        stopScan();
    }
}
