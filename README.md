# HunterTrip Tester

**Version 0.5.0 · Reliable passive GATT inspection and evidence exports**

HunterTrip Tester is an experimental Android BLE diagnostic app for observing the Royal Enfield Tripper Pod fitted to a Hunter 350. Version 0.5.0 adds a generation-aware remote GATT lifecycle, bounded connection/discovery timeouts, a read-only GATT hierarchy inspector, and separate connection timeline and hierarchy exports. It carries forward the explicit observation window, offline packet analysis, isolated simulator, and evidence-gated field checklist. It does not perform active protocol experimentation.

> Community reverse-engineering utility; not an official Royal Enfield product or protocol specification. Live application commands are locked off. This build does not read remote characteristics, enable notifications, advertise the phone's local service, or automatically reconnect. Physical compatibility and protocol behavior remain unverified until tested on a powered Pod while the motorcycle is parked.

## v0.5.0 connection and discovery workflow

The remote client lifecycle is shown separately from the app workflow: `DISCONNECTED → CONNECTING → CONNECTED → DISCOVERING_SERVICES → SERVICES_DISCOVERED`, with explicit `FAILED`, `DISCONNECTING`, and `CLOSED` outcomes. Each attempt has a unique generation. A 20-second connection timeout and 15-second discovery timeout close abandoned GATT resources. Up to three attempts are allowed per sequence; each attempt requires a new user action. The app never reconnects automatically.

Status 147 is reported as `GATT_STATUS_147_UNRESOLVED_PLATFORM_STATUS`. The available hardware record shows two failures followed by one successful connection, but does not include Android HCI/btsnoop evidence or enough platform diagnostics to establish a root cause.

Open **GATT Discovery Inspector** from Passive Observation after service discovery. The screen displays the hierarchy Android already returned, including service order/type, characteristic properties and permissions, and descriptors. Unsupported operations are labeled unavailable. The inspector performs no reads, writes, descriptor operations, or notification subscriptions.

Diagnostic sharing includes the full JSON/TXT report, compact summary, standalone chronological connection timeline JSON, and GATT hierarchy JSON. A zero-payload export states `NO APPLICATION-VISIBLE GATT PAYLOADS CAPTURED`; this is limited to callbacks visible to the Android application and does not establish that no Bluetooth traffic occurred. The phone's local service is registered but not advertised.

## Phase 0.3 safety contract

- The default and only operating mode is observe-only. Show PIN, Resume, PIN confirmation, time sync, ping, keepalive, and experimental application-level writes are disabled.
- The command guard rejects queue additions, the Activity rechecks before draining, and `BleClient.write()` independently refuses application-level GATT writes.
- Scanning, user-selected remote GATT connection, service discovery, and phone-side local service registration remain available.
- The app does not automatically read a remote characteristic or descriptor and does not write the remote CCCD. It reports notify/indicate properties only. It records notification callbacks if Android supplies them through the existing connection state.
- The local server does not advertise itself. It records peer callbacks, and captures incoming requests only if a peer reaches the phone's server.
- If Android requires a response to a local-server request (`responseNeeded=true`), the app may call `sendResponse` with the GATT transport status for that request. The event is labeled `SERVER_TRANSPORT_RESPONSE_SENT`; it is not a Tripper protocol command or application-level response.
- Prepared writes are rejected with `GATT_REQUEST_NOT_SUPPORTED`; fragments are not accumulated. Invalid characteristic UUIDs and nonzero offsets are rejected. Payload bytes are recorded without command interpretation.
- No GPS coordinates are collected.

## Passive Observation screen

Open **Passive Observation** from the dashboard. The screen shows the Bluetooth adapter and scan state, selected device, remote GATT connection and discovery state, local server readiness and peer count, incoming read/write counts, last request time, a role-labeled event timeline, and a raw payload inspector with copy action.

Connect to the selected device and wait for the expected service/characteristic discovery before **START OBSERVATION** becomes available. Starting creates an observation session with a unique ID, UTC start time and Android monotonic start time. The timer advances from `SystemClock.elapsedRealtime()`, not wall-clock changes. Stop records its own timestamp, duration and reason without disconnecting the remote GATT client. A remote-client disconnect interrupts the observation and preserves events captured before it. Duplicate starts/stops are ignored, and each timer is tied to its session ID.

Exports distinguish `NOT_STARTED`, `RUNNING`, `COMPLETED`, `INTERRUPTED` and `FAILED`. A never-started report may have null start/end timestamps and zero duration, but is explicitly labeled `NOT_STARTED`; a completed zero-request observation has valid timestamps, a nonzero or measured duration, and `COMPLETED`. Configuration changes retain the logger/session object when Android provides a non-configuration instance; because the BLE objects are Activity-owned and closed during recreation, a running session is marked `INTERRUPTED` with its reason rather than silently presented as continuous. Process death cannot preserve the in-memory event list.

Timeline role labels:

- **PHONE → TRIPPER POD** means an event from the phone's remote GATT client role.
- **TRIPPER POD → PHONE SERVER** means an event from the phone's local GATT server role.

These describe the Android GATT endpoint that received a callback. They do not prove application-level data direction or protocol communication. A connection callback alone is not a handshake.

Payload display distinguishes no payload observed, an empty payload received, and non-empty bytes received but not decoded. Phase 0.3 does not automatically classify unknown bytes as protocol packets.

## GATT inspection

After a user-selected remote connection and service discovery, the app records service and characteristic UUIDs, properties, read/write permissions, write-without-response support, notification/indication capability, descriptor UUIDs, peer details, callback status, connection latency, and disconnect state. It explicitly reports whether the expected characteristic has property `0x04` (`WRITE_NO_RESPONSE`). No remote reads or CCCD writes are initiated.

The phone local GATT server separately records initialization, registration request and callback result, readiness, per-peer connection generations, peer names/addresses, disconnect callbacks, incoming characteristic writes, characteristic reads, descriptor reads/writes, and shutdown/errors. Write events include request ID, offset, response-needed and prepared-write flags, instance ID, acceptance/rejection reason, payload length, and raw hex.

## Diagnostic exports

Use **Export TXT + JSON** and review both files before sharing. Exports contain app/device/Android/adapter/scan state; selected and discovered device metadata; remote-client, local-server, and combined timelines; peer/session generations; discovery metadata; callback statuses; incoming payload hex; observation session, lifecycle state, explicit status, UTC timestamps, monotonic start/end values, duration and stop reason; plus request/notification counts and connection role states.

The JSON root contains `metadata`, `summary`, `remote_client_timeline`, `local_server_timeline`, and `combined_timeline`. Each event has an ID, ISO timestamp, monotonic elapsed time, role, event type, connection session ID, observation session ID/elapsed time when inside a user-started window, connection generation, peer, status, description, structured metadata, and optional raw payload hex. If no server writes occurred, the report says `NO_SERVER_WRITE_REQUESTS_OBSERVED`; it does not call that a protocol failure. The exported `application_commands_transmitted` value is `false`.

## Known Tripper Pod identifiers

| Item | Community observation |
|---|---|
| Advertised name | `RE_DISP` |
| Previously observed address | `00:60:37:59:FD:51` |
| Service UUID | `01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0` |
| Characteristic UUID | `01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0` |
| Previously observed characteristic property | `0x04` (`WRITE_NO_RESPONSE`) |

Names and addresses are candidate hints, not authentication. Android may hide advertised service UUIDs. The protocol packet definitions and CRC implementation from v0.2 are unchanged and are not used to interpret captured unknown payloads.

## Build

Requirements: JDK 17, Android SDK Platform 35, Build Tools 35, and the included Gradle 8.13 wrapper. Kotlin/JVM target is Java 17; min SDK 23; target SDK 35.

Windows PowerShell:

```powershell
.\gradlew.bat test
.\gradlew.bat assembleDebug
```

macOS/Linux:

```sh
./gradlew test
./gradlew assembleDebug
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`. It is debug-signed for testing, not Play Store distribution.

## Guided hardware test

Follow [PHASE_0_5_0_HARDWARE_TEST_GUIDE.md](PHASE_0_5_0_HARDWARE_TEST_GUIDE.md). Do not press protocol/handshake controls; no live commands are enabled. Keep the motorcycle parked. Review device identifiers before sharing reports.

## Project structure

| Source | Responsibility |
|---|---|
| `BleScanner.kt` | Foreground scan and structured scan observations |
| `BleClient.kt` | Generation-aware remote GATT lifecycle, timeouts, passive discovery, callback metadata, write guard |
| `BleServer.kt` | Phone local GATT server, peer sessions, request capture and transport-level request responses |
| `GattServerRequestPolicy.kt` | Pure request validation and safe prepared-write rejection |
| `DiagnosticEvent.kt` | Immutable role/session event model, payload hex, command guard and duplicate callback gate |
| `ObservationReport.kt` | Separate/combined JSON and TXT observation reports |
| `DiagnosticLogger.kt` | Ordered event history and Android file/share export |
| `MainActivity.kt` | Dashboard, guided Passive Observation UI, permissions, controls and payload inspector |
| `SessionWriteQueue.kt` | Session-bound queue with injected command admission policy |
| `TripperProtocol.kt`, `PacketEncoder.kt` | Preserved v0.2 protocol definitions and helpers; application writes blocked in this phase |

## Verification status

The v0.5.0 architecture is in [PHASE_0_5_0_ARCHITECTURE.md](PHASE_0_5_0_ARCHITECTURE.md). Investigation, implementation, test, discovery, observation, safety and hardware guide documents are listed below. A successful JVM test/build is not physical BLE verification.

See [connection reliability findings](PHASE_0_5_0_CONNECTION_RELIABILITY_REPORT.md), [GATT inspection details](PHASE_0_5_0_GATT_DISCOVERY_REPORT.md), [protocol observation limits](PHASE_0_5_0_PROTOCOL_OBSERVATION_REPORT.md), [implementation report](PHASE_0_5_0_IMPLEMENTATION_REPORT.md), [test report](PHASE_0_5_0_TEST_REPORT.md), [safety audit](PHASE_0_5_0_SAFETY_AUDIT.md), and [hardware test guide](PHASE_0_5_0_HARDWARE_TEST_GUIDE.md).

## Version 0.5.0 diagnostics

### Guided field workflow

The dashboard now links to **Guided Field Test**, **Passive Observation**, and **Offline Packet Tools**. The field checklist records evidence for Bluetooth and permissions, scan and device identification, remote GATT connection/discovery, local server registration, separate client/server callbacks, observation, analysis, and export. A step is not marked passed without evidence. Phone advertising is explicitly **not applicable** in this build: source registers the local GATT service but contains no advertiser/startAdvertising call.

Recommended field session: ignition ON, scan/select `RE_DISP`, connect/discover, inspect the GATT hierarchy, start a user-controlled 90-second observation, stop, review, and export. See [PHASE_0_5_0_HARDWARE_TEST_GUIDE.md](PHASE_0_5_0_HARDWARE_TEST_GUIDE.md).

### Bounded capture and offline analysis

- Scanner deduplicates by address while retaining first/last seen UTC times, advertised service UUIDs, manufacturer bytes, advertisement count, and up to 64 RSSI samples per device.
- The diagnostic timeline is capped at 5,000 events. When it rolls over, the export reports dropped older events. The packet capture store is capped at 2,000 payload records.
- Packet capture contains only application-visible incoming GATT callback payloads. It is not an arbitrary BLE, ATT, HCI or link-layer sniffer. Prepared-write fragments remain separate and are not silently reassembled.
- Offline tools parse/format hex, inspect bytes without assigning unknown command meanings, compare byte offsets, group by length, detect duplicates and calculate byte frequencies/common prefixes/suffixes.
- The CRC-16/CCITT-FALSE trailing big-endian validator reports computed/observed CRC and candidate range. The 18+2 packet layout and CRC remain **HYPOTHESIS**, not an official protocol definition.
- Simulation scenarios have `SIM-*` session IDs and are labelled `SIMULATION`. Synthetic data does not enter physical-device timelines or hardware exports.

### Exports and safety

Each export shares `huntertrip-diagnostics.json`, `huntertrip-diagnostics.txt`, and `huntertrip-summary.txt`. JSON includes separate `REMOTE_CLIENT` and `LOCAL_SERVER` timelines, their combined chronology, scan and device metadata, observation timestamps/status/duration, captures, analysis, CRC hypothesis results, evidence classifications, command registry, guided checklist, and advertising status. The report distinguishes no payload, empty payload and captured bytes. `application_commands_transmitted` remains `false`.

Every registry item (Show PIN, Resume, PIN confirmation, time sync, firmware ping, keepalive, other discovered command) is disabled and has no invented packet format or expected response. Scanning, service discovery, analysis, simulation and export cannot enqueue an app command. No remote read, CCCD write, automatic notification setup, local advertising or reconnect loop is performed.

### Version and verification

Version 0.5.0 uses app version code 6, minSdk 23 and targetSdk 35. Build with JDK 17 and Android SDK Platform 35:

```powershell
.\gradlew.bat test
.\gradlew.bat assembleDebug
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. See `PHASE_0_5_0_TEST_REPORT.md` for exact test results and environment coverage. Unit tests, lint, and build passed. No emulator, physical phone, or Tripper Pod v0.5.0 test has been performed; code/unit tests and synthetic simulation must not be described as hardware validation.
