# Phase 0.3.1 Root Cause Report

## Evidence and call path

In the v0.3 source, `MainActivity.onCreate()` creates one `DiagnosticLogger`. The Passive Observation screen's **START OBSERVATION** button calls `MainActivity.startPassiveObservation()`. That method calls `logger.startObservation()` synchronously, then starts a separate Activity-owned ticker. `DiagnosticLogger.startObservation()` synchronously sets its wall-clock start timestamp and monotonic start value before writing `OBSERVATION_STARTED`. `MainActivity.showExportNotice()` later calls `logger.export()` on that same Activity field; `DiagnosticLogger.export()` reads its own timestamp fields and event timeline directly. There is no asynchronous start callback, timer-start race, or alternate exporter state instance in this call path.

Consequently, an export with null start/end timestamps and event metadata `observation_elapsed_ms=not_started` proves that `startObservation()` had not run on the `DiagnosticLogger` instance used for that export. The supplied summary does not include the raw JSON or an `OBSERVATION_STARTED` entry, so it cannot distinguish whether the Start button was never pressed or whether an Activity recreation/process restart replaced the logger after it was pressed. The v0.3 UI guide did instruct the tester to press Start; the code did not enforce or persist that step.

## Specific lifecycle defects

- Observation lifecycle was split between `MainActivity.passiveObservationActive` / `passiveObservationStartedAt` and `DiagnosticLogger`'s timestamp fields, with no shared state machine or session ID.
- The event timeline, start/end timestamps, and timer state were Activity-instance fields. `onDestroy()` stopped the timer and closed BLE resources; a recreated Activity constructed a fresh logger and lost the previous in-memory events and observation timestamps.
- The ticker was a UI-only `Handler` runnable. It did not define whether a session had started or completed and could not protect a newer session from an old runnable.
- Start was accepted without requiring a connected remote client or completed discovery. Duplicate start/stop behavior depended on a Boolean and had no terminal reason.
- Export always described a null end as “still running or not recorded,” with no explicit `NOT_STARTED`, `RUNNING`, `COMPLETED`, `INTERRUPTED`, or `FAILED` status. It could not tell a never-started test from a completed zero-request test.
- The logger used `System.nanoTime()` internally rather than Android's `SystemClock.elapsedRealtime()` and exported only a duration value, not a session identity or stop reason.

## Dual-role and advertising audit

`BleClient` owns the phone's remote GATT client and has a generation-checked callback that records connection, service discovery and disconnect events. `BleServer` independently owns a phone-side `BluetoothGattServer`, records service registration and peer callbacks, and maps each peer connection to a server session. The observed 34 ms callback separation and matching peer address are supplied prior hardware evidence. They are two role-specific Android callbacks, but the supplied event summary does not include subsequent disconnect times, so it cannot establish how long both remained active together or prove application-level exchange.

The complete v0.3 source has no `BluetoothLeAdvertiser`, `startAdvertising()`, or advertising callback. `BleServer.open()` opens a local GATT server and registers a service only. Therefore the source does not support a claim that this app advertised the server or that the Pod initiated a reverse connection as a result of app advertising. The reason Android reported the same peer through both role callbacks remains undetermined. A local-server peer callback alone does not prove that the Pod sent a request.

## Repair direction

Phase 0.3.1 will use a single explicit observation controller with a unique session ID, ISO wall-clock timestamps, monotonic elapsed time, terminal stop/failure reason, and states `IDLE`, `STARTING`, `OBSERVING`, `STOPPING`, `COMPLETED`, and `FAILED` (with interrupted export status). The controller will be owned by the diagnostic session rather than a view/ticker. Duplicate starts/stops will be rejected; exports will serialize explicit status and request counts. A remote disconnect during observation will finish the session as interrupted. Activity configuration changes will retain the event/session object where Android permits and mark BLE teardown as an interruption rather than silently resetting the report.

No v0.3.1 physical phone or Tripper Pod test has been performed as part of this source audit.
