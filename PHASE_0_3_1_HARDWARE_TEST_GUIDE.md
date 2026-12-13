# Phase 0.3.1 Hardware Test Guide

## Test setup

- OnePlus CPH2613 running Android 16 / API 36 (or another supported Android BLE device).
- Motorcycle parked, ignition ON, Tripper Pod powered normally.
- Phone Bluetooth ON; grant the app's requested Bluetooth permissions.
- Keep the phone near the Pod for the entire test.

## 90-second passive observation

1. Install the v0.3.1 patch APK from the existing [v0.3 release](https://github.com/drsharjeel/HunterTripTester/releases/tag/v0.3).
2. Turn the motorcycle ignition ON and confirm the Tripper Pod is powered.
3. Open HunterTrip Tester and choose **Passive Observation**.
4. Start scanning, select **RE_DISP**, and check the displayed address.
5. Connect to the selected device. Wait until the expected Tripper service and characteristic have been discovered; **START OBSERVATION** remains disabled before this point.
6. Press **START OBSERVATION**. Confirm the screen shows **Observation running**, a session ID, and an elapsed timer.
7. Keep the phone near the Pod for approximately 90 seconds. Do not press any PIN, resume, ping, handshake, or protocol command controls.
8. Confirm the displayed timer advances throughout the wait.
9. Press **STOP OBSERVATION**. Confirm the screen shows **Observation completed**, elapsed duration, and the stop reason. The button does not disconnect the remote GATT client.
10. Export TXT and JSON diagnostics.
11. Review both files and upload them for analysis. Check that timestamps are populated, state/status are `COMPLETED`, and duration is approximately 90 seconds. If Android disconnects during the run, expect `INTERRUPTED` with the disconnect reason and the events captured before disconnect.

## Evidence to share

Share both files. They contain BLE peer addresses and nearby device information, so review those details before sharing publicly. No GPS coordinates are collected. Do not infer reverse-direction application traffic from matching client/server peer addresses; use actual request callbacks and their session timelines.
