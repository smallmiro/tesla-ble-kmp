# Current Sample Apps

State as of 2026-10-24 (M4). Both apps are the monitor app (`04-monitor-app.md`); the former single screen of each is its
Control tab. The Key & Control tab (`05-key-control-tab.md`, SFR-018) is the short path: get a key, enroll it, press
control buttons.

## Android (`samples/android`)

The monitor app (`04-monitor-app.md`, SFR-010 to SFR-018): five tabs and a foreground service. Build `0.4.0 (4)`; unit
tests pass, real-device check pending.

- Module `:samples:android`, package and application id `dev.mirolab.teslable.sample`, `minSdk` 31.
- Files: see `04-monitor-app.md` §Android implementation. `MainActivity.kt` (tabs, permissions, `FLAG_KEEP_SCREEN_ON` while
  visible), `MonitorService.kt` and `MonitorEngine.kt` (service, connection, events, queries, logs), `SampleState.kt` (Control
  tab state; every action runs through `exclusive { }` so only one library call runs at a time), `KeyControl.kt` (Key & Control
  step rules and command runner, pure), `InfotainmentControl.kt` (Infotainment climate and charging rules, runner, readout, pure, SFR-025), `KeyControlState.kt` (Key & Control tab state), `Enrollment.kt` (pair + confirm helper
  shared by both tabs), `ui/*Tab.kt`.
- Tests: `src/test/` (`VinMaskTest`, `LogWriterTest`, `ConnectionLoopTest`, `LiveStateTest`, `KeyControlTest`, `InfotainmentControlTest`), run with
  `./gradlew :samples:android:testDebugUnitTest`.

| Tab | Contents |
|---|---|
| Live | Connection banner, VIN save and clear, Connect and Disconnect, the latest broadcast status per item with its last-changed time, recent events |
| Query | `vehicleStatus()`, `keySummary()`, `listKeys()` every 30 s (changeable), results with outcome and time, sessions, "query now" |
| Log | Line counts, unrecognized count, last lines, file path, memo and Mark, new file |
| Control | The former single screen (below). Uses the monitor's connection and key |
| Key & Control | Four steps (key, connect, enroll, control) and a button grid of the VCSEC commands, an Infotainment section (climate on/off, charge start/stop, read climate / charge; SFR-025), status card, results (`05-key-control-tab.md`) |

Control tab (the former single screen):

| Group | Buttons (UI label) | Library calls |
|---|---|---|
| Key | Create / load key (`teslable-monitor`, shows protection and accessibility) | `keys.getOrCreate(alias, policy, accessibility)` |
| BLE | Scan, Connect, VehicleStatus, Key list (with Delete per row), Disconnect | `scan(vin)`, the monitor's connection, `vehicleStatus()`, `listKeys()`, `removeKey()`, `disconnect()` |
| Pairing | Request key enrollment, Confirm enrollment | `addKeyRequest()` (progress events); confirmation polls `sessionInfo(publicKey, INFOTAINMENT)` every 3 s for up to 2 min until it stops returning `KeyNotPaired` |
| Session | Handshake VCSEC only, Handshake all, Show session state | `startSession(domains)`, `sessions` |
| Control | Lock, Unlock, Open trunk, Close trunk, Open frunk, Wake up | VCSEC commands; `Uncertain` is followed by a `vehicleStatus()` re-query |

## iOS (`samples/ios`)

The iOS monitor uses five tabs and one monitor object for the lifetime of the app. Build `0.5.0 (31)` includes the native Live status list (SFR-022 and SFR-024).

- XcodeGen project (`project.yml`), schemes `TeslableSample` (simulator) and `TeslableSampleDevice` (device).
  `Info.plist` gets `UIBackgroundModes: [bluetooth-central]`, `UIFileSharingEnabled` and
  `LSSupportsOpeningDocumentsInPlace` from `project.yml`.
- Files: see `04-monitor-app.md` §iOS implementation. `MonitorModel.swift` and `MonitorEngine.swift` (connection, events,
  queries, logs), `ConnectionLoop.swift`, `InitialQueryGate.swift`, `LogLine.swift`, `LogWriter.swift`, `VinMask.swift`, `LiveState.swift`, `StateDiagnostics.swift` (state diagnostics rules and screen state, SFR-023), `StateCategoryFields.swift` (the nine categories added in build 27: labels, units, coordinate rule, pure, SFR-023), `TimeoutNote.swift` (sentences for `Timeout(afterSend)`, pure, SFR-018, SFR-023), `DuoLayout.swift` (wide-screen layout choice, selection mapping and quick-control list, pure, SFR-024), `ScreenContinuity.swift` (open sheets and the memo kept across a layout change), `HomeSummary.swift` (last manual Drive reading and its presentation, SFR-022 and SFR-024), `Views/TwoPaneView.swift` (two-pane navigation and Live status, SFR-024),
  `VehicleMapping.swift`, `SampleModel.swift` (Control tab state and `BleClient`; every action runs through `exclusive { }` so only one
  library call runs at a time), `KeyControl.swift` (Key & Control step rules and command runner, pure), `KeyControlModel.swift`
  (Key & Control tab state), `KeyNickname.swift` (local key nickname rules and store, pure, SFR-019), `KeyReplacement.swift` (monitor key delete-and-recreate order and texts, pure, SFR-020), `EnrollmentProgress.swift` (enrollment progress popup state, pure, SFR-021), `KeyControlBackend.swift` (the seam between the Key & Control tab state and the library, so the state is tested with a fake), `InfotainmentControl.swift` (Infotainment climate and charging rules, runner, readout, pure, SFR-025), `InfotainmentLink.swift` (the library calls of one Infotainment tap, SFR-025), `ContentView.swift`, `Views/*Tab.swift`.
- Tests: `Tests/` (`VinMaskTests`, `LogWriterTests`, `ConnectionLoopTests`, `InitialQueryGateTests`, `LiveStateTests`, `TimeoutsTests`, `KeyControlTests`, `KeyNicknameTests`, `KeyReplacementTests`, `EnrollmentPopupTests`, `KeyOperationGateTests`, `KeyControlModelTests`, `StateDiagnosticsTests`, `InfotainmentControlTests`, `InfotainmentModelTests`, `TimeoutNoteTests`, `DuoLayoutTests`, `ScreenContinuityTests`, `HomeSummaryTests`), run with
  `xcodebuild ... test` (`02-constraints.md` §4).

| Tab | Contents |
|---|---|
| Live | Live uses a native, scrollable list. It shows connection and freshness, gear, the last manual Drive speed, lock, closures, sleep and presence. Missing values show `—`. Open the detail view for individual closure values, change times and recent events. A fresh install opens Live. If no VIN is saved, a hint points to Connection Settings in the toolbar. |
| Query | `vehicleStatus()`, `keySummary()`, `listKeys()` every 30 s (changeable), results with outcome and time, sessions, "query now"; iOS also has the state diagnostics (SFR-023): one button for each of the 12 `StateCategory` values that calls `getState()` once per tap |
| Log | Line counts, unrecognized count, last lines and copy, file path, memo and Mark, new file |
| Control | The former single screen (below). Uses the monitor's connection and key |
| Key & Control | Four steps (key, connect, enroll, control) and a button grid of the VCSEC commands, an Infotainment section (climate on/off, charge start/stop, read climate / charge; SFR-025), status card, results (`05-key-control-tab.md`) |

On iOS the five tabs are the **phone layout**. With a regular horizontal size class and at least 540 pt of usable width
(the iPhone Duo inner display) the same screens are shown as two panes (SFR-024, `04-monitor-app.md` §Wide and
foldable screens): navigation on the left and the Live list with expandable quick controls on the right.

Control tab (the former single screen; same groups as Android):

| Group | Buttons (UI label) | Library calls |
|---|---|---|
| Key | Create / load key (`teslable-monitor`, shows protection and accessibility) | `keys.getOrCreate(alias:policy:accessibility:)` |
| BLE | Scan, Connect, VehicleStatus, Key list (Delete and a local nickname per row, SFR-019), Disconnect | `scan(vin:)`, the monitor's connection, `vehicleStatus()`, `listKeys()`, `removeKey()`, `disconnect()` |
| Pairing | Request key enrollment, Confirm enrollment | `addKeyRequest()` (progress events); confirmation polls `sessionInfo(publicKey, INFOTAINMENT)` every 3 s for up to 2 min |
| Session | Handshake VCSEC only, Handshake all, Show session state | `startSession(domains:)`, `sessions` |
| Control | Lock, Unlock, Open / close trunk, Open frunk, Wake up | VCSEC commands; `Uncertain` is followed by a `vehicleStatus()` re-query |
| Result | Copy all results (app info, link, key, timed results, last log lines; no VIN), Clear | – |

The old observation mode (switch that blocked requests, memo + Mark, copy) is merged into the Log tab: `observe` lines are
always written to the log file and Mark writes a `mark` line.

## Real-vehicle runbooks

The step-by-step real-vehicle checks (scan and connect, push observation rounds 1 and 2, M4 pairing and VCSEC control, the
monitor app checklist) are kept in `samples/ios/README.md` with the build number each round used. Results are written to
`docs/handoff/<date>-*.md`.
