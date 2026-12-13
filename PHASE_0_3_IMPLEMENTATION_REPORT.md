# Phase 0.3 Implementation Report

## Phase 0.3.1 patch addendum for the existing v0.3 release

This patch updates the existing GitHub release `v0.3`; it does not create a separate release/tag. The APK's application version is 0.3.1, while the public release remains v0.3 and its notes/assets identify this patch.

### Root cause

The Start button was wired directly to `DiagnosticLogger.startObservation()`, which set timestamps synchronously. Export used that same logger. Therefore null start/end timestamps and repeated `observation_elapsed_ms=not_started` mean the logger instance used by export never received a start call. The source had no log/state check to tell a missed Start press from replacement of the Activity/logger during recreation. The logger, event history, Activity running Boolean, and UI-only timer were Activity-scoped; a recreated Activity built a fresh, empty logger. See [PHASE_0_3_1_ROOT_CAUSE_REPORT.md](PHASE_0_3_1_ROOT_CAUSE_REPORT.md) for the complete call-path trace and exact limits of what the supplied export summary can prove.

### Patch summary

- Added `ObservationSessionController` with `IDLE`, `STARTING`, `OBSERVING`, `STOPPING`, `COMPLETED`, `INTERRUPTED`, and `FAILED` lifecycle states; unique observation session IDs; ISO-8601 UTC timestamps; and monotonic elapsed-realtime duration.
- Removed the Activity Boolean as the source of truth. Start is enabled only after remote connection and expected characteristic discovery. The live timer is bound to the current observation ID; duplicate start/stop and stale timer callbacks are ignored.
- Stop records a reason and leaves the remote GATT connection alone. Remote-client loss interrupts the active session. Local GATT server registration failure marks an active session failed.
- Retains the diagnostic logger/timeline over Activity configuration recreation where Android supports a non-configuration instance. BLE teardown is preserved in the event log and an active run is marked interrupted with its reason. Android process death still loses this in-memory timeline.
- JSON/TXT exports distinguish `NOT_STARTED`, `RUNNING`, `COMPLETED`, `INTERRUPTED`, and `FAILED`; include timestamps, monotonic start/end, duration, stop reason, role session IDs/states and peer count; and count requests/notifications only inside the observation session. A never-started export says request counts were not measured instead of claiming none arrived.
- Added de-duplication for same-instant legacy/API 33 client callback overload dispatch while allowing later identical payload callbacks through. Existing server request deduplication remains keyed by server session and request ID.
- App version set to `0.3.1` (version code 4). Protocol constants and CRC behavior remain unchanged. No application-level command path was enabled.

### Dual-role investigation

The user-supplied v0.3 hardware evidence reports `SERVER_CLIENT_CONNECTED` at `08:51:13.039Z` and `REMOTE_CLIENT_CONNECTED` at `08:51:13.073Z`, both for `00:60:37:59:FD:51` / `RE_DISP`. Those are distinct local-server and remote-client callback events 34 ms apart. The provided evidence does not include disconnect times or subsequent server requests, so it cannot establish how long the connections overlapped or prove application-level bidirectional communication. Static code inspection finds no phone advertising implementation: the app opens a local GATT server and registers its service, but does not call `BluetoothLeAdvertiser.startAdvertising()`. Why Android reported the same address in both roles remains unknown.

### Safety and evidence

- Static source review: completed for the Activity-to-logger/export lifecycle, both GATT role callbacks, callback deduplication, guard, and advertising code path.
- Observe-only: application queue admission and `BleClient.write()` remain blocked; `application_commands_transmitted` remains hard-coded `false`. No remote reads, CCCD writes, local service advertising, reconnect loop, or application-level response was added.
- `.\gradlew.bat test --no-daemon`: passed, **47 JVM test methods in Debug and 47 in Release** (94 executions; 0 failures/errors). Tests use fake monotonic clocks for session lifecycle/duration; no sleep-based timing tests were added.
- `.\gradlew.bat assembleDebug --no-daemon`: passed.
- APK signature: `apksigner verify --verbose` passed for v1 and v2; one signer.
- Emulator: not tested. Physical Android phone: not tested for this patch. Actual Tripper Pod: not tested for this patch. The event times above are user-supplied v0.3 evidence, not a v0.3.1 hardware result.

### APK

- Gradle path: `app/build/outputs/apk/debug/app-debug.apk`
- Size: 2,624,642 bytes
- SHA-256: `F78DF0B12CC05C9E84801EB2C9491F52F0F715D8C3A930FE575DE0D74E85AB1F`
- Next hardware validation: follow [PHASE_0_3_1_HARDWARE_TEST_GUIDE.md](PHASE_0_3_1_HARDWARE_TEST_GUIDE.md), then review the exported 90-second observation before interpreting the request counts.

---

The following sections preserve the original Phase 0.3 baseline report.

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
- `./gradlew.bat test`: passed. **35 JVM test methods per variant** (Debug and Release; 70 executions across both variants).
- `./gradlew.bat assembleDebug`: passed.
- Emulator test: not performed; no emulator/device was attached to ADB.
- Physical Android phone test: not performed for v0.3.
- Tripper Pod test: not performed for v0.3. Prior results in the project context are user-supplied v0.2 observations only.

## G. APK

Standard output path: `app/build/outputs/apk/debug/app-debug.apk`.

APK metadata: application ID `com.huntertrip.tester`, version code 3, version name `0.3`; 2,594,401 bytes; SHA-256 `9F7FC053278E7E5DA7D5B6AB961DB25A72398E594867A003FAD1B46B89080AB2`. APK signature verification reported v1 and v2 valid, one signer.

## H. Remaining limitations

- Actual Pod-to-phone local-server request behavior, server/client coexistence on the stated OnePlus/Android 16 combination, observed notification delivery, and disconnect timing remain unknown until a hardware run. `adb devices -l` returned no attached devices in this workspace.
- A local GATT server readiness callback does not prove it is advertised or reachable. This app does not advertise the local service.
- Unknown payload bytes are preserved as hex and not protocol-decoded. No protocol or CRC definitions were changed.
- Platform callback delivery differs by Android version and vendor implementation. JVM tests validate pure event/policy/export logic, not Android BLE stack behavior.

## I. Next recommended phase

Run the passive procedure in `PHASE_0_3_HARDWARE_TEST_GUIDE.md` on the supplied phone and normally powered Pod, then review the TXT and JSON timelines. Base the next protocol-characterization step on actual captured events. Any future active experiment should be separately scoped and authorized; this build intentionally cannot transmit application commands.
