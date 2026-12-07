# Solo-drive diagnostic capture (#118) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add Start and Stop controls for a continuous #118 `DRIVE` diagnostic capture before and after a solo drive.

**Architecture:** An app-owned capture model drives one cancellable, foreground-only sampling task. The SwiftUI Query view presents that model on both display layouts. The model acquires a link for each sample and records a typed capture entry through the existing JSONL writer.

**Tech Stack:** SwiftUI, XCTest, XcodeGen, public Teslable SKIE API.

**Spec:** `{{SPECS_DIR}}2026-12-07-118-drive-capture-design.md`

## Global Constraints

- Use documented public SDK APIs only. References: `14-lib-reading-state` A2 and A8, `16-lib-errors` getState results, `17-lib-platform-notes` Swift types and foreground support, and `18-lib-troubleshooting` observation logs.
- Check foreground and connection eligibility between suspension points. Wait at least 10 seconds between a completed attempt and the next one. Keep ready sessions and verify current sleep status without sending wake commands.
- Store only the named capture fields. Preserve absent values and the existing metadata-only manual diagnostics. Use the existing JSONL file workflow and no new permissions.
- Follow the approved sample spec with equivalent HTML ko/en/ja and update the device checklist.

## Review Focus

- Stop during sleep read, session setup, or state request: later calls and late capture records are discarded, and any operation lease is released.
- Rapid start/stop or display changes: only one capture and one loop live at once. Recreated views read the existing app-owned capture state.
- Reconnect, background, or a busy key operation: record the interruption and resume without treating old measurements as fresh or issuing queued calls.
- Null, zero, non-finite readings, repeated timestamps, odometer resets: preserve legitimate zero and omit invalid comparison values.
- Long captures and tight folded layouts: write JSONL incrementally and keep a scrollable, reachable Stop control.

## Design review

Codex independently reviewed `origin/main` at `b587c2d`. We agreed on an opt-in foreground sampler with app-level ownership, an exclusive sampling slot that defers to existing operations, cancellation checks at every SDK boundary, and an explicit approval for typed speed data. Codex proposed a 5-second period. The plan proposes 10 seconds between completed attempts and new requests to leave more time for the existing monitor queries and reduce vehicle traffic. Each run will still produce repeated samples for the route comparison. The derived distance/time speed is an approximate reference. The platform hinge APIs are present in Xcode 27.2, and actual half-open layout behavior remains a device check.

### Task 1: Add the iOS capture, checks, and documentation

- [x] Write failing XCTest coverage in `{{SAMPLES_DIR}}ios/Tests/` for the capture lifecycle, stop at async boundaries, discard of old-link results, controlled timing, and numeric allowlist. Run under the `TeslableSample` scheme.
- [x] Implement the capture model alongside `StateDiagnostics.swift`. Add its documented SDK mapping to the existing `LiveStateLink` path and the capture writer to `LogLine.swift`. Use the current connection and key operation utilities. Test the serializer with decoded JSON, including absent fields and explicit zero.
- [x] Attach the model to `MonitorModel`, feed it foreground/link/enrollment changes, and render its state and controls in `Views/QueryTab.swift`. Verify both Query layouts use the same owner. Cover compact and regular sizing, folding/half-opening, and rotation with automated state checks and device/simulator UI checks where available.
- [x] Record SFR-026, JSONL field and lifecycle rules, and the device runbook in the sample docs. Update corresponding ko/en/ja HTML with matching structure. Increment the sample's test-build number.
- [x] Run `tools/ci/check-manual-i18n.sh` and `tools/ci/verify.sh`. Have a reviewer check the state lifecycle, log privacy, and foldable UI. Include the real-car checks in the #118 PR description.

## Verification

- Structural change: 18 existing state diagnostics tests passed.
- Final branch: all nine local gate stages passed, including 450 iOS sample tests.
- iPhone Duo simulator: 32 capture, placement, orientation, and navigation continuity tests passed. These tests cover simulated layout geometry.
- The iOS device target built as `0.5.0 (29)` with signing disabled. The app targets declare portrait and both landscape orientations.
- An independent reviewer checked the foreground and connection gates, late results, and the log field allowlist. The real-vehicle and physical posture checks are listed in the sample runbook.
