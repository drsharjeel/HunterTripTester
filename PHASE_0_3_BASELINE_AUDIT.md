# Phase 0.3 Baseline Audit (v0.2)

## Scope reviewed

Reviewed the v0.2 Kotlin sources under `app/src/main/java/com/huntertrip/tester`, the unit tests under `app/src/test`, `app/build.gradle.kts`, the manifest, README, and changelog. No source was changed before this audit was written.

## Existing architecture

- `MainActivity` owns the screen, permissions, selected `BluetoothDevice`, one `BleClient`, one `BleServer`, scan state, connection state, write queue, and export snapshot.
- `BleScanner` owns one foreground low-latency scan callback with a 30-second timeout. `ScannerStateManager` provides duplicate-start and stale-scan protection.
- `BleClient` owns the phone-as-central `BluetoothGatt` session. It requests connection, starts service discovery after a successful connection callback, enumerates services/characteristics/descriptors, and exposes the expected characteristic to the activity.
- `BleServer` owns a separate phone-as-peripheral `BluetoothGattServer`. It opens the local server, registers the same service/characteristic UUIDs, and gates readiness on `onServiceAdded`.
- `ConnectionManager` tracks only the remote client connection state. `GattServerReadiness` independently tracks local server registration state. `GattSessionGate` protects the client from stale GATT callbacks. The server has a separate integer generation guard.
- `SessionWriteQueue` is a client protocol write queue. MainActivity currently uses it for explicit Show PIN, Resume, PIN, time, and firmware ping packets.
- `DiagnosticLogger` records timestamp/category/direction/details strings and exports those strings with a metadata object to TXT and JSON.

## Callback and event inventory

### Phone GATT client (remote Pod)

`BleClient` records `GATT_CONNECT_REQUEST`, `GATT_CONNECTED`, `GATT_DISCONNECTED`/`GATT_FAILED`, `SERVICES_DISCOVERED`, `SERVICE`, `CHARACTERISTIC`, `DESCRIPTOR`, target-service/characteristic missing, write callback, notification, and stale-callback events. It does not currently attach the peer address/name or a stable event/session identifier to each event. Service discovery is passive; reads and notification subscriptions are not issued from the client module.

### Phone local GATT server

`BleServer` records opening/register request/service-added/failure/close events, server connection state, and a `SERVER_WRITE` event. The write callback is currently labeled direction `RX`, forwarded as `PROTOCOL_RX`, and logged as a hex string. There are no request events for characteristic/descriptor reads or descriptor writes, no session per server peer, and no explicit disconnection event name. When a response is needed, it attempts `sendResponse(GATT_SUCCESS)` without recording the transport response or validating the request. It accepts prepared writes and offsets as if they were ordinary writes.

## Can v0.2 independently track the two roles?

The Android client and local server are separate objects with separate Android callbacks, so both can be active simultaneously in the app architecture. The app does not serialize them against each other. However, the logs do not make that concurrency independently auditable: the server does not retain a peer/session map, the client and server do not share a typed event model, and the UI/export does not make the two role timelines distinct. A server connection callback alone is not proof of an application-level reverse-direction exchange.

## Lifecycle and concurrency concerns

- Client callbacks are guarded by a generation and GATT object identity. Server callbacks are guarded by a single server generation, but individual remote peers and their connection generations are not modeled.
- Logger writes are synchronized, but events have wall-clock timestamps only; concurrent callback ordering and elapsed time cannot be compared robustly.
- The API 33 write callback overload copies its value before forwarding, but the legacy callback overload is absent. Request metadata (offset, responseNeeded, preparedWrite, request ID) is discarded.
- The local server only observes writes. It does not log read/descriptor requests or notifications (notifications are a remote-client callback).
- The client discovery log records UUID/property integers as strings but omits structured permissions, named property flags, and per-session service snapshots.
- MainActivity exposes explicit protocol transmissions and a keepalive path. The observe-only default is therefore a UI default, not an enforced phase-wide write prohibition.
- `DiagnosticLogger` creates TXT/JSON from a shared mutable string event list. Export has no fixed observation interval, role-separated timelines, summary booleans, or `application_commands_transmitted` safety field.

## Existing tests

The JVM tests cover packet CRC/length/UUID/PIN helpers, connection state transitions, scanner state/de-duplication/error behavior, GATT server readiness, client session generation gating, and write queue cancellation. They do not cover structured event serialization/order, payload encoding, server request acceptance/rejection, GATT transport responses, prepared-write handling, role isolation, or a hard observe-only command guard.

## Required v0.3 changes

1. Add immutable role-tagged diagnostic events with event/session IDs, wall-clock and monotonic times, connection generation, peer, status, metadata, and copied payload represented as hex.
2. Give remote client and local server independent session timelines and descriptive callback events while retaining a combined chronological timeline.
3. Validate local server requests. Reject prepared writes and invalid offsets/characteristics; only send Android's required GATT transport response when `responseNeeded` is true, and log it explicitly. Do not synthesize protocol replies.
4. Add both legacy and API 33 server write callback signatures, route them through one handler, and prevent duplicate records per session/request.
5. Expand passive characteristic discovery metadata without reading or subscribing to remote characteristics.
6. Add a dedicated Passive Observation UI and payload inspector, with no command controls in that flow.
7. Enforce an observe-only write guard so this v0.3 build cannot enqueue or issue application-level protocol commands.
8. Extend TXT/JSON exports and tests, then document actual build and hardware verification limits.
