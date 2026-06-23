package com.g520.recorder.ble;

import android.bluetooth.BluetoothDevice;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.g520.recorder.R;

import java.util.ArrayList;
import java.util.List;

public class BleDeviceAdapter extends RecyclerView.Adapter<BleDeviceAdapter.ViewHolder> {

    private final List<BleDeviceItem> devices = new ArrayList<>();
    private OnConnectClickListener listener;
    private String connectedAddress;

    public interface OnConnectClickListener {
        void onConnect(BluetoothDevice device);
    }

    public void setOnConnectClickListener(OnConnectClickListener l) {
        this.listener = l;
    }

    public void setConnectedAddress(String address) {
        this.connectedAddress = address;
        notifyDataSetChanged();
    }

    public void addOrUpdate(BluetoothDevice device, int rssi) {
        for (int i = 0; i < devices.size(); i++) {
            if (devices.get(i).device.getAddress().equals(device.getAddress())) {
                devices.get(i).rssi = rssi;
                notifyItemChanged(i);
                return;
            }
        }
        devices.add(new BleDeviceItem(device, rssi));
        notifyItemInserted(devices.size() - 1);
    }

    public void clear() {
        devices.clear();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_ble_device, parent, false);
        return new ViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder h, int pos) {
        BleDeviceItem item = devices.get(pos);
        BluetoothDevice d = item.device;
        String name = d.getName();
        h.tvName.setText(name != null ? name : "未知设备");
        h.tvAddr.setText(d.getAddress());

        // Signal strength
        int rssi = item.rssi;
        String rssiText;
        int iconTint;
        if (rssi > -50) {
            rssiText = "强";
            iconTint = 0xFF4CAF50; // green
        } else if (rssi > -70) {
            rssiText = "中";
            iconTint = 0xFFFF9800; // orange
        } else {
            rssiText = "弱";
            iconTint = 0xFFF44336; // red
        }
        h.tvRssi.setText(rssi + " dBm (" + rssiText + ")");
        h.ivIcon.setBackgroundColor(0);
        h.ivIcon.getDrawable().setTint(iconTint);

        boolean isConnected = d.getAddress().equals(connectedAddress);
        h.btnConnect.setEnabled(!isConnected);
        h.btnConnect.setText(isConnected ? "已连接" : "连接");
        h.btnConnect.setOnClickListener(v -> {
            if (listener != null) listener.onConnect(d);
        });
    }

    @Override
    public int getItemCount() {
        return devices.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        ImageView ivIcon;
        TextView tvName, tvAddr, tvRssi;
        Button btnConnect;

        ViewHolder(View v) {
            super(v);
            ivIcon = v.findViewById(R.id.ivDeviceIcon);
            tvName = v.findViewById(R.id.tvDeviceName);
            tvAddr = v.findViewById(R.id.tvDeviceAddr);
            tvRssi = v.findViewById(R.id.tvRssi);
            btnConnect = v.findViewById(R.id.btnConnect);
        }
    }

    static class BleDeviceItem {
        final BluetoothDevice device;
        int rssi;

        BleDeviceItem(BluetoothDevice device, int rssi) {
            this.device = device;
            this.rssi = rssi;
        }
    }
}
