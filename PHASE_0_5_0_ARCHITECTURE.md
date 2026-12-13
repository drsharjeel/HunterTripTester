# Phase 0.5.0 Architecture

## Lifecycle and callback ownership

`RemoteGattLifecycle` is the pure, testable state model for each remote-client attempt. `BleClient` owns the Android `BluetoothGatt`, callback instance, timeout handlers, peer metadata, and session generation. Callback handling requires both the current generation and current GATT object identity. Attempt and discovery timeouts close abandoned resources. Retry attempts are user-driven and bounded; there is no automatic reconnect.

`ConnectionManager` remains the simpler Activity workflow state used for scan/connect controls. Its coarse state is shown alongside the detailed lifecycle state so the two meanings are visible rather than conflated.

## GATT inspector and reports

The inspector reconstructs service/characteristic/descriptor hierarchy from `DiagnosticEvent` snapshots. The report exports `remote_client_timeline`, `local_server_timeline`, `combined_timeline`, a connection timeline subset, and the nested GATT hierarchy. The share sheet includes standalone connection timeline and hierarchy JSON files in addition to the existing full report and summary.

## Safety and capture boundary

Existing `ObserveOnlyCommandGuard` remains the live application-command boundary. The phone local GATT server remains non-advertising. No remote attribute reads or notification configuration are added. Captures are Android application-visible GATT callback values, not BLE link-layer/HCI records.

## Version and platform

- Application ID: `com.huntertrip.tester`
- Version: 0.5.0, version code 6
- minSdk 23, targetSdk 35, JDK 17
- No new runtime dependency added.
