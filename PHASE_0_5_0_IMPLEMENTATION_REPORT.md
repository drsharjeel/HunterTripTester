# HunterTrip Tester v0.5.0 Implementation Report

## Release

- Version name: `0.5.0`
- Version code: `6`
- Application ID: `com.huntertrip.tester`
- Baseline: v0.4.0, tag `v0.4.0`

## Implemented

- Added explicit remote GATT lifecycle stages and generation-aware event reporting. Callback state is accepted only for the current session and GATT instance.
- Added 20-second connection and 15-second service discovery callback timeouts, with GATT cleanup and logged timeout outcomes. The existing 2.5-second disconnect safety timeout remains.
- Added a maximum of three attempts in a failed attempt sequence. Each attempt is user initiated; the app does not automatically reconnect.
- Added a read-only GATT Discovery Inspector sourced from callback snapshots. Service/characteristic/descriptor operations are not invoked from this screen.
- Added nested GATT hierarchy and connection timeline data to the full JSON plus standalone hierarchy and connection timeline JSON attachments.
- Corrected TXT report title and zero-capture wording. Zero application-visible GATT payloads are not described as Bluetooth silence.
- Preserved the observe-only write guard, no automatic reads, no CCCD writes, no notification subscriptions, no local advertising, and no protocol command behavior.
- Added unit coverage for lifecycle transitions, stale generations, retry limits after cleanup, unresolved status 147, GATT hierarchy export, zero-payload wording and safety fields.

## Baseline findings

The v0.4 client already used session tokens and GATT identity checks and closed on disconnect callback, but had no connection or service discovery callback deadline. A missing callback could leave a resource and workflow without bounded cleanup. Connection state was divided among GATT references, booleans, and the Activity workflow. Status 147 was generic. The phone local server opens/registers a service but source contains no advertiser implementation.

The supplied v0.4 hardware session reports REMOTE-001/002 failed with status 147, REMOTE-003 connected in 733 ms, then discovered three services including the expected custom service and property `0x04`. It also reports the local server peer callback and zero application-visible payloads during a completed 121,074 ms observation. These are user-provided field results; no v0.5 phone/Pod test has been performed.

## Verification and APK

- Unit tests: see `PHASE_0_5_0_TEST_REPORT.md`.
- Lint: completed successfully; 86 warnings remain, mostly existing localization and project configuration findings. No lint errors.
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`.
- APK size: 2,733,871 bytes.
- SHA-256: `672677CFB731839BAF35002593C9AE5470C1906653EEFCE327060253BF1D7A06`.
- Android instrumentation tests: not run.
- Emulator, OnePlus phone, and actual Tripper Pod testing: not performed for v0.5.0.

## Limits

Status 147 cause remains unresolved. The app captures application-visible Android callbacks, not raw BLE link-layer/ATT/HCI packets. Phone advertising is not implemented, so local server readiness is not phone discoverability. Observation of callbacks does not establish application protocol semantics.
