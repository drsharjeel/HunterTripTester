# Phase 0.4.0 Architecture

## Runtime modules

| Module | Responsibility | State and safety boundary |
|---|---|---|
| `BleScanner` / `ScannerStateManager` | Foreground Android BLE scan; deduplicated devices; RSSI, service, manufacturer and advertisement history | Scan sessions are explicit; max 64 RSSI samples/device and bounded diagnostic event history |
| `BleClient` / `ConnectionManager` / `GattSessionGate` | User-selected remote GATT connection, service discovery and passive characteristic inspection | Generation-gated callbacks; no auto-read, CCCD write or reconnect; app command write guard at GATT boundary |
| `BleServer` / `GattServerReadiness` | Phone local GATT server registration, peer tracking and incoming request callbacks | Separate server generations; only Android-required transport responses; no application protocol response |
| `ObservationSessionController` | User-started observation lifecycle and session clock | Wall-clock ISO timestamp plus monotonic elapsedRealtime duration; unique IDs; stop does not disconnect |
| `DiagnosticLogger` / `ObservationTimeline` | Immutable, ordered event snapshots, local timeline and share preparation | 5,000-event bounded history with dropped-event count; copied payloads become hex |
| `PacketCaptureEngine` | Application-visible incoming GATT payload snapshots | 2,000 records maximum; session scoped; prepared fragments are not combined |
| `ProtocolAnalyzer` / `PacketCodec` / `PacketDecoder` | Offline hex conversion, byte comparison, packet statistics, CRC candidate check | No connection to the live GATT write queue; unknown bytes remain uninterpreted |
| `ProtocolResearch` | Evidence-labelled UUID, property, packet-layout and CRC notes; disabled command registry | No command is live-enabled; unknown packet formats and responses remain null |
| `SimulationEngine` | Synthetic offline BLE/request/CRC/stale-callback scenarios | `SIM-*` sessions, synthetic labels and no Android Bluetooth API references |
| `HardwareTestRunner` | Evidence-gated field checklist | A step only passes with explicit evidence; advertising marked not applicable |
| `ObservationReport` | Complete JSON, TXT and compact summary | Simulation flag false for physical diagnostics; includes command state false |

## Event flow

Android scanner/client/server callbacks become copied `ObservationEventInput` values. `DiagnosticLogger` snapshots them to immutable `DiagnosticEvent` values with wall time, monotonic event time, role, session/generation, peer, status, metadata and optional payload hex. The packet engine accepts only captured incoming GATT payload events. The report uses the active observation ID to filter packet counts and captures.

`REMOTE_CLIENT` and `LOCAL_SERVER` are separate callback roles and remain independently reported. Similar peer addresses or nearby callback times do not establish a Pod-initiated reverse connection. The app has no `BluetoothLeAdvertiser.startAdvertising()` call; it opens/registers a local GATT server without advertising it.

## Protocol research boundary

The 18-byte payload plus 2-byte trailing big-endian CRC layout and CRC-16/CCITT-FALSE remain `HYPOTHESIS`. A CRC match is a candidate-layout result, not protocol confirmation. UUID/property notes are marked community-reported until re-observed in a hardware export. No decoder maps unknown bytes to commands.

## Compatibility

- Android min SDK remains 23; target SDK remains 35.
- The existing Kotlin Android Activity and Gradle architecture are retained; no new runtime dependency was introduced.
- App version is 0.4.0, version code 5.
- Only Android application-visible GATT data is captured. This is not HCI, ATT/link-layer, or arbitrary over-the-air capture.

