# Roadmo DRIVE and CHARGE evidence for #190

## Data

Eight Roadmo JSONL segments were copied from the physical iPhone Duo on December 13 at 20:27 KST. The export remained in Roadmo's ignored build directory. The original records remain on the device. The recount used timestamps, category, status, field names and sizes. Query IDs were used only to detect duplicate records across exports. [Issue #190](https://github.com/smallmiro/tesla-ble-kmp/issues/190) · [Roadmo field comparison](https://github.com/smallmiro/tesglance/blob/8c60164/docs/drive-destination-field-comparison.html)

| Observation | Roadmo Debug build identity | SDK provenance |
| --- | --- | --- |
| 09:42–09:44 parked compression pairs | Earlier experiment | The separately documented experiment used `1.1.0-beta.1` |
| 13:02–13:26 route-free drive and park | `daeb172-dirty` | The source pins `1.1.0-beta.1`. The dirty marker limits verification of the exact installed revision |
| 14:19–14:39 route comparison | `7732c8c`, clean, recorded by `app.launch` at 14:02:55 | The build configuration and SwiftPM lockfile pin stable `1.1.0` at `5b998fc` |

The Roadmo report gives firmware `2026.38.3.2` for this comparison. The export has no installed-firmware field. The earlier parked experiment has separate tester confirmation of that firmware. The Roadmo app version reported in the launch record is `1.0.0` build 13 and describes the app. [Earlier experiment](2026-12-13-177-roadmo-compression.md) · [Roadmo drive build configuration](https://github.com/smallmiro/tesglance/blob/7732c8c/project.yml#L7-L10) · [Drive build SwiftPM lockfile](https://github.com/smallmiro/tesglance/blob/7732c8c/Tesglance.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved)

## Inventory

Counts use `query.finished` from 14:19:00 inclusive through 14:40:00 exclusive KST. The DRIVE request mode comes from `request_compression`. The manual preference changed at 14:23:06.

| DRIVE option | Successful | Post-write timeout with other response observed and an unverified MTU claim during the wait | Post-write timeout with no correlated response | Re-encoded `VehicleData` on success |
| --- | ---: | ---: | ---: | --- |
| Off | 136 | 18 | 4 | 264–325 B |
| On | 908 | 0 | 29 | 283–375 B, with 257 above 350 B |

CHARGE had 1,085 successes, nine post-write timeouts and one disconnected transport failure in 1,095 calls. LOCATION had 344 successes and 19 post-write timeouts in 363 calls. A legacy app hint for one LOCATION timeout reported an unverified MTU fault despite the SDK reporting no correlated response for that call. The app legacy hint observes a shared fault counter during overlapping requests. The `infotainment_reply` event has its own count of 18 frames claiming `RESPONSE_MTU_EXCEEDED`, with 15 in the 14:22 minute and three in 14:23. All 18 had `authentication=gcm-failed`. [Roadmo read and diagnostics at the capture revision](https://github.com/smallmiro/tesglance/blob/7732c8c/Tesglance/BLE/TeslaBLEService.swift#L1323-L1376)

## Findings

### DRIVE payload and message sizes

The successful decoded messages were re-encoded for the size fields. On the earlier parked sample, one manual probe recorded 14 fields and 231 B for `DriveState`, with 282 B for `VehicleData` containing `location_state`. The 17 regular parked successes at 13:24–13:26 measured 231–232 B for `DriveState` and 282–284 B for `VehicleData`. Before the destination was set in the later drive, 53 regular successes had 18 fields, 258–259 B for `DriveState` and 264–311 B for `VehicleData`. With the destination set, 578 regular 22-field successes measured 307–319 B for `DriveState` and 314–375 B for `VehicleData`. One transition reply had 21 fields and 304 B for `DriveState`. The destination occupied 25 UTF-8 bytes in this capture. `location_state` appeared and disappeared within DRIVE replies. The recorded size difference between the two messages varied with the reply.

The 2,500 `gcm-ok` Infotainment replies in the driving window had ciphertext payloads of 48–325 B, serialized `RoutableMessage` sizes up to 428 B and envelope overhead of 102–106 B. These frame rows span concurrent categories and carry no app query ID. The BLE link adds its own two-byte length prefix. An earlier capture reached 350 B of ciphertext and 453 B for a serialized envelope. The 350 B figure is an observed successful payload size. The effective vehicle limit and the negotiated ATT MTU remain unverified. [Earlier size measurements](2026-11-01-build18-link-health.md) · [Pinned Go BLE framing](https://github.com/teslamotors/vehicle-command/blob/a4b43c1eff0e09d77deb9f2dce97031141fe8c8a/pkg/protocol/protocol.md#L146-L164)

### CHARGE unknown fields

**Unknown identity.** Each of the 2,486 distinct successful regular CHARGE queries with a recorded `state_unknown_bytes` value in the new export carried 9 B. Ten separate successful manual probes also reported 9 B. The older two export directories named in the Roadmo report have 700 and 2,047 regular successes at 9 B. All 700 query IDs occur in both exports, giving 2,047 distinct records across them. Adding both export totals produces the 2,747 figure in #190. The fresh export adds 439 distinct successes at 9 B. Older successful queries without shape instrumentation remain unmeasured.

Roadmo records `charge_state.unknownFields.size` and the generated message's known field names. Its observation logger stores envelope lengths and authentication metadata and discards the transport data and free-form SDK text. The exports contain no unknown-field tags, wire types or byte contents. A total length of 9 B is consistent with multiple protobuf encodings. CHARGE schema decisions require an observed tag and independent evidence for its meaning. [Roadmo state shape](https://github.com/smallmiro/tesglance/blob/7732c8c/Tesglance/App/AppDiagnostics.swift#L138-L171) · [Observation allowlist](https://github.com/smallmiro/tesglance/blob/7732c8c/Sources/TesglanceCore/TeslaBLEObservations.swift)

The current official schema adds no `ChargeState` tag missing from the SDK. The source comparison also records which unused DRIVE tags are known obsolete. [Official schema and SDK coverage](2026-12-13-vehicle-command-schema-coverage.md)

### Compression-on timeouts

**Unknown origin.** The 29 failed reads in the on group ended with `timeout_after_send=true` and `timeout_observation=no_response_observed`. No driving-window rows carried `compression_failure`, a field the app records when the SDK returns it. The dispatcher records a matched response before authentication and application decoding. A missing correlated response can still follow a missing chunk, incomplete reassembly, a frame rejected before correlation or a late response. The captured metadata cannot resolve that boundary. [Roadmo report fields](https://github.com/smallmiro/tesglance/blob/7732c8c/Tesglance/App/AppDiagnostics.swift#L118-L130)

## Library hardening

The SDK owner can verify the four synthetic size profiles, authenticated plain and compressed replies on one session, typed decode failures and fragmented transport delivery. Large successful replies justify distinguishing wire ciphertext size, serialized envelope size and decoded data size in `{{LIB_DOCS_DIR}}14-lib-reading-state.md`. The 29 timeouts provide no cause for a change in retry behavior.

## Next scenarios

At a parked vehicle, record the installed firmware from the vehicle display and run ten read-only CHARGE queries after the Infotainment session is established. In Roadmo Debug, inspect the top-level protobuf tags and wire types inside `charge_state.unknownFields` in memory. Retain the path, byte count and tag and wire-type pairs only. Repeating the sample after reconnecting can confirm the tags persist. Compare them with the official and extended schemas before proposing a field definition. A separate compression-on run with timestamps and counters for completed frames and incomplete reassembly would help localize false no-response timeouts without recording payload values.

## Hand-offs and Codex

The SDK owner and independent Codex review agreed that a byte count cannot identify unknown fields. The review points to the SDK's existing `ProtoReader` tag-and-skip pattern as a model for Roadmo diagnostics. It also identified that the SDK fake sends complete envelopes, so an additional framing test covers a distinct boundary. The SDK owner will handle tests and usage documentation. Roadmo owns a fresh capture of CHARGE tags and firmware. The field identity and the origin of the 29 timeouts remain open.
