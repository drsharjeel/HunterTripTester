# Changelog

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

