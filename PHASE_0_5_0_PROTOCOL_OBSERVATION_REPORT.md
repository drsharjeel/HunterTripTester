# v0.5.0 Protocol Observation Boundaries

The app observes BLE advertisements and Android application-level GATT callbacks. It can record connection state, Android service discovery, local phone-server peer/request callbacks, supported remote notification callbacks, and payload bytes passed to those callbacks. It is not a raw radio sniffer and does not capture arbitrary BLE link-layer, ATT, or HCI traffic.

The supplied completed field observation lasted 121,074 ms and recorded zero application-visible payloads, with `application_commands_transmitted=false`. A zero count means only that this app's enabled Android callbacks did not deliver a payload during that recorded window. It does not establish that the Pod emitted no Bluetooth traffic.

The offline analyzer accepts explicit user input, application-visible captures, and labelled synthetic fixtures through separate paths. CRC-16/CCITT-FALSE and an 18-byte-data plus 2-byte-CRC layout remain hypotheses. A candidate CRC match does not prove packet framing or meaning. Unknown bytes are not assigned command names.

Phone-side local GATT service registration is implemented, but phone advertising is not. `LOCAL_SERVER_READY` means Android registered the service in the phone's local server. It does not mean the phone is advertising, discoverable, or that a peer has discovered the service. No advertising operation was added in v0.5.0.
