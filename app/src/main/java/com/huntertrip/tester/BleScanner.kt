package com.huntertrip.tester

import android.bluetooth.BluetoothAdapter
import android.annotation.SuppressLint
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Handler
import android.os.Looper

/** Owns exactly one short, foreground BLE scan session at a time. */
@SuppressLint("MissingPermission") // Scan entry is UI permission-gated; platform calls catch permission revocation.
class BleScanner(
    private val adapter: BluetoothAdapter?,
    private val log: (String, String, String?) -> Unit,
    private val changed: (ScannerStateManager.State, Int, Int) -> Unit,
    private val found: (ScanResult, ScannerStateManager.Device) -> Unit,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val observe: (ObservationEventInput) -> Unit = {}
) {
    private val model = ScannerStateManager()
    private val handler = Handler(Looper.getMainLooper())
    private var activeCallback: ScanCallback? = null
    private var timeoutTask: Runnable? = null
    private var startedAt = 0L
    val state get() = model.state
    val devices get() = model.devices()
    val remainingMillis get() = if (state == ScannerStateManager.State.SCANNING) (timeoutMillis - (System.currentTimeMillis() - startedAt)).coerceAtLeast(0) else 0
    private fun publish() = changed(model.state, model.devices().size, remainingMillis.toInt())

    fun start(): Boolean {
        if (model.state == ScannerStateManager.State.SCANNING || model.state == ScannerStateManager.State.STARTING || model.state == ScannerStateManager.State.STOPPING) {
            log("SCAN_DUPLICATE_REQUEST", "", "Already scanning; existing scan kept active")
            return false
        }
        val scanner = try { adapter?.bluetoothLeScanner } catch (e: SecurityException) {
            log("SCAN_ERROR", "", "code=permission state=${model.state} activeCallback=${activeCallback != null} description=${e.message ?: "Bluetooth permission revoked"}")
            return false
        }
        if (scanner == null) {
            log("SCAN_ERROR", "", "code=unavailable state=${model.state} activeCallback=${activeCallback != null} description=Bluetooth scanner unavailable")
            return false
        }
        val id = model.begin() ?: return false
        startedAt = System.currentTimeMillis()
        publish()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = accept(id, this, result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach { accept(id, this, it) } }
            override fun onScanFailed(errorCode: Int) {
                if (id != model.session || activeCallback !== this) return
                cancelTimeout()
                val description = ScannerStateManager.errorMessage(errorCode)
                model.fail(id)
                activeCallback = null
                log("SCAN_ERROR", "", "code=$errorCode description=$description state=${model.state} activeCallback=true")
                publish()
            }
        }
        activeCallback = callback
        return try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            model.scanning(id)
            log("SCAN_START", "", "state=${model.state} timeoutSeconds=${timeoutMillis / 1000}")
            observe(ObservationEventInput(ObservationRole.APP, "SCAN_STARTED", "SCAN-${id.toString().padStart(3, '0')}", id,
                description = "Foreground BLE scan started", metadata = mapOf("timeout_ms" to timeoutMillis.toString())))
            timeoutTask = Runnable { finishTimeout(id, callback) }.also { handler.postDelayed(it, timeoutMillis) }
            publish()
            true
        } catch (e: SecurityException) {
            activeCallback = null
            model.fail(id)
            log("SCAN_ERROR", "", "code=permission state=${model.state} activeCallback=false description=${e.message ?: "Bluetooth permission revoked"}")
            publish()
            false
        } catch (e: RuntimeException) {
            activeCallback = null
            model.fail(id)
            log("SCAN_ERROR", "", "code=unavailable state=${model.state} activeCallback=false description=${e.message ?: "Could not start BLE scan"}")
            publish()
            false
        }
    }

    private fun accept(id: Long, callback: ScanCallback, result: ScanResult) {
        if (id != model.session || activeCallback !== callback || model.state != ScannerStateManager.State.SCANNING) return
        val device = result.device
        val address = try { device.address } catch (e: SecurityException) {
            failPermission(id, callback, e.message ?: "Bluetooth permission revoked while reading scan result")
            return
        }
        val name = runCatching { device.name }.getOrNull() ?: result.scanRecord?.deviceName.orEmpty()
        val services = result.scanRecord?.serviceUuids?.map { it.uuid.toString().uppercase() }?.toSet().orEmpty()
        val candidate = name.equals(TARGET_NAME, true) || address.equals(TARGET_ADDRESS, true)
        val expected = if (services.isEmpty()) null else services.contains(PacketEncoder.SERVICE)
        val now = System.currentTimeMillis()
        val mfg = result.scanRecord?.manufacturerSpecificData
        val raw = if (mfg == null) "" else (0 until mfg.size()).joinToString(" ") { i -> "${mfg.keyAt(i).toString(16)}:${PacketEncoder.hex(mfg.valueAt(i))}" }
        val manufacturer = if (mfg == null) emptyMap() else (0 until mfg.size()).associate { i -> mfg.keyAt(i).toString() to PayloadHex.encode(mfg.valueAt(i)).orEmpty() }
        val item = ScannerStateManager.Device(name.ifBlank { "Unknown BLE device" }, address, result.rssi,
            now, services, candidate, expected, manufacturerDataHex = manufacturer)
        if (!model.add(id, item)) return
        val aggregate = model.devices().first { it.address == address }
        log("SCAN_RESULT", "RX", "${address} name=${aggregate.name} rssi=${aggregate.rssi} count=${aggregate.advertisementCount} expectedService=${expected?.toString() ?: "unknown"} services=${services.joinToString()} mfg=$raw")
        observe(ObservationEventInput(ObservationRole.APP, "SCAN_RESULT", "SCAN-${id.toString().padStart(3, '0')}", id, address, item.name,
            description = "BLE advertisement observed", metadata = mapOf("rssi_dbm" to aggregate.rssi.toString(), "advertised_service_uuids" to services.sorted().joinToString(","), "expected_service_advertised" to (expected?.toString() ?: "unknown"), "first_seen_epoch_ms" to aggregate.firstSeenMillis.toString(), "last_seen_epoch_ms" to aggregate.lastSeenMillis.toString(), "advertisement_count" to aggregate.advertisementCount.toString(), "rssi_history_dbm" to aggregate.rssiHistory.joinToString(","), "manufacturer_data_hex" to aggregate.manufacturerDataHex.toSortedMap().entries.joinToString(";") { "${it.key}:${it.value}" })))
        found(result, aggregate)
        publish()
    }

    private fun failPermission(id: Long, callback: ScanCallback, description: String) {
        if (id != model.session || activeCallback !== callback) return
        cancelTimeout()
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        activeCallback = null
        model.fail(id)
        log("SCAN_ERROR", "", "code=permission description=$description state=${model.state} activeCallback=true")
        publish()
    }

    private fun finishTimeout(id: Long, callback: ScanCallback) {
        if (id != model.session || activeCallback !== callback || model.state != ScannerStateManager.State.SCANNING) return
        activeCallback = null
        try { adapter?.bluetoothLeScanner?.stopScan(callback) } catch (_: SecurityException) { log("SCAN_STOP_ERROR", "", "permission revoked during timeout") }
        model.complete(id)
        timeoutTask = null
        log("SCAN_TIMEOUT", "", "state=${model.state} durationMs=${System.currentTimeMillis() - startedAt}")
        observe(ObservationEventInput(ObservationRole.APP, "SCAN_COMPLETED", "SCAN-${id.toString().padStart(3, '0')}", id, description = "Scan completed at configured timeout"))
        publish()
    }

    fun stop(): Boolean {
        val callback = activeCallback ?: run {
            if (model.state == ScannerStateManager.State.STOPPING) return false
            log("SCAN_STOP_IGNORED", "", "No active scan")
            return false
        }
        val id = model.session
        if (!model.stop(id)) return false
        publish()
        cancelTimeout()
        return try {
            adapter?.bluetoothLeScanner?.stopScan(callback)
            activeCallback = null
            model.idle(id)
            log("SCAN_STOP", "", "state=${model.state} durationMs=${System.currentTimeMillis() - startedAt}")
            observe(ObservationEventInput(ObservationRole.APP, "SCAN_STOPPED", "SCAN-${id.toString().padStart(3, '0')}", id, description = "Foreground scan stopped by user"))
            publish()
            true
        } catch (e: SecurityException) {
            activeCallback = null
            model.fail(id)
            log("SCAN_ERROR", "", "code=permission state=${model.state} activeCallback=true description=${e.message ?: "Permission revoked while stopping"}")
            publish()
            false
        }
    }

    private fun cancelTimeout() { timeoutTask?.let(handler::removeCallbacks); timeoutTask = null }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 30_000L
        const val TARGET_NAME = "RE_DISP"
        const val TARGET_ADDRESS = "00:60:37:59:FD:51"
    }
}
