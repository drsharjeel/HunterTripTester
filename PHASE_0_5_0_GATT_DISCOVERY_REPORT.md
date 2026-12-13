# v0.5.0 GATT Discovery Inspector

The inspector renders only records produced by Android's successful `onServicesDiscovered` callback. It performs no service refresh, characteristic/descriptor read or write, notification registration, or CCCD write.

For each reported service, it presents UUID, observed order, and primary/secondary state where Android exposes it. Each characteristic includes UUID, raw property mask, READ, WRITE, WRITE WITHOUT RESPONSE, NOTIFY and INDICATE support, read/write permission bits, and descriptor count. Each descriptor includes UUID and permissions where exposed. Unsupported operations are shown as unavailable; the UI does not try them.

The supplied v0.4.0 hardware record says three services were discovered: Generic Attribute (`1801`), Generic Access (`1800`), and `01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0`. Its expected characteristic `01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0` was reported as property `0x04` (WRITE WITHOUT RESPONSE); READ, WRITE, NOTIFY and INDICATE were false. These are historical field observations, not observations made by the v0.5.0 build.

The JSON report includes a nested `gatt_hierarchy` plus a separate `huntertrip-gatt-hierarchy.json` share artifact. Service discovery order follows the order Android returned. The app does not infer protocol semantics from UUIDs or properties.
