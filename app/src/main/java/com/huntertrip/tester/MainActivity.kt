package com.huntertrip.tester

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothGattCharacteristic
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.bluetooth.le.ScanResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private val colors = Palette
    private var adapter: BluetoothAdapter? = null
    private lateinit var btManager: BluetoothManager
    private lateinit var logger: DiagnosticLogger
    private lateinit var scanner: BleScanner
    private lateinit var client: BleClient
    private lateinit var server: BleServer
    private lateinit var connection: ConnectionManager
    private lateinit var bluetoothValue: TextView
    private lateinit var serverValue: TextView
    private lateinit var scannerValue: TextView
    private lateinit var podValue: TextView
    private lateinit var connectionValue: TextView
    private lateinit var scanDetail: TextView
    private lateinit var countdown: TextView
    private lateinit var foundCount: TextView
    private lateinit var scanProgress: ProgressBar
    private lateinit var deviceList: LinearLayout
    private lateinit var recentLog: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var guidedStatus: TextView
    private lateinit var guidedButton: Button
    private lateinit var scanButton: Button
    private lateinit var stopButton: Button
    private lateinit var serverButton: Button
    private lateinit var connectButton: Button
    private lateinit var disconnectButton: Button
    private var selectedDevice: BluetoothDevice? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    private val queue = SessionWriteQueue<ByteArray>()
    private var busy = false
    private var writeGeneration = 0
    private var keepaliveOn = false
    private var keepaliveGeneration = 0
    private var guidedStage = 0
    private var scanTicker: Runnable? = null
    private val mainHandler by lazy { android.os.Handler(mainLooper) }
    private val permissions get() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = colors.background
        window.navigationBarColor = colors.background
        window.decorView.systemUiVisibility = 0
        btManager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
        adapter = btManager.adapter
        buildDashboard()
        logger = DiagnosticLogger(this) { line -> runOnUiThread { appendLog(line) } }
        connection = ConnectionManager { state -> runOnUiThread { renderConnection(state.name) } }
        scanner = BleScanner(adapter, { category, direction, details -> logger.add(category, direction, details) },
            { state, count, remaining -> runOnUiThread { renderScan(state, count, remaining) } },
            { result, item -> runOnUiThread { addDevice(result, item) } })
        client = BleClient(this, { category, direction, details ->
            logger.add(category, direction, details)
            runOnUiThread {
                if (category == "WRITE_CALLBACK") {
                    busy = false; writeGeneration++
                    if (details?.contains("status=0") == true) drain()
                    else { logger.add("WRITE_QUEUE_ABORTED", "TX", "Android reported a failed write callback"); cancelQueuedWrites() }
                }
                if (category == "GATT_CONNECTED") connection.transition(ConnectionManager.State.CONNECTED)
                if (category == "GATT_DISCONNECTED" || category == "GATT_FAILED") {
                    keepaliveOn = false; cancelQueuedWrites()
                    if (category == "GATT_FAILED") safeTransition(ConnectionManager.State.FAILED)
                    else if (connection.state != ConnectionManager.State.DISCONNECTED) safeTransition(ConnectionManager.State.DISCONNECTED)
                    characteristic = null
                }
                if (category == "SERVICES_DISCOVERED") connectionValue.text = if (details?.contains("status=0") == true) "Service discovery complete · checking Tripper service" else "Service discovery failed · $details"
                if (category == "TARGET_CHARACTERISTIC_MISSING" || category == "TARGET_SERVICE_MISSING") connectionValue.text = "Connected, but Tripper service was not found"
            }
        }) { _, ch -> runOnUiThread { characteristic = ch; connectionValue.text = "Connected · Tripper service ready · observe only" } }
        server = BleServer(this, { category, direction, details -> logger.add(category, direction, details) }, { bytes -> logger.add("PROTOCOL_RX", "RX", PacketEncoder.hex(bytes)) }) { state, message ->
            runOnUiThread {
                serverValue.text = message; serverValue.setTextColor(stateColor(state))
                when (state) {
                    GattServerReadiness.State.OPENING, GattServerReadiness.State.REGISTERING -> { serverButton.text = "REGISTERING PHONE SERVICE…"; serverButton.isEnabled = false; guidedButton.text = "WAITING FOR PHONE SERVICE…"; guidedButton.isEnabled = false }
                    GattServerReadiness.State.READY -> { serverButton.text = "CLOSE PHONE SERVICE"; serverButton.isEnabled = true; guidedStage = 3; guidedButton.text = "START 30-SECOND SCAN"; guidedButton.isEnabled = true; guidedStatus.text = "Phone-side diagnostic service is ready. Continue with a short scan." }
                    GattServerReadiness.State.FAILED -> { serverButton.text = "RETRY PHONE SERVICE"; serverButton.isEnabled = true; guidedButton.text = "RETRY PHONE SERVICE"; guidedButton.isEnabled = true }
                    GattServerReadiness.State.IDLE -> { serverButton.text = "OPEN PHONE SERVICE"; serverButton.isEnabled = true }
                }
            }
        }
        refreshReadiness()
        if (missingPermissions().isNotEmpty()) requestBluetoothPermissions()
        logger.add("APP_START", "", "version=0.2 observeOnly=true")
    }

    private fun buildDashboard() {
        val scroll = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(colors.background) }
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(28)); setBackgroundColor(colors.background) }
        scroll.addView(page)
        setContentView(scroll)

        page.addView(text("HUNTERTRIP TESTER", 23, colors.text, true))
        page.addView(text("VERSION 0.2  ·  BLE DIAGNOSTICS", 11, colors.muted, true).apply { letterSpacing = .12f; setPadding(0, dp(3), 0, dp(14)) })

        val hero = card(page, colors.panelRaised)
        hero.addView(text("FIELD CHECK", 11, colors.muted, true))
        hero.addView(text("Find your Tripper Pod", 21, colors.text, true).apply { setPadding(0, dp(4), 0, dp(3)) })
        hero.addView(text("A short, observe-only Bluetooth check. The app will not connect or transmit unless you choose to.", 14, colors.secondary))
        guidedStatus = text("Start with a guided check of permissions, Bluetooth, the phone’s local service, and nearby devices.", 13, colors.text)
        guidedStatus.setPadding(0, dp(12), 0, dp(10)); hero.addView(guidedStatus)
        guidedButton = button("START GUIDED CHECK", true) { runGuidedStep() }
        hero.addView(guidedButton)

        section(page, "READINESS", "The indicators follow Android’s current Bluetooth state.")
        val statusCard = card(page)
        bluetoothValue = statusRow(statusCard, "Bluetooth", "Checking…")
        serverValue = statusRow(statusCard, "Phone service", "Not started")
        scannerValue = statusRow(statusCard, "Scanner", "Idle")
        podValue = statusRow(statusCard, "Tripper Pod", "Not detected")
        connectionValue = statusRow(statusCard, "Connection", "Disconnected", last = true)
        statusCard.addView(button("GRANT BLUETOOTH PERMISSIONS", false) { requestBluetoothPermissions() })
        statusCard.addView(button("CHECK BLUETOOTH READINESS", false) { refreshReadiness(); if (!runCatching { adapter?.isEnabled == true }.getOrDefault(false)) showBluetoothHelp() else guidedStatus.text = "Bluetooth is ready for a foreground scan." })

        section(page, "NEARBY DEVICES", "Keep the motorcycle ignition on and hold the phone near the Pod.")
        val scanCard = card(page)
        scanDetail = text("Scan only while this screen is open. Results update as each nearby device is heard.", 13, colors.secondary)
        scanCard.addView(scanDetail)
        val scanMeta = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(8)) }
        countdown = text("READY", 18, colors.text, true)
        foundCount = text("0 devices", 12, colors.muted)
        scanMeta.addView(countdown, LinearLayout.LayoutParams(0, -2, 1f)); scanMeta.addView(foundCount)
        scanCard.addView(scanMeta)
        scanProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = 0; progressTintList = android.content.res.ColorStateList.valueOf(colors.accent); progressBackgroundTintList = android.content.res.ColorStateList.valueOf(colors.stroke) }
        scanCard.addView(scanProgress, LinearLayout.LayoutParams(-1, dp(4)))
        scanButton = button("SCAN FOR 30 SECONDS", true) { startScan() }.apply { setPadding(0, dp(8), 0, dp(8)) }
        stopButton = button("STOP SCAN", false) { scanner.stop() }.apply { isEnabled = false }
        scanCard.addView(scanButton); scanCard.addView(stopButton)
        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, 0) }
        scanCard.addView(deviceList)
        scanTicker = object : Runnable { override fun run() {
            if (this@MainActivity::scanner.isInitialized && scanner.state == ScannerStateManager.State.SCANNING) {
                val left = (scanner.remainingMillis + 999) / 1000
                countdown.text = "00:${left.toString().padStart(2, '0')}"
                scanProgress.progress = ((30_000 - scanner.remainingMillis) * 100 / 30_000).toInt()
                mainHandler.postDelayed(this, 250)
            }
        } }

        section(page, "PHONE BLUETOOTH SERVICE", "This is a service hosted by your phone so the Pod can write diagnostic replies. It is separate from the Pod’s own service.")
        val serverCard = card(page)
        serverCard.addView(text("The service becomes ready after Android confirms registration.", 13, colors.secondary))
        serverButton = button("OPEN PHONE SERVICE", false) { if (server.state == GattServerReadiness.State.READY) server.close() else openServer() }
        serverCard.addView(serverButton)

        section(page, "CONNECTION", "Choose a discovered device first. Matching name/address is only a candidate, not proof of identity.")
        val connectCard = card(page)
        connectCard.addView(text("Connection is optional. Once connected, the app remains observe-only by default.", 13, colors.secondary))
        connectButton = button("CONNECT TO SELECTED DEVICE", true) { connectSelected() }.apply { isEnabled = false }
        connectCard.addView(connectButton)
        disconnectButton = button("DISCONNECT", false) { disconnect() }.apply { isEnabled = false }
        connectCard.addView(disconnectButton)

        section(page, "DIAGNOSTICS", "Recent events are shown here. Export includes scan and GATT details for review.")
        val logCard = card(page)
        recentLog = text("No events yet", 12, colors.secondary).apply { typeface = Typeface.MONOSPACE; maxLines = 8 }
        logScroll = ScrollView(this).apply { addView(recentLog); isVerticalScrollBarEnabled = true }
        logCard.addView(logScroll, LinearLayout.LayoutParams(-1, dp(132)))
        logCard.addView(button("EXPORT TXT + JSON", false) { showExportNotice() })

        section(page, "EXPLICIT TRANSMISSION", "These commands stay hidden until requested. Each send requires a confirmation.")
        val txCard = card(page)
        txCard.addView(button("NEW DEVICE · SHOW PIN", false) { confirmSend("Send the documented Show PIN handshake to the connected device?") { enqueue(TripperProtocol.handshakeShowPin); startKeepalive() } })
        txCard.addView(button("PREVIOUSLY PAIRED · RESUME", false) { confirmSend("Send the documented resume handshake, time sync and firmware pings?") {
            enqueue(TripperProtocol.handshakeResume); startKeepalive()
            val generation = keepaliveGeneration
            mainHandler.postDelayed({ if (generation == keepaliveGeneration && connection.state == ConnectionManager.State.CONNECTED) enqueue(TripperProtocol.setTimeNow()) }, 450)
            mainHandler.postDelayed({ if (generation == keepaliveGeneration && connection.state == ConnectionManager.State.CONNECTED) enqueue(TripperProtocol.pingFirmware) }, 850)
            mainHandler.postDelayed({ if (generation == keepaliveGeneration && connection.state == ConnectionManager.State.CONNECTED) enqueue(TripperProtocol.pingFirmware) }, 1250)
        } })
        txCard.addView(button("ENTER PIN", false) { requestPin() })
        page.addView(text("Experimental community protocol · test while parked · hardware compatibility is not verified", 11, colors.muted).apply { setPadding(0, dp(8), 0, 0) })
    }

    private fun refreshReadiness() {
        val missing = missingPermissions()
        val bt = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
        bluetoothValue.text = when { missing.isNotEmpty() -> "Permission needed"; adapter == null -> "BLE unavailable"; !bt -> "Bluetooth off"; else -> "Ready" }
        bluetoothValue.setTextColor(if (missing.isNotEmpty() || !bt) colors.warning else colors.good)
        if (::server.isInitialized) serverValue.text = server.statusMessage
    }

    private fun startScan() {
        if (!ensurePermissions()) return
        refreshReadiness()
        if (adapter?.isEnabled != true) { showBluetoothHelp(); return }
        selectedDevice = null; connectButton.isEnabled = false
        if (scanner.start()) {
            podValue.text = "Listening…"; podValue.setTextColor(colors.warning)
            mainHandler.removeCallbacks(scanTicker!!); mainHandler.post(scanTicker!!)
        } else toast(if (scanner.state == ScannerStateManager.State.SCANNING) "Already scanning" else "Scan could not start. Check the event details.")
    }

    private fun renderScan(state: ScannerStateManager.State, count: Int, remaining: Int) {
        scanDetail.text = when (state) {
            ScannerStateManager.State.STARTING -> "Android is preparing a short, low-latency scan."
            ScannerStateManager.State.SCANNING -> "Keep the ignition on and the phone near the Pod. Nearby results appear below as they are heard."
            ScannerStateManager.State.STOPPING -> "Stopping the current Bluetooth scan…"
            ScannerStateManager.State.COMPLETED -> "Scan complete. A missing result does not mean that the Pod is defective."
            ScannerStateManager.State.FAILED -> "Android could not complete the scan. Review the latest diagnostic event before retrying."
            ScannerStateManager.State.IDLE -> "Scan only while this screen is open. Results update as each nearby device is heard."
        }
        if (state == ScannerStateManager.State.STARTING) { deviceList.removeAllViews(); scanProgress.progress = 0 }
        scannerValue.text = when (state) {
            ScannerStateManager.State.STARTING -> "Starting…"
            ScannerStateManager.State.SCANNING -> "Scanning · ${(remaining + 999) / 1000}s left"
            ScannerStateManager.State.STOPPING -> "Stopping…"
            ScannerStateManager.State.COMPLETED -> "Complete"
            ScannerStateManager.State.FAILED -> "Failed · see recent events"
            ScannerStateManager.State.IDLE -> "Idle"
        }
        scannerValue.setTextColor(when (state) { ScannerStateManager.State.SCANNING, ScannerStateManager.State.STARTING, ScannerStateManager.State.STOPPING -> colors.warning; ScannerStateManager.State.FAILED -> colors.error; else -> colors.muted })
        scanButton.isEnabled = state !in setOf(ScannerStateManager.State.SCANNING, ScannerStateManager.State.STARTING, ScannerStateManager.State.STOPPING)
        stopButton.isEnabled = state == ScannerStateManager.State.SCANNING || state == ScannerStateManager.State.STARTING
        foundCount.text = "$count ${if (count == 1) "device" else "devices"} found"
        if (state != ScannerStateManager.State.SCANNING) { mainHandler.removeCallbacks(scanTicker!!); countdown.text = when (state) { ScannerStateManager.State.COMPLETED -> "DONE"; ScannerStateManager.State.FAILED -> "ERROR"; else -> "READY" } }
        if (state == ScannerStateManager.State.COMPLETED || state == ScannerStateManager.State.IDLE || state == ScannerStateManager.State.FAILED) {
            podValue.text = when { scanner.devices.any { it.isCandidate } -> "Candidate found"; scanner.devices.isNotEmpty() -> "No named candidate"; state == ScannerStateManager.State.COMPLETED -> "No devices heard"; state == ScannerStateManager.State.FAILED -> "Scan failed"; else -> "Not detected" }
            podValue.setTextColor(if (scanner.devices.any { it.isCandidate }) colors.good else if (state == ScannerStateManager.State.FAILED) colors.error else colors.muted)
            if (state == ScannerStateManager.State.COMPLETED) guidedStatus.text = when { scanner.devices.any { it.isCandidate } -> "A possible Tripper Pod candidate was found. Select it below if you want to inspect its GATT services."; scanner.devices.isNotEmpty() -> "Nearby Bluetooth devices were heard, but none matched the known Pod name/address. This does not mean the Pod is defective."; else -> "No Bluetooth devices were heard during this scan. Keep the ignition on, move closer, and try one more short scan." }
        }
    }

    private fun addDevice(result: ScanResult, item: ScannerStateManager.Device) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(11), dp(12), dp(11)); background = rounded(if (item.isCandidate) colors.match else colors.panel, 12); isClickable = true; isFocusable = true }
        val title = text(if (item.isCandidate) "POSSIBLE POD  ·  ${item.name}" else item.name, 14, if (item.isCandidate) colors.good else colors.text, true)
        row.addView(title)
        val seen = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(item.lastSeenMillis))
        val expected = when (item.expectedService) { true -> "Advertised"; false -> "Not advertised"; null -> "Unknown" }
        row.addView(text("${item.address}\nRSSI ${item.rssi} dBm  ·  Expected service $expected\nLast seen $seen", 12, colors.secondary).apply { setPadding(0, dp(4), 0, 0) })
        row.setOnClickListener {
            selectedDevice = result.device
            connectButton.isEnabled = connection.state !in setOf(ConnectionManager.State.CONNECTING, ConnectionManager.State.CONNECTED, ConnectionManager.State.DISCONNECTING) && ensurePermissions(false)
            for (i in 0 until deviceList.childCount) {
                val deviceRow = deviceList.getChildAt(i)
                deviceRow.background = rounded(if (deviceRow.tag == selectedDevice?.address) colors.selected else if (deviceRow.tag == item.address && item.isCandidate) colors.match else colors.panel, 12)
            }
            guidedStatus.text = "Selected ${item.name} (${item.address}). Selecting a device never connects automatically."
            logger.add("DEVICE_SELECTED", "", "address=${item.address} name=${item.name} rssi=${item.rssi} expectedService=$expected")
        }
        row.tag = item.address
        val index = (0 until deviceList.childCount).firstOrNull { deviceList.getChildAt(it).tag == item.address }
        if (index == null) deviceList.addView(row, 0) else deviceList.removeViewAt(index).also { deviceList.addView(row, index) }
        podValue.text = if (item.isCandidate) "Candidate nearby" else if (podValue.text == "Not detected") "Nearby devices heard" else podValue.text
        if (item.isCandidate) podValue.setTextColor(colors.good)
    }

    private fun openServer() {
        if (!ensurePermissions()) return
        if (adapter?.isEnabled != true) { showBluetoothHelp(); return }
        server.open(btManager)
    }

    private fun connectSelected() {
        if (!ensurePermissions()) return
        val device = selectedDevice ?: run { toast("Select a discovered device first"); return }
        if (connection.state == ConnectionManager.State.CONNECTING || connection.state == ConnectionManager.State.CONNECTED) return
        cancelQueuedWrites(); characteristic = null
        safeTransition(ConnectionManager.State.CONNECTING)
        connectionValue.text = "Connecting to selected device…"
        if (!client.connect(device)) { safeTransition(ConnectionManager.State.FAILED); connectionValue.text = "Could not start connection · see recent events" }
    }

    private fun disconnect() {
        keepaliveOn = false
        cancelQueuedWrites()
        if (connection.state == ConnectionManager.State.CONNECTED || connection.state == ConnectionManager.State.CONNECTING) safeTransition(ConnectionManager.State.DISCONNECTING)
        client.disconnect()
        characteristic = null
        connectionValue.text = "Disconnecting…"
    }

    private fun renderConnection(value: String) {
        val active = value == "CONNECTING" || value == "CONNECTED" || value == "DISCONNECTING"
        connectButton.isEnabled = !active && selectedDevice != null && missingPermissions().isEmpty()
        disconnectButton.isEnabled = value == "CONNECTED" || value == "CONNECTING"
        connectionValue.text = when (value) {
            "CONNECTED" -> "Connected · checking services…"
            "CONNECTING" -> "Connecting…"
            "DISCONNECTING" -> "Disconnecting…"
            "FAILED" -> "Connection failed · see recent events"
            else -> "Disconnected"
        }
        connectionValue.setTextColor(if (value == "CONNECTED") colors.good else if (value == "FAILED") colors.error else colors.muted)
    }

    private fun runGuidedStep() {
        when (guidedStage) {
            0 -> {
                guidedStatus.text = "Step 1 of 4 · Checking Bluetooth permissions. Grant only the Bluetooth access requested by Android."
                if (!ensurePermissions()) return
                guidedStage = 1; guidedButton.text = "CHECK BLUETOOTH"
            }
            1 -> {
                guidedStatus.text = "Step 2 of 4 · Checking that this phone has BLE and Bluetooth is switched on."
                if (adapter == null || adapter?.bluetoothLeScanner == null) { guidedStatus.text = "BLE scanning is not available on this phone."; return }
                if (adapter?.isEnabled != true) { showBluetoothHelp(); return }
                guidedStage = 2; guidedButton.text = "OPEN PHONE SERVICE"
                bluetoothValue.text = "Ready"; bluetoothValue.setTextColor(colors.good)
            }
            2 -> {
                guidedStatus.text = "Step 3 of 4 · Opening the phone’s local diagnostic service. Wait for Android to confirm it is ready. This is separate from the Pod’s service."
                if (server.state == GattServerReadiness.State.READY) { guidedStage = 3; guidedButton.text = "START 30-SECOND SCAN"; return }
                if (server.state == GattServerReadiness.State.IDLE || server.state == GattServerReadiness.State.FAILED) server.open(btManager)
                if (server.state == GattServerReadiness.State.READY) { guidedStage = 3; guidedButton.text = "START 30-SECOND SCAN" }
            }
            3 -> {
                guidedStage = 4; guidedButton.text = "SCAN AGAIN"
                guidedStatus.text = "Step 4 of 4 · Keep the motorcycle ignition ON and the phone close to the Tripper Pod. The scan stops automatically after 30 seconds."
                startScan()
            }
            else -> { guidedStage = 3; guidedButton.text = "START 30-SECOND SCAN"; runGuidedStep() }
        }
    }

    private fun requestBluetoothPermissions() {
        val missing = missingPermissions()
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
    }

    private fun missingPermissions(): List<String> = permissions.filter { Build.VERSION.SDK_INT >= 23 && checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    private fun ensurePermissions(prompt: Boolean = true): Boolean {
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            val names = missing.joinToString { permission -> when (permission) {
                Manifest.permission.BLUETOOTH_SCAN -> "Nearby devices (scan)"
                Manifest.permission.BLUETOOTH_CONNECT -> "Nearby devices (connect)"
                Manifest.permission.BLUETOOTH_ADVERTISE -> "Nearby devices (host phone service)"
                Manifest.permission.ACCESS_FINE_LOCATION -> "Location (required by Android 6–11 for BLE scanning)"
                else -> permission.substringAfterLast('.')
            } }
            logger.add("PERMISSION_MISSING", "", names)
            if (prompt) { guidedStatus.text = "Permission needed: $names. Tap Grant when Android asks, then continue."; requestBluetoothPermissions() }
            return false
        }
        return true
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) {
            val denied = missingPermissions()
            logger.add(if (denied.isEmpty()) "PERMISSIONS_GRANTED" else "PERMISSIONS_DENIED", "", denied.joinToString())
            refreshReadiness()
            if (denied.isEmpty()) { guidedStatus.text = "Bluetooth permissions are ready. Continue the guided check."; if (guidedStage == 0) { guidedStage = 1; guidedButton.text = "CHECK BLUETOOTH" } }
            else guidedStatus.text = "Still missing: ${denied.joinToString { it.substringAfterLast('.') }}. Grant access in Android Settings and retry."
        }
    }

    override fun onResume() { super.onResume(); if (::bluetoothValue.isInitialized) refreshReadiness() }

    private fun showBluetoothHelp() = AlertDialog.Builder(this).setTitle("Turn Bluetooth on").setMessage("Switch Bluetooth on in Android Settings, return here, and retry. The app cannot turn Bluetooth on for you.").setPositiveButton("OK", null).show()
    private fun showExportNotice() = AlertDialog.Builder(this).setTitle("Share diagnostic logs?").setMessage("The export contains nearby Bluetooth names and addresses, signal strength, service UUIDs, device details and connection events. It contains no GPS coordinates. Review the files before sharing.").setNegativeButton("Cancel", null).setPositiveButton("Export") { _, _ -> logger.export(diagnosticSnapshot()) }.show()

    private fun diagnosticSnapshot(): JSONObject {
        val missing = missingPermissions()
        val devices = JSONArray()
        if (::scanner.isInitialized) scanner.devices.forEach { d ->
            devices.put(JSONObject().put("name", d.name).put("address", d.address).put("rssi", d.rssi).put("lastSeenMillis", d.lastSeenMillis)
                .put("advertisedServiceUuids", JSONArray(d.advertisedServices)).put("possiblePodCandidate", d.isCandidate)
                .put("expectedServiceAdvertised", d.expectedService?.toString() ?: "unknown"))
        }
        val bluetooth = runCatching { if (adapter == null) "unavailable" else if (adapter?.isEnabled == true) "enabled" else "disabled" }.getOrDefault("permission unavailable")
        val version = appVersion()
        return JSONObject()
            .put("applicationVersion", version)
            .put("androidVersion", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            .put("manufacturer", Build.MANUFACTURER)
            .put("model", Build.MODEL)
            .put("bluetoothAdapterAvailable", adapter != null)
            .put("bluetoothState", bluetooth)
            .put("permissionState", if (missing.isEmpty()) "granted" else "missing: ${missing.joinToString { it.substringAfterLast('.') }}")
            .put("scannerState", if (::scanner.isInitialized) scanner.state.name else "uninitialized")
            .put("scanStartTimestamp", if (::logger.isInitialized) "recorded in SCAN_START event" else "unknown")
            .put("scanTimeoutSeconds", 30)
            .put("serverState", if (::server.isInitialized) server.state.name else "uninitialized")
            .put("connectionState", if (::connection.isInitialized) connection.state.name else "uninitialized")
            .put("discoveredDeviceCount", devices.length())
            .put("devices", devices)
            .put("privacy", "No GPS coordinates or unrelated personal data are collected")
    }

    @Suppress("DEPRECATION")
    private fun appVersion(): String = runCatching {
        if (Build.VERSION.SDK_INT >= 33) packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0)).versionName
        else packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrNull() ?: "unknown"

    private fun requestPin() {
        val input = android.widget.EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT; filters = arrayOf(InputFilter.LengthFilter(6)); hint = "PIN (1–6 printable characters)" }
        AlertDialog.Builder(this).setTitle("Confirm Pod PIN").setView(input).setNegativeButton("Cancel", null).setPositiveButton("Transmit") { _, _ -> runCatching { enqueue(TripperProtocol.pin(input.text.toString())) }.onFailure { toast(it.message ?: "Invalid PIN") } }.show()
    }

    private fun startKeepalive() {
        if (keepaliveOn) return
        keepaliveOn = true
        val token = ++keepaliveGeneration
        val tick = object : Runnable { override fun run() {
            if (!keepaliveOn || token != keepaliveGeneration || characteristic == null || connection.state != ConnectionManager.State.CONNECTED) return
            if (!busy && queue.isEmpty) enqueue(TripperProtocol.pingFirmware)
            mainHandler.postDelayed(this, 2000)
        } }
        mainHandler.postDelayed(tick, 2000)
    }

    private fun enqueue(bytes: ByteArray) {
        if (characteristic == null || connection.state != ConnectionManager.State.CONNECTED) { toast("Connect and discover the target characteristic first"); return }
        queue.add(queue.session, bytes); logger.add("TX_QUEUED", "TX", PacketEncoder.hex(bytes)); drain()
    }

    private fun drain() {
        if (busy || queue.isEmpty || connection.state != ConnectionManager.State.CONNECTED) return
        val ch = characteristic ?: return
        val bytes = queue.take(queue.session) ?: return; busy = true
        val generation = ++writeGeneration
        val accepted = client.write(ch, bytes)
        logger.add("GATT_WRITE", "TX", "accepted=$accepted bytes=${PacketEncoder.hex(bytes)}")
        if (!accepted) { busy = false; writeGeneration++; logger.add("GATT_WRITE_FAILED", "TX", "Write was rejected by Android"); return }
        mainHandler.postDelayed({ if (busy && generation == writeGeneration && connection.state == ConnectionManager.State.CONNECTED) { busy = false; logger.add("WRITE_CALLBACK_TIMEOUT", "TX", "continuing after 1 s safety timeout"); drain() } }, 1000)
    }

    private fun cancelQueuedWrites() {
        queue.cancel(); busy = false; writeGeneration++; keepaliveOn = false; keepaliveGeneration++
        if (::logger.isInitialized) logger.add("WRITE_QUEUE_CANCELLED", "", "Queued writes cancelled for disconnect or session change")
    }

    private fun confirmSend(message: String, action: () -> Unit) {
        if (characteristic == null || connection.state != ConnectionManager.State.CONNECTED) { toast("Connect and discover the Tripper service first"); return }
        AlertDialog.Builder(this).setTitle("Confirm transmission").setMessage(message).setNegativeButton("Cancel", null).setPositiveButton("Transmit") { _, _ -> action() }.show()
    }

    private fun safeTransition(next: ConnectionManager.State) = runCatching { connection.transition(next) }.onFailure { logger.add("CONNECTION_STATE_ERROR", "", it.message) }

    private fun appendLog(line: String) {
        if (!::recentLog.isInitialized) return
        val text = (recentLog.text.toString().takeUnless { it == "No events yet" }.orEmpty() + "\n" + line).trim().takeLast(7000)
        recentLog.text = text
        logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun section(parent: LinearLayout, title: String, subtitle: String) {
        parent.addView(text(title, 12, colors.accent, true).apply { setPadding(0, dp(20), 0, dp(4)); letterSpacing = .08f })
        parent.addView(text(subtitle, 12, colors.muted).apply { setPadding(0, 0, 0, dp(9)) })
    }

    private fun card(parent: LinearLayout, color: Int = colors.panel): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(15), dp(14), dp(15), dp(14)); background = rounded(color, 16)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) }
        parent.addView(this)
    }

    private fun statusRow(parent: LinearLayout, name: String, value: String, last: Boolean = false): TextView {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(9), 0, dp(9)) }
        val label = text(name, 13, colors.secondary)
        val valueView = text(value, 13, colors.text, true).apply { gravity = Gravity.END; maxLines = 2 }
        row.addView(label, LinearLayout.LayoutParams(0, -2, 1f)); row.addView(valueView, LinearLayout.LayoutParams(0, -2, 1.25f))
        parent.addView(row)
        if (!last) parent.addView(View(this).apply { setBackgroundColor(colors.stroke) }, LinearLayout.LayoutParams(-1, dp(1)))
        return valueView
    }

    private fun button(label: String, primary: Boolean, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 12f; isAllCaps = false; typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) colors.background else colors.text)
        background = rounded(if (primary) colors.accent else colors.button, 11)
        minHeight = dp(48); setPadding(dp(12), 0, dp(12), 0)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        setOnClickListener { action() }
    }

    private fun text(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
        setLineSpacing(dp(2).toFloat(), 1f)
    }

    private fun rounded(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun stateColor(state: GattServerReadiness.State) = when (state) { GattServerReadiness.State.READY -> colors.good; GattServerReadiness.State.OPENING, GattServerReadiness.State.REGISTERING -> colors.warning; GattServerReadiness.State.FAILED -> colors.error; else -> colors.muted }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        keepaliveOn = false
        if (::scanner.isInitialized) scanner.stop()
        if (::client.isInitialized) client.disconnect(force = true)
        if (::server.isInitialized) server.close()
        cancelQueuedWrites()
        super.onDestroy()
    }

    companion object { private const val REQUEST_PERMISSIONS = 10 }
}

private object Palette {
    val background = Color.rgb(10, 15, 20)
    val panel = Color.rgb(20, 28, 36)
    val panelRaised = Color.rgb(24, 35, 43)
    val button = Color.rgb(37, 49, 59)
    val stroke = Color.rgb(48, 63, 73)
    val text = Color.rgb(237, 244, 245)
    val secondary = Color.rgb(187, 201, 206)
    val muted = Color.rgb(132, 151, 159)
    val accent = Color.rgb(83, 226, 190)
    val good = Color.rgb(104, 224, 156)
    val warning = Color.rgb(250, 196, 91)
    val error = Color.rgb(255, 116, 116)
    val match = Color.rgb(19, 52, 48)
    val selected = Color.rgb(27, 74, 67)
}

