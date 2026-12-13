# HunterTrip Tester

**HunterTrip Tester 0.1** is an Android Bluetooth Low Energy (BLE) diagnostic and reverse-engineering utility for the Royal Enfield Tripper Pod (`RE_DISP`). It provides a scanner, GATT client and local GATT server, protocol packet tools, connection diagnostics, and TXT/JSON log export.

> **Experimental:** this project has not been tested on the 2025 Hunter 350, its Tripper Pod, or the OnePlus Nord CE4. Do not treat it as a verified fitment or use it while riding. The protocol notes are community reverse engineering, not a Royal Enfield specification.

## What it does

- Scans nearby BLE advertisements and logs timestamps, device address/name, RSSI, manufacturer data, and periodic advertising interval when Android supplies one.
- Connects to the selected device with LE transport, discovers its services, characteristics and descriptors, and records characteristic properties, connection callbacks, GATT status values, and connection timing.
- Opens a phone-side GATT server with the Tripper service and writable characteristic so replies written by the Pod can be captured.
- Encodes the supplied fixed handshake, PIN, time-sync, and firmware keepalive packets with CRC-16/CCITT-FALSE.
- Keeps the initial session in **observe-only** mode. A user must select a pairing action and confirm before a handshake is transmitted. The app never guesses whether the device is new or previously paired.
- Exports timestamped event logs as separate TXT and JSON attachments. The app does not request location or collect GPS coordinates.

This is a BLE diagnostic tool, not a navigation display implementation. It does not send navigation or screen packets, flash firmware, or modify firmware.

## Target device and BLE identifiers

| Item | Value |
| --- | --- |
| Pod name | `RE_DISP` |
| Known address | `00:60:37:59:FD:51` |
| Service UUID | `01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0` |
| Characteristic UUID | `01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0` |
| Characteristic | Write / Write Without Response |
| Tested motorcycle / phone | None; actual hardware compatibility is unverified |

The phone opens its local GATT server before the user connects as a GATT client. Service discovery is not treated as proof that the connection succeeded; connection state comes from Android GATT callbacks.

## Pairing and packet behavior

All transmissions require a direct user action. Opening the app, scanning, connecting, and discovering services do not send protocol packets.

### New device

1. Select **NEW DEVICE · send SHOW PIN** and confirm the transmission.
2. Read the PIN from the Tripper Pod.
3. Enter 1–6 printable ASCII characters in the PIN dialog and tap **Send** to transmit the confirmation packet.
4. Firmware keepalives begin after the SHOW PIN action.

### Previously paired device

Select **PREVIOUSLY PAIRED · resume** and confirm. The app queues the resume handshake, phone-time synchronization, two firmware pings, and then firmware keepalives at approximately two-second intervals. GATT writes are serialized; where Android does not deliver a write callback for a no-response write, a one-second safety timeout allows the queue to continue.

### Packet format

Packets are 20 bytes: 18 payload bytes followed by a two-byte, big-endian CRC. The CRC is CRC-16/CCITT-FALSE (polynomial `0x1021`, initial value `0xFFFF`, no final XOR), calculated over the 18 payload bytes.

| Packet | Bytes |
| --- | --- |
| Show PIN | `21 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 50 A7` |
| Resume | `21 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 40 45` |
| Firmware ping | `03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 45 D9` |

PIN packets use command `0x20`, with the PIN as ASCII in bytes 1–6 and zero padding before the CRC. Time packets use command `0x50`, followed by 24-hour local time (hour and minute).

## Diagnostics and privacy

The event log includes millisecond timestamps, event category, direction, raw packet bytes when applicable, service/characteristic UUIDs, GATT statuses, and connection timing. Scan events may include the Pod's Bluetooth address and manufacturer data. Review exported logs before sharing them. GPS coordinates and personal information are not collected by the app.

Advertising interval data may be unavailable: Android scan APIs do not expose a regular advertising interval for many advertisements. The UI reports an interval only where the platform provides a periodic advertising interval.

## Build from source

### Requirements

- Android Studio or command-line Gradle
- JDK 17
- Android SDK Platform 35 and Android Build Tools 35
- Gradle wrapper 8.13 (included)

### Commands

Windows PowerShell:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

macOS/Linux:

```sh
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. It is debug-signed and intended for development/testing, not Play Store distribution.

Install over USB with Android platform-tools and a connected, authorized device:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Use the diagnostic app

1. Test while parked. Turn on the motorcycle ignition and open the app soon afterward; the Pod may advertise only briefly.
2. Grant the Android Bluetooth permissions requested by the app. Android 12 and later use the Nearby Devices Bluetooth permissions; older versions require location permission for scanning.
3. Tap **Open local GATT server** before connecting.
4. Tap **Scan for RE_DISP**, then **Connect to found RE_DISP**.
5. Inspect the connection state, discovered GATT details, and timestamped event log. Stop scanning when appropriate.
6. Only if intended, select one of the explicit pairing modes and confirm its transmit action.
7. Use **Disconnect** to close the BLE session and **Export diagnostics (TXT + JSON)** to share the log files.

The Pod's advertisement window and BLE central/peripheral coexistence can vary by firmware, Android build, and phone hardware. If the device stops advertising, toggling motorcycle ignition may be needed to restart its advertisement.

## Project structure

| Module | Responsibility |
| --- | --- |
| `BleScanner` | BLE scan callbacks and advertisement logging |
| `BleClient` | LE GATT connection, discovery, characteristic inspection, serialized writes |
| `BleServer` | Local GATT service and Pod-to-phone write capture |
| `TripperProtocol` | Protocol command definitions and time packet preparation |
| `PacketEncoder` | Android-independent CRC, packet, PIN, time, UUID, and hex helpers |
| `ConnectionManager` | Validated connection state transitions |
| `DiagnosticLogger` | Timestamped event collection and TXT/JSON export |
| `MainActivity` | Dark diagnostic interface and explicit user controls |

## Tests

The local unit suite covers the CRC check vector, fixed handshake/ping packet CRCs and lengths, PIN encoding and validation, UUID validity, and connection-state transitions. The included build was verified with 7 passing unit tests. No simulated Bluetooth stack or physical Pod hardware test is included.

## Known limitations

- Compatibility and stable operation on the specified 2025 Hunter 350 / OnePlus Nord CE4 have not been verified.
- Android may not report an ordinary BLE advertising interval.
- Local GATT server behavior while connected to the Pod as a GATT client must be validated on the target phone and Pod.
- The Tripper protocol is only partially documented by community testing. This app intentionally avoids undocumented packet transmission.
- The APK attached to the GitHub release is a debug build. Install only if you trust and intend to test this experimental code.

## Protocol reference

[WazeTripper Tripper Pod BLE protocol notes](https://github.com/jnsdias/wazetripper/blob/main/docs/PROTOCOL.md) (community reverse engineering; not official Royal Enfield documentation).
