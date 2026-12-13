# Phase 0.3.1 Patch Implementation Report

This is a patch to the existing GitHub `v0.3` release. It does not create a separate `v0.3.1` release or tag. The APK reports app version 0.3.1 (version code 4); the existing v0.3 release is updated to identify the patch.

## Root cause

In v0.3, the Passive Observation Start button called `DiagnosticLogger.startObservation()` synchronously. That method set timestamps, and export read the same logger fields. Therefore an exported null start/end time and repeated `observation_elapsed_ms=not_started` mean that the logger instance used by export never received a Start call. The UI had no persisted session state or event check to distinguish a missed Start press from Activity/logger replacement during recreation. Its logger/event list and timer were Activity-scoped, so a recreated Activity got an empty logger. See [PHASE_0_3_1_ROOT_CAUSE_REPORT.md](PHASE_0_3_1_ROOT_CAUSE_REPORT.md) for the full call path and evidence limits.

## Implementation

- Added a synchronized observation controller with states `IDLE`, `STARTING`, `OBSERVING`, `STOPPING`, `COMPLETED`, `INTERRUPTED`, and `FAILED`.
- Each run gets a unique session ID, ISO-8601 UTC start/end timestamps, Android `SystemClock.elapsedRealtime()` values, monotonic duration, and stop/failure reason.
- Start is only enabled after the remote client connects and discovers the expected Tripper characteristic. No automatic observation start was added.
- The visible timer refreshes from the controller's monotonic duration and is bound to its observation session ID. Duplicate starts/stops are rejected.
- Stop completes the observation without disconnecting the remote GATT client. Remote GATT disconnect interrupts the active observation; local server registration failure marks it failed. Previously captured events are preserved.
- The diagnostic logger and event history are retained over Activity configuration recreation where Android permits. Because the GATT client/server objects are Activity-owned and closed during recreation, an active session is marked interrupted with a reason. Process death still loses this in-memory history.
- JSON/TXT now distinguish `NOT_STARTED`, `RUNNING`, `COMPLETED`, `INTERRUPTED`, and `FAILED`, including timestamps, monotonic values, duration, reason, role session IDs/states, peer count, and observation-window request/notification counts. A not-started export says counts were not measured.
- Legacy and API 33 remote client callback overloads use a brief monotonic deduplication window; later identical payload callbacks remain countable. Local server request de-duplication remains scoped to its peer session/request ID.
- Updated UI version, README, changelog, baseline patch addendum, and 90-second hardware guide. Protocol constants, CRC behavior, and the observe-only write guard are unchanged.

## Dual-role investigation

The user-supplied v0.3 hardware evidence reports `SERVER_CLIENT_CONNECTED` at `08:51:13.039Z` and `REMOTE_CLIENT_CONNECTED` at `08:51:13.073Z` for `RE_DISP` at `00:60:37:59:FD:51`. These are independent callback roles 34 ms apart. The supplied evidence does not include later disconnect times or server requests, so it cannot establish how long both connections overlapped or prove application-level bidirectional communication.

Static inspection finds no phone advertising implementation (`BluetoothLeAdvertiser`/`startAdvertising`). The app opens a local GATT server and registers a service, but does not advertise the phone. Why Android reported the same address in both roles is unresolved. A server peer callback does not prove that the Pod sent a request.

## Safety and test evidence

- Application command queue admission remains disabled, and `BleClient.write()` checks the same hard guard before calling Android. Export field `application_commands_transmitted` remains `false`.
- No remote characteristic/descriptor reads, CCCD writes, notification enablement, local advertising, reconnect loop, or application-level protocol response was added.
- `.\gradlew.bat test --no-daemon` — passed: **47 JVM test methods in Debug and 47 in Release**, 94 variant executions total, zero failures/errors. Monotonic timing uses a fake clock; tests do not sleep.
- `.\gradlew.bat assembleDebug --no-daemon` — passed.
- `apksigner verify --verbose` — v1 and v2 signature schemes verified; one signer.
- Emulator test: not performed. Physical Android phone test for this patch: not performed. Tripper Pod test for this patch: not performed. The callback times above are user-provided v0.3 evidence, not a v0.3.1 hardware test.

## APK

- Standard Gradle path: `app/build/outputs/apk/debug/app-debug.apk`
- Size: 2,624,642 bytes
- SHA-256: `F78DF0B12CC05C9E84801EB2C9491F52F0F715D8C3A930FE575DE0D74E85AB1F`
- Follow [PHASE_0_3_1_HARDWARE_TEST_GUIDE.md](PHASE_0_3_1_HARDWARE_TEST_GUIDE.md) to run the 90-second passive window and share its TXT/JSON exports for analysis.
