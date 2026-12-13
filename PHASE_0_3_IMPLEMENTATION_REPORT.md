# Phase 0.3 Implementation Report

## A. Implementation summary

Phase 0.3 adds passive event observation, a dedicated UI, incoming local GATT request capture, structured TXT/JSON reports, and enforcement that prevents application-level packet transmission.

- `DiagnosticEvent.kt`, `ObservationTimeline`, and `DiagnosticLogger.kt` add immutable role-tagged callback snapshots with event IDs, UTC timestamps, monotonic elapsed time, session/generation IDs, peer identity, status, metadata, and optional payload hex.
- `BleClient.kt` gives each phone-as-central session a `REMOTE-###` identity, records request/connect/discovery/property/descriptor/notification/disconnect events, and reports connection latency and the expected characteristic's property flags.
- `BleServer.kt` uses independent per-peer `SERVER-###` generations; logs registration/readiness, connection/disconnection, request and shutdown events; copies callback payloads immediately; rejects prepared fragments/unsupported writes; and logs Android transport responses separately.
- `GattServerRequestPolicy.kt` contains JVM-testable request validation and structured write event construction. `CallbackDeduper` protects the server callback path against repeated session/request IDs.
- `ObservationReport.kt` writes independent remote-client and local-server arrays plus a combined timeline, safety summary and readable timeline report.
- `MainActivity.kt` adds the Passive Observation screen with connection overview, role labels, request counts, latest raw payload/copy, selected-device controls and observation timer. The protocol transmission UI is replaced by an explicit locked state.
- `SessionWriteQueue.kt` accepts an injected admission policy. MainActivity checks observe-only policy before enqueue and drain; `BleClient.write()` checks again before touching Android GATT.
- `README.md`, `CHANGELOG.md`, and `PHASE_0_3_HARDWARE_TEST_GUIDE.md` describe the passive workflow and its limitations.

## B. Baseline audit findings

The pre-change v0.2 architecture used independent `BleClient` and `BleServer` Android objects, so the phone could maintain remote-client and local-server activity at the same time. `ConnectionManager` tracked only the remote client, while `GattServerReadiness` tracked local service registration. Client callbacks had a generation guard; the server had a server-wide generation but no per-peer session map.

The v0.2 logger stored timestamp/category/direction/details strings. Server write callbacks discarded request ID, offset, response-needed, prepared-write and payload length; accepted prepared writes/offsets without validation; forwarded bytes as `PROTOCOL_RX`; and did not report local read/descriptor callbacks or transport response outcome. The UI exposed explicit application packet and keepalive actions, so observe-only was a default workflow, not an enforced write prohibition. Full findings are in `PHASE_0_3_BASELINE_AUDIT.md`.

## C. Dual-role investigation

The supplied v0.2 field notes report a remote GATT client connection and a local-server client-connection callback for address `00:60:37:59:FD:51` at approximately the same time. That is evidence, supplied from the prior field test, that Android delivered both callback types; it does not establish that the Pod opened an application-level reverse-direction exchange.

In v0.3, the app records the client and server callbacks under independent role and session IDs and can compare their chronological order, peer address, and disconnect lifetimes. I did not reproduce the connection on a physical phone in this implementation pass, so coexistence duration and any requests from the Pod to the phone server remain unverified. The app does not infer reverse-direction communication from matching addresses or a server connection callback.

## D. Incoming payload results

No v0.3 Android emulator, OnePlus CPH2613, or powered Tripper Pod was available for this implementation pass. Therefore physical counts of incoming server writes, characteristic reads, descriptor reads/writes, and remote notification callbacks are **not measured**; no real v0.3 payloads were captured. The UI/export display counts only after actual callbacks arrive. When a tested session has none, its report states `NO_SERVER_WRITE_REQUESTS_OBSERVED` without labeling that as protocol failure.

## E. Safety verification

The v0.3 client path cannot enqueue or issue application-level protocol writes: command admission is false, the queue rejects additions, Activity drain refuses to run, and the lowest-level `BleClient.write()` returns before invoking Android's GATT write API. `application_commands_transmitted` is fixed to `false` in the generated report.

The code issues no characteristic/descriptor reads, no remote CCCD writes, no advertising request, no automatic reconnect, and no application-level response to incoming local writes. When `responseNeeded=true`, it uses `BluetoothGattServer.sendResponse()` only with the request's GATT transport status and records that separately. Prepared writes are rejected rather than combined.

## F. Test and build results

- Static code review: completed for the v0.2 baseline and v0.3 callback/policy/export paths.
- `./gradlew.bat test`: passed. **34 JVM test methods per variant** (Debug and Release; 68 executions across both variants).
- `./gradlew.bat assembleDebug`: passed.
- Emulator test: not performed; no emulator/device was attached to ADB.
- Physical Android phone test: not performed for v0.3.
- Tripper Pod test: not performed for v0.3. Prior results in the project context are user-supplied v0.2 observations only.

## G. APK

Standard output path: `app/build/outputs/apk/debug/app-debug.apk`.

APK metadata: application ID `com.huntertrip.tester`, version code 3, version name `0.3`; 2,592,380 bytes; SHA-256 `4C953CF690B662348B668D28E75DAF2D6FA028D4277FB6761250717076EEBFBC`. APK signature verification reported v1 and v2 valid, one signer.

## H. Remaining limitations

- Actual Pod-to-phone local-server request behavior, server/client coexistence on the stated OnePlus/Android 16 combination, observed notification delivery, and disconnect timing remain unknown until a hardware run. `adb devices -l` returned no attached devices in this workspace.
- A local GATT server readiness callback does not prove it is advertised or reachable. This app does not advertise the local service.
- Unknown payload bytes are preserved as hex and not protocol-decoded. No protocol or CRC definitions were changed.
- Platform callback delivery differs by Android version and vendor implementation. JVM tests validate pure event/policy/export logic, not Android BLE stack behavior.

## I. Next recommended phase

Run the passive procedure in `PHASE_0_3_HARDWARE_TEST_GUIDE.md` on the supplied phone and normally powered Pod, then review the TXT and JSON timelines. Base the next protocol-characterization step on actual captured events. Any future active experiment should be separately scoped and authorized; this build intentionally cannot transmit application commands.
