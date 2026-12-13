# DRIVE response compression on firmware 2026.38.3.2, December 13, 2026

## Data

We recounted the two rotated JSONL segments from Roadmo's local iPhone export. The tester reported iOS 27.2, a Roadmo Debug build, low speed and an active navigation route. The export records SDK `1.1.0-beta.1`. The tester later confirmed firmware `2026.38.3.2` for this run and the [December 12 baseline](2026-12-12-177-roadmo-drive.md). The export contains no firmware field. [Roadmo results](https://github.com/smallmiro/tesglance/issues/78#issuecomment-7664063579) · [Firmware confirmation](https://github.com/smallmiro/tesglance/issues/78#issuecomment-7664078578)

## Inventory

From 09:42:46 to 09:44:01 KST, the recorder logged 60 `drive_probe.result` rows on one link. Each of the 30 pairs contained one off request followed by one on request. There were no regular query completions or link losses during the comparison. Each row recorded Roadmo's latest known route state as present.

| Request | Verified DRIVE / attempts | Received reply flags | Received payload (min / median / max B) | Decoded payload (min / median / max B) | Longest same-mode success gap |
| --- | ---: | --- | ---: | ---: | ---: |
| Off | 30 / 30 | `0x00` | 325 / 327 / 336 | 325 / 327 / 336 | 2.640 s |
| On | 30 / 30 | `0x08` | 239 / 246 / 251 | 323 / 327 / 336 | 2.645 s |

Gaps use result timestamps and include the intervening read in the other mode. The app’s monotonic-clock summary rounds both to 2.6 s. Sizes measure the response payload and exclude BLE and message headers. All 60 rows reported `outcome=drive`, `wrapper=car-server-response` and zero unverified MTU faults.

## Findings

**Confirmed on this car and firmware.** With compression enabled, each verified reply contained one zlib stream that decoded to a `CarServer.Response` carrying DRIVE data. The received payload used 74.38% of the decoded bytes in aggregate, averaging 84.27 B saved per compressed reply. These figures compare each response to its own decoded size. The SDK probe maps the logged request mode to signed flags `0x02` or `0x12`. The recount uses the probe's authenticated, replay-checked metadata. [Probe contract](../../documents/md/14-lib-reading-state.md#a8-getstatecategory-infotainment)

**Unknown whether compression prevents a DRIVE outage.** Uncompressed DRIVE also succeeded in every pair. During subsequent regular uncompressed polling, the last DRIVE success at 09:51:25.872 and the next at 10:10:01.758 were 1,115.886 s apart. Between them were 554 uncertain DRIVE outcomes, 548 successful CHARGE reads, zero link losses and 542 frames reporting `RESPONSE_MTU_EXCEEDED` with failed authentication. In the field report’s separate 09:52–10:11 window (start inclusive, end exclusive), there were 526 such frames, 540 post-write DRIVE timeouts and 27 DRIVE successes, with 560 of 567 CHARGE calls successful. These frame counts span concurrent queries. The unauthenticated claims leave the cause of individual timeouts unresolved.

At 09:50:20.711 Roadmo recorded a route-clear event. The last successful DRIVE sample before the gap had the destination absent. The first sample after it had the destination present. No DRIVE samples arrived in between. A new route near 09:51 is an inference. The negotiated ATT MTU, effective vehicle payload limit and a future failure date remain unknown.

## Library hardening

The tested combination supports an explicit app setting for regular DRIVE reads. The current BLE handshake exposes session parameters. Its public summary contains a counter, vehicle clock and public key. `SoftwareUpdateState.version` is optional update information and does not establish the installed firmware or zlib capability. The schema contains optional `car_version` fields on vehicle detail and legacy vehicle state. Their selectors are extensions outside the public Go/KMP state categories. The evidence supports documenting the observed firmware and accepting authenticated uncompressed replies when the option is enabled. It establishes no automatic version cutoff. [Session schema](../../domain/src/commonMain/proto/signatures.proto) · [Vehicle schema](../../domain/src/commonMain/proto/vehicle.proto) · [Public SDK selectors](../../domain/src/commonMain/kotlin/dev/mirolab/teslable/model/StateCategory.kt) · [Pinned Go selectors](https://github.com/teslamotors/vehicle-command/blob/a4b43c1eff0e09d77deb9f2dce97031141fe8c8a/pkg/vehicle/state.go#L21-L55)

## Next scenarios

On the same car, use the ordinary data-returning API with compression enabled and measure a route-active trip and a route-free trip. Record the firmware, setting, query counts, timeouts before and after sending, link changes and longest interval between DRIVE successes. During a reproducible outage, a same-link off/on comparison would test whether the outage persists in one mode and clears in the other. Record route state as unknown while DRIVE is unavailable.

## Hand-offs

The SDK developer can use the authenticated wrapper and size observations for FR-107. Roadmo can check regular speed and gear updates, then compare reception gaps to the December 12 and 13 baselines. [SDK request](https://github.com/smallmiro/tesla-ble-kmp/issues/177#issuecomment-7664063810) · [SDK firmware confirmation](https://github.com/smallmiro/tesla-ble-kmp/issues/177#issuecomment-7664078880)

## Codex

The independent review agreed that the BLE handshake supplies no installed-firmware or compression-capability signal. Our recount establishes interoperability and the reduction in payload size on one vehicle. We agreed to use an app-selected setting on the connected vehicle and an immutable option for an individual read. The decoder can use the observed `CarServer.Response` wrapper after authentication and replay checks. The effect on reception gaps and the supported range of firmware versions remain open.
