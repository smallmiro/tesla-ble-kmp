# Platform Notes (Android / iOS)

Scope: M3, plus the Swift form of `getState` (FR-033) and of the Infotainment commands (M5), and the iOS Swift package (M6 stage 1, ADR-0017). Items not yet confirmed on a real device are marked so. Go original BLE behaviour: `02-ble-transport.md`.

## Support

- Android 12 (API 31) or later, iOS 16 or later. The app is assumed to be in the **foreground**; background BLE is
  out of scope.
- The JVM target is for tests and experiments. Its key store is in memory, so keys **disappear when the process ends**.

## Android

- Permissions: declare `BLUETOOTH_SCAN` (with `neverForLocation`) and `BLUETOOTH_CONNECT`, and **request them at
  runtime**. Scanning or connecting without them returns `TransportError.PermissionDenied`. `INTERNET` is not needed
  (no server calls).

```xml
<uses-permission android:name="android.permission.BLUETOOTH_SCAN" android:usesPermissionFlags="neverForLocation" />
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />
```

- `PlatformContext(context)` keeps the application context.
- On connect the library requests `requestMtu(517)`; if that fails it continues with a block length of 20.
- Key store aliases are namespaced in Android Keystore: `teslable.key:<alias>` (the key) and `teslable.wrap:<alias>`
  (the AES key that wraps a software fallback key). They do not collide with the app's other Keystore aliases.
- Auto Backup: a software fallback key is stored in `filesDir/teslable/keys/<alias>.enc`. If Auto Backup restores this
  file without the Keystore wrapping key (`teslable.wrap:…`), the restored key reads as **corrupted** (§Key storage).
  Exclude `files/teslable/keys/` in `dataExtractionRules` (Android 12+) or `fullBackupContent`. The sample app uses the
  simplest option, `android:allowBackup="false"`.
- The session cache lives under `filesDir/teslable/sessions`. Losing it is harmless (the next connection handshakes
  again), but excluding it from backup the same way is cleaner.

### Android background use by the sample

The library supports use in the foreground (see Support). The Android sample's monitor app keeps its connection in the
background with a **foreground service** and has not been checked on a real device yet, so treat the library behaviour in
the background as unconfirmed:

- Manifest: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `POST_NOTIFICATIONS` (asked at runtime) and
  `<service android:foregroundServiceType="connectedDevice" />`. Still no `INTERNET`.
- Android 14 and later: a `connectedDevice` foreground service can only start after `BLUETOOTH_CONNECT` is granted, and
  only while the app is visible (or another start exemption applies). Do not rely on the system to restart it.
- The service owns the single `TeslaBle` and calls `vehicle.disconnect()` after every link loss, then connects again with
  a new `Vehicle` (2 s wait, doubling to 30 s). It is the app's job, not the library's, to retry.
- Key store: the sample creates its key with `KeyAccessibility.AFTER_FIRST_UNLOCK`; Android ignores the argument and
  reports `AFTER_FIRST_UNLOCK` (per API, not yet confirmed on a device, see Key storage).

## iOS

- `Info.plist` needs `NSBluetoothAlwaysUsageDescription`. **The first scan shows the permission prompt.** If the user
  denies it, calls return `TransportError.PermissionDenied`.
- `PlatformContext()` takes no arguments.
- Swift package (`11-lib-overview.md` §Installation): a **static** `Teslable.xcframework` with exactly two slices,
  `ios-arm64` (devices) and `ios-arm64-simulator` (simulator, arm64 only), minimum iOS 16.0. Being static, the library
  code is linked into the app binary.
- Embedded stub: Xcode embeds the package's framework in the app as `YourApp.app/Frameworks/Teslable.framework` (a
  Swift package needs no setting for this; it is what Embed & Sign does for a framework added by hand). For a static
  framework Xcode removes the static library from the embedded copy and injects an empty stub binary (about 33 KB) so
  the bundle stays valid for the App Store. This is Xcode's intended behaviour, the same for any static binary package:
  the code is linked into the app binary, and the app never loads the stub. Do not remove it. App Store acceptance is
  expected but **not yet verified** by this project (no upload made). Checked with Xcode 27.2 (2026-11-14).
- Crash reports: no separate dSYM ships with the package. The Kotlin debug info is inside the static library, and the
  app's Release build copies it into the app's dSYM (`YourApp.app.dSYM`), so Kotlin frames symbolicate with file and
  line (inlined frames included) from the app's dSYM alone. Upload the app's dSYM as usual. Checked with a Release
  archive of the release check's consumer app (Xcode 27.2).
- **Simulator: Apple Silicon Mac only.** There is no `x86_64` simulator slice, so an Intel Mac can build for a device
  but cannot run the library in the simulator. A simulator build that also builds `x86_64` fails to link
  (`ld: symbol(s) not found for architecture x86_64`, after `ignoring file … found architecture 'arm64', required
  architecture 'x86_64'` for the `Teslable` members). A Release build for the simulator builds every architecture, so set
  `EXCLUDED_ARCHS[sdk=iphonesimulator*] = x86_64` on the app target. Debug builds that build only the active
  architecture (the Xcode default) are not affected on an Apple Silicon Mac. Checked with Xcode 27.2 (2026-11-14).
- The response characteristic (0213) supports both notify and indicate; the Kable default subscription (notify) was
  confirmed on a real vehicle (ADR-0003 spike, iOS 27.0.1, Model Y). iOS has no MTU negotiation API; the library uses
  the write length the system chooses (observed block length: 512).
- The simulator has no Bluetooth. Scan and connect can only be checked on a real iPhone. On the simulator `scan(vin)`
  emits one `ScanEvent.Failed` at once whose error is `TransportError.ConnectFailed` with the `cause`
  `IllegalStateException: This device doesn't support the Bluetooth low energy central or client role` (observed with
  Xcode 27.2), not `BluetoothOff` or `PermissionDenied`. `connect` without a `target` scans the same way and returns
  that `Failure` at once (it does not retry a failed scan). The `cause` text is for people and logs; do not branch on it.
  The key store works on the simulator in a signed app (§Key storage).
- Swift interop is generated by SKIE: `suspend` → `async throws`, `Flow` → `AsyncSequence`, sealed types →
  `onEnum(of:)`. Companion members are reached through `.companion` (for example `TeslaBle.companion.create`).
- Name clash: the public `VehicleStatus` value object is exported to Swift as `VehicleStatus_`, because a generated
  VCSEC message type takes the plain name. `vehicleStatus()` results and `VehicleEvent.Status.status` are `VehicleStatus_`.

### iOS background use by the sample

The library supports use in the foreground (see Support). The iOS sample's monitor app declares
`UIBackgroundModes: [bluetooth-central]` and runs the same reconnect loop as the Android sample. The build 27 driving
report (2026-11-14, F24 and F25) describes what happened on one iPhone and vehicle.

- `Info.plist` (through `project.yml`): `UIBackgroundModes: [bluetooth-central]`; `UIFileSharingEnabled` and
  `LSSupportsOpeningDocumentsInPlace` only for the sample's log folder.
- The app owns the single `TeslaBle` for its lifetime and calls `vehicle.disconnect()` after every link loss, then connects
  again with a new `Vehicle` (2 s wait, doubling to 30 s). It is the app's job, not the library's, to retry.
- **Existing link (Likely):** the link stayed up for 2 min 41 s while the app was in the background and the phone was
  locked. Broadcasts continued to arrive, and poll timers fired intermittently. Late polls started alongside
  incoming BLE frames.
- **After link loss (Likely):** the sample's device-name scan made no progress until the app came to the foreground or the
  phone was unlocked. In one case it stalled for about 90 s while the user reported standing next to the car.
  Background reconnect is pending investigation (#126).
- Key store: the sample creates its key with `KeyAccessibility.AFTER_FIRST_UNLOCK`. While the phone is locked and the key
  store answers `KeyStoreError.Locked`, the sample waits, retries, and never deletes the key.

## Key storage

| `VehicleKey.protection` | Meaning |
|---|---|
| `SECURE_ENCLAVE` | iOS Secure Enclave. The private key never leaves the chip |
| `STRONGBOX` | Android StrongBox security chip |
| `TEE` | Android Trusted Execution Environment |
| `SOFTWARE` | Software key: emulators, simulators, or when every hardware attempt failed |

- Software key format: the private key is serialized as `04‖X‖Y‖d` (97 bytes). Android stores it as a `TBK1` file
  wrapped by a Keystore AES key; iOS stores it as a Keychain generic password whose `kSecAttrAccessible` is the chosen
  accessibility (always `ThisDeviceOnly`).
- Key accessibility (FR-037, ADR-0014; API and procedure in `13-lib-pairing.md` §Key accessibility):

| Platform | `getOrCreate(alias, policy, accessibility)` | `VehicleKey.accessibility` of an existing key |
|---|---|---|
| iOS | `WHEN_UNLOCKED` (default) → `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`, `AFTER_FIRST_UNLOCK` → `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`. Secure Enclave key: the class of its access control (`SecAccessControlCreateWithFlags(<class>, kSecAccessControlPrivateKeyUsage)`); software key: the Keychain item's class | Read back from the item's `kSecAttrAccessible`. AfterFirstUnlock classes → `AFTER_FIRST_UNLOCK`; WhenUnlocked and WhenPasscodeSet classes → `WHEN_UNLOCKED`; not reported → `WHEN_UNLOCKED` and a `WARN` (tag `keystore`). Never changed afterwards (no migration) |
| Android | Ignored | Always `AFTER_FIRST_UNLOCK`: the `KeyGenParameterSpec` of the EC key and of the AES key that wraps a software key set neither `setUnlockedDeviceRequired` nor `setUserAuthenticationRequired`, and `filesDir` is readable after the first unlock. Per API; **not yet confirmed on a device** |
| JVM | Ignored | Always `AFTER_FIRST_UNLOCK` (in-memory keys have no lock) |

- Locked iPhone: `errSecInteractionNotAllowed` (-25308) from a Keychain lookup, read, write or delete, or from Secure
  Enclave key creation, becomes `KeyStoreError.Locked`. A `WHEN_UNLOCKED` key cannot be read or used for a handshake
  while the phone is locked; an `AFTER_FIRST_UNLOCK` key can, once the phone was unlocked after the last restart. Before
  that first unlock every key is `Locked`. A key creation that fails with `Locked` does not fall back to a software key.
- Locked iPhone, key object read before the lock (issue #96): when `SecKeyCopyKeyExchangeResult` fails with a `CFError`
  in the OSStatus domain with code -25308 (the same narrow rule), the handshake ends with
  `Failure(KeyStoreError.Locked)` right after the vehicle's reply and is not retried; a cached session that needed the
  same ECDH is not restored and stays in the cache (`13-lib-pairing.md` §Key accessibility). Other ECDH errors keep
  their old path (handshake retried until `handshakeTimeout`). A software fallback key object holds its private key in
  memory and keeps working after the lock (per API).
- Not yet confirmed on a device (sample app build 12 is ready; checks are plan Task 11): the Keychain round trip of both classes, the class
  read-back, and a handshake on a locked iPhone with an `AFTER_FIRST_UNLOCK` Secure Enclave key; also which error a
  locked iPhone reports for ECDH with a `WHEN_UNLOCKED` Secure Enclave key (the library expects OSStatus -25308; if iOS
  reports another error, `startSession()` still ends with `Timeout`). Using the key while the phone is locked also
  needs the app to keep running in the background; background BLE is not documented yet (see §Support).
- **A corrupted stored key is never replaced automatically.** When `getOrCreate` or `get` returns
  `KeyStoreError.PlatformFailure` (`stored key is corrupted`), the app tells the user, then calls `keys.delete(alias)`
  and `keys.getOrCreate(alias)`. The new key has a different public key, so it **must be enrolled on the vehicle
  again**. Silent replacement is avoided because the user would lose vehicle control without knowing why.
- On iOS, a failed Secure Enclave lookup (`Failed`) is not "no key". The library returns an error instead of
  overwriting the alias with a new key.
- There is no private key export API (ADR-0008).
- Key handles need no `close()` (issue #97). On iOS each key object owns one `SecKeyRef` (for the software fallback, the `SoftwareVehicleKey` delegate owns it); a Kotlin/Native
  `Cleaner` releases it exactly once after the object is garbage collected, never while the app or a `Vehicle` still
  references the key. Reading the key again does not accumulate handles. Android and JVM keys are ordinary
  garbage-collected objects. Rules: `13-lib-pairing.md` §Key store API (handle lifetime).
- Simulator Keychain: **plain Kotlin/Native test binaries** running on the simulator cannot use the Keychain
  (`SecItemAdd` fails with -25291). Real Keychain round trips, including the accessibility read-back, are therefore
  checked in the **sample app** (an app bundle), not in unit tests. Unit tests cover the class mapping, the parsing of
  query results and the key store's decisions with fakes.
- Simulator Keychain needs a **code-signed app**. Ad-hoc signing is enough (`CODE_SIGN_IDENTITY = -`, shown in Xcode
  as "Sign to Run Locally"). An unsigned build (`CODE_SIGNING_ALLOWED = NO`) has no Keychain entitlement: the key store
  returns `Failure(KeyStoreError.PlatformFailure("keychain status -34018"))` (`errSecMissingEntitlement`). Seen in the
  release consumer check (`tools/release/check-consumer-ios.sh` signs its simulator test ad-hoc for this reason).

## Session cache

- Location: Android `filesDir/teslable/sessions/`, iOS Keychain (`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`),
  JVM in memory. Override with `TeslaBleConfig.sessionCache`. File and item names are hashes of the VIN; the raw VIN is
  not stored.
- The cache belongs to the client key. **After a key change the next connection discards the cache** and handshakes
  again. A cache made stale by the vehicle (for example a vehicle-side key change) is also deleted automatically.
- A missing or stale cache is not an error; the library just starts a new session.
- A cached session that could not be restored because the phone lock blocked the key (iOS) is not stale: the library
  writes nothing to the cache until that domain has a session again, so a disconnect while locked keeps the cache.
  Exception: if another restored session turned out stale in the same connection, the cache is rewritten without the
  stale entry (and without the blocked one), and the rest of that connection stores as usual.
- **The app process may end without `disconnect()`** (force quit, the system ending a suspended app, a crash); on iOS
  this is the usual way a process ends. The library writes the cached anti-replay counter before it uses it (a
  reservation 16 counters ahead, ADR-0016), so the first authenticated request of the next process is accepted at once,
  without a handshake and without a refusal. Before this change (builds up to 2026-11-14) that request was refused once
  with `INVALID_TOKEN_OR_COUNTER` and fresh session info, and the library applied it and resent it, which added about
  1.2 s; the result was still `Success` and the refused copy did not run. A cache entry written by such an older build
  can still cause that once after the upgrade.
- The reservation costs one cache write (an app file write on Android, a Keychain write on iOS) before the first
  authenticated request of each connection and then one per 16 requests. It counts against that call's `timeout`; a
  timeout there is `Failure(Timeout(afterSend = false))` because nothing was sent.
- The guarantee assumes the cache write succeeds and that the app holds **one live connection per vehicle and key**. If
  a write fails, the library logs it, sends the request anyway and the old behaviour can return once. Two connections
  to the same vehicle with the same key, or another app using the same key, are not protected. This includes a dropped
  link: call `disconnect()` on the old `Vehicle` and let it return before you `connect` again, because its final cache
  write could otherwise land after the new connection's reservation and lower it.

## Clocks

- The session clock runs on the monotonic clock (`TimeSource.Monotonic`). While a device **sleeps**, the monotonic
  clock stops on some platforms, so the vehicle clock estimate of a session restored from cache can lag. The first
  command may then fail with `TIME_EXPIRED` or similar; the library adopts the session info attached to the response
  and retries.
- The cache's `age` (time since it was stored) uses the wall clock.

## Connection slots and dropped links

- The vehicle accepts **at most 3** BLE connections. Call `disconnect()` when you are done to give the slot back. When
  all slots are taken, `connect` returns `TransportError.MaxConnectionsExceeded`.
- When the link drops and `Vehicle.connection` becomes `Disconnected`, **the app must still call
  `Vehicle.disconnect()`** so session keys are wiped and the scope is released. `disconnect()` is safe to call more than
  once.
- A disconnected `Vehicle` cannot be reused. Connect again with `TeslaBle.connect`.

## Swift: timeouts

- Kotlin `kotlin.time.Duration` is an inline value class. Swift sees it only as a boxed `Any?` (`id`), so Swift code
  cannot build one directly.
- `Timeouts.seconds(seconds: Double): Duration?` (Swift: `Timeouts.shared.seconds(seconds: 10)`) returns the boxed
  value to pass as any `timeout:` argument. It throws `IllegalArgumentException` for zero, negative, NaN or infinite
  input. `Timeouts.millisecondsOf(timeout:)` returns the milliseconds of a boxed value (`-1` for `nil`); it exists to
  check the round trip. The iOS sample's XCTest target (`samples/ios/Tests/TimeoutsTests.swift`) runs in
  `tools/ci/verify.sh` step (d).
- `TeslaBleConfig.withSeconds(logger:commandTimeoutSeconds:handshakeTimeoutSeconds:connectTimeoutSeconds:pairingTimeoutSeconds:)`
  (Swift: `TeslaBleConfig.companion.withSeconds(...)`) builds a config from seconds. All arguments are required;
  `commandLifetime` keeps its default. `TeslaBleConfig.companion.default(logger:)` is unchanged.
- `timeout: nil` still means "use the config default".

For a read with diagnostics, pass the boxed timeout to the options factory, then pass all arguments to the SKIE entry point.

```swift
let options = StateQueryOptions.companion.create(timeout: Timeouts.shared.seconds(seconds: 8))
let report = try await StateQueries.shared.read(vehicle: vehicle, category: .drive, options: options)
```

Use `timeout: nil` for the vehicle default. Read `report.result` in the usual way. If `report.timeoutObservation` is present, use `onEnum(of:)` to switch on its four cases.

## Swift: generated types (`getState`)

`getState` returns the Wire generated `VehicleData`, which behaves differently in Swift from the hand-written models.
Full example: `14-lib-reading-state.md` A8.3. These forms pass a Swift typecheck against the framework; they have not run
in a Swift program.

- `vehicle` is the `Vehicle` protocol. Pass every argument: `vehicle.getState(category: .drive, timeout: nil)`, or
  `timeout: Timeouts.shared.seconds(seconds: 8)`. Without `timeout:` the compiler reports
  `missing argument for parameter 'timeout' in call`.
- The generic of `VehicleResult` is erased, so `s.value` is `AnyObject?`. Cast it: `s.value as? VehicleData`.
- Nullable numbers bridge as `KotlinInt?` and `KotlinFloat?`, not `Int32?` and `Float?`. Read `.int32Value` and
  `.floatValue`. `let speed: Int32? = data.drive_state?.speed` is rejected, and the compiler says only
  `failed to produce diagnostic for expression`, so that message will not help.
- Generated fields keep their proto names in Swift (`drive_state`, `speed_float`, `charge_state`), unlike the camelCase
  hand-written models.
- `timestamp` is a Wire `Instant`: `charge.timestamp?.getEpochSecond()` gives `Int64?`.
- `shift_state` is not an enum. `ShiftState` is a Wire oneof message: its members `P`, `R`, `N`, `D`, `SNA` and `CarServer_Invalid` are nullable, and the one that is not `nil` is the gear (`data.drive_state?.shift_state?.P != nil`). If none is set, the vehicle sent no gear. Do not compare it with a string or an enum value.
- Every other state oneof with `Void` members works the same way: `charge_state?.charging_state`, `charge_port_latch`, `closures_state?.sun_roof_state`, `sentry_mode_state`, `software_update_state?.status`, `location_state?.native_type` (`GCJ` or `WGS`) and `climate_state?.climate_keeper_mode`. The member that is not `nil` is the value (`charging_state?.Charging != nil`). A message that arrives with no member set reads the same as an absent one, so treat both as "no value". Fields of nested messages such as `ParentalControlsSettings` are `KotlinBoolean?` / `KotlinFloat?` / `KotlinInt?` like the top-level ones, while `ChargeSchedule` and `PreconditionSchedule` entries in the repeated lists have plain values (`enabled`, `one_time`), so an absent flag there reads as `false`.
- The type names are plain: `VehicleData`, `DriveState`, `StateCategory`. Only `VehicleStatus_` has the name clash.
- `StateCategory` is a real Swift enum, so a `switch` over all 12 needs no `default`: `.charge`, `.climate`, `.drive`,
  `.location`, `.closures`, `.chargeSchedule`, `.preconditioningSchedule`, `.tirePressure`, `.media`, `.mediaDetail`,
  `.softwareUpdate`, `.parentalControls`.
- The enum in `.protocolFault` is `MessageFault_E`. The size limit case is `.messagefaultErrorResponseMtuExceeded`:
  `case .protocolFault(let p) where p.fault == .messagefaultErrorResponseMtuExceeded:`.

## Swift: command arguments (Infotainment commands)

The Infotainment commands (`15-lib-commands.md` §Implemented: Infotainment) as Swift sees them. These forms pass a
Swift typecheck against the framework (debug simulator framework, 2026-11-08); they have not run in a Swift program.

- Pass every argument, including `timeout:` (`nil` for the config default):
  `try await vehicle.climateOn(timeout: nil)`. Without it the compiler reports
  `missing argument for parameter 'timeout' in call`.
- The parameter enums are real Swift enums, so a `switch` over them needs no `default`:
  `SeatPosition` (`.unknown`, `.frontLeft`, `.frontRight`, `.secondRowLeft`, `.secondRowLeftBack`, `.secondRowCenter`,
  `.secondRowRight`, `.secondRowRightBack`, `.thirdRowLeft`, `.thirdRowRight`), `SeatClimateLevel` (`.off`, `.low`,
  `.med`, `.high`), `ClimateKeeperMode` (`.off`, `.on`, `.dog`, `.camp`), `CabinOverheatProtectionTemperature`
  (`.unspecified`, `.low`, `.medium`, `.high`), `ChargingPolicy` (`.off`, `.allDays`, `.weekdays`).
- `setSeatHeater(levels:timeout:)` takes a Swift dictionary `[SeatPosition: SeatClimateLevel]`; a literal works:
  `try await vehicle.setSeatHeater(levels: [.frontLeft: .high, .secondRowCenter: .off], timeout: nil)`. An empty `[:]`
  is sent too. Swift dictionaries have no order; the library sends the seats in `SeatPosition` declaration order anyway.
- `autoSeatAndClimate(seats:enabled:timeout:)` takes a Swift array: `seats: [.frontLeft, .frontRight]`.
- Numbers: `percent`, `amps`, the minutes, the sunroof `level` and `delaySeconds` are `Int32`, schedule ids `Int64`,
  temperatures and `volume` `Float`; integer and decimal literals work. `scheduleDeparture(departAtMinutes: 480,
  offPeakEndMinutes: 360, preconditioning: .allDays, offPeak: .weekdays, timeout: nil)`,
  `setVolume(volume: 5.5, timeout: nil)`, `setSunroof(level: 0, timeout: nil)`,
  `scheduleSoftwareUpdate(delaySeconds: 7200, timeout: nil)`.
- The valet PIN is a Swift `String`: `enableValetMode(pin: pin, timeout: nil)`. Do not log it.
- After an uncertain `toggleMediaPlayback(timeout:)`, read the playback state instead of sending it again:
  `data.media_state?.media_playback_status == .playing` (`MediaPlaybackStatus` is a Swift enum: `.playing`, `.paused`,
  `.stopped`).
- `ChargeSchedule` and `PreconditionSchedule` are Wire generated classes. Swift gets no default arguments, so build them
  with every field plus `unknownFields: OkioByteString.companion.EMPTY`. `ChargeSchedule()` is rejected with
  `'init()' is unavailable`. The fields keep their proto names:

```swift
let schedule = ChargeSchedule(
    id: 1_700_000_000, name: "Home", days_of_week: 127, start_enabled: true, start_time: 120,
    end_enabled: false, end_time: 0, one_time: false, enabled: true,
    latitude: 0, longitude: 0, unknownFields: OkioByteString.companion.EMPTY)
_ = try await vehicle.addChargeSchedule(schedule: schedule, timeout: nil)
_ = try await vehicle.removeChargeSchedule(id: schedule.id, timeout: nil)   // id is Int64

let precondition = PreconditionSchedule(
    id: 2, name: "Work", days_of_week: 62, precondition_time: 450, one_time: false, enabled: true,
    latitude: 0, longitude: 0, unknownFields: OkioByteString.companion.EMPTY)
_ = try await vehicle.addPreconditionSchedule(schedule: precondition, timeout: nil)
```

- An argument the library refuses comes back as `.failure` with `.invalidArgument`:
  `if case .failure(let f) = onEnum(of: result), case .invalidArgument(let bad) = onEnum(of: f.error) { … bad.detail … }`
  (`16-lib-errors.md` §Invalid arguments).
