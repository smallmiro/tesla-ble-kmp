# Solo-drive diagnostic capture (#118)

## User flow

The iOS monitor's Query tab has a "주행 수집" section. Before departure, the driver can choose the navigation condition (unspecified, route absent, or route active) and tap "시나리오 시작". After parking, the driver taps "시나리오 종료". One run describes one navigation condition. The driver can perform a second run to compare conditions.

The section shows whether capture is active, paused, or finished, with counts and a last-sample time. It uses the same Query view in the tab layout and Duo's two-pane layout. The app-owned model keeps the same capture ID, navigation label, progress, and task across folded, unfolded, half-open, and rotated views. Use the public iOS 27.1 hinge and reserved-region APIs when available to keep the controls clear of a half-open hinge. Use the usable width and safe area on earlier iOS versions.

## Collection

While the app is in the foreground, the capture attempts a single `DRIVE` sample at a time. It checks for the enrolled connection and reads the current sleep status. On `AWAKE`, it ensures the Infotainment session and calls `getState(.drive, timeout: nil)`. The next attempt is at least 10 seconds after the previous attempt completes. A conflicting operation, disconnection, or inactive app pauses capture. On the next eligible foreground interval, the run continues with the same vehicle and key and no catch-up requests. Changing the vehicle or key finishes the run. Stop remains available during a pause. It prevents further requests and suppresses late results from an in-flight sample.

The capture uses the public calls described in `14-lib-reading-state` A2 and A8, `16-lib-errors` under `getState` results, and `17-lib-platform-notes` under the Swift generated types and iOS foreground support. The app never sends `wakeUp()` during capture. The existing manual diagnostics and their metadata-only JSONL entries keep their current behavior.

## Data policy

The maintainer approved implementing the proposed capture and verifying it on 2026-12-07.

A dedicated, opt-in capture record stores the run and sample IDs, navigation label, request result and duration, and on success the available `speed`, `speed_float`, and a freshness flag. A rolling distance/time comparison can help investigate units when the named hundredth-mile odometer field and fresh timestamps are present. It stores the derived interval measurement only. Keep absolute odometer and reply timestamps in memory. Reset the comparison on a pause, lost link, failed or skipped sample, missing input, or a backward timestamp or odometer. Use a 15–30 second window and treat the comparison as an approximation from the vehicle's distance and time measurements.

Capture uses the existing local monitor log writer. The serializer only accepts typed fields from the list above. It receives no `VehicleData` object, raw or decrypted payload, VIN, route contents, coordinates, absolute odometer, or track data. Location access and new permissions are outside this design.

## Acceptance

- Start and Stop bound one run. An in-flight completion after Stop, loss of eligibility, or connection replacement cannot add another sample or issue another BLE call.
- No overlapping automatic reads, no burst after interruption, and recorded results distinguish failure, unavailable input, a repeated timestamp, and zero.
- Fold, unfold, rotate, and switch tabs during one simulated capture. Verify that the same run continues and that its Stop control remains reachable in Query. Verify physical posture coverage separately if the simulator cannot reproduce a posture.
- Update SFR-026, monitor spec and JSONL format in English Markdown and matching Korean, English, and Japanese HTML. Add the signed-device runbook.
