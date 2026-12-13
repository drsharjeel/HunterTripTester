# Phase 0.3 Hardware Test Guide

## Purpose

Collect passive BLE transport observations from a normally powered Royal Enfield Tripper Pod. This test does not attempt a protocol handshake or change Pod state. The app does not send application-level commands in v0.3.

## Test setup

- Android phone: OnePlus CPH2613, Android 16 / API 36 (as supplied in the v0.3 test context).
- Motorcycle ignition: ON; Tripper Pod powered normally.
- Phone Bluetooth: ON; required Android Bluetooth permissions granted.
- Keep the phone near the Pod and keep the motorcycle parked throughout the test.

## Procedure

1. Install and open HunterTrip Tester 0.3.
2. Select **Passive Observation**.
3. Tap **START 30-SECOND SCAN** and wait for the scan to finish.
4. Select **RE_DISP** if it appears. Check its address and advertised services; the name/address is only a candidate hint.
5. Tap **CONNECT TO SELECTED DEVICE** to inspect the phone's remote GATT client connection and discovered services.
6. Tap **START OBSERVATION**. This registers the phone's local GATT server if it is not already open. It does not advertise the phone service or send protocol data.
7. Let observation run for about 60 seconds. Do not tap any handshake, PIN, resume, ping, or command action. v0.3 disables application-level writes.
8. Watch the separate **PHONE → TRIPPER POD** and **TRIPPER POD → PHONE SERVER** timelines. A connection callback by itself is not proof of application communication.
9. Tap **STOP OBSERVATION**.
10. Tap **EXPORT TXT + JSON**, choose a destination, and review both exported files. Share both only after reviewing Bluetooth addresses and nearby device names.

## What to report

- Whether `RE_DISP` was discovered; address, advertised UUIDs, RSSI, and time.
- Remote client connect/disconnect status, connection latency, discovery status, expected service/characteristic presence, and characteristic properties (including whether property remains `0x04`).
- Local server registration state, peer connection/disconnection callbacks and peer address/name.
- Counts of incoming local-server writes, characteristic reads, and descriptor reads/writes.
- For each received write: request flags, request ID, offset, payload length, raw payload hex, and acceptance/rejection status in the export.
- Whether any remote notification callback arrived. The app does not enable notification subscriptions.

If no local server write is seen, the export records `NO_SERVER_WRITE_REQUESTS_OBSERVED`. That is an observation result only; it is not evidence of protocol failure. Do not infer reverse-direction application communication from a server peer connection alone.
