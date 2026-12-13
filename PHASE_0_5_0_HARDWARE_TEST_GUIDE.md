# v0.5.0 Hardware Test Guide

No physical-device or Tripper Pod test was performed during development. Use this procedure only after installing the debug APK on the OnePlus CPH2613 and keeping the motorcycle parked with ignition on.

1. Power the Tripper Pod normally and switch Bluetooth on. Grant the requested Nearby Devices permissions.
2. Open HunterTrip Tester and choose **Passive Observation**.
3. Scan once and select `RE_DISP` (confirm the address if shown). Scanning does not connect automatically.
4. Press **CONNECT TO SELECTED DEVICE** and wait for `SERVICES_DISCOVERED`. If it fails, note the exact status and timestamp; retry only through a separate user action, up to three attempts.
5. Open **READ-ONLY GATT INSPECTOR** and review the discovered hierarchy. Do not attempt unsupported operations.
6. Start observation explicitly. Keep the phone near the Pod for 90 seconds without pressing any command or handshake control.
7. Stop observation. Check the elapsed duration and whether the report says `NO APPLICATION-VISIBLE GATT PAYLOADS CAPTURED`.
8. Export all five files: full JSON, full TXT, compact summary, connection timeline JSON, and GATT hierarchy JSON.
9. Review identifiers and nearby-device metadata before sharing. Include Android build details and note whether status 147 recurred.

The observation is passive at the application protocol layer. The app does not enable advertising, remote reads, notifications, or CCCD writes. An empty app-visible payload count is not evidence that no Bluetooth traffic occurred.
