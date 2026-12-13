# Changelog

## 0.5.0 — GATT lifecycle reliability and evidence exports

- Added an explicit remote GATT lifecycle (`DISCONNECTED`, `CONNECTING`, `CONNECTED`, `DISCOVERING_SERVICES`, `SERVICES_DISCOVERED`, `FAILED`, `DISCONNECTING`, `CLOSED`) with generation-gated callbacks.
- Added bounded 20-second connection and 15-second service-discovery timeouts, explicit resource cleanup, and a maximum of three user-initiated attempts. No retry starts automatically.
- Status 147 is now preserved as `GATT_STATUS_147_UNRESOLVED_PLATFORM_STATUS`; the supplied field evidence is insufficient to identify its exact cause.
- Added the read-only GATT hierarchy inspector for services, characteristics, properties, permissions and descriptors. It only renders discovery callback data.
- Added standalone connection timeline and GATT hierarchy JSON artifacts to the diagnostic share.
- Corrected report identity to `HunterTrip Tester — Version 0.5.0`; zero captures now explicitly say `NO APPLICATION-VISIBLE GATT PAYLOADS CAPTURED` and clarify that this is not link-layer silence.
- Preserved the existing passive command guard, no-read/no-CCCD behavior, non-advertising local GATT server, and offline-only protocol analysis.
- Updated app version to 0.5.0 (version code 6) and added lifecycle/status/export tests.

### Verification

- `./gradlew test --no-daemon` — PASS, 65 Debug and 65 Release unit-test executions, 0 failures.
- `./gradlew lint --no-daemon` — PASS, no errors and 86 warnings.
- `./gradlew assembleDebug --no-daemon` — PASS; APK SHA-256 `672677CFB731839BAF35002593C9AE5470C1906653EEFCE327060253BF1D7A06`.
- No emulator, phone, or Tripper Pod test was performed during this development work.

## 0.4.0 — Consolidated passive diagnostics

- Carries the v0.3.1 observation lifecycle repair into the consolidated release: unique observation sessions, wall-clock timestamps, monotonic elapsed duration, live timer, explicit terminal statuses and connection-loss handling.
- Added bounded RSSI/manufacturer/service advertisement histories and a bounded 5,000-event diagnostic timeline with an overflow counter.
- Added a bounded application-visible packet capture engine. Prepared write fragments remain individual captured records; there is no automatic reassembly or Bluetooth link-layer capture.
- Added offline hexadecimal codec/decoder, byte comparison, length/duplicate/frequency/prefix/suffix analysis, and a CRC-16/CCITT-FALSE trailing big-endian candidate validator. CRC output is explicitly classified as a hypothesis.
- Added a protocol evidence registry and command registry. Every live command entry is disabled and has no invented packet format or expected reply. The queue and GATT command guard remain locked.
- Added an offline simulator with isolated `SIM-*` sessions and synthetic discovery, errors, server requests, malformed samples, CRC examples, duplicate and stale callback scenarios. Simulation data is not written into hardware exports.
- Added an evidence-gated guided field checklist and offline packet tools to the dashboard.
- Diagnostic share now includes complete JSON, human-readable TXT, and a compact summary; includes scan history, both role timelines, packet capture/analysis, CRC hypotheses, evidence classifications, checklist, advertising status and command safety state.
- Phone advertising remains unimplemented, so advertising is explicitly `NOT_APPLICABLE`; the local server service registration does not prove Pod-initiated reverse connectivity.
- Updated app version to 0.4.0 (version code 5), README and field-test documentation.

### Verification

- `./gradlew test` — see `PHASE_0_4_0_TEST_REPORT.md` for exact variant counts and result.
- `./gradlew assembleDebug` — see `PHASE_0_4_0_IMPLEMENTATION_REPORT.md`.
- No emulator, fresh physical phone, or Tripper Pod test was performed for v0.4.0.

## 0.3.1 patch to the existing 0.3 release

This is a patch to the existing GitHub release `v0.3`, not a new `v0.3.1` release/tag. The app version is `0.3.1`; the existing release notes and downloadable APK/source assets are to be updated to identify this patch.

- Traced the missing timestamp report to a user-started logger call combined with Activity-scoped observation state and no durable state transition model. A missing `OBSERVATION_STARTED` event means the logger used for export was never started; the provided summary cannot distinguish a missed Start press from Activity recreation.
- Replaced the Activity Boolean/timer as the source of truth with a synchronized session state machine: `IDLE`, `STARTING`, `OBSERVING`, `STOPPING`, `COMPLETED`, `INTERRUPTED`, and `FAILED`.
- Added unique observation IDs, ISO-8601 UTC timestamps, `SystemClock.elapsedRealtime()` measurements, duration and stop/failure reasons. Duplicate starts/stops and stale timer callbacks are rejected.
- Gated Start on the discovered Tripper characteristic. Stopping observation does not disconnect the remote client. Remote-client loss marks an active window interrupted and preserves its collected timeline.
- Retained the logger across Activity configuration recreation where Android supports it; BLE teardown on recreation is recorded as an interruption. Process death still loses the in-memory timeline.
- Added explicit `NOT_STARTED`, `RUNNING`, `COMPLETED`, `INTERRUPTED`, and `FAILED` export statuses and observation-window-only write/read/descriptor/notification counts.
- Audited dual-role behavior: prior user-supplied callbacks are 34 ms apart for the same address, but no disconnect timeline or server requests were supplied. Source inspection found local service registration but no phone advertising implementation. No reverse-connection or application-level communication claim is made.
- Kept the application command guard in place. No remote reads, CCCD writes, notifications enablement, advertising, reconnect loops, or application-level commands were added.
- Added the 90-second passive test flow in `PHASE_0_3_1_HARDWARE_TEST_GUIDE.md` and deterministic fake-clock lifecycle/export tests.

### Verification

- `.\gradlew.bat test --no-daemon` — passed, 47 JVM test methods in Debug and 47 in Release (94 executions; no failures).
- `.\gradlew.bat assembleDebug --no-daemon` — passed; APK signature verified with v1 and v2 schemes.
- No emulator, phone, or Tripper Pod test was performed for this patch.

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

- `./gradlew.bat test` — passed; 35 JVM test methods in each Debug and Release variant (70 executions total).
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
