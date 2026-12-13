# Changelog

## 0.3 — Passive GATT observation and protocol characterization

- Added an immutable event model with event IDs, wall-clock timestamps, monotonic elapsed times, role, session IDs, connection generations, peer identity, status, structured metadata, and immutable payload hex.
- Added separate REMOTE_CLIENT, LOCAL_SERVER, and combined timelines.
- Expanded remote client callbacks with peer/session/latency/discovery/disconnect metadata and characteristic properties, permissions, capabilities, and descriptors.
- Added local GATT server peer sessions and explicit initialization, registration, readiness, connection, disconnection, write/read/descriptor request, transport response, error, and shutdown events.
- Captured incoming write payloads immediately as copied bytes. Rejected prepared writes and unsupported attributes/offsets; Android-required request responses are identified as transport-level only.
- Added the Passive Observation screen with connection overview, server peer/request counters, chronological role labels, expected characteristic `0x04` state, and raw payload copy inspector.
- Added separate client/server and combined TXT/JSON timelines, structured summary, observation interval/duration, safety state, and `NO_SERVER_WRITE_REQUESTS_OBSERVED` wording.
- Disabled all application-level command transmissions with checks at queue admission, queue drain, and remote GATT write boundaries. No automatic reads, CCCD writes, advertising, or reconnect loop was added.
- Preserved the v0.2 scanner, explicit device selection/connection path, and protocol constants/CRC source definitions.
- Added tests for event serialization, payload edge cases, ordering/session isolation, duplicate callback protection, server request policy and metadata, transport response decisions, report output, disconnect events, and the observe-only command guard.

### Verification

- `./gradlew.bat test` — passed; 34 JVM test methods in each Debug and Release variant (68 executions total).
- `./gradlew.bat assembleDebug` — passed.
- APK version metadata: application ID `com.huntertrip.tester`, version code 3, version name 0.3. APK signing verified with v1 and v2 schemes.
- No fresh emulator, Android phone, or Tripper Pod test has been performed for v0.3.

## 0.2 — BLE scanner refactor and guided diagnostics

- Rebuilt the home screen as a dark, card-based dashboard with separate readiness, nearby-device, phone-side service, connection, diagnostics and explicit-transmission sections.
- Added a guided readiness flow and clearer explanations for permissions, Bluetooth readiness, scan outcomes, device selection, and local-versus-Pod GATT services.
- Added a scan state model that prevents duplicate scans, stops the exact callback, maps Android scan errors, rejects stale results, and stops automatically after 30 seconds.
- Added live device discovery with address-based de-duplication, RSSI refresh, service UUID visibility, timestamps, and cautious possible-Pod candidate labels.
- Gated local GATT service readiness on Android's successful service-added callback and added a registration timeout.
- Added GATT session generation checks, status-aware connection handling, service validation, graceful disconnect cleanup, and cancellation of pending writes.
- Expanded diagnostics with build/device/Bluetooth/permission and connection metadata, nearby device records, readable TXT output, and structured JSON output.
- Added JVM unit tests for scan lifecycle, session guards, discovery updates, error text, local GATT readiness, and write-queue cancellation.
- Preserved existing packet command definitions and observe-only default behavior.

### Verification

- `test assembleDebug` — passed with JDK 17 and Android SDK Platform 35.
- 25 unit methods passed in each Debug and Release test variant (50 test method executions total). No emulator, physical phone, or Tripper Pod was available for hardware verification.

## 0.1 — Initial diagnostic build

- Added an experimental Android BLE scanner, GATT client and phone-side local GATT server.
- Added service/characteristic logging, explicit community-protocol tools, and TXT/JSON event export.
- Added packet CRC and helper tests.
