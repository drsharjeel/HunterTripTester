# Phase 0.4.0 Test Report

## Automated JVM tests

Command: `./gradlew test --no-daemon` (Windows equivalent executed as `.gradlew.bat test --no-daemon` with JDK 17 and Android SDK 35 configured).

Result: **passed** — 57 Debug tests and 57 Release tests (114 total; zero failures or errors). Coverage includes the existing scanner/session/observation/server/queue tests and new deterministic tests for hex codec errors, CRC hypothesis validation, endian decoding, packet stats/capture bounds, simulation isolation, command guard, and evidence-gated checklist behavior.

## Build

Command: `./gradlew assembleDebug --no-daemon` (Windows equivalent `.gradlew.bat assembleDebug --no-daemon`). Result: **passed**. APK path: `app/build/outputs/apk/debug/app-debug.apk`.

Static analysis: `./gradlew lint --no-daemon` passed with 0 errors and 84 warnings (mostly existing localization/API/deprecation recommendations).\n\n## Other environments

- Static code review: performed; see the architecture and implementation reports.
- Emulator: not run.
- Physical Android phone: not run for v0.4.0.
- Actual Royal Enfield Tripper Pod: not run for v0.4.0.
- Simulation: deterministic offline JVM simulator scenarios are covered by unit tests; they are not hardware tests.


