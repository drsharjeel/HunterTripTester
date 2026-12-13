# HunterTrip Tester

**Version 0.2 · Experimental Android BLE diagnostics for the Royal Enfield Tripper Pod**

HunterTrip Tester helps a user check Bluetooth readiness, discover nearby BLE devices, inspect the Tripper Pod GATT service, and capture diagnostic events. Its default mode is **observe only**. It does not connect automatically or send packets without a separate, explicitly confirmed user action.

> Experimental community reverse engineering. This app and its protocol notes are not an official Royal Enfield product or specification. BLE operation has not been verified on a physical Tripper Pod. Test while parked and only with devices you own or are authorized to inspect.

## What changed in 0.2

- Replaced the long button list with a sectioned dashboard for readiness, scanning, local service, connection, and diagnostics.
- Added a four-step guided check for Bluetooth permissions, adapter readiness, the phone's local GATT service, and a short scan.
- Added a single active scan session, duplicate-start rejection, a 30-second timeout, explicit stop, and readable Android scan error messages.
- Added live de-duplicated scan results with device name/address, RSSI, last-seen time, advertised service UUIDs, and a clearly qualified possible-Pod match.
- Local GATT server state only becomes Ready after Android reports successful service registration. Registration failure and timeout are visible.
- GATT callbacks are associated with the current connection session. Disconnect waits for Android's callback, with a bounded cleanup timeout.
- Queued writes are cleared when a connection ends. Explicit delayed resume packets and keepalives are guarded by the active connection session.
- Diagnostic exports include app/Android/device and Bluetooth state, permissions, scanner/server/connection state, discovered devices, and event history. No GPS coordinates are collected.

See [CHANGELOG.md](CHANGELOG.md) for details.

## Dashboard and guided check

The home screen shows the current Bluetooth, phone-side GATT server, scanner, possible Pod, and connection status. Each status uses a text label as well as color. The scanner runs in low-latency mode only during the 30-second foreground scan, updates its countdown, and stops at the deadline. Pressing Scan again during an active scan is rejected with an “Already scanning” message.

Nearby devices are listed once per Bluetooth address and their RSSI and last-seen time update on later advertisements. Unnamed devices are kept. `RE_DISP` or the known address is shown as a **possible candidate only**; neither value authenticates a genuine Pod. Service UUID advertisement is shown as Advertised, Not advertised, or Unknown. A missing advertised UUID does not prevent later GATT inspection.

The guided flow explains each readiness step and does not claim that no discovery means a defective Pod. It does not connect without the user selecting a result and pressing Connect. The local service belongs to the phone and is separate from the Pod's own GATT server.

## BLE reference

| Item | Value |
|---|---|
| Expected advertised name | `RE_DISP` |
| Known address from community notes | `00:60:37:59:FD:51` |
| Service UUID | `01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0` |
| Characteristic UUID | `01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0` |
| Characteristic use | Write / Write Without Response |
| Hardware verification | Not yet verified on a physical Pod |

An address/name match is only a candidate heuristic. Android may omit service UUIDs from advertisements. The diagnostic app logs available advertisement data and GATT discovery results without assuming an advertisement proves identity.

## Protocol and safety

The existing packet definitions are preserved. Packets are 20 bytes: 18 payload bytes and a two-byte big-endian CRC-16/CCITT-FALSE (`poly=0x1021`, initial value `0xFFFF`, no final XOR). Existing fixed packets include Show PIN, Resume, and firmware ping; PIN and local-time packet encoders remain available.

Opening the app, scanning, connecting, discovering services, and opening the phone-side GATT server do not transmit Tripper protocol packets. The explicit transmission area is separate from the observation workflow. Each transmission requires a confirmation. The current protocol implementation does not send navigation or display-control packets and does not flash or modify firmware.

The Resume action retains the existing documented sequence of resume handshake, local-time packet, two firmware pings, and firmware keepalive. This sequence is experimental and has not been verified against hardware. Keep the motorcycle parked during diagnostics.

## Permissions and compatibility

- Android 6–11: fine location permission is required by those Android versions to perform BLE scanning. The app does not request location data or collect GPS coordinates.
- Android 12 and later: Nearby devices permissions are used for scanning, connecting, and hosting the phone-side GATT service.
- Bluetooth must be switched on in Android Settings; the app does not toggle it automatically.
- `minSdk 23`, `targetSdk 35`, Java 17.

Grant only the permissions Android requests for the Bluetooth operation you intend to use. If a permission is revoked while the app is open, retry after granting it again in system settings.

## Build from source

Requirements: Android Studio or command-line Gradle, JDK 17, Android SDK Platform 35 and Build Tools 35. Gradle wrapper 8.13 is included.

Windows PowerShell:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

macOS/Linux:

```sh
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. It is debug-signed and intended for development/testing, not Play Store distribution. Install with Android platform-tools and an authorized connected device:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Use the app

1. Test while parked. Turn the motorcycle ignition on and keep the phone close to the Tripper Pod.
2. Grant Android Bluetooth permissions and turn Bluetooth on.
3. Follow **Start guided check** to check readiness and open the phone-side diagnostic service.
4. Start a 30-second scan. Nearby devices appear in the results with RSSI and last-seen time.
5. Select a possible candidate if one appears. A result is never selected or connected automatically.
6. Press **Connect to selected device** only when you intend to inspect that device. Review service/characteristic discovery and the recent event log.
7. The app remains observe-only after connection. Use Disconnect to close the session.
8. Before exporting, review the privacy notice. The TXT and JSON logs can contain Bluetooth device names, addresses, RSSI, UUIDs, and GATT events; review both files before sharing.

## Diagnostics

The live log presents timestamped events, while the exports retain technical details, including scan start/stop/timeout/error events; scan state; candidate device metadata; GATT connection/service/characteristic status; server registration and incoming writes; and TX/RX packet bytes. The JSON export uses a `metadata` object and an `events` array. The readable TXT export summarizes device and Bluetooth state before the event history.

Exports are shared through Android's share sheet. They do not include GPS coordinates or unrelated personal data. Nearby device identifiers may still be sensitive; inspect the export before sending it to another person.

## Project structure

| Source | Responsibility |
|---|---|
| `MainActivity.kt` | Dashboard, guided flow, permissions, device selection, explicit user actions |
| `BleScanner.kt` | Foreground scan callback, timeout, lifecycle, result collection |
| `ScannerStateManager.kt` | Platform-independent scan state, de-duplication, error messages |
| `BleClient.kt` | LE GATT client sessions, service discovery, serialized write calls |
| `BleServer.kt` | Phone-side local GATT service and registration readiness |
| `GattServerReadiness.kt` | Registration-gated server state |
| `ConnectionManager.kt` | Validated connection state transitions |
| `TripperProtocol.kt` | Existing handshake, ping, PIN and time packet preparation |
| `PacketEncoder.kt` | Android-independent packet, CRC, UUID and hex helpers |
| `DiagnosticLogger.kt` | Event collection and TXT/JSON export |

## Tests and verification

The 25-method JVM unit suite covers packet CRC/length/UUID/PIN behavior, connection transitions, scan state transitions, duplicate starts, repeat stops, timeout/session guards, readable scan error mapping, device de-duplication/RSSI refresh/order, local GATT readiness gating, old-session callback rejection, and write-queue cancellation.

Version 0.2 was verified with `test assembleDebug` using JDK 17 and Android SDK 35. Gradle ran 25 unit methods in each of the Debug and Release unit-test variants (50 method executions total); both variants passed. Unit tests are not a Bluetooth emulator test. No Android emulator, physical Android phone, or Royal Enfield Tripper Pod was available for this verification pass. Physical behavior, Bluetooth coexistence, advertisement timing, and actual Pod compatibility remain unverified.

## Known limitations and field checklist

- No physical Pod compatibility claim is made; reported v0.1 logs showed local service registration success but no confirmed Pod discovery or connection.
- Android/phone firmware may suppress advertisements or restrict BLE client/server coexistence.
- Ordinary advertisement interval data is not consistently available through Android scan APIs.
- If no candidate appears, confirm ignition and proximity, then retry once after a short pause; do not infer hardware failure from a single scan.
- The protocol is partially documented by community work and has not been validated here. No undocumented packet transmission is added.

Field test while parked: record Android version and phone model; confirm required permissions and Bluetooth readiness; open the local service and wait for Ready; run one 30-second scan; record candidate name/address/RSSI and advertised services; select the device manually; record GATT status and discovered services; remain observe-only; export and review logs; do not share logs without checking device identifiers.

## Community protocol reference

The UUIDs and packet notes are based on community reverse engineering, not official Royal Enfield documentation. See [WazeTripper's Tripper Pod BLE protocol notes](https://github.com/jnsdias/wazetripper/blob/main/docs/PROTOCOL.md).

