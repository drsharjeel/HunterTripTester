# v0.5.0 Connection Reliability Investigation

## Supplied hardware evidence

The v0.4.0 field record reports three explicit attempts to `RE_DISP` (`00:60:37:59:FD:51`): REMOTE-001 and REMOTE-002 ended with Android GATT status 147; REMOTE-003 connected in 733 ms and discovered three services. This report treats those events as user-supplied hardware evidence. No new physical test was performed during v0.5.0 development.

## Source audit

In v0.4.0, `BleClient.connect()` called `BluetoothDevice.connectGatt(..., TRANSPORT_LE)`, stored the returned `BluetoothGatt`, and used `GattSessionGate` plus object identity to ignore callbacks from prior sessions. A successful connection callback immediately invoked `discoverServices()`. The client closed the object on a disconnect callback and had a 2.5-second disconnect cleanup timeout. There was no connection timeout or service-discovery timeout, and lifecycle state was split between `connectedSession`, a GATT reference, and the Activity's coarser `ConnectionManager` state. Status 147 fell through to generic `GATT status 147` text.

The main risk was a missing callback leaving a GATT object and the UI in a connecting/discovery state without bounded cleanup. The generation guard already reduced stale callback corruption, but it did not itself close a session whose callback never arrived. The v0.5 lifecycle now associates each connection generation with explicit states, has bounded callback timeouts, and closes timed-out resources. The retry cap is three attempts and every retry requires a separate user action.

## Status 147 conclusion

The exact cause remains **unresolved**. The supplied report lacks Android Bluetooth HCI/btsnoop capture, vendor stack diagnostics, and comparable controlled connection attempts. Status 147 is retained verbatim as `GATT_STATUS_147_UNRESOLVED_PLATFORM_STATUS`; it is not given a guessed root cause. The fact that a later attempt succeeded is not enough to establish whether earlier failures came from timing, peer behavior, Android resource state, or another cause.

## Lifecycle changes

- States: `DISCONNECTED`, `CONNECTING`, `CONNECTED`, `DISCOVERING_SERVICES`, `SERVICES_DISCOVERED`, `FAILED`, `DISCONNECTING`, `CLOSED`.
- Session/generation checks remain associated with the callback closure and GATT identity.
- A 20-second no-connection-callback deadline records `REMOTE_CLIENT_CONNECTION_TIMEOUT` and closes the GATT object.
- A 15-second no-service-discovery-callback deadline records `REMOTE_SERVICE_DISCOVERY_TIMEOUT` and closes the GATT object.
- Existing 2.5-second disconnect callback cleanup remains.
- Explicit failure/callback statuses and monotonic connection latency are retained in events.
- Three attempts are permitted per failed attempt sequence; no automatic retry loop exists.

## Remaining evidence needed

To establish a more precise root cause, a future controlled field run would need Android version/build, app event timeline with millisecond times, exact connection API parameters, Bluetooth HCI snoop log around all attempts, Pod power/connection state, and whether a prior `BluetoothGatt` had closed. Such evidence should be gathered without sending application protocol commands.
