# Phase 0.4.0 Hardware Test Guide

This one field visit exercises the consolidated passive workflow. It does not require installing the intermediate 0.3.1 patch.

## Before the visit

- Install `app/build/outputs/apk/debug/app-debug.apk` on the OnePlus CPH2613 (or another BLE-capable Android phone).
- Keep the motorcycle parked in a safe location.
- Confirm the APK displays version 0.4.0.

## Single field session (about 5–10 minutes)

1. Turn motorcycle ignition ON and allow the Tripper Pod to power normally.
2. Turn Android Bluetooth ON and grant requested Nearby devices permissions.
3. Open **Guided Field Test**. Confirm the visible **OBSERVE-ONLY MODE** notice.
4. Start scanning and select the `RE_DISP` candidate. Name/address are hints, not authentication.
5. Open/register the phone GATT server if it is not ready. The app does not advertise it; the checklist marks advertising not applicable.
6. Connect to the selected device and wait for service/characteristic discovery.
7. Enter Passive Observation and press **START OBSERVATION**. Confirm the elapsed timer advances.
8. Keep the phone near the Pod for approximately 90 seconds. Do not press any protocol, PIN, Resume, time, ping or keepalive controls.
9. Press **STOP OBSERVATION**. This ends the observation only; it does not itself disconnect the remote GATT client.
10. Review the event timeline, captured-packet count and evidence checklist. Zero captured requests is simply what this observation window recorded.
11. Export the three files: complete JSON, human-readable TXT, and compact summary. Check for `COMPLETED`, valid timestamps, duration near 90,000 ms, and `application_commands_transmitted: false`.
12. In **Offline Packet Tools**, if desired, analyze exported hex manually. The CRC view is only a hypothesis check. Simulator sessions are labeled `SIMULATION` and are separate from hardware results.
13. Share JSON/TXT/summary for analysis after reviewing device identifiers and Bluetooth addresses.

## What the app can observe

Android callbacks delivered to the app: scan advertisements and local GATT peer/request callbacks, remote connection/service metadata, and incoming callback payloads. Android does not expose arbitrary BLE link-layer traffic through this application; absence of a callback is not proof that no radio traffic occurred.

The phone local server is registered but not advertised in this build. A local server connection callback should therefore be recorded and reported as an Android observation only; do not infer how the peer discovered the service or claim reverse-direction protocol communication without additional evidence.

## Report fields to check

- `observation_status`: `COMPLETED`, `INTERRUPTED` or `FAILED` as appropriate.
- `observation_started_at`, `observation_ended_at`, `observation_duration_ms` and stop reason.
- Separate `REMOTE_CLIENT` and `LOCAL_SERVER` timelines plus the combined millisecond chronology.
- Server write/read/descriptor request counts; raw captured payload hex only when Android delivered callback data.
- Packet analysis, duplicate/length distribution and CRC hypothesis output.
- `advertising_state: NOT_IMPLEMENTED_PHONE_DOES_NOT_ADVERTISE`.
- `application_commands_transmitted: false`.
- `simulation: false` for a physical observation report.

No physical test results should be inferred from unit tests, the simulator or emulator behavior.

