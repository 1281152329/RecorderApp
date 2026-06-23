package com.g520.recorder.ble

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import com.arcsoft.face.FaceFeature
import com.g520.recorder.Constants
import com.goolton.c_ble.BleManager

class RecorderBleManager {

    interface FeatureListener { fun onFeatureReceived(trackId: Int, feature: FaceFeature) }
    interface StateListener {
        fun onConnected(deviceName: String)
        fun onDisconnected()
        fun onScanning(scanning: Boolean)
        fun onDeviceFound(device: BluetoothDevice)
    }

    var featureListener: FeatureListener? = null
    private val stateListeners = mutableListOf<StateListener>()

    fun addStateListener(l: StateListener) { stateListeners.add(l) }
    fun removeStateListener(l: StateListener) { stateListeners.remove(l) }

    @Deprecated("Use addStateListener/removeStateListener", ReplaceWith("addStateListener(l)"))
    fun setStateListener(l: StateListener) {
        stateListeners.clear()
        stateListeners.add(l)
    }

    private val ble = BleManager
    private var observedConnect = false
    private var packageName = ""

    private val connectObserver = Observer<BluetoothDevice?> { device ->
        Log.d("RecorderBle", "bluetoothDevice onChanged: $device")
        if (device != null) notifyConnected()
    }

    private val listener = object : BleManager.Listener {
        override fun onStateChanged(connected: Boolean) {
            Log.d("RecorderBle", "onStateChanged: connected=$connected")
            if (connected) notifyConnected()
            else stateListeners.forEach { it.onDisconnected() }
        }

        override fun onCtrlReceive(msg: com.goolton.c_ble.protocol.BleMsg) {
            Log.d("RecorderBle", "onCtrlReceive(BleMsg): action=${msg.action} pkg=${msg.pkg} data=${msg.data}")
            if (msg.action == com.goolton.c_ble.protocol.Action.APP_DATA) {
                val inner = msg.data?.data
                if (!inner.isNullOrEmpty()) {
                    Log.d("RecorderBle", "APP_DATA received: ${inner.take(100)}...")
                    handleJson(inner)
                } else {
                    Log.w("RecorderBle", "APP_DATA but inner data is null/empty! data=$msg.data")
                }
            } else {
                Log.d("RecorderBle", "Non-APP_DATA action: ${msg.action}, raw=${com.goolton.c_ble.protocol.GsonHolder.gson.toJson(msg).take(200)}")
                // Try parsing raw JSON for non-APP_DATA messages
                val rawJson = com.goolton.c_ble.protocol.GsonHolder.gson.toJson(msg)
                handleJson(rawJson)
            }
        }

        override fun onCtrlReceive(json: String) {
            Log.d("RecorderBle", "onCtrlReceive(String): ${json.take(200)}")
            handleJson(json)
        }

        override fun onStateScan(scan: Boolean) { stateListeners.forEach { it.onScanning(scan) } }
        override fun onScanResult(dev: BluetoothDevice) {
            Log.d("RecorderBle", "onScanResult: name=${dev.name} addr=${dev.address}")
            stateListeners.forEach { it.onDeviceFound(dev) }
        }
        override fun onFileResult(absolutePath: String) {}
    }

    fun init(context: Context) {
        packageName = context.packageName
        appCtx = context.applicationContext
        ble.init(context)
        ble.addListener(listener)

        val liveDevice: MutableLiveData<BluetoothDevice?> = ble.bluetoothDevice as MutableLiveData<BluetoothDevice?>
        liveDevice.observeForever(connectObserver)
        observedConnect = true
    }

    private fun notifyConnected() {
        val name = ble.bluetoothDeviceName.value
            ?: ble.bluetoothDevice.value?.name
            ?: Constants.BLE_DEVICE_NAME
        stateListeners.forEach { it.onConnected(name) }
        try {
            val json = org.json.JSONObject()
            json.put("action", "CONNECTED")
            json.put("ts", System.currentTimeMillis())
            ble.sendCtrl(json.toString())
            Log.d("RecorderBle", "sent CONNECTED handshake")
        } catch (e: Exception) {
            Log.e("RecorderBle", "handshake failed: ${e.message}")
        }
    }

    fun startScan() { ble.startScan() }
    fun stopScan() { ble.stopBleScan() }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var appCtx: Context? = null

    // Direct GATT connection as fallback when c_ble.aar's connectGatt fails silently
    private var directGatt: BluetoothGatt? = null

    private val directGattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            Log.d("RecorderBle", "directGatt onConnectionStateChange: status=$status newState=$newState")
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.d("RecorderBle", "directGatt connected, discovering services")
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.d("RecorderBle", "directGatt disconnected, status=$status")
                // Direct GATT disconnected, let c_ble.aar handle reconnection
                directGatt = null
                // If c_ble.aar also didn't connect, notify disconnected
                if (!ble.isConnected()) {
                    mainHandler.post { stateListeners.forEach { it.onDisconnected() } }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            Log.d("RecorderBle", "directGatt onServicesDiscovered: status=$status")
            if (status == BluetoothGatt.GATT_SUCCESS) {
                // Direct GATT connected and services discovered.
                // Now close this direct connection and let c_ble.aar reconnect
                // with the GATT cache refreshed.
                Log.d("RecorderBle", "directGatt services discovered, closing and reconnecting via c_ble")
                gatt.disconnect()
                gatt.close()
                directGatt = null
                // Now c_ble.aar's connect should work since BLE cache is warm
                val device = gatt.device
                mainHandler.postDelayed({
                    Log.d("RecorderBle", "reconnecting via c_ble.aar after direct warmup")
                    ble.connect(device)
                }, 500)
            }
        }
    }

    fun connect(device: BluetoothDevice) {
        ble.stopBleScan()
        Log.d("RecorderBle", "connect: stopBleScan called, isConnecting=${ble.isConnecting()}, isConnected=${ble.isConnected()}")

        if (ble.isConnecting() || ble.isConnected()) {
            ble.disConnect("reconnect")
            mainHandler.postDelayed({
                Log.d("RecorderBle", "connect: delayed connect after disconnect")
                ble.connect(device)
            }, 1500)
        } else {
            // First try c_ble.aar's direct connect
            // Delay to ensure BLE stack is idle after scan stop
            mainHandler.postDelayed({
                Log.d("RecorderBle", "connect: calling ble.connect after delay")
                ble.connect(device)
            }, 500)

            // Fallback: if c_ble.aar's connectGatt doesn't trigger onConnectionStateChange
            // within 5 seconds, try autoConnect=true via direct Android BLE API
            // to warm up the GATT cache, then reconnect via c_ble.aar
            mainHandler.postDelayed({
                if (ble.isConnecting() && !ble.isConnected()) {
                    Log.w("RecorderBle", "c_ble.aar connectGatt no response after 5s, trying autoConnect fallback")
                    try {
                        val ctx = appCtx ?: return@postDelayed
                        directGatt?.close()
                        directGatt = device.connectGatt(ctx, true, directGattCallback, BluetoothDevice.TRANSPORT_LE)
                        Log.d("RecorderBle", "autoConnect fallback initiated")
                    } catch (e: SecurityException) {
                        Log.e("RecorderBle", "autoConnect fallback failed: ${e.message}")
                    }
                }
            }, 5000)
        }
    }

    fun connectPaired() { ble.connectPairedDevices() }
    fun isConnected(): Boolean = ble.isConnected()
    fun isConnecting(): Boolean = ble.isConnecting()

    fun getConnectedDeviceAddress(): String? {
        return ble.bluetoothDevice.value?.address
    }

    fun getConnectedDeviceName(): String? {
        return ble.bluetoothDeviceName.value ?: ble.bluetoothDevice.value?.name
    }

    fun sendMatchResult(trackId: Int, name: String) {
        try {
            val inner = org.json.JSONObject()
            inner.put("action", Constants.ACTION_MATCH_RESULT)
            inner.put("trackId", trackId)
            inner.put("name", name)
            inner.put("ts", System.currentTimeMillis())

            // Send as BleMsg (APP_DATA wrapper) — the glasses side parses both
            // APP_DATA and raw MATCH_RESULT; using BleMsg ensures consistent format
            val msg = com.goolton.c_ble.protocol.BleMsg(
                com.goolton.c_ble.protocol.Action.APP_DATA,
                packageName,
                com.goolton.c_ble.protocol.Payload(inner.toString(), null, null, null, null, null, null),
                com.goolton.c_ble.protocol.CMD.ACK
            )
            ble.sendCtrl(msg)
            Log.d("RecorderBle", "sent MATCH_RESULT (BleMsg): trackId=$trackId name=$name")
        } catch (e: Exception) {
            Log.e("RecorderBle", "sendMatchResult failed: ${e.message}")
        }
    }

    fun release() {
        directGatt?.close()
        directGatt = null
        if (observedConnect) {
            ble.bluetoothDevice.removeObserver(connectObserver)
        }
        ble.removeListener(listener)
        ble.disConnect("app_exit")
    }

    private fun handleJson(raw: String?) {
        if (raw.isNullOrEmpty()) return
        Log.d("RecorderBle", "handleJson: length=${raw.length} preview=${raw.take(200)}")
        try {
            val json = org.json.JSONObject(raw)
            val action = json.optString("action", "")
            Log.d("RecorderBle", "handleJson: action=$action keys=${json.keys().asSequence().toList()}")

            // Unwrap APP_DATA envelope if present
            if (action.equals("app_data", ignoreCase = true) || action.equals("APP_DATA", ignoreCase = true)) {
                val dataObj = json.optJSONObject("data")
                if (dataObj != null) {
                    val inner = dataObj.optString("data", "")
                    if (inner.isNotEmpty()) {
                        Log.d("RecorderBle", "handleJson: unwrapped APP_DATA, inner length=${inner.length}")
                        return handleJson(inner)  // recurse with inner JSON
                    }
                }
                Log.w("RecorderBle", "APP_DATA but no inner data found")
                return
            }

            if (action != Constants.ACTION_FACE_FEATURE) {
                Log.d("RecorderBle", "handleJson: ignoring action=$action (expected ${Constants.ACTION_FACE_FEATURE})")
                return
            }
            val trackId = json.optInt("trackId", -1)
            val b64 = json.optString("feature", "")
            if (b64.isEmpty()) {
                Log.w("RecorderBle", "handleJson: FACE_FEATURE but feature is empty")
                return
            }
            if (trackId < 0) {
                Log.w("RecorderBle", "handleJson: FACE_FEATURE but trackId=$trackId")
                return
            }
            val feature = FaceFeature()
            feature.featureData = Base64.decode(b64, Base64.NO_WRAP)
            Log.d("RecorderBle", "handleJson: FACE_FEATURE trackId=$trackId featureLen=${feature.featureData.size}")
            featureListener?.onFeatureReceived(trackId, feature)
        } catch (e: Exception) {
            Log.e("RecorderBle", "handleJson: ${e.message}")
        }
    }
}
