package com.huntertrip.tester

import android.Manifest
import android.annotation.SuppressLint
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
import android.widget.EditText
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

@SuppressLint("MissingPermission") // UI checks runtime Bluetooth permissions and handles SecurityException at platform calls.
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
    private var passiveTimeline: TextView? = null
    private var passivePayloadInspector: TextView? = null
    private var passiveOverview: TextView? = null
    private var passiveDeviceList: LinearLayout? = null
    private var passiveConnectButton: Button? = null
    private var passiveClientDetails: TextView? = null
    private var passiveServiceDetails: TextView? = null
    private var passiveServerDetails: TextView? = null
    private var passivePayloadHex: String? = null
    private var passiveObservationValue: TextView? = null
    private var guidedObservationTimer: TextView? = null
    private var guidedChecklist: LinearLayout? = null
    private var guidedDeviceList: LinearLayout? = null
    private var guidedStartObservationButton: Button? = null
    private var guidedStopObservationButton: Button? = null
    private var passiveObservationTicker: Runnable? = null
    private var startObservationButton: Button? = null
    private var stopObservationButton: Button? = null
    private var selectedDevice: BluetoothDevice? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    private val queue = SessionWriteQueue<ByteArray> { ObserveOnlyCommandGuard.mayEnqueueApplicationCommand() }
    private val hardwareTestRunner = HardwareTestRunner()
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
        @Suppress("DEPRECATION")
        val retainedLogger = lastNonConfigurationInstance as? DiagnosticLogger
        logger = retainedLogger
            ?: DiagnosticLogger(applicationContext) { }
        logger.bindChanged { line -> runOnUiThread {
            if (::recentLog.isInitialized) appendLog(line)
            renderPassiveTimeline()
            updateObservationUi()
            refreshGuidedChecklistUi()
        } }
        connection = ConnectionManager { state -> runOnUiThread { renderConnection(state.name) } }
        scanner = BleScanner(adapter, { category, direction, details -> logger.note(category, "$direction ${details.orEmpty()}") },
            { state, count, remaining -> runOnUiThread { renderScan(state, count, remaining) } },
            { result, item -> runOnUiThread { addDevice(result, item) } }, observe = { event -> logger.record(event) })
        client = BleClient(this, { category, direction, details ->
            logger.note(category, "$direction ${details.orEmpty()}")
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
                if (category == "GATT_CONNECT_TIMEOUT" || category == "SERVICE_DISCOVERY_TIMEOUT" || category == "SERVICE_DISCOVERY_FAILED") {
                    keepaliveOn = false; cancelQueuedWrites(); safeTransition(ConnectionManager.State.FAILED); characteristic = null
                    connectionValue.text = if (category == "SERVICE_DISCOVERY_FAILED") "Service discovery failed · see lifecycle events" else "Connection timed out · see lifecycle events"
                }
                updateObservationUi()
                if (category == "SERVICES_DISCOVERED") connectionValue.text = if (details?.contains("status=0") == true) "Service discovery complete · checking Tripper service" else "Service discovery failed · $details"
                if (category == "TARGET_CHARACTERISTIC_MISSING" || category == "TARGET_SERVICE_MISSING") connectionValue.text = "Connected, but Tripper service was not found"
            }
        }, servicesReady = { _, ch -> runOnUiThread { characteristic = ch; if (::connectionValue.isInitialized) connectionValue.text = "Connected · Tripper service ready · observe only"; updatePassiveOverview(); updateObservationUi() } }, observe = { event ->
            logger.record(event)
            if ((event.eventType == "REMOTE_CLIENT_DISCONNECTED" || event.eventType == "REMOTE_CLIENT_CONNECTION_FAILED") && logger.observationSnapshot().state == ObservationState.OBSERVING) {
                logger.interruptObservation("remote_client_disconnected")
                runOnUiThread { stopObservationTicker(); updateObservationUi() }
            }
        })
        server = BleServer(this, { category, direction, details -> logger.note(category, "$direction ${details.orEmpty()}") }, changed = { state, message ->
            runOnUiThread {
                if (::serverValue.isInitialized) { serverValue.text = message; serverValue.setTextColor(stateColor(state)) }
                updatePassiveOverview()
                if (state == GattServerReadiness.State.FAILED && logger.observationSnapshot().state == ObservationState.OBSERVING) {
                    logger.failObservation("local_gatt_server_failed")
                    stopObservationTicker()
                }
                updateObservationUi()
                when (state) {
                    GattServerReadiness.State.OPENING, GattServerReadiness.State.REGISTERING -> { if (::serverButton.isInitialized) { serverButton.text = "REGISTERING PHONE SERVICE…"; serverButton.isEnabled = false }; if (::guidedButton.isInitialized) { guidedButton.text = "WAITING FOR PHONE SERVICE…"; guidedButton.isEnabled = false } }
                    GattServerReadiness.State.READY -> { if (::serverButton.isInitialized) { serverButton.text = "CLOSE PHONE SERVICE"; serverButton.isEnabled = true }; if (::guidedButton.isInitialized) { guidedStage = 3; guidedButton.text = "START 30-SECOND SCAN"; guidedButton.isEnabled = true; guidedStatus.text = "Phone-side diagnostic service is ready. Continue with a short scan." } }
                    GattServerReadiness.State.FAILED -> { if (::serverButton.isInitialized) { serverButton.text = "RETRY PHONE SERVICE"; serverButton.isEnabled = true }; if (::guidedButton.isInitialized) { guidedButton.text = "RETRY PHONE SERVICE"; guidedButton.isEnabled = true } }
                    GattServerReadiness.State.IDLE -> if (::serverButton.isInitialized) { serverButton.text = "OPEN PHONE SERVICE"; serverButton.isEnabled = true }
                }
            }
        }, observe = { event -> logger.record(event) })
        refreshReadiness()
        if (missingPermissions().isNotEmpty()) requestBluetoothPermissions()
        logger.add("APP_START", "", "version=${appVersion()} observeOnly=true applicationCommandsTransmitted=false")
    }

    private fun buildDashboard() {
        val scroll = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(colors.background) }
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(28)); setBackgroundColor(colors.background) }
        scroll.addView(page)
        setContentView(scroll)

        page.addView(text("HUNTERTRIP TESTER", 23, colors.text, true))
        page.addView(text("VERSION 0.5.0  ·  OBSERVE-ONLY DIAGNOSTICS", 11, colors.muted, true).apply { letterSpacing = .12f; setPadding(0, dp(3), 0, dp(14)) })
        page.addView(button("OPEN PASSIVE OBSERVATION", true) { buildPassiveObservationScreen() })
        page.addView(button("GUIDED FIELD TEST", false) { buildGuidedTestScreen() })
        page.addView(button("OFFLINE PACKET TOOLS + SIMULATOR", false) { buildOfflineToolsScreen() })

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

        section(page, "PHASE 0.3 SAFETY", "This build is a passive observer. Application-level packet writes are disabled at both queue and GATT boundaries.")
        val safetyCard = card(page, colors.match)
        safetyCard.addView(text("OBSERVE ONLY · COMMAND TRANSMISSION LOCKED", 14, colors.good, true))
        safetyCard.addView(text("The previous protocol definitions remain in source for reference, but no Show PIN, Resume, PIN, time, ping, keepalive, or experimental application command can be enqueued or written in this phase.", 13, colors.secondary).apply { setPadding(0, dp(5), 0, 0) })
    }

    private fun buildPassiveObservationScreen() {
        val scroll = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(colors.background) }
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(14), dp(20), dp(28)); setBackgroundColor(colors.background) }
        scroll.addView(page); setContentView(scroll)
        page.addView(button("← BACK TO DASHBOARD", false) { buildDashboard() })
        page.addView(text("PASSIVE OBSERVATION", 23, colors.text, true).apply { setPadding(0, dp(14), 0, dp(2)) })
        page.addView(text("v0.5.0 · observe-only; no application-level commands, automatic reads, notification subscriptions, advertising, or reconnect loops", 12, colors.good, true))
        page.addView(text("Role labels describe which Android GATT endpoint received the callback; they do not prove application-level data direction.", 12, colors.muted).apply { setPadding(0, dp(6), 0, dp(14)) })

        section(page, "CONNECTION OVERVIEW", "Live state of the BLE adapter, scan, remote client and phone-side local server.")
        passiveOverview = text("", 13, colors.secondary).apply { typeface = Typeface.MONOSPACE; setLineSpacing(dp(4).toFloat(), 1f) }
        card(page).addView(passiveOverview)
        passiveObservationValue = text("Observation not started", 13, colors.secondary).apply { setPadding(0, dp(10), 0, dp(2)) }
        page.addView(passiveObservationValue)

        section(page, "OBSERVATION CONTROLS", "Starting observation opens the local GATT server if needed. No advertising or Pod state changes are initiated.")
        val controls = card(page)
        startObservationButton = button("START OBSERVATION", true) { startPassiveObservation() }.also(controls::addView)
        stopObservationButton = button("STOP OBSERVATION", false) { stopPassiveObservation() }.also(controls::addView)
        controls.addView(button("START 30-SECOND SCAN", false) { startScan() })
        controls.addView(button("STOP SCAN", false) { scanner.stop() })
        controls.addView(button("OPEN PHONE GATT SERVER", false) { openServer() })
        passiveConnectButton = button("CONNECT TO SELECTED DEVICE", false) { connectSelected() }.apply { isEnabled = selectedDevice != null }
        controls.addView(passiveConnectButton)
        controls.addView(button("DISCONNECT REMOTE CLIENT", false) { disconnect() })
        controls.addView(button("EXPORT TXT + JSON", false) { showExportNotice() })

        section(page, "DISCOVERED DEVICES", "Select a device explicitly; scan results never connect automatically.")
        passiveDeviceList = card(page)
        if (scanner.devices.isEmpty()) passiveDeviceList?.addView(text("No scan results yet.", 13, colors.muted))
        else scanner.devices.forEach { item -> renderPassiveDevice(item.name, item.address, item.rssi, item.expectedService) }

        section(page, "PHONE → TRIPPER POD", "Remote GATT client role. Connection and service discovery are transport observations only.")
        val clientCard = card(page)
        passiveClientDetails = text("", 12, colors.secondary).apply { setLineSpacing(dp(4).toFloat(), 1f) }
        clientCard.addView(passiveClientDetails)
        passiveServiceDetails = text("No remote services discovered yet.", 11, colors.secondary).apply { typeface = Typeface.MONOSPACE; setLineSpacing(dp(3).toFloat(), 1f); setPadding(0, dp(8), 0, 0) }
        clientCard.addView(passiveServiceDetails)
        clientCard.addView(button("OPEN READ-ONLY GATT INSPECTOR", false) { buildGattInspectionScreen() })

        section(page, "TRIPPER POD → PHONE SERVER", "Local server role. A peer connection callback is not proof of protocol communication.")
        val localCard = card(page)
        passiveServerDetails = text("", 12, colors.secondary).apply { setLineSpacing(dp(4).toFloat(), 1f) }
        localCard.addView(passiveServerDetails)

        section(page, "PAYLOAD INSPECTOR", "Captured bytes are raw hex only. No payload is decoded or validated as a protocol packet in this phase.")
        val payloadCard = card(page)
        val payloadInspector = text("No payload observed", 12, colors.secondary).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        payloadInspector.tag = "payload_inspector"
        passivePayloadInspector = payloadInspector
        payloadCard.addView(payloadInspector)
        payloadCard.addView(button("COPY LATEST PAYLOAD HEX", false) {
            val content = passivePayloadHex
            if (content.isNullOrEmpty()) toast("No payload bytes to copy")
            else { (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Observed payload hex", content)); toast("Payload hex copied") }
        })

        section(page, "ROLE-SEPARATED EVENT TIMELINE", "Newest callback entries appear below. The combined export preserves chronological ordering.")
        passiveTimeline = text("No observation events yet.", 11, colors.secondary).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        card(page).addView(passiveTimeline)
        updatePassiveOverview(); renderPassiveTimeline(); updateObservationUi()
    }

    private fun buildGattInspectionScreen() {
        val scroll = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(colors.background) }
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(14), dp(20), dp(28)); setBackgroundColor(colors.background) }
        scroll.addView(page); setContentView(scroll)
        page.addView(button("← PASSIVE OBSERVATION", false) { buildPassiveObservationScreen() })
        page.addView(text("GATT DISCOVERY INSPECTOR", 22, colors.text, true).apply { setPadding(0, dp(14), 0, dp(8)) })
        val safety = card(page, colors.match)
        safety.addView(text("READ ONLY · DISCOVERY CALLBACK DATA", 14, colors.good, true))
        safety.addView(text("This screen only displays what Android already discovered. It does not read attributes, write characteristics or descriptors, subscribe to notifications, or change the remote GATT configuration.", 13, colors.secondary))
        val events = logger.snapshotEvents().filter { it.role == ObservationRole.REMOTE_CLIENT }
        val selectedName = selectedDevice?.let { runCatching { it.name }.getOrNull() }.orEmpty().ifBlank { "Unknown device" }
        val selectedAddress = selectedDevice?.let { runCatching { it.address }.getOrNull() }.orEmpty()
        section(page, "DEVICE", "Selected remote GATT peer")
        card(page).addView(text("$selectedName\n$selectedAddress\nRemote client state: ${if (::client.isInitialized) client.lifecycleState else "UNAVAILABLE"}", 13, colors.secondary).apply { typeface = Typeface.MONOSPACE })
        val services = events.filter { it.eventType == "REMOTE_SERVICE_DISCOVERED" }
        if (services.isEmpty()) {
            card(page).addView(text("No services discovered yet. Connect to a selected device and wait for Android service discovery.", 13, colors.muted))
        }
        services.forEachIndexed { index, service ->
            val uuid = service.metadata["service_uuid"].orEmpty()
            val serviceCard = card(page)
            serviceCard.addView(text("SERVICE ${index + 1} · ${if (service.metadata["primary"] == "true") "PRIMARY" else "SECONDARY / UNKNOWN"}", 11, colors.accent, true))
            serviceCard.addView(text(uuid, 12, colors.text, true).apply { typeface = Typeface.MONOSPACE; setPadding(0, dp(4), 0, dp(8)) })
            val characteristics = events.filter { it.eventType == "REMOTE_CHARACTERISTIC_DISCOVERED" && it.metadata["service_uuid"].equals(uuid, true) }
            characteristics.forEach { characteristicEvent ->
                val m = characteristicEvent.metadata
                val flags = listOf("READ" to "read", "WRITE" to "write", "WRITE WITHOUT RESPONSE" to "write_without_response", "NOTIFY" to "notify", "INDICATE" to "indicate")
                    .joinToString(" · ") { (label, key) -> "$label ${if (m[key] == "true") "SUPPORTED" else "UNAVAILABLE"}" }
                serviceCard.addView(text("  CHARACTERISTIC\n  ${m["characteristic_uuid"]}\n  Properties ${m["properties_hex"]}\n  $flags\n  Permissions: read=${m["permission_read"]} · write=${m["permission_write"]}\n  Descriptors: ${m["descriptor_count"] ?: m["descriptor_uuids"].orEmpty().split(',').count { it.isNotBlank() }}", 11, colors.secondary).apply { typeface = Typeface.MONOSPACE; setPadding(dp(4), dp(6), 0, dp(6)) })
                events.filter { it.eventType == "REMOTE_DESCRIPTOR_DISCOVERED" && it.metadata["service_uuid"].equals(uuid, true) && it.metadata["characteristic_uuid"].equals(m["characteristic_uuid"], true) && (it.metadata["characteristic_instance_id"] == null || it.metadata["characteristic_instance_id"] == m["instance_id"]) }
                    .forEach { descriptor -> serviceCard.addView(text("    DESCRIPTOR ${descriptor.metadata["descriptor_uuid"]} · permissions ${descriptor.metadata["permissions"] ?: "unavailable"}", 10, colors.muted).apply { typeface = Typeface.MONOSPACE }) }
            }
            if (characteristics.isEmpty()) serviceCard.addView(text("No characteristics reported for this service.", 11, colors.muted))
        }
        page.addView(button("EXPORT REPORTS", false) { showExportNotice() })
    }

    private fun buildGuidedTestScreen() {
        val scroll = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(colors.background) }
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(14), dp(20), dp(28)); setBackgroundColor(colors.background) }
        scroll.addView(page); setContentView(scroll)
        page.addView(button("← DASHBOARD", false) { buildDashboard() })
        page.addView(text("GUIDED FIELD TEST", 23, colors.text, true).apply { setPadding(0, dp(14), 0, dp(4)) })
        val warning = card(page, colors.match)
        warning.addView(text("OBSERVE-ONLY MODE", 15, colors.good, true))
        warning.addView(text("No application commands are transmitted. The phone does not advertise its local GATT service in this build. Android exposes application-visible GATT callbacks only; this is not over-the-air link-layer capture.", 13, colors.secondary))
        section(page, "1 · FIND THE POD", "Scan, then tap a candidate below to select it. Selection does not connect automatically.")
        page.addView(button("SCAN FOR 30 SECONDS", true) { startScan() })
        guidedDeviceList = card(page)
        scanner.devices.forEach(::renderGuidedDevice)
        if (scanner.devices.isEmpty()) guidedDeviceList?.addView(text("No scan results yet.", 13, colors.muted))
        page.addView(button("CONNECT TO SELECTED DEVICE", false) { connectSelected() }.apply { isEnabled = selectedDevice != null && connection.state !in setOf(ConnectionManager.State.CONNECTING, ConnectionManager.State.CONNECTED) })
        section(page, "2 · PREPARE PHONE-SIDE OBSERVER", "The phone GATT server is registered locally. It is not advertised by this build.")
        page.addView(button("OPEN PHONE GATT SERVER", false) { openServer() })
        section(page, "3 · PASSIVE OBSERVATION", "Wait for remote service discovery. Start and stop explicitly; the remote GATT connection stays open when the observation stops.")
        guidedObservationTimer = text("NOT STARTED", 25, colors.text, true).apply { typeface = Typeface.MONOSPACE; setPadding(0, dp(6), 0, dp(6)) }
        page.addView(guidedObservationTimer)
        guidedStartObservationButton = button("START OBSERVATION", true) { startPassiveObservation() }.also(page::addView)
        guidedStopObservationButton = button("STOP OBSERVATION", false) { stopPassiveObservation() }.also(page::addView)
        page.addView(button("EXPORT JSON + TXT + SUMMARY", false) { showExportNotice() })
        page.addView(button("OPEN OFFLINE PACKET ANALYSIS", false) { buildOfflineToolsScreen() })
        section(page, "EVIDENCE CHECKLIST", "A step is marked complete only when its corresponding callback or action appears in this app session.")
        guidedChecklist = card(page)
        val checklist = guidedChecklist!!
        refreshHardwareChecklist()
        hardwareTestRunner.snapshot().forEach { step -> checklist.addView(text("${step.title}\n${step.status}${step.evidence?.let { " · $it" }.orEmpty()}", 13, colors.text).apply { setPadding(0, dp(7), 0, dp(7)) }) }
        section(page, "FIELD SEQUENCE", "Ignition ON → scan/select → connect/discover → start a 90-second window → stop → export.")
        page.addView(text("Keep the phone near the Pod. Do not press any PIN, Resume, time, ping, keepalive or experimental control. Physical results depend on the actual field session.", 13, colors.secondary))
    }

    private fun buildOfflineToolsScreen() {
        val scroll = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(colors.background) }
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(14), dp(20), dp(28)); setBackgroundColor(colors.background) }
        scroll.addView(page); setContentView(scroll)
        page.addView(button("← DASHBOARD", false) { buildDashboard() })
        page.addView(text("OFFLINE PACKET TOOLS", 23, colors.text, true).apply { setPadding(0, dp(14), 0, dp(4)) })
        page.addView(text("SIMULATION · no Bluetooth device is contacted. Synthetic sessions are not included in hardware exports.", 12, colors.good, true))
        val input = EditText(this).apply { hint = "Hex bytes, e.g. 31 32 33 34 35 36 37 38 39 29 B1"; inputType = InputType.TYPE_CLASS_TEXT; minLines = 2; setTextColor(colors.text); setHintTextColor(colors.muted); setBackgroundColor(colors.panelRaised); setPadding(dp(12), dp(10), dp(12), dp(10)) }
        card(page).addView(input)
        val result = text("Enter hex to inspect bytes, length, duplicates, frequencies and CRC hypothesis.", 12, colors.secondary).apply { typeface = Typeface.MONOSPACE; setPadding(0, dp(8), 0, dp(8)) }
        page.addView(button("ANALYZE HEX + CRC HYPOTHESIS", true) {
            result.text = runCatching {
                val bytes = PacketCodec.parseHex(input.text.toString())
                val analysis = ProtocolAnalyzer.analyze(listOf(PacketCodec.toHex(bytes)))
                val crc = if (bytes.size >= 2) PacketCodec.verifyTrailingBigEndianCrc(bytes).toJson().toString(2) else "CRC candidate unavailable: at least 2 bytes required"
                "Length: ${bytes.size} bytes\nHex: ${PacketCodec.toHex(bytes)}\nAnalysis: ${analysis.toJson()}\nCRC hypothesis only:\n$crc"
            }.getOrElse { "Input error: ${it.message}" }
        })
        page.addView(result)
        section(page, "SIMULATED SCENARIOS", "These examples are marked SIMULATION and never reach the physical GATT client or hardware report.")
        SimulationScenario.values().forEach { scenario ->
            page.addView(button("RUN ${scenario.name.replace('_', ' ')}", false) {
                val run = SimulationEngine.run(scenario)
                result.text = "${run.label} · session=${run.sessionId}\nscenario=${run.scenario}\nevents=${run.events.size}\npackets=${run.packets.size}\n" + run.events.joinToString("\n") { "${it.timestamp} ${it.role} ${it.eventType} ${it.rawPayloadHex.orEmpty()}" }
                Toast.makeText(this, "Offline simulation complete; no hardware contacted", Toast.LENGTH_SHORT).show()
            })
        }
        section(page, "EVIDENCE AND COMMAND SAFETY", "Protocol format and CRC remain unverified research hypotheses.")
        card(page, colors.match).addView(text("${ProtocolResearch.findings.joinToString("\n") { "${it.key}: ${it.evidence}" }}\n\n${ProtocolResearch.commands.size} command registry entries · all DISABLED for live transmission. Observe-only guard: ${if (ObserveOnlyCommandGuard.mayWriteApplicationCommand()) "ERROR" else "LOCKED"}.", 12, colors.secondary).apply { typeface = Typeface.MONOSPACE })
    }

    private fun refreshHardwareChecklist(): JSONArray {
        val events = if (::logger.isInitialized) logger.snapshotEvents() else emptyList()
        val observation = if (::logger.isInitialized) logger.observationSnapshot() else null
        val packets = if (::logger.isInitialized) logger.snapshotPackets() else emptyList()
        fun has(type: String) = events.any { it.eventType == type }
        fun passedIf(test: Boolean, evidence: String) = if (test) HardwareTestRunner.Evidence(TestStepStatus.PASSED, evidence) else null
        val evidence = mutableMapOf<String, HardwareTestRunner.Evidence>()
        passedIf(missingPermissions().isEmpty() && runCatching { adapter?.isEnabled == true }.getOrDefault(false), "Bluetooth enabled and runtime permissions granted")?.let { evidence["permissions"] = it }
        if (scanner.devices.any { it.isCandidate }) evidence["identify"] = HardwareTestRunner.Evidence(TestStepStatus.PASSED, "Known candidate appeared in scan")
        if (has("SCAN_COMPLETED") || has("SCAN_STOPPED")) evidence["scan"] = HardwareTestRunner.Evidence(if (scanner.devices.isNotEmpty()) TestStepStatus.PASSED else TestStepStatus.FAILED, "${scanner.devices.size} deduplicated devices; ${events.count { it.eventType == "SCAN_RESULT" }} advertisement callbacks logged")
        passedIf(has("REMOTE_CLIENT_CONNECTED"), "Remote-client connection callback recorded")?.let { evidence["connect"] = it }
        passedIf(has("REMOTE_SERVICE_DISCOVERY_SUCCEEDED"), "Android service-discovery callback succeeded")?.let { evidence["discovery"] = it }
        passedIf(has("REMOTE_EXPECTED_CHARACTERISTIC_FOUND"), "Expected Tripper characteristic discovered")?.let { evidence["inspect"] = it }
        passedIf(has("LOCAL_SERVER_READY"), "Android confirmed local service registration")?.let { evidence["server"] = it }
        evidence["advertising"] = HardwareTestRunner.Evidence(TestStepStatus.NOT_APPLICABLE, "This build does not advertise the phone GATT server")
        passedIf(has("SERVER_CLIENT_CONNECTED"), "Local-server peer callback observed")?.let { evidence["server_peer"] = it }
        passedIf(has("REMOTE_CLIENT_CONNECTED"), "Remote-client connection callback observed")?.let { evidence["client_peer"] = it }
        when (observation?.exportStatus) {
            ObservationExportStatus.RUNNING -> {
                evidence["observe_start"] = HardwareTestRunner.Evidence(TestStepStatus.PASSED, "User-started observation ${observation.sessionId}")
                evidence["observe_run"] = HardwareTestRunner.Evidence(TestStepStatus.RUNNING, "${observation.durationMs} ms monotonic elapsed")
            }
            ObservationExportStatus.COMPLETED -> {
                evidence["observe_start"] = HardwareTestRunner.Evidence(TestStepStatus.PASSED, "User-started observation ${observation.sessionId}")
                evidence["observe_run"] = HardwareTestRunner.Evidence(TestStepStatus.PASSED, "${observation.durationMs} ms recorded")
                evidence["observe_stop"] = HardwareTestRunner.Evidence(TestStepStatus.PASSED, "Stopped: ${observation.stopReason}")
                evidence["analyze"] = HardwareTestRunner.Evidence(TestStepStatus.PASSED, "Analyzed ${packets.size} application-visible packets")
                evidence["crc"] = HardwareTestRunner.Evidence(if (packets.any { it.payloadLength == 20 }) TestStepStatus.PASSED else TestStepStatus.SKIPPED, if (packets.any { it.payloadLength == 20 }) "CRC hypothesis evaluated; not protocol confirmation" else "No 20-byte packet available for the candidate CRC layout")
            }
            ObservationExportStatus.INTERRUPTED -> evidence["observe_run"] = HardwareTestRunner.Evidence(TestStepStatus.FAILED, "Interrupted: ${observation.stopReason}")
            ObservationExportStatus.FAILED -> evidence["observe_run"] = HardwareTestRunner.Evidence(TestStepStatus.FAILED, "Failed: ${observation.stopReason}")
            else -> Unit
        }
        hardwareTestRunner.reconcile(evidence)
        return hardwareTestRunner.toJson()
    }

    private fun refreshGuidedChecklistUi() {
        val target = guidedChecklist ?: return
        refreshHardwareChecklist()
        target.removeAllViews()
        hardwareTestRunner.snapshot().forEach { step -> target.addView(text("${step.title}\n${step.status}${step.evidence?.let { " · $it" }.orEmpty()}", 13, colors.text).apply { setPadding(0, dp(7), 0, dp(7)) }) }
    }

    private fun renderGuidedDevice(item: ScannerStateManager.Device) {
        val parent = guidedDeviceList ?: return
        if (parent.childCount == 1 && (parent.getChildAt(0) as? TextView)?.text == "No scan results yet.") parent.removeAllViews()
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(9), dp(10), dp(9)); background = rounded(if (selectedDevice?.address == item.address) colors.selected else colors.panelRaised, 10); isClickable = true; isFocusable = true; tag = item.address }
        row.addView(text("${if (item.isCandidate) "POSSIBLE POD · " else ""}${item.name}", 14, if (item.isCandidate) colors.good else colors.text, true))
        row.addView(text("${item.address} · RSSI ${item.rssi} dBm · ${item.advertisementCount} advertisements", 11, colors.secondary))
        row.setOnClickListener {
            selectedDevice = runCatching { adapter?.getRemoteDevice(item.address) }.getOrNull()
            logger.record(ObservationEventInput(ObservationRole.APP, "DEVICE_SELECTED", peerAddress = item.address, peerName = item.name, description = "User selected a device from guided field test"))
            for (index in 0 until parent.childCount) {
                val child = parent.getChildAt(index)
                child.background = rounded(if (child.tag == selectedDevice?.address) colors.selected else colors.panelRaised, 10)
            }
            updatePassiveOverview(); refreshGuidedChecklistUi()
        }
        val existing = (0 until parent.childCount).firstOrNull { parent.getChildAt(it).tag == item.address }
        if (existing == null) parent.addView(row) else { parent.removeViewAt(existing); parent.addView(row, existing) }
    }

    private fun startPassiveObservation() {
        if (!ensurePermissions()) return
        if (adapter?.isEnabled != true) { showBluetoothHelp(); return }
        if (characteristic == null || connection.state != ConnectionManager.State.CONNECTED) {
            toast("Connect to RE_DISP and wait for service discovery before starting observation")
            return
        }
        if (!logger.startObservation()) { toast("Observation is already running"); return }
        logger.record(ObservationEventInput(ObservationRole.APP, "OBSERVE_ONLY_SAFETY_STATE", logger.observationSnapshot().sessionId,
            description = "Observe-only enabled; application_commands_transmitted=false"))
        if (server.state == GattServerReadiness.State.IDLE || server.state == GattServerReadiness.State.FAILED) server.open(btManager)
        startObservationTicker()
        updateObservationUi()
        updatePassiveOverview()
    }

    private fun stopPassiveObservation() {
        if (!logger.stopObservation()) { toast("Observation is not running"); return }
        stopObservationTicker()
        updateObservationUi()
        if (scanner.state == ScannerStateManager.State.SCANNING) scanner.stop()
        updatePassiveOverview(); renderPassiveTimeline()
    }

    private fun startObservationTicker() {
        stopObservationTicker()
        val sessionId = logger.observationSnapshot().sessionId ?: return
        val ticker = object : Runnable {
            override fun run() {
                val snapshot = logger.observationSnapshot()
                if (snapshot.state != ObservationState.OBSERVING || snapshot.sessionId != sessionId) return
                updateObservationUi()
                mainHandler.postDelayed(this, 1000)
            }
        }
        passiveObservationTicker = ticker
        mainHandler.post(ticker)
    }

    private fun stopObservationTicker() {
        passiveObservationTicker?.let(mainHandler::removeCallbacks)
        passiveObservationTicker = null
    }

    private fun updateObservationUi() {
        if (!::logger.isInitialized) return
        val snapshot = logger.observationSnapshot()
        val running = snapshot.exportStatus == ObservationExportStatus.RUNNING
        val totalSeconds = snapshot.durationMs / 1000
        val elapsed = "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
        passiveObservationValue?.text = when (snapshot.exportStatus) {
            ObservationExportStatus.NOT_STARTED -> "Observation not started · exports will say NOT_STARTED"
            ObservationExportStatus.RUNNING -> "Observation running · $elapsed · session ${snapshot.sessionId} · commands transmitted: 0"
            ObservationExportStatus.COMPLETED -> "Observation completed · $elapsed · ${snapshot.stopReason.orEmpty()}"
            ObservationExportStatus.INTERRUPTED -> "Observation interrupted · $elapsed · ${snapshot.stopReason.orEmpty()}"
            ObservationExportStatus.FAILED -> "Observation failed · ${snapshot.stopReason.orEmpty()}"
        }
        startObservationButton?.isEnabled = !running && characteristic != null && connection.state == ConnectionManager.State.CONNECTED
        stopObservationButton?.isEnabled = running
        guidedObservationTimer?.text = when (snapshot.exportStatus) {
            ObservationExportStatus.NOT_STARTED -> "NOT STARTED"
            ObservationExportStatus.RUNNING -> "OBSERVING · $elapsed"
            ObservationExportStatus.COMPLETED -> "COMPLETED · $elapsed"
            ObservationExportStatus.INTERRUPTED -> "INTERRUPTED · $elapsed"
            ObservationExportStatus.FAILED -> "FAILED"
        }
        guidedStartObservationButton?.isEnabled = !running && characteristic != null && connection.state == ConnectionManager.State.CONNECTED
        guidedStopObservationButton?.isEnabled = running
        refreshGuidedChecklistUi()
        if (!running) stopObservationTicker()
    }

    private fun updatePassiveOverview() {
        val view = passiveOverview ?: return
        val bluetooth = runCatching { if (adapter?.isEnabled == true) "ON" else "OFF" }.getOrDefault("UNAVAILABLE")
        val selected = selectedDevice?.let { "${runCatching { it.name }.getOrNull().orEmpty()} · ${runCatching { it.address }.getOrNull().orEmpty()}" } ?: "none"
        val scan = if (::scanner.isInitialized) scanner.state.name else "uninitialized"
        val clientState = if (::connection.isInitialized) connection.state.name else "uninitialized"
        val detailedClientState = if (::client.isInitialized) client.lifecycleState.name else "uninitialized"
        val serverState = if (::server.isInitialized) server.state.name else "uninitialized"
        val services = logger.snapshotEvents().lastOrNull { it.eventType == "REMOTE_SERVICE_DISCOVERY_SUCCEEDED" }?.metadata?.get("service_count")?.let { "completed ($it services)" } ?: "not completed"
        val peers = if (::server.isInitialized) server.connectedPeers.joinToString { "${it.address}${it.name?.let { n -> " ($n)" }.orEmpty()} [${it.sessionId}]" }.ifBlank { "none" } else "none"
        val requests = logger.snapshotEvents().filter { it.role == ObservationRole.LOCAL_SERVER }
        val lastRequest = requests.lastOrNull { it.eventType.contains("REQUEST") }?.timestamp ?: "none"
        view.text = "BLE adapter: $bluetooth\nScan state: $scan\nSelected device: $selected\nRemote GATT client: $detailedClientState (workflow: $clientState)\nLocal GATT server: $serverState\nRemote service discovery: $services\nServer connected peers: ${if (::server.isInitialized) server.connectedPeerCount else 0} ($peers)\nServer writes: ${requests.count { it.eventType == "SERVER_WRITE_REQUEST_RECEIVED" }} · reads: ${requests.count { it.eventType == "SERVER_READ_REQUEST_RECEIVED" || it.eventType == "SERVER_DESCRIPTOR_READ_REQUEST" }}\nLast incoming request: $lastRequest"
        val target = logger.snapshotEvents().lastOrNull { it.eventType == "REMOTE_CHARACTERISTIC_DISCOVERED" && it.metadata["characteristic_uuid"].equals(PacketEncoder.CHARACTERISTIC, true) }
        val propertyState = target?.metadata?.get("properties_hex")?.let { if (it.equals("0x04", true)) "0x04 confirmed" else "$it (not 0x04)" } ?: "not observed"
        val attempt = if (::client.isInitialized) "${client.lifecycleSnapshot.attempt}/${RemoteGattLifecycle.MAX_MANUAL_ATTEMPTS}" else "unknown"
        passiveClientDetails?.text = "Remote client lifecycle: $detailedClientState\nWorkflow state: $clientState\nConnection attempt: $attempt (user initiated; no auto retry)\nPeer: $selected\nService discovery: $services\nExpected characteristic properties: $propertyState\nNotification/indication capability is recorded from discovery only; no remote subscription or read is issued."
        val discovery = logger.snapshotEvents()
        val serviceLines = discovery.filter { it.role == ObservationRole.REMOTE_CLIENT && it.eventType == "REMOTE_SERVICE_DISCOVERED" }
            .map { "SERVICE ${it.metadata["service_uuid"].orEmpty()}" }
        val characteristicLines = discovery.filter { it.role == ObservationRole.REMOTE_CLIENT && it.eventType == "REMOTE_CHARACTERISTIC_DISCOVERED" }.map { event ->
            val m = event.metadata
            "  CHARACTERISTIC ${m["characteristic_uuid"].orEmpty()} service=${m["service_uuid"].orEmpty()} properties=${m["properties_hex"].orEmpty()} read=${m["read"]} write=${m["write"]} write_no_response=${m["write_without_response"]} notify=${m["notify"]} indicate=${m["indicate"]}\n    descriptors=${m["descriptor_uuids"].orEmpty()}"
        }
        passiveServiceDetails?.text = (serviceLines + characteristicLines).joinToString("\n").ifBlank { "No remote services discovered yet." }
        passiveServerDetails?.text = "Server: $serverState\nConnected peer count: ${if (::server.isInitialized) server.connectedPeerCount else 0}\nPeer sessions: $peers\nIncoming writes: ${requests.count { it.eventType == "SERVER_WRITE_REQUEST_RECEIVED" }} · reads: ${requests.count { it.eventType == "SERVER_READ_REQUEST_RECEIVED" || it.eventType == "SERVER_DESCRIPTOR_READ_REQUEST" }}\nLast incoming request: $lastRequest"
    }

    private fun renderPassiveDevice(name: String, address: String, rssi: Int, expected: Boolean?) {
        val parent = passiveDeviceList ?: return
        if (parent.childCount == 1 && (parent.getChildAt(0) as? TextView)?.text == "No scan results yet.") parent.removeAllViews()
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(9), dp(10), dp(9)); background = rounded(if (selectedDevice?.address == address) colors.selected else colors.panelRaised, 10); isClickable = true; isFocusable = true; tag = address }
        row.addView(text(name, 14, if (name.equals("RE_DISP", true)) colors.good else colors.text, true))
        row.addView(text("$address · RSSI $rssi dBm · service advertised: ${expected?.toString() ?: "unknown"}", 11, colors.secondary))
        row.setOnClickListener {
            val result = scanner.devices.firstOrNull { it.address == address }
            if (result != null) {
                selectedDevice = runCatching { adapter?.getRemoteDevice(address) }.getOrNull()
                passiveConnectButton?.isEnabled = selectedDevice != null && connection.state !in setOf(ConnectionManager.State.CONNECTING, ConnectionManager.State.CONNECTED)
                logger.record(ObservationEventInput(ObservationRole.APP, "DEVICE_SELECTED", peerAddress = address, peerName = name, description = "User selected a discovered device"))
                updatePassiveOverview()
            }
        }
        val existing = (0 until parent.childCount).firstOrNull { parent.getChildAt(it).tag == address }
        if (existing == null) parent.addView(row) else parent.removeViewAt(existing).also { parent.addView(row, existing) }
    }

    private fun renderPassiveTimeline() {
        val target = passiveTimeline ?: return
        val events = logger.snapshotEvents()
        target.text = if (events.isEmpty()) "No observation events yet." else events.takeLast(100).joinToString("\n") {
            val arrow = when (it.role) { ObservationRole.REMOTE_CLIENT -> "PHONE → TRIPPER POD"; ObservationRole.LOCAL_SERVER -> "TRIPPER POD → PHONE SERVER"; else -> "APP" }
            "[${it.timestamp} +${it.elapsedMs}ms] $arrow · ${it.eventType}${it.peerAddress?.let { peer -> " · $peer" }.orEmpty()}${it.statusCode?.let { status -> " · status=$status" }.orEmpty()}${it.description.takeIf { description -> description.isNotBlank() }?.let { desc -> " · $desc" }.orEmpty()}${if (it.metadata.isEmpty()) "" else " · ${it.metadata}"}${it.rawPayloadHex?.let { hex -> " · ${if (hex.isEmpty()) "EMPTY_PAYLOAD_RECEIVED" else "PAYLOAD_RECEIVED_NOT_DECODED"} (${hex.length / 2} bytes)\n$hex" }.orEmpty()}"
        }
        val payloadEvent = events.lastOrNull { it.rawPayloadHex != null }
        val payloadView = passivePayloadInspector
        if (payloadView != null) payloadView.text = when {
            payloadEvent == null -> { passivePayloadHex = null; "No payload observed\nProtocol packet validation: not performed" }
            payloadEvent.rawPayloadHex!!.isEmpty() -> { passivePayloadHex = ""; "${payloadEvent.timestamp}\n${payloadEvent.metadata["characteristic_uuid"].orEmpty()}\nEMPTY PAYLOAD RECEIVED · 0 bytes\nProtocol packet validation: not performed" }
            else -> { passivePayloadHex = payloadEvent.rawPayloadHex; "${payloadEvent.timestamp}\n${payloadEvent.metadata["characteristic_uuid"].orEmpty()}\nPAYLOAD RECEIVED BUT NOT DECODED · ${payloadEvent.rawPayloadHex.length / 2} bytes\nProtocol packet validation: not performed\n${payloadEvent.rawPayloadHex}" }
        }
        updatePassiveOverview()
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
        selectedDevice = null; if (::connectButton.isInitialized) connectButton.isEnabled = false
        passiveConnectButton?.isEnabled = false
        if (scanner.start()) {
            podValue.text = "Listening…"; podValue.setTextColor(colors.warning)
            mainHandler.removeCallbacks(scanTicker!!); mainHandler.post(scanTicker!!)
        } else toast(if (scanner.state == ScannerStateManager.State.SCANNING) "Already scanning" else "Scan could not start. Check the event details.")
    }

    private fun renderScan(state: ScannerStateManager.State, count: Int, remaining: Int) {
        updatePassiveOverview()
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
        renderPassiveDevice(item.name, item.address, item.rssi, item.expectedService)
        renderGuidedDevice(item)
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(11), dp(12), dp(11)); background = rounded(if (item.isCandidate) colors.match else colors.panel, 12); isClickable = true; isFocusable = true }
        val title = text(if (item.isCandidate) "POSSIBLE POD  ·  ${item.name}" else item.name, 14, if (item.isCandidate) colors.good else colors.text, true)
        row.addView(title)
        val seen = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(item.lastSeenMillis))
        val expected = when (item.expectedService) { true -> "Advertised"; false -> "Not advertised"; null -> "Unknown" }
        row.addView(text("${item.address}\nRSSI ${item.rssi} dBm  ·  Expected service $expected\nLast seen $seen", 12, colors.secondary).apply { setPadding(0, dp(4), 0, 0) })
        row.setOnClickListener {
            selectedDevice = result.device
            connectButton.isEnabled = connection.state !in setOf(ConnectionManager.State.CONNECTING, ConnectionManager.State.CONNECTED, ConnectionManager.State.DISCONNECTING) && ensurePermissions(false)
            passiveConnectButton?.isEnabled = connectButton.isEnabled
            for (i in 0 until deviceList.childCount) {
                val deviceRow = deviceList.getChildAt(i)
                deviceRow.background = rounded(if (deviceRow.tag == selectedDevice?.address) colors.selected else if (deviceRow.tag == item.address && item.isCandidate) colors.match else colors.panel, 12)
            }
            guidedStatus.text = "Selected ${item.name} (${item.address}). Selecting a device never connects automatically."
            logger.add("DEVICE_SELECTED", "", "address=${item.address} name=${item.name} rssi=${item.rssi} expectedService=$expected")
            updatePassiveOverview()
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
        updatePassiveOverview()
    }

    private fun disconnect() {
        keepaliveOn = false
        cancelQueuedWrites()
        if (connection.state == ConnectionManager.State.CONNECTED || connection.state == ConnectionManager.State.CONNECTING) safeTransition(ConnectionManager.State.DISCONNECTING)
        client.disconnect()
        characteristic = null
        connectionValue.text = "Disconnecting…"
        updatePassiveOverview()
    }

    private fun renderConnection(value: String) {
        updatePassiveOverview()
        passiveConnectButton?.isEnabled = selectedDevice != null && value !in setOf("CONNECTING", "CONNECTED", "DISCONNECTING") && missingPermissions().isEmpty()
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
            devices.put(JSONObject().put("name", d.name).put("address", d.address).put("rssi", d.rssi).put("firstSeenAt", isoTime(d.firstSeenMillis)).put("lastSeenAt", isoTime(d.lastSeenMillis))
                .put("firstSeenEpochMillis", d.firstSeenMillis).put("lastSeenEpochMillis", d.lastSeenMillis).put("advertisementCount", d.advertisementCount)
                .put("rssiHistory", JSONArray(d.rssiHistory)).put("manufacturerDataHex", JSONObject(d.manufacturerDataHex))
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
            .put("remoteGattLifecycleState", if (::client.isInitialized) client.lifecycleState.name else "uninitialized")
            .put("remoteGattAttempt", if (::client.isInitialized) client.lifecycleSnapshot.attempt else 0)
            .put("remoteGattGeneration", if (::client.isInitialized) client.lifecycleSnapshot.generation else 0)
            .put("hardware_session_designation", "ACTUAL_DEVICE_SESSION_UNLESS_EVENTS_ARE_LABELLED_SIMULATION")
            .put("capture_limitations", "Application-visible Android BLE/GATT callbacks only; no raw BLE link-layer, ATT, or HCI capture")
            .put("application_visible_payload_count", logger.snapshotPackets().size)
            .put("discovered_service_count", logger.snapshotEvents().count { it.eventType == "REMOTE_SERVICE_DISCOVERED" })
            .put("discovered_characteristic_count", logger.snapshotEvents().count { it.eventType == "REMOTE_CHARACTERISTIC_DISCOVERED" })
            .put("android_api", Build.VERSION.SDK_INT)
            .put("observe_only", true)
            .put("application_commands_transmitted", false)
            .put("localServerAdvertising", false)
            .put("scanEventsDroppedFromBoundedTimeline", logger.snapshotEvents().let { if (logger.timelineDroppedEvents() > 0) logger.timelineDroppedEvents() else 0 })
            .put("localServerConnectedPeerCount", if (::server.isInitialized) server.connectedPeerCount else 0)
            .put("localServerPeerSessions", JSONArray().also { out -> if (::server.isInitialized) server.connectedPeers.forEach { peer -> out.put(JSONObject().put("session_id", peer.sessionId).put("generation", peer.generation).put("address", peer.address).put("name", peer.name)) } })
            .put("remoteClientSessionId", if (::client.isInitialized && client.gatt != null) client.currentSessionId else "none")
            .put("remoteClientConnectionGeneration", if (::client.isInitialized) client.currentGeneration else 0)
            .put("serviceDiscoveryStatus", logger.snapshotEvents().lastOrNull { it.eventType.startsWith("REMOTE_SERVICE_DISCOVERY_") }?.eventType ?: "not_started")
            .put("observationDurationMs", logger.observationDurationMs)
            .put("selectedDeviceName", selectedDevice?.let { runCatching { it.name }.getOrNull() } ?: "")
            .put("selectedDeviceAddress", selectedDevice?.let { runCatching { it.address }.getOrNull() } ?: "")
            .put("discoveredDeviceCount", devices.length())
            .put("devices", devices)
            .put("test_checklist", refreshHardwareChecklist())
            .put("privacy", "No GPS coordinates or unrelated personal data are collected")
    }

    private fun isoTime(epochMillis: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(Date(epochMillis))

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
        if (!ObserveOnlyCommandGuard.mayWriteApplicationCommand()) { logger.add("APPLICATION_COMMAND_BLOCKED", "", "Keepalive disabled by v0.3 observe-only policy"); return }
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
        if (!ObserveOnlyCommandGuard.mayEnqueueApplicationCommand()) {
            logger.add("APPLICATION_COMMAND_BLOCKED", "", "Application-level command rejected by v0.3 observe-only guard; bytes were not queued or written")
            toast("Application command transmission is disabled in observe-only mode")
            return
        }
        if (characteristic == null || connection.state != ConnectionManager.State.CONNECTED) { toast("Connect and discover the target characteristic first"); return }
        if (!queue.add(queue.session, bytes)) { logger.add("APPLICATION_COMMAND_BLOCKED", "", "Observe-only queue policy refused application command"); return }
        logger.add("TX_QUEUED", "TX", PacketEncoder.hex(bytes)); drain()
    }

    private fun drain() {
        if (!ObserveOnlyCommandGuard.mayWriteApplicationCommand()) { queue.cancel(); return }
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
        stopObservationTicker()
        if (::scanner.isInitialized) scanner.stop()
        if (::client.isInitialized) client.disconnect(force = true)
        if (::server.isInitialized) server.close()
        cancelQueuedWrites()
        if (::logger.isInitialized) logger.interruptObservation(if (isChangingConfigurations) "activity_recreated" else "activity_destroyed")
        super.onDestroy()
    }

    override fun onRetainNonConfigurationInstance(): Any? = if (::logger.isInitialized) logger else super.onRetainNonConfigurationInstance()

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
