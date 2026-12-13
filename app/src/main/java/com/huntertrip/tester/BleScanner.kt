package com.huntertrip.tester

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.*

class BleScanner(private val adapter: BluetoothAdapter, private val log: (String,String,String?) -> Unit, private val found: (ScanResult) -> Unit) {
    private val callback = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            val name = runCatching { result.device.name }.getOrNull() ?: result.scanRecord?.deviceName.orEmpty()
            val mfg = result.scanRecord?.manufacturerSpecificData
            val raw = if (mfg == null) "" else (0 until mfg.size()).joinToString(" ") { i -> "${mfg.keyAt(i).toString(16)}:${PacketEncoder.hex(mfg.valueAt(i))}" }
            log("SCAN", "RX", "${result.device.address} name=$name rssi=${result.rssi} interval=${if(result.periodicAdvertisingInterval>0) result.periodicAdvertisingInterval else "unavailable"} mfg=$raw")
            if (name == "RE_DISP" || result.device.address.equals("00:60:37:59:FD:51", true)) found(result)
        }
        override fun onScanFailed(errorCode: Int) { log("SCAN_ERROR", "", "code=$errorCode") }
    }
    fun start() { adapter.bluetoothLeScanner.startScan(callback); log("SCAN_START", "", null) }
    fun stop() { runCatching { adapter.bluetoothLeScanner?.stopScan(callback) }; log("SCAN_STOP", "", null) }
}
