# Error Handling

Scope: M1 error model, M2 retries and timeouts, M3 transport and key store errors, M4 `InsufficientPrivileges`, `UnknownVcsecError` and per-command re-query for VCSEC, M5 invalid arguments and per-command re-query for the Infotainment commands, broadcast events (`Vehicle.events`, FR-035), `KeyStoreError.Locked` on a locked iPhone from the key store and the handshake (FR-037), queries while another BLE client is active, `getState` results, the response size limit and reply authenticity (FR-033). Go original: `08-errors.md` (MessageFault meanings and remedies in §3.1).

## Three outcomes (`VehicleResult<T>`)

| Outcome | Meaning | What the app does |
|---|---|---|
| `Success(value)` | The vehicle confirmed | Use the value |
| `Uncertain(error)` | A command: the vehicle may have executed it but it could not be confirmed (`error.mayHaveSucceeded == true`). A query: no data was confirmed; nothing was executed (§`getState` results) | Command: do not resend, query state again (`vehicleStatus()` for VCSEC; `getState()` for Infotainment state). Query: keep the last value and ask again later |
| `Failure(error)` | Not executed | Branch on `error` |

Swift: `switch onEnum(of: result) { case .success(let s): … case .uncertain(let u): … case .failure(let f): … }`.
Full example: `12-lib-getting-started.md`.

Caller cancellation is not converted to a value: `CancellationException` propagates.

## `VehicleError` hierarchy

Every error has `message` (English), `mayHaveSucceeded` and `temporary`. `shouldRetry()` is
`!mayHaveSucceeded && temporary` (Go `ShouldRetry`). The library already retries with this rule (M2), so apps do not
write retry loops. One exception: `KeyStoreError.Locked` is `temporary` but the library never retries it, because only
the user can unlock the phone; the app calls again after the unlock.

| Type | When | temporary | mayHaveSucceeded |
|---|---|---|---|
| `ProtocolFault(fault)` | The vehicle sent a `MessageFault` code (except `UNKNOWN_KEY_ID` → `KeyNotPaired`, `INSUFFICIENT_PRIVILEGES` → `InsufficientPrivileges`) | true only for BUSY, TIMEOUT, INVALID_SIGNATURE, INVALID_TOKEN_OR_COUNTER, INTERNAL, INCORRECT_EPOCH, TIME_EXPIRED, TIME_TO_LIVE_TOO_LONG | true only for NONE, RESPONSE_MTU_EXCEEDED |
| `KeyNotPaired` | `UNKNOWN_KEY_ID`, or session_info `KEY_NOT_ON_WHITELIST` | false | false |
| `InsufficientPrivileges` | `INSUFFICIENT_PRIVILEGES` (fault 7): the key's role or the vehicle state does not allow the command (Driver managing keys, Vehicle Monitor sending control commands, driving, valet) | false | false |
| `Busy` | `operation_status WAIT` | true | false |
| `UnknownFault(rawCode)` | A `MessageFault` code that is not in this library's proto schema (newer firmware). `message` is `unrecognized error code <rawCode>`; check for a library update | false | false |
| `UnknownKeychainCode(rawCode)` | A `whitelistOperationInformation` code that is not in this library's proto schema. `message` is `keychain operation failed: unrecognized code <rawCode>` | false | false |
| `UnknownVcsecError(rawCode)` | A VCSEC `nominalError` code that is not in this library's proto schema. `message` is `vcsec could not execute command: unrecognized error code <rawCode>` | false | false |
| `UnknownResponse` | Unrecognized `session_info.status` or `operation_status` value (no code). Includes session_info status 2 `SESSION_INFO_STATUS_INVALID_HANDLE`, which exists only in the Teslemetry schema (the Go code treats it as unknown) | false | false |
| `NotConnected`, `NoSession`, `RequiresKey` | Call order error | false | false |
| `BadResponse(detail)` | Response could not be parsed | false | true for VCSEC and Infotainment responses |
| `KeychainRejected(code)` | Key add or remove rejected | false | false |
| `VcsecRejected(error)` | VCSEC `nominalError` | false | false |
| `InfotainmentRejected(reason)` | `actionStatus ERROR` | false | false |
| `TransportError.*` | Scan, connect, write (M3) | true only for `ScanTimeout`, `ConnectFailed`, `WriteFailed` | false |
| `KeyStoreError.*` | Key store (M3; `Locked` FR-037, also from `startSession()`) | true only for `Locked` | false |
| `Timeout(afterSend)` | Command or query timed out. `afterSend` is true once the request's first BLE write was started, even if the write never completed (§Retries and timeouts). Always false for the handshake | true | `afterSend` |
| `InvalidArgument(detail)` | Bad call argument; nothing was sent (§Invalid arguments) | false | false |

**Proto schema and error codes (2026-10-18, ADR-0002 revision).** "In the proto schema" means the pinned
Teslemetry/tesla-protocol snapshot (`19-lib-architecture.md`), a superset of the official protos. Codes it defines are no
longer reported as `Unknown*` with a raw code but as the named type, with the same `temporary = false` and
`mayHaveSucceeded = false`. The names of these codes come from the schema and are not confirmed on a real vehicle:

| Code | Was | Now |
|---|---|---|
| `MessageFault` 29 `MESSAGEFAULT_ERROR_COMMAND_REQUIRES_PHYSICAL_PROXIMITY` | `UnknownFault(29)` | `ProtocolFault(fault)`, not retried |
| `whitelistOperationInformation` 29–32 (rider and predelivery key rules) | `UnknownKeychainCode(n)` | `KeychainRejected(code)` |
| `GenericError` 8 `GENERICERROR_KEY_NOT_FOUND`, 9 `GENERICERROR_NOT_SUPPORTED` | `UnknownVcsecError(n)` | `VcsecRejected(error)` |
| session_info status 2 `SESSION_INFO_STATUS_INVALID_HANDLE` | `UnknownResponse` | `UnknownResponse` (the official Go code does not know it either) |

Match on the error type, not on `message`: `message` now carries the code name instead of the number.

## Invalid arguments (`InvalidArgument`)

`InvalidArgument` means the library refused a call argument before sending anything. Nothing reached the vehicle, so
there is nothing to re-query: fix the argument. The library checks only what the Go original checks; other values are sent as given and the
vehicle decides (for example a charge limit or a temperature out of range comes back as `InfotainmentRejected` or
succeeds).

| Call | Rule | `detail` | Checked |
|---|---|---|---|
| `setSeatCooler(level, seat)` | `seat` is `FRONT_LEFT` or `FRONT_RIGHT` | `invalid seat position for seat cooler: <SEAT>` (for example `…: SECOND_ROW_LEFT`) | Before the session check: returned even without a session |
| `scheduleDeparture(departAtMinutes, …)` | `departAtMinutes` is in `0..1440` (both ends allowed) | `invalid departure time: <n> minutes after midnight (expected 0..1440)` | Before the session check |
| `enableValetMode(pin)` | `pin` is exactly four ASCII digits `0`–`9`; other scripts' digits and full-width digits are refused | `PIN codes must be four digits` (the PIN itself is never in an error or a log) | Before the session check |
| `setVolume(volume)` | `volume` is in `0..10` and not NaN | `invalid volume (should be in [0, 10])` | Before the session check |
| `addKey`, `addKeyRequest` (`PairingEvent.Failed`) | `role` is not `KeyRole.UNKNOWN` | `role UNKNOWN cannot be enrolled` | Before sending (`13-lib-pairing.md`) |
| `connect(vin, key, target)` | `target` is an advertisement of `vin` | `advertisement <local name> is not for this VIN` | Before connecting |
| Any request | The framed message is at most 1024 bytes (`14-lib-reading-state.md` A1); a very long schedule `name` could exceed it | `message exceeds 1024 bytes` | By the transport, after the session check |

The Go original returns `invalid seat position` and `invalid departure time` for the first two; the condition and the
point of the check are the same, only the wording is longer here. The PIN and volume texts are Go's own. Go lets a NaN
volume through (both comparisons are false); this library refuses it. Match on the type, not on `detail`: `detail` is
text for people and logs.

## Transport and key store errors (M3)

The library already retries connecting at 1 s intervals inside the `connect` timeout. The last column says what the app
should do.

| Error | Meaning | temporary | App action |
|---|---|---|---|
| `TransportError.ScanTimeout` | No advertisement of the vehicle was found before the `connect` deadline. A `connect` that found the vehicle, or started opening a `target` the library remembers, never ends with this error | true | Check the vehicle is in range, try again |
| `TransportError.MaxConnectionsExceeded` | The vehicle already has 3 BLE connections | false | Disconnect another device, try again |
| `TransportError.ConnectFailed(cause)` | Connect, service discovery or subscription failed, or the `connect` deadline passed after the vehicle was found or while opening a remembered `target` | true | Retry after a moment |
| `TransportError.Disconnected` | BLE link dropped | false | `Vehicle.disconnect()`, then a new `connect` |
| `TransportError.BluetoothOff` | Bluetooth is off | false | Ask the user to turn it on |
| `TransportError.PermissionDenied` | No Bluetooth permission | false | Request permission or open Settings |
| `TransportError.WriteFailed(cause)` | Write failed | true | Retried by the library; reconnect if it persists |
| `KeyStoreError.HardwareUnavailable` | `REQUIRE_HARDWARE` but no hardware key | false | Use `PREFER_HARDWARE` or check the device |
| `KeyStoreError.KeyNotFound` | No key under that alias | false | Create one with `getOrCreate` |
| `KeyStoreError.PlatformFailure(cause)` | Platform key store error. `stored key is corrupted` means the stored key is damaged | false | Corrupted keys are not replaced automatically: `delete` then `getOrCreate`, and **enroll the new key again** (`17-lib-platform-notes.md` §Key storage) |
| `KeyStoreError.Locked` | iOS: the phone is locked and the key is `WHEN_UNLOCKED`, or the phone was not unlocked since restart (`errSecInteractionNotAllowed`, -25308). Returned by `getOrCreate`, `get`, `delete`; creation does not fall back to a software key. Also returned by `startSession()` when the lock blocks a Secure Enclave key object read before the phone locked (issue #96) | true | **Do not delete or re-create the key.** Call again after the phone is unlocked. For use while locked, create a key with `KeyAccessibility.AFTER_FIRST_UNLOCK` under a new alias and enroll it (`13-lib-pairing.md` §Key accessibility). The library retries neither key store calls nor the handshake |

Call `Vehicle.disconnect()` even after the link dropped so session keys and the scope are released.

**Which error a `connect` deadline gives (#140).** The error of the last failed attempt comes first. With no failed attempt:

| Before the deadline | Error |
|---|---|
| A scan run by `connect` delivered the vehicle's advertisement (a `[connect:scan-hit]` observation line, `18-lib-troubleshooting.md`) | `ConnectFailed("vehicle found but the connection did not complete before the deadline")` |
| No scan ran: an open started from a `target` the library remembers from `scan`. That advertisement can be stale, so the `cause` does not say the vehicle was found | `ConnectFailed("connection to the remembered target did not complete before the deadline (no scan ran)")` |
| No advertisement was found and no open started | `ScanTimeout` |

Before #140 the first two rows were also `ScanTimeout`, so this changes the error type an app sees for those cases. A
remembered `target` that is out of range is one of them: it reports `ConnectFailed`, not `ScanTimeout`, because no scan ran
to show the vehicle is gone. `temporary`, `mayHaveSucceeded` and `shouldRetry()` are the same for all three, so a retry or
backoff that does not look at the type behaves as before. Code that matches `ScanTimeout` no longer sees those two cases;
code that matches `ConnectFailed` now does. `cause` is text for people and logs: match on the type, not on `cause`. The Go
original does not separate these cases: it returns the last error, otherwise one generic deadline error (`ctx.Err()`,
`ble.go:270-275`).

## Broadcast events (`Vehicle.events`)

`events` has no error values and never throws. It completes normally when the link drops or `disconnect()` is called
(`14-lib-reading-state.md` B2); the reason for a link loss is in `connection` (`Disconnected(reason)`).

| Situation | What happens | App action |
|---|---|---|
| A collector falls more than 64 frames behind | New frames are dropped for every collector of that connection and counted per connection. `WARN` (tag `Dispatcher`) on the first drop and every 100th: `Dropping plain broadcast because the broadcast buffer is full (dropped N since connect)`. **Not an error:** no `VehicleError`, and the flow keeps running | Keep the collector light and hand slow work to another coroutine. The vehicle resends its status, but that can take 60 s while awake with a person present and was not measured otherwise (Likely, `14-lib-reading-state.md` B3.1). To get the state sooner, read `vehicleStatus()` |
| A broadcast the library cannot decode | `VehicleEvent.Unrecognized` with an empty `unknownFields`; the bytes are in `raw` | Keep `raw` (VIN-masked) for analysis |

## Retries and timeouts (M2)

The library retries with the same rules as Go `vehicle-command`, with two differences, both after a failed write: Go's
BLE connector ends a command on a failed write, while this library treats a failed write as temporary and writes the
same bytes again; and after such a write a command never authorizes a new copy, because the vehicle may already have
run the first one.

| Situation | Library behaviour |
|---|---|
| `error.shouldRetry()`: `BUSY`, `TIMEOUT`, `INVALID_SIGNATURE`, `INVALID_TOKEN_OR_COUNTER`, `INTERNAL`, `INCORRECT_EPOCH`, `TIME_EXPIRED`, `TIME_TO_LIVE_TOO_LONG`, `Busy` (VCSEC `WAIT`) | After 1 s (BLE `retryInterval`) it **authorizes again with a new counter, nonce and expires_at** and resends. Session info attached to the error response is applied first. A command whose write failed does not retry (two rows down); attached session info is still applied |
| Temporary write error (`TransportError.WriteFailed`) | After 1 s it writes the **same bytes** again, without authorizing again, until a write succeeds, a non-temporary error comes or `timeout` runs out. Go's BLE connector does not retry a failed write |
| A **command** whose write was started and failed, so the same bytes went out again, gets a reply that would start a new attempt (any error in the first row) or any protocol-layer rejection: `ProtocolFault` with any code except `RESPONSE_MTU_EXCEEDED` (including `REPEATED_COUNTER`), `KeyNotPaired`, `InsufficientPrivileges`, `UnknownFault` | **No new copy is authorized.** The reply may answer a duplicate of a copy the vehicle already ran (the vehicle rejects a repeated counter with `INVALID_TOKEN_OR_COUNTER`). The library logs a `WARN` (tag `Dispatcher`) with `possible duplicate` and keeps waiting on the same request until a reply settles it: a success (the first copy's late reply, or the repeated copy's own when the first never arrived), an application-level rejection (`VcsecRejected`, `KeychainRejected`, `InfotainmentRejected`) or a `mayHaveSucceeded` error (`RESPONSE_MTU_EXCEEDED`, an unparsable reply) ends the call as usual. With no such reply the result is `Uncertain(Timeout(afterSend = true))` when `timeout` runs out. Commands: every VCSEC command, `addKey()`, `removeKey()`, and every Infotainment command (M5) |
| The same for a **read**: `vehicleStatus()`, `keySummary()`, `listKeys()`, `getState()` | Retried as in the first row (a new request or a new copy). A read changes nothing on the vehicle, so running it twice is harmless |
| `mayHaveSucceeded` errors (timeout after the request's write was started, `RESPONSE_MTU_EXCEEDED`, unparsable VCSEC or Infotainment response) | **Never resent automatically** (prevents running a toggle twice). Returned as `Uncertain`; query state again |
| Timeout (`timeout`, default 5 s) before the request's first BLE write was started: waiting for the previous VCSEC command, storing the session cache's counter reservation (ADR-0016), waiting for the link to be free (another request is being written), or a check before writing (`listKeys()` with no time left) | `Failure(Timeout(afterSend = false))` |
| Timeout while waiting to retry after a reply that asked for a retry (busy, `WAIT`, expired, …) | `Failure(Timeout(afterSend = false))` |
| Timeout after the request's first BLE write was started: the write had not completed, it failed and the library was resending, or the response did not come | `Uncertain(Timeout(afterSend = true))` |
| Handshake timeout (`handshakeTimeout`, default 20 s) | `Failure(Timeout(afterSend = false))`; no session, no side effect |
| Handshake blocked by the phone lock (iOS, FR-037) | `Failure(KeyStoreError.Locked)` right after the vehicle's reply, **not retried** although `temporary`; no session. A cached session the lock kept from being restored stays in the cache |
| VCSEC commands | One at a time per connection. Time spent waiting for the previous one counts against `timeout` |
| Caller coroutine cancelled | `CancellationException` propagates (not turned into a value) |

Defaults come from `TeslaBleConfig`: `commandTimeout` 5 s, `commandLifetime` 5 s, `handshakeTimeout` 20 s,
`connectTimeout` 30 s, `pairingTimeout` 60 s (`addKeyRequest`).

**"Sent" means the write was started (ADR-0010, revised 2026-11-07).** A command or query counts as possibly sent from
the moment its first BLE write is invoked, not when the phone confirms the write (`addKeyRequest` reports its own
events, `13-lib-pairing.md`). A failed write does not undo this: the library
resends the same bytes after a failed write, and a timeout during that resend is still `Uncertain`. Before this change a
timeout that landed inside the write was `Failure(Timeout(afterSend = false))` ("timed out before sending") although the
vehicle may have had the request. This was seen once on a real car (iOS app in the background, a `listKeys()` request):
the result came 9.65 s after the start, with the default 5 s, and the vehicle's reply to that request 9 ms later. The Go
original never meets this case, because its BLE write ignores the deadline. For an app nothing else changes:
`Failure(Timeout)` means not executed, `Uncertain(Timeout)` means possibly executed, so read the state before sending a
command again. Expect fewer `Failure(Timeout)` and more `Uncertain(Timeout)` results when the phone is slow to complete
writes, for example while the app is in the background.

**No new copy after a failed write (ADR-0010, revised 2026-11-08).** A write that reports failure may still have reached
the vehicle. If the vehicle ran that first copy and its reply was lost, the copy the library writes again carries the
same counter, and the vehicle refuses it as a replay (`INVALID_TOKEN_OR_COUNTER`). Before this change the library took
that refusal as a reason to retry, authorized a new copy with a new counter, and the vehicle could run the command
twice: a toggle such as `openTrunk()` would end where it started. Now a command whose write failed sends no new copy; it
keeps listening on the same request until a reply settles the call (usually the first copy's late reply) and otherwise
returns `Uncertain(Timeout(afterSend = true))` when `timeout` runs out.
The app does what it does for any `Uncertain`: read the state, do not resend (§Per-command re-query). For the same
reason a protocol-layer rejection such as `KeyNotPaired` or `InsufficientPrivileges` is not reported as `Failure` on
this path: it may answer the duplicate (removing your own key, for example, makes the repeated copy's key unknown).
Without a failed write nothing changes: when the vehicle answers with a fault and fresh session info, for example on the
first request with a cached session that is out of step, the library applies it and retries as in the first row. The Go
original never gets here, because its BLE connector ends the command on the failed write.

**Counter reservation in the session cache (ADR-0016, 2026-11-14).** Before an authenticated request uses an
anti-replay counter the session cache does not hold yet, the library writes a reservation (16 counters ahead) to the
cache and only then authorizes and writes the request. This happens before the first authenticated request of a
connection and then once per 16 requests; reads and commands are treated alike, unauthenticated requests never write.
For an app it changes three things:

- A process that ended without `disconnect()` no longer makes the next process's first request draw
  `INVALID_TOKEN_OR_COUNTER` and a resend about 1.2 s later (`18-lib-troubleshooting.md` lists what can still cause it).
- The cache write counts against the call's `timeout`. A timeout during it is `Failure(Timeout(afterSend = false))`:
  nothing was sent and no counter was used. If the cache throws, the request is still sent and a `WARN` is logged. The
  built-in caches never throw: they log a failed write (`WARN`, tag `cache`) and the library counts it as stored for the
  next 16 requests. If the connection is closing, the call returns `Failure(NotConnected)` without sending.
- A session that has used the last counter (`0xFFFFFFFF`, not expected in practice) returns `Failure(NoSession)` without
  sending; call `startSession()` and send again. Go retries that local rollover until the deadline.

## Per-command re-query (FR-102)

After `Uncertain`, never resend. Read the state the command changes:

| Command | Re-query with | What to look at |
|---|---|---|
| `lock`, `unlock`, `wakeUp`, `remoteDrive`, `autoSecureVehicle`, `openTrunk`, `actuateTrunk`, `closeTrunk`, `openFrunk`, `openTonneau`, `closeTonneau`, `stopTonneau` | `vehicleStatus()` | Lock state, closure states, sleep status. `openTrunk` / `actuateTrunk` toggle: compare the closure state before deciding to send again |
| `addKey`, `removeKey` | `listKeys()` | Whether the public key is in the whitelist |
| `addKeyRequest` (`TimedOut`, or a `Flow` that ended without a terminal reply) | `sessionInfo(publicKey, VehicleDomain.INFOTAINMENT)` | `Success` = enrolled; `Failure(KeyNotPaired)` = not (yet) |
| Climate: `climateOn`, `climateOff`, `setClimateTemp`, `setSeatHeater`, `setSeatCooler`, `setSteeringWheelHeater`, `autoSeatAndClimate`, `setPreconditioningMax`, `setClimateKeeperMode`, `setBioweaponDefenseMode`, `setCabinOverheatProtection`, `setCabinOverheatProtectionTemperature` | `getState(StateCategory.CLIMATE)` | The matching `climate_state` field (`15-lib-commands.md` §Re-query) |
| Charging: `chargeStart`, `chargeStop`, `setChargeLimit`, `setChargingAmps`, `chargeStandardRange`, `chargeMaxRange`, `scheduleCharging`, `scheduleDeparture`, `clearScheduledDeparture`, `openChargePort`, `closeChargePort` | `getState(StateCategory.CHARGE)` | The matching `charge_state` field |
| `addChargeSchedule`, `removeChargeSchedule`, `batchRemoveChargeSchedules` | `getState(StateCategory.CHARGE_SCHEDULE)` | `charge_schedule_state.charge_schedules`: whether the `id` is there |
| `addPreconditionSchedule`, `removePreconditionSchedule`, `batchRemovePreconditionSchedules` | `getState(StateCategory.PRECONDITIONING_SCHEDULE)` | `preconditioning_schedule_state.precondition_schedules` |
| Body and security: `ventWindows`, `closeWindows`, `setSunroof`, `setSentryMode`, `enableValetMode`, `disableValetMode`, `resetValetPin` | `getState(StateCategory.CLOSURES)` | The window, sunroof, sentry or valet field (`15-lib-commands.md` §Re-query) |
| Media: `volumeUp`, `volumeDown`, `setVolume`, `mediaNextTrack`, `mediaPreviousTrack`, `mediaNextFavorite`, `mediaPreviousFavorite`, `toggleMediaPlayback` | `getState(StateCategory.MEDIA)` | `audio_volume`, `now_playing_title`, `media_playback_status`. **Never resend `toggleMediaPlayback`**: run twice, it ends where it started |
| `scheduleSoftwareUpdate`, `cancelSoftwareUpdate` | `getState(StateCategory.SOFTWARE_UPDATE)` | `status`, `scheduled_time_ms` |
| `setLowPowerMode`, `setKeepAccessoryPowerMode`, `honkHorn`, `flashLights` | None | The official `VehicleData` has no field for these. Show the result as unknown and do not resend |
| `ping` | None | It changed nothing; the app may call it again |

For Infotainment the read can itself be `Uncertain` (Infotainment asleep, reply too large, §`getState` results): the
command's result then stays unknown until a later read succeeds. Which field a command changes on a real vehicle is not
confirmed yet (#118).

## Queries while another BLE client is active

Status: **Likely**, from real-car logs of one vehicle (`14-lib-reading-state.md` B3.5, B5). It was not reproduced in a
controlled scenario, and the mechanism is unknown.

While another BLE client was using the vehicle, its Infotainment replies reached our link at about one frame per second and
queries could get no reply at all:

| Session | Other client's Infotainment frames | `listKeys()` | `vehicleStatus()`, `keySummary()` |
|---|---:|---:|---:|
| With that traffic, 53 polls | 1690 | 6 `Success`, 47 `Uncertain(Timeout(afterSend = true))` | 106 of 106 `Success` |
| Without it, 37 polls | 0 | 37 of 37 `Success` | 74 of 74 `Success` |

- This is the ordinary lost-reply result: the request was sent and nothing came back. No late reply arrived after the
  timeout either, so a longer `timeout` is not expected to help.
- `listKeys()` is the most exposed because it sends requests one after another, the summary plus one per occupied slot
  (eight requests in about 0.8 s with seven keys). Requests sent under 0.55 s after the other client's latest frame were all
  answered, and 45 of the 47 lost ones were sent 0.55 to 0.85 s after it. Send times are inferred from the previous reply,
  because the log has no transmit lines.
- `vehicleStatus()` and `keySummary()` are not immune: earlier recordings with such traffic have 4 `Uncertain(Timeout)`
  results on them. Their causes are not established; one came 1.6 s before a link loss.
- The link stayed up: the next poll's `vehicleStatus()` succeeded every time.
- No command was sent during this traffic, so whether a command stalls the same way is unknown.

| App action | Why |
|---|---|
| Keep the last value with its age and ask again later | The same rule as any `Uncertain` on a query. It can keep failing while the other client stays active (only 6 of 53 succeeded above), so do not retry in a tight loop |
| Do not read a timed-out `listKeys()` as a key change | No data was confirmed. Only a `Success` shows the key list |
| Do not reconnect or clear the session because of it | The link is up. Check `connection` as usual |
| After `Uncertain` on a command, read the state and do not resend | §Per-command re-query. That rule does not change here |

## `getState` results (FR-033, #115, #116)

A query changes nothing on the vehicle. So **`Uncertain` on a read means no data was confirmed**, not that a command may
have run. `mayHaveSucceeded` is still true, because reads and commands share the error types. There is nothing to check
afterwards: keep the last value and ask again later. Asking again is safe, but not in a tight loop: the library sets no
interval, so it is the app's choice.

| Result | Meaning | App action |
|---|---|---|
| `Success(data)` | The vehicle answered | Check every field you use for `null`. `data` can be empty, and a success is not proof of a new measurement: compare `timestamp` with the previous reply (`14-lib-reading-state.md` A8.3) |
| `Uncertain(ProtocolFault(RESPONSE_MTU_EXCEEDED))` | The vehicle received the request but the reply was too large. The vehicle is reachable | Keep the last value with its age; see the next section |
| `Uncertain(Timeout(afterSend = true))` | Nothing came back within `timeout` after the request's write was started: Infotainment is asleep, the reply was lost, the link dropped while waiting, or the phone did not complete the write in time (app in the background) | Read `vehicleStatus()`. `ASLEEP`: the app may wake the vehicle (`14-lib-reading-state.md` A8.2). Otherwise keep the last value with its age. Check `connection` too |
| `Uncertain(BadResponse(detail))` | A reply arrived but could not be parsed | Keep the last value. Report `detail` if it repeats |
| `Failure(Timeout(afterSend = false))` | Time ran out before the request's write was started or while waiting to retry, for example when the vehicle keeps answering busy while it wakes | Ask again later, with a longer `timeout` right after a wake |
| `Failure(NoSession)` | No `INFOTAINMENT` session (nothing was sent), or the vehicle did not accept the cached one | `startSession(setOf(VehicleDomain.INFOTAINMENT))`, then ask again once |
| `Failure(InfotainmentRejected(reason))` | The vehicle refused (`actionStatus ERROR`). This wins over any data in the reply | Show a generic message. `reason` is the vehicle's own text; do not log it |
| `Failure(NotConnected)`, `TransportError.*` | The link is gone or the write failed | `disconnect()`, then a new `connect` (§Transport and key store errors) |

Any other error means what the `VehicleError` table above says. The UI tells the two main `Uncertain` cases apart by
error type: a size fault means the vehicle answered, a timeout means nothing came back. Neither is a reason to clear the
session.

## State query timeout observations

`StateQueries.read` returns the ordinary result in `StateQueryReport.result`. Only a timeout carries a `StateQueryTimeoutObservation` in `report.timeoutObservation`. Use the result for retry decisions.

| Observation | Meaning |
| --- | --- |
| `NoResponseObserved` | The SDK observed no reply matched to an open attempt of this read. The vehicle may still have transmitted. |
| `OtherResponseObserved` | A reply matched, including an ambiguous verification failure or a BUSY reply followed by a timeout during backoff. |
| `UnverifiedFault` | A matching reply reported `StateQueryReportedFault.RESPONSE_MTU_EXCEEDED` and its authentication tag failed verification. The code is untrusted. `count` includes duplicate qualifying frames across attempts and saturates at `Int.MAX_VALUE`. |
| `Unavailable` | An external `Vehicle` implementation timed out. The SDK delegated the read once and has no dispatcher observations for it. |

The built-in Android provider distinguishes a tag mismatch. The current iOS provider groups several cryptographic failures, so a matched failure there contributes to `OtherResponseObserved`. A pre-send `NoSession` is a non-timeout result and has a null observation. An unverified size report does not establish the cause of a DRIVE gap or the negotiated ATT MTU. It calls for no automatic wake, reconnect, key enrollment or session reset.

For a rejected DRIVE payload, `report.compressionFailure` can be `UNEXPECTED_COMPRESSION`, `INVALID_ZLIB`, `SIZE_LIMIT` or `INVALID_RESPONSE` alongside the ordinary `BadResponse` result. A read that explicitly requests DRIVE compression on an external `Vehicle` returns `Failure(InvalidArgument)` and `UNSUPPORTED_VEHICLE` before sending. Other reads have a null compression failure. A local decoding error ends the call without a downgrade or resend. [Selecting compression](14-lib-reading-state.md#a8-getstatecategory-infotainment)

## Response size limit on `getState` (FR-033, #116)

The vehicle can report `RESPONSE_MTU_EXCEEDED` when a reply crosses its size limit. An accepted size fault yields `Uncertain(ProtocolFault(RESPONSE_MTU_EXCEEDED))`. One field capture observed frames up to 453 bytes. The vehicle payload limit and negotiated ATT MTU are separate quantities. For DRIVE an app can request a compressed reply.

- It is most likely on `Drive`: a long destination name raises the rate, with reports of failures lasting tens of
  seconds, and of one Model S/X build (`2026.27.6.15`, South Korea) failing almost always even with no route.
- The library does not resend the request. It does not clear the session, reconnect or wake the vehicle because of this
  fault; session info attached to the reply is still applied as usual. The fault does not mean the vehicle is gone or
  asleep.
- Apps keep the last value with its age, show "unavailable" when it is too old, and do not retry in a tight loop.
- Real-time speed depends on receiving a usable reply. Firmware `2026.38.3.2` returned compressed DRIVE replies during a successful comparison. Recovery during an outage is still unmeasured (#118).
- **Real-car evidence (Likely, not from our own `getState`):** in one session replies to another BLE client reached our link
  (`14-lib-reading-state.md` B3.5), and 132 of its 1690 Infotainment frames carried `MESSAGEFAULT_ERROR_RESPONSE_MTU_EXCEEDED`.
  They were 106-byte frames with no payload and the fault in plaintext `signedMessageStatus`. All 132 fell within about 11
  minutes of one connection, in runs of one or two, and most runs were followed at once by a `session_info` reply; the next
  connection had none. The largest frame in that session was 453 bytes (350 bytes of ciphertext). What the client asked for
  is unknown: its requests are not visible and the payloads are encrypted.

## Reply authenticity

With DRIVE compression enabled, the SDK accepts only a verified encrypted reply. On the default path, like the Go original, the library accepts a plaintext reply, because firmware before 2024.38 does not encrypt
responses (`vehicle-command/pkg/protocol/protocol.md:751`). A plaintext reply carries no authentication tag, so a party on
the BLE link could forge read data. **Do not base safety decisions on `getState`.** The same goes for `vehicleStatus()`
and `vehicle.events`, which are unauthenticated plaintext by design (`14-lib-reading-state.md` A1, B1). Command replies
are not exempt: the plaintext path has no domain check, so a forged plaintext VCSEC reply can make a command such as
`lock()` return `Success` even if the vehicle never ran it. Planned (not implemented yet, ADR-0015): authenticated commands
will need a verified encrypted reply to succeed, and firmware before 2024.38 will no longer be supported.
