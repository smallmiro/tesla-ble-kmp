# Official vehicle-command schema and SDK coverage

The SDK includes corresponding schemas for all nine official protocol files and all 162 official message types. It supports all 12 official Infotainment state selectors. Some official signature fields have different meanings in the SDK schema, and 17 of the 60 official `VehicleAction` cases have no SDK request builder. [Official protocol tree](https://github.com/teslamotors/vehicle-command/tree/c5bdbc35ed54bd62d68b0db997c189b6fdffbf2f/pkg/protocol)

## Descriptor comparison

Both source trees were compiled with `protoc` into descriptor sets. The comparison matched types by protobuf name, fields by tag and enum values by name and number. The comparison checked field names, types, cardinality, oneof membership and packed and optional declarations. A supplementary pass over the same descriptors checked defaults, JSON names and reservation conflicts. Counts exclude imported well-known types. The official revision was `c5bdbc35`. The SDK baseline was `4e77a9c` with Teslemetry schema revision `e6f7afb1`. [SDK schema provenance](../../domain/src/commonMain/proto/PROTO_SOURCE.md)

| Official source file | Official messages present | Official field tags present | Official enum types present |
| --- | ---: | ---: | ---: |
| `car_server.proto` | 82/82 | 216/216 | 7/7 |
| `common.proto` | 7/7 | 29/29 | 3/3 |
| `errors.proto` | 1/1 | 1/1 | 1/1 |
| `keys.proto` | 0/0 | 0/0 | 1/1 |
| `managed_charging.proto` | 0/0 | 0/0 | 1/1 |
| `signatures.proto` | 9/9 | 34/34 | 3/4 |
| `universal_message.proto` | 4/4 | 16/16 | 4/4 |
| `vcsec.proto` | 20/20 | 76/76 | 12/12 |
| `vehicle.proto` | 39/39 | 348/348 | 15/15 |
| **Total** | **162/162** | **720/720** | **47/48** |

Of the 720 shared tags, 716 have matching field declarations. These four fields differ. [Official signatures.proto](https://github.com/teslamotors/vehicle-command/blob/c5bdbc35ed54bd62d68b0db997c189b6fdffbf2f/pkg/protocol/protobuf/signatures.proto) · [SDK signatures.proto](../../domain/src/commonMain/proto/signatures.proto)

| Message | Tag | Official name | SDK name |
| --- | ---: | --- | --- |
| `AES_GCM_Detached_Signature_Data` | 1 | `nonce` | `epoch` |
| `AES_GCM_Detached_Signature_Data` | 4 | `tag` | `nonce` |
| `AES_GCM_Detached_Signature_Data` | 5 | `prefix` | `tag` |
| `SessionInfo` | 7 | `flags` | `field_7` |

The missing enum, `SessionInfoFlags`, documents capability negotiation for detached encryption. The Go signer reads it. The current Kotlin signer uses personalized request authentication and the existing GCM response path. It does not select detached encryption. The four tag differences therefore describe a schema and implementation gap in detached encryption. They provide no DRIVE compression capability information. [Official signer](https://github.com/teslamotors/vehicle-command/blob/c5bdbc35ed54bd62d68b0db997c189b6fdffbf2f/internal/authentication/signer.go) · [SDK signer](../../domain/src/commonMain/kotlin/dev/mirolab/teslable/protocol/Signer.kt)

Four Teslemetry selector extensions occupy tags the official `GetVehicleData` reserves. They are `getLegacyVehicleState` (5), `getVehicleConfig` (6), `getSohState` (12) and `getVehicleDetailState` (13). None is mapped by the SDK's public `StateCategory`. [Official car_server.proto](https://github.com/teslamotors/vehicle-command/blob/c5bdbc35ed54bd62d68b0db997c189b6fdffbf2f/pkg/protocol/protobuf/car_server.proto) · [SDK request mapping](../../application/src/commonMain/kotlin/dev/mirolab/teslable/application/infotainment/StateQueries.kt)

## SDK behavior

`Vehicle.getState` routes all 12 official `GetVehicleData` selectors. SDK tests cover the mappings, with 11 categories previously observed on a real car. The broader Infotainment request builders cover 43 of the 60 official `VehicleAction` tags, including the state-query wrapper. Several public methods share a tag. [Reading state](../../documents/md/14-lib-reading-state.md) · [Vehicle commands](../../documents/md/15-lib-commands.md)

| Official `VehicleAction` cases with no SDK request builder | Tags |
| --- | --- |
| Speed limit and administrator reset | 7, 8, 9, 79 |
| Nearby charging sites | 23 |
| HomeLink | 33 |
| Vehicle name | 54 |
| Guest mode | 65 |
| Erase user data | 72 |
| PIN to Drive | 77, 78, 89 |
| Parental control commands | 109–113 |

The Go SDK requires a Fleet API connector for `SetPINToDrive`. The project scope is BLE. Availability of other commands in the descriptor establishes their wire definitions. BLE availability and vehicle behavior require separate verification. [Official security commands](https://github.com/teslamotors/vehicle-command/blob/c5bdbc35ed54bd62d68b0db997c189b6fdffbf2f/pkg/vehicle/security.go) · [Product requirements](../prd/PRD.md)

## Incoming BLE notifications and app events

The Go connector subscribes to the receive characteristic. The Kotlin adapter observes the same characteristic through Kable. The SDK reassembles BLE chunks and dispatches complete protobuf envelopes. Correlated replies go to the outstanding request. Encrypted replies undergo GCM verification and replay checks. Compression-enabled DRIVE reads require authentication. An unsigned VCSEC broadcast without a request UUID or session info goes to `Vehicle.events` for the active connection. Status and authentication requests have typed events. An eligible broadcast carrying only unrecognized content becomes `Unrecognized`. Tests cover reassembly, event delivery, exclusion of addressed or signed frames, disconnect and a fresh subscription on reconnect. [Go BLE connector](https://github.com/teslamotors/vehicle-command/blob/c5bdbc35ed54bd62d68b0db997c189b6fdffbf2f/pkg/connector/ble/ble.go) · [SDK broadcast contract](../../documents/md/14-lib-reading-state.md#b2-what-the-library-does-with-broadcasts-vehicleevents)

Roadmo records `ble.push` only after consuming an SDK `Vehicle.events` item. The pulled iPhone Duo export contains 271 status, five authentication-request and 113 unrecognized events. In the 14:19–14:39 driving comparison it contains 60 status, one authentication-request and eight unrecognized events. Roadmo retained event kinds and counts. Those records verify delivery to the iOS app and do not identify the payloads in the unrecognized events. [Roadmo subscription and handling at the capture revision](https://github.com/smallmiro/tesglance/blob/7732c8c/Tesglance/BLE/TeslaBLEService.swift) · [Roadmo capture evidence](2026-12-13-190-roadmo-field-evidence.md)

The SDK's exported `VehicleDataSubscription` messages are Teslemetry schema extensions. The SDK has no Infotainment state subscription API. DRIVE and CHARGE come through explicit state queries. Different-address frames are observation-only. [SDK schema](../../domain/src/commonMain/proto/car_server.proto) · [SDK state API](../../sdk/src/commonMain/kotlin/dev/mirolab/teslable/Vehicle.kt)

## DRIVE and CHARGE implications for #190

Tags 2, 3, 5, 6 and 13 are absent from `DriveState` in the SDK, the pinned Go baseline and the current official Go schema. In the first Go commit defining `DriveState`, speed is already 102 and power is 103. The current Teslemetry schema explicitly reserves 5 and 6 as obsolete odometer and floating-point speed fields. Tags 2, 3 and 13 remain undocumented in the inspected sources. [Initial Go definition](https://github.com/teslamotors/vehicle-command/blob/7457011/pkg/protocol/protobuf/vehicle.proto) · [Current Go vehicle.proto](https://github.com/teslamotors/vehicle-command/blob/c5bdbc35ed54bd62d68b0db997c189b6fdffbf2f/pkg/protocol/protobuf/vehicle.proto#L173-L193) · [Teslemetry reservations](https://github.com/Teslemetry/tesla-protocol/blob/073fccaf8d4357723dff2d52b71f87d8bf69a2d0/proto/command/vehicle.proto#L263-L269)

The SDK includes all 75 official `ChargeState` tags and 16 Teslemetry extensions. The official schema therefore supplies no missing `ChargeState` tag that explains the observed 9 B. A fresh Roadmo capture of field numbers and wire types is needed to identify the data and decide whether to define it. [Roadmo field evidence](2026-12-13-190-roadmo-field-evidence.md)
