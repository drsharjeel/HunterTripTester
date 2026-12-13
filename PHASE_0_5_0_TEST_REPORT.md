# HunterTrip Tester v0.5.0 Test Report

## Commands and results

Environment: Windows PowerShell, Gradle wrapper 8.13, local JDK 17, Android SDK Platform 35.

- `./gradlew test --no-daemon` — **PASS**. Debug unit tests: 65 passed, 0 failed; Release unit tests: 65 passed, 0 failed (130 variant executions total).
- `./gradlew lint --no-daemon` — **PASS**. Zero errors; 86 warnings reported. The warning set is primarily existing `SetTextI18n` findings (76) plus dependency/sdk/attribute/icon findings. No new release-blocking static finding was reported.
- `./gradlew assembleDebug --no-daemon` — **PASS**. APK produced at `app/build/outputs/apk/debug/app-debug.apk`.
- Instrumentation tests — not run; the project has JVM unit tests and no device/emulator run was performed.
- Emulator tests — not run.
- Physical OnePlus / Tripper Pod tests — not run for v0.5.0.

The test task was initially attempted with the system Java 8 and failed before build configuration; rerunning with the bundled local JDK 17 and configured Android SDK completed successfully. That initial environment-selection failure was not a source test failure.

## Coverage added

- State transitions, connection latency using injected monotonic values, duplicate attempt rejection, stale generation rejection, three-attempt failure bound including after GATT cleanup, disconnect while connecting, and explicit unresolved status 147 text.
- GATT hierarchy serialization including `0x04` WRITE WITHOUT RESPONSE and unavailable READ.
- Separate connection timeline output structure, v0.5 report identity, no-payload explanatory text, non-advertising status, and `application_commands_transmitted=false`.
- Existing v0.4 offline analyzer, observation, scan/session, local server readiness and command-guard tests remain in the suite.

Unit tests do not validate Android Bluetooth callback timing or physical Pod behavior.
