# tesla-ble-kmp Library Manual (Entry Point)

<!-- user-guide-entry -->
For a single offline document with setup, every app-facing method signature, parameter tables, call examples,
return values, model declarations and all 12 state schemas, use the [complete user guide](11-lib-user-guide.md).
Human editions: [Korean](../html/ko/11-lib-user-guide.html), [English](../html/en/11-lib-user-guide.html),
[Japanese](../html/ja/11-lib-user-guide.html). The standalone HTML embeds its styles and scripts.
<!-- /user-guide-entry -->

Files `11-lib-*.md` to `19-lib-*.md` document **this repository's library**, tesla-ble-kmp: a Kotlin Multiplatform
(Android + iOS) port of the BLE path of `vehicle-command`. Files `00`–`10` document the Go original and are the
reference for porting. The human-readable version of these pages is `../html/<lang>/11-lib-overview.html` to
`19-lib-architecture.html`.

These pages describe the code on `main`. They are maintained by agents: every PR that changes library behaviour,
public API or milestone status updates the affected `1x-lib-*.md` page **and** the matching HTML page in `ko/`, `en/`
and `ja/` in the same PR (AGENTS.md §3 rule 13).

## Status (M6 stage 1)

| Area | State | Page |
|---|---|---|
| Protocol core, dispatcher, sessions, retry, session cache (M0–M2) | Done | `16-lib-errors.md`, `19-lib-architecture.md` |
| BLE scan and connect (Kable), key store, session cache storage, facade `TeslaBle` / `Vehicle` (M3) | Done (real-vehicle check on iOS 2026-10-18; Android real device not checked) | `12-lib-getting-started.md`, `17-lib-platform-notes.md` |
| Read-only queries without a key: `vehicleStatus()`, `keySummary()`, `listKeys()` (M3) | Done | `14-lib-reading-state.md` |
| Key enrollment (`addKeyRequest`, `sessionInfo`, `addKey`, `removeKey`), VCSEC control (lock, unlock, trunk…) (M4) | Done (real-vehicle check pending) | `13-lib-pairing.md`, `15-lib-commands.md` |
| Broadcast events `vehicle.events` (`Flow<VehicleEvent>`) and `VehicleStatus.gear` (FR-035, FR-036; issue #91, ahead of M5) | Done (the broadcasts were observed on a real car; the `events` API itself is checked with FakeVehicle tests, real-vehicle check pending) | `14-lib-reading-state.md` B2, `12-lib-getting-started.md` |
| Key accessibility for a locked iPhone: `KeyAccessibility`, `VehicleKey.accessibility`, `getOrCreate(alias, policy, accessibility)`, `KeyStoreError.Locked` (FR-037, ADR-0014; issue #91). `startSession()` also returns `Locked`, without retrying, when the phone lock blocks a key read earlier, and that cache restore keeps the cache (issue #96) | Done (unit tests with fakes; the Keychain round trip, the Secure Enclave error on a locked iPhone and use on a locked iPhone are checked later on a device) | `13-lib-pairing.md` §Key accessibility, `16-lib-errors.md`, `17-lib-platform-notes.md` §Key storage |
| Infotainment state query `getState(category)`, 12 categories (FR-033, #115, #116; ahead of the rest of M5) | Done (FakeVehicle tests and iOS observations on one car for 11 of 12 categories; remaining checks: #118) | `14-lib-reading-state.md` A8, `16-lib-errors.md` §`getState` results |
| Optional DRIVE response compression (FR-107, #177) | In iOS prerelease `1.1.0-beta.2` and Android source. Automatic detection, manual selection and per-read overrides apply to ordinary `getState(DRIVE)` and `StateQueries.read`. The iOS probe confirmed compressed responses on firmware 2026.38.3.2. Outage reduction awaits field validation. | `14-lib-reading-state.md` A8, `16-lib-errors.md` |
| State query timeout observations (FR-106, #177) | Available in source on Android and iOS. The built-in Android provider can identify a failed authentication tag. Vehicle validation is pending (#118). | `14-lib-reading-state.md` A8, `16-lib-errors.md` |
| Connect scan observation `Vehicle.scanObservation` (`ConnectScanObservation`: time to the scan hit, RSSI, open attempt) and the `[connect:scan-hit]` observation log line (FR-038, #134, not part of M5) | Done (fake connector tests and four iOS connections on 2026-11-13 and 2026-11-14; Android device check pending) | `12-lib-getting-started.md` §Connect scan observation, `18-lib-troubleshooting.md` §Observation log (development) |
| Session cache counter reservation: the cached anti-replay counter is stored before it is used, so the first request after a process ended without `disconnect()` is no longer refused once (FR-017, ADR-0016, issue H17; no API change) | Done (checked with FakeVehicle tests; real-vehicle check pending, analysis scenario N10) | `17-lib-platform-notes.md` §Session cache, `19-lib-architecture.md` §Session cache, `16-lib-errors.md` §Retries and timeouts |
| Infotainment commands: 51 `Vehicle` methods for climate, charging and power, charge port, body, security, media, software update and `ping()` (FR-034, FR-050–053, FR-060–085, FR-090–092; M5) | Done (checked with FakeVehicle tests and a Swift typecheck). Real-vehicle checks, including the conditions for BLE volume control, are pending (#118). | `15-lib-commands.md` §Implemented: Infotainment, `16-lib-errors.md` §Invalid arguments, `17-lib-platform-notes.md` §Swift: command arguments |
| Sample apps: climate and charging in the samples (M5, SFR-001, SFR-002, SFR-025) | Done (Android and iOS sample unit tests; real-device check pending, #118) | `samples/documents/md/05-key-control-tab.md` |
| Packaging, iOS: Swift Package Manager, a static `Teslable.xcframework` attached to a GitHub Release (M6 stage 1, ADR-0017) | Done (`1.0.0`, tag `v1.0.0`, released 2026-11-15; checked with an isolated consumer app against the published package: device build and simulator tests) | this page, "Installation"; `12-lib-getting-started.md` §Add the library; `17-lib-platform-notes.md` §iOS |
| Packaging, Android / JVM: Maven Central (M6 stage 2) | **Planned** (development is complete; the Android real-device check is not finished. Build from source until then) | this page, "Installation" |

Do not document or call an API that is listed as not implemented. Planned names come from `docs/prd/PRD.md` and may
change when the milestone lands.

## Platforms and packaging

- Android 12 (API 31) or later, iOS 16 or later. Foreground use only.
- JVM target exists for tests and experiments (in-memory key store and session cache).
- Package root `dev.mirolab.teslable`. Public types live in `dev.mirolab.teslable` (facade),
  `dev.mirolab.teslable.model` (values and results) and `dev.mirolab.teslable.port` (key store, scan, logger). Wire
  generated protocol types are in `com.tesla.generated.*`, for example `com.tesla.generated.carserver.vehicle.VehicleData`.
- iOS framework name `Teslable` (exported by `:sdk`, Swift interop through SKIE). Shipped as a Swift package: a
  static XCFramework with the slices `ios-arm64` (devices) and `ios-arm64-simulator` (Apple Silicon simulator only).
- Android and JVM: not published yet (Maven Central in M6 stage 2); build from source.

## Installation

### iOS: Swift Package Manager

The repository-root `Package.swift` points at a static `Teslable.xcframework` attached to each GitHub Release
(ADR-0017). The package URL is the repository URL.

For DRIVE compression, select **Exact Version** `1.1.0-beta.2` in Xcode or use `.package(url: "https://github.com/smallmiro/tesla-ble-kmp", exact: "1.1.0-beta.2")` in SwiftPM. XcodeGen accepts `exactVersion: "1.1.0-beta.2"`. The stable installation below applies to the 1.0.0 features.

- Xcode: **File > Add Package Dependencies…**, enter `https://github.com/smallmiro/tesla-ble-kmp`, choose the
  dependency rule **Up to Next Major Version** from `1.0.0`, and add the product `Teslable` to the app target. Then
  `import Teslable`.
- In a `Package.swift`:

```swift
.package(url: "https://github.com/smallmiro/tesla-ble-kmp", from: "1.0.0")
// in the target's dependencies:
.product(name: "Teslable", package: "tesla-ble-kmp")
```

- Requirements: iOS 16 or later; `NSBluetoothAlwaysUsageDescription` in `Info.plist`; the simulator slice is arm64
  only (Apple Silicon Mac), so a simulator build for every architecture needs
  `EXCLUDED_ARCHS[sdk=iphonesimulator*] = x86_64`; the framework is static. Details: `17-lib-platform-notes.md` §iOS.
- Versions follow SemVer: a release that breaks the public API is a new major version, so **Up to Next Major Version**
  takes only compatible releases.
- CocoaPods is not supported (the CocoaPods trunk is read-only from 2026-12-02).
- Step by step, with a complete package manifest: `12-lib-getting-started.md` §Add the library.

### Build from source (Android, JVM, contributors)

Android and JVM are not published yet: development is complete, but the Android real-device check is not finished.
Maven Central comes in M6 stage 2. Until then, build inside this repository's Gradle build
(`12-lib-getting-started.md` §Add the library):

| Target | Command |
|---|---|
| Android / JVM | `./gradlew :sdk:assemble` |
| iOS simulator framework (library work, sample app) | `./gradlew :sdk:linkDebugFrameworkIosSimulatorArm64` |
| Sample apps | `samples/android` (Gradle module), `samples/ios` (`xcodegen generate`, see `samples/ios/README.md`) |

### Real-vehicle checks

iOS observations on one car cover responses for 11 of the 12 Infotainment state categories.
See `14-lib-reading-state.md` A8.5 for the conditions and limits of these observations. Issue #118 tracks the remaining
state query and Infotainment command checks. Android real-device checks are pending.

## Reference files by task

| Task | Files to read |
|---|---|
| Add the library to an app (iOS Swift package, Android source build) | this page, "Installation"; `12-lib-getting-started.md` §Add the library; `17-lib-platform-notes.md` §iOS |
| Write app code that scans, connects and reads state | `12-lib-getting-started.md`, `14-lib-reading-state.md`, `16-lib-errors.md` |
| Show live state from the vehicle's broadcasts (`vehicle.events`) | `12-lib-getting-started.md` §Broadcast events, `14-lib-reading-state.md` B2, `16-lib-errors.md` |
| Read Infotainment state with `getState` (battery, climate, speed, location…) | `14-lib-reading-state.md` A8, `16-lib-errors.md` §`getState` results, `17-lib-platform-notes.md` §Swift: generated types |
| Handle keys (create, look up, delete, check enrollment) | `13-lib-pairing.md`, `17-lib-platform-notes.md` §Key storage |
| Use the key while the phone is locked (iOS key accessibility, `KeyStoreError.Locked`) | `13-lib-pairing.md` §Key accessibility, `16-lib-errors.md`, `17-lib-platform-notes.md` §Key storage |
| Know which commands exist and which are planned | `15-lib-commands.md` |
| Send Infotainment commands (call order, re-query after `Uncertain`, Kotlin / Swift) | `15-lib-commands.md` §Implemented: Infotainment, `16-lib-errors.md` §Per-command re-query, `17-lib-platform-notes.md` §Swift: command arguments |
| Read a state field that is a wrapper message (`charging_state`, `climate_keeper_mode`, `sentry_mode_state` …) | `14-lib-reading-state.md` A8.6 |
| Map a `VehicleError` to app behaviour, understand retries | `16-lib-errors.md` |
| Android permissions, iOS `Info.plist`, backup rules, session cache location | `17-lib-platform-notes.md` |
| Diagnose scan, connect, pairing or session problems | `18-lib-troubleshooting.md` |
| Find out when `connect` found the car and how strong the signal was | `12-lib-getting-started.md` §Connect scan observation, `18-lib-troubleshooting.md` §Observation log (development) |
| Change library internals (modules, dispatcher, cache) | `19-lib-architecture.md`, then `docs/sdd/SDD.md` |

## File list

| File | Contents |
|---|---|
| `11-lib-overview.md` | This page: status, platforms, installation, reading order |
| `12-lib-getting-started.md` | Adding the library (iOS Swift package, Android source build), end-to-end flow and full Kotlin / Swift examples |
| `13-lib-pairing.md` | `VehicleKeyStore`, `KeyPolicy`, `KeyProtection`, `KeyAccessibility` (locked phone), public key bytes, enrollment check, `addKeyRequest` and `PairingEvent`, `sessionInfo`, `addKey`, `removeKey` |
| `14-lib-reading-state.md` | Part A, data you request: `vehicleStatus()`, `keySummary()`, `listKeys()`, `sessionInfo()` with protocol payloads and enum tables, and `getState()` (A8, wrapper fields in A8.6). Part B, data the vehicle broadcasts (confirmed on a real car) and how `vehicle.events` delivers it, result types, wake behaviour |
| `15-lib-commands.md` | Session API, the VCSEC control commands and the Infotainment commands (method ↔ FR ↔ payload, call order, local checks, re-query, Kotlin / Swift examples), and the items deferred to v1.1 |
| `16-lib-errors.md` | `VehicleResult`, `VehicleError` hierarchy, invalid arguments, transport and key store errors, retry and timeouts, per-command re-query, `getState` results, response size limit, reply authenticity |
| `17-lib-platform-notes.md` | Android / iOS requirements, the iOS Swift package binary (static, Apple Silicon simulator), key storage, session cache, clocks, connection slots, Swift timeouts, generated types and command arguments |
| `18-lib-troubleshooting.md` | Symptom → cause → action table (including the iOS simulator), debug logging |
| `19-lib-architecture.md` | Contributor summary: modules, command path, concurrency, adapters |
