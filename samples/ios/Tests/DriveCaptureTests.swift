import XCTest
@testable import TeslableSample

@MainActor
final class DriveCaptureTests: XCTestCase {
    private let clock = ManualClock()
    private let gate = KeyOperationGate()
    private let backend = CaptureBackendStub()

    private func makeModel() -> DriveCaptureModel {
        let model = DriveCaptureModel(backend: backend, gate: gate, now: { [clock] in clock.now }, sleep: { [clock] in
            try await clock.sleep($0)
        })
        model.foregroundChanged(true)
        model.enrollmentChanged(.enrolled)
        return model
    }

    func testCaptureWaitsTenSecondsAfterAnAttemptCompletes() async {
        let model = makeModel()
        let hold = TestGate()
        backend.link.hold = (.drive, hold)
        model.route = .active
        model.start()
        model.start()
        await waitFor { self.backend.link.calls == [.sleep, .session, .drive] }
        clock.advance(by: 25)
        hold.release()
        await waitFor { self.clock.sleeperCount == 1 }

        XCTAssertEqual(backend.records.map { $0["event"] as? String }, ["start", "sample"])
        XCTAssertEqual(backend.records[1]["durationMs"] as? Int, 25_000)
        XCTAssertEqual(backend.records[1]["speed"] as? Int, 0)
        XCTAssertEqual(backend.records[1]["route"] as? String, "active")
        clock.advance(by: 9)
        XCTAssertEqual(backend.link.calls.count, 3)
        clock.advance(by: 1)
        await waitFor { self.backend.link.calls.count == 6 }
        model.stop()
        model.stop()
        XCTAssertEqual(backend.records.last?["event"] as? String, "stop")
        XCTAssertEqual(backend.records.last?["driveAttempts"] as? Int, 2)
    }

    func testStopReleasesTheRunButDiscardsOldResultsAtEverySDKBoundary() async {
        for step in CaptureLinkStub.Step.allCases {
            backend.reset()
            let model = makeModel()
            let hold = TestGate()
            backend.link.hold = (step, hold)
            model.start()
            await waitFor { self.backend.link.calls.last == step }

            model.stop()
            XCTAssertEqual(backend.records.map { $0["event"] as? String }, ["start", "stop"])
            XCTAssertFalse(gate.beginOperation(), "an in-flight call still owns the slot")
            model.start()
            XCTAssertEqual(backend.records.count, 2)
            hold.release()
            await waitFor { model.canStart }
            XCTAssertEqual(backend.link.calls.last, step)
            XCTAssertEqual(backend.records.count, 2)
        }
    }

    func testReconnectRequiresEnrollmentAndKeepsTheSameRunAndFutureCadence() async {
        let model = makeModel()
        let first = backend.link
        let hold = TestGate()
        first.hold = (.sleep, hold)
        model.start()
        await waitFor { first.calls == [.sleep] }

        backend.connected = false
        model.linkChanged()
        backend.link = CaptureLinkStub()
        backend.connected = true
        model.linkChanged()
        hold.release()
        await waitFor { self.clock.sleeperCount == 1 }
        clock.advance(by: 10)
        await waitFor { self.clock.sleeperCount == 1 }
        XCTAssertTrue(backend.link.calls.isEmpty)

        model.enrollmentChanged(.enrolled)
        clock.advance(by: 10)
        await waitFor { self.backend.records.last?["event"] as? String == "sample" }
        model.stop()
        XCTAssertEqual(first.calls, [.sleep])
        XCTAssertEqual(backend.link.calls, [.sleep, .session, .drive])
        XCTAssertEqual(Set(backend.records.compactMap { $0["runId"] as? String }).count, 1)
        XCTAssertEqual(backend.records.map { $0["event"] as? String }, ["start", "pause", "resume", "sample", "stop"])
    }

    func testBackgroundAndIdentityChangeDiscardAQueryEvenIfTheAppResumesQuickly() async {
        let model = makeModel()
        let hold = TestGate()
        backend.link.hold = (.drive, hold)
        model.start()
        await waitFor { self.backend.link.calls.last == .drive }
        model.foregroundChanged(false)
        model.foregroundChanged(true)
        hold.release()
        await waitFor { self.clock.sleeperCount == 1 }
        XCTAssertFalse(backend.records.contains { $0["event"] as? String == "sample" })

        backend.identity = DriveCaptureIdentity(vehicle: "sample", keyGeneration: 2)
        model.linkChanged()
        XCTAssertEqual(backend.records.last?["event"] as? String, "stop")
        XCTAssertEqual(backend.records.last?["reason"] as? String, "identityChanged")
    }

    func testEngineProtectionTransitionRejectsTheLateSampleBeforeUIUpdatesArrive() async {
        let model = makeModel()
        let hold = TestGate()
        backend.link.hold = (.drive, hold)
        model.start()
        await waitFor { self.backend.link.calls.last == .drive }
        backend.protectionGeneration += 1
        hold.release()
        await waitFor { self.clock.sleeperCount == 1 }
        XCTAssertEqual(backend.records.map { $0["event"] as? String }, ["start", "pause"])
        XCTAssertEqual(backend.records.last?["reason"] as? String, "locked")
        model.stop()
    }

    func testInactiveApplicationBlocksTheNextCallBeforeTheSceneUpdateArrives() async {
        let model = makeModel()
        let hold = TestGate()
        backend.link.hold = (.session, hold)
        model.start()
        await waitFor { self.backend.link.calls.last == .session }
        backend.foregroundAvailable = false
        hold.release()
        await waitFor { self.clock.sleeperCount == 1 }
        XCTAssertEqual(backend.link.calls, [.sleep, .session])
        XCTAssertEqual(backend.records.map { $0["event"] as? String }, ["start", "pause"])
        XCTAssertEqual(backend.records.last?["reason"] as? String, "inactive")
        model.stop()
    }

    func testCaptureDefersToARegularOperationAndPreflightDoesNotCountAsAStateRequest() async {
        let model = makeModel()
        XCTAssertTrue(gate.beginOperation())
        model.start()
        await waitFor { self.clock.sleeperCount == 1 }
        XCTAssertTrue(backend.link.calls.isEmpty)
        gate.endOperation()

        backend.link.sleepStatus = .asleep
        clock.advance(by: 10)
        await waitFor { self.backend.records.last?["event"] as? String == "sample" }
        XCTAssertEqual(backend.link.calls, [.sleep])
        XCTAssertEqual(backend.records.last?["result"] as? String, "NotSent")
        XCTAssertEqual(backend.records.last?["reason"] as? String, "asleep")
        model.stop()
        XCTAssertEqual(backend.records.last?["driveAttempts"] as? Int, 0)
        XCTAssertEqual(backend.records.last?["sampleCount"] as? Int, 1)
    }

    func testReferenceNeedsAContiguousFreshWindowAndLogOmitsSensitiveInputs() throws {
        var reference = DriveCaptureReference()
        let first = reference.measure(.init(speed: 0, speedFloat: nil, odometer: 1000, timestamp: 1_700_000_000))
        XCTAssertEqual(first.speed, 0)
        XCTAssertEqual(first.freshness, .unknown)
        XCTAssertNil(first.speedFloat)
        XCTAssertNil(first.referenceMph)
        let second = reference.measure(.init(speed: 36, speedFloat: .infinity, odometer: 1010, timestamp: 1_700_000_010))
        XCTAssertNil(second.speedFloat)
        XCTAssertNil(second.referenceMph)
        let third = reference.measure(.init(speed: 36, speedFloat: 36.25, odometer: 1020, timestamp: 1_700_000_020))
        XCTAssertEqual(third.referenceMph, 36)
        let repeated = reference.measure(.init(speed: 36, speedFloat: 36.25, odometer: 1020, timestamp: 1_700_000_020))
        XCTAssertEqual(repeated.freshness, .repeated)
        XCTAssertNil(repeated.referenceMph)
        let missing = reference.measure(.init(speed: nil, speedFloat: nil, odometer: nil, timestamp: nil))
        XCTAssertEqual(missing.freshness, .unknown)
        let reversed = reference.measure(.init(speed: 1, speedFloat: .nan, odometer: 1, timestamp: 1_699_999_999))
        XCTAssertNil(reversed.referenceMph)

        let json = LogLine.driveCapture(
            ts: "test",
            record: .init(runID: UUID(), route: .absent, event: .sample(sampleID: 1, durationMs: 50, outcome: .success(third)))
        ).toJSON()
        let data = try XCTUnwrap(json.data(using: .utf8))
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        XCTAssertEqual(Set(object.keys), [
            "ts", "kind", "event", "runId", "route", "sampleId", "durationMs", "result", "speed",
            "speedFloat", "freshness", "referenceMph",
        ])
        XCTAssertEqual(object["speedFloat"] as? Double, 36.25)
        XCTAssertEqual(object["referenceMph"] as? Double, 36)
    }

    func testProbeAlternatesSeriallyAndStopsBeforeAReplacementLinkCanBeUsed() async {
        let model = makeModel()
        let first = backend.link
        model.route = .active
        model.firmware = "2026.44.1"
        model.startComparison()
        model.startComparison()
        await waitFor { self.clock.sleeperCount == 1 }
        XCTAssertEqual(first.probes, [false])
        XCTAssertFalse(gate.beginOperation())
        clock.advance(by: 1)
        await waitFor { self.clock.sleeperCount == 1 }
        XCTAssertEqual(first.probes, [false, true])
        XCTAssertEqual(first.calls, [.sleep, .session])
        backend.link = CaptureLinkStub()
        model.linkChanged()
        await waitFor { !model.draining }
        XCTAssertEqual(model.phase, .finished(.disconnected))
        XCTAssertTrue(backend.link.probes.isEmpty)
        XCTAssertEqual(backend.records.compactMap { $0["event"] as? String },
                       ["start", "sample", "sample", "summary", "summary"])
        let summaries = backend.records.suffix(2)
        XCTAssertEqual(summaries.compactMap { $0["requestFlags"] as? Int }, [2, 18])
        XCTAssertEqual(summaries.compactMap { $0["successes"] as? Int }, [1, 1])
        XCTAssertTrue(summaries.allSatisfy { $0["longestGapMs"] == nil })
        XCTAssertTrue(gate.beginOperation())
        gate.endOperation()
    }

    func testStoppingDuringProbeKeepsOneUnfinishedAttemptAndDiscardsLateData() async {
        let model = makeModel()
        let hold = TestGate()
        backend.link.holdProbe = hold
        model.route = .absent
        model.startComparison()
        await waitFor { self.backend.link.probes == [false] }
        clock.advance(by: 2)
        model.stop()
        XCTAssertFalse(gate.beginOperation())
        let off = backend.records.suffix(2).first
        XCTAssertEqual(off?["attempts"] as? Int, 1)
        XCTAssertEqual(off?["completed"] as? Int, 0)
        XCTAssertEqual(off?["noSuccessWindowMs"] as? Int, 2000)
        hold.release()
        await waitFor { model.canStart }
        XCTAssertFalse(backend.records.contains { $0["event"] as? String == "sample" })
        XCTAssertTrue(gate.beginOperation())
        gate.endOperation()
    }

    func testThirtyPairsFinishAutomaticallyAndKeepCompressedAndPlainRepliesInTheirArms() async {
        let model = makeModel()
        model.route = .active
        model.startComparison()
        for _ in 1..<60 {
            await waitFor { self.clock.sleeperCount == 1 }
            clock.advance(by: 1)
        }
        await waitFor { model.phase == .finished(.comparisonComplete) }
        XCTAssertEqual(backend.link.probes, (0..<60).map { !$0.isMultiple(of: 2) })
        let summaries = backend.records.suffix(2)
        XCTAssertEqual(summaries.compactMap { $0["successes"] as? Int }, [30, 30])
        XCTAssertEqual(summaries.compactMap { $0["plainSuccesses"] as? Int }, [30, 15])
        XCTAssertEqual(summaries.compactMap { $0["compressedSuccesses"] as? Int }, [0, 15])
        XCTAssertEqual(summaries.compactMap { $0["longestGapMs"] as? Int }, [2000, 2000])
        XCTAssertEqual(summaries.compactMap { $0["leadingGapMs"] as? Int }, [0, 1000])
        XCTAssertEqual(summaries.compactMap { $0["trailingGapMs"] as? Int }, [1000, 0])
        XCTAssertEqual(summaries.compactMap { $0["unverifiedMtuFaults"] as? Int }, [30, 30])
        XCTAssertTrue(gate.beginOperation())
        gate.endOperation()
    }

    func testProbeRecordDropsUnknownTextAndUnavailableSizesBeforeSerialization() throws {
        let reading = DriveProbeReading(outcome: "private", wrapper: "private")
        let json = LogLine.driveCapture(ts: "test", record: .init(runID: UUID(), route: .active,
            event: .probeSample(compressed: true, elapsedMs: 3, durationMs: 2, reading: reading))).toJSON()
        let fields = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any])
        XCTAssertEqual(Set(fields.keys), ["ts", "kind", "event", "runId", "route", "requestFlags", "elapsedMs",
                                          "durationMs", "outcome", "wrapper", "unverifiedMtuFaults"])
        XCTAssertEqual(fields["outcome"] as? String, "error")
        XCTAssertEqual(fields["wrapper"] as? String, "unavailable")
        XCTAssertEqual(fields["kind"] as? String, "driveProbe")
        XCTAssertFalse(json.contains("private"))
    }

    func testTimeoutBeforeSendKeepsItsOutcomeAndIsCountedSeparatelyInTheSummary() throws {
        let beforeSend = DriveProbeReading(outcome: "timeout-before-send")
        var arm = DriveProbeArm()
        arm.attempts = 2
        arm.record(beforeSend, elapsedMs: 1)
        arm.record(.init(outcome: "timeout-no-response"), elapsedMs: 5000)
        let records: [DriveCaptureRecord.Event] = [
            .probeSample(compressed: false, elapsedMs: 1, durationMs: 1, reading: beforeSend),
            .probeSummary(compressed: false, elapsedMs: 5000, arm: arm, reason: .userEnded),
        ]
        let rows = try records.map { event in
            let line = LogLine.driveCapture(ts: "test", record: .init(runID: UUID(), route: .active, event: event))
            return try XCTUnwrap(JSONSerialization.jsonObject(with: Data(line.toJSON().utf8)) as? [String: Any])
        }
        XCTAssertEqual(rows[0]["outcome"] as? String, "timeout-before-send")
        XCTAssertNil(rows[0]["replyFlags"])
        XCTAssertEqual(rows[1]["timeouts"] as? Int, 2)
        XCTAssertEqual(rows[1]["timeoutsBeforeSend"] as? Int, 1)
        XCTAssertEqual(rows[1]["authenticatedMtuFaults"] as? Int, 0)
        XCTAssertEqual(rows[1]["unverifiedMtuFaults"] as? Int, 0)
    }

    func testAsleepPreflightEndsComparisonWithZeroQueries() async {
        let model = makeModel()
        backend.link.sleepStatus = .asleep
        model.route = .active
        model.startComparison()
        await waitFor { model.phase == .finished(.asleep) }
        XCTAssertEqual(backend.link.calls, [.sleep])
        XCTAssertTrue(backend.link.probes.isEmpty)
        XCTAssertEqual(backend.records.suffix(2).compactMap { $0["attempts"] as? Int }, [0, 0])
    }

    private func waitFor(_ condition: @MainActor () -> Bool, line: UInt = #line) async {
        let until = ContinuousClock.now + .seconds(3)
        while !condition(), ContinuousClock.now < until { try? await Task.sleep(for: .milliseconds(2)) }
        XCTAssertTrue(condition(), line: line)
    }
}

@MainActor
private final class CaptureBackendStub: DriveCaptureBackend {
    var identity = DriveCaptureIdentity(vehicle: "sample", keyGeneration: 1)
    var connected = true
    var link = CaptureLinkStub()
    var foregroundAvailable = true
    var protectionAvailable = true
    var protectionGeneration = 0
    var records: [[String: Any]] = []

    var connection: DriveCaptureConnection? {
        connected ? DriveCaptureConnection(id: ObjectIdentifier(link), link: link, protectionGeneration: protectionGeneration) : nil
    }

    func write(_ record: DriveCaptureRecord) {
        let json = LogLine.driveCapture(ts: "test", record: record).toJSON()
        if let object = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any] { records.append(object) }
    }

    func reset() {
        identity = DriveCaptureIdentity(vehicle: "sample", keyGeneration: 1)
        link = CaptureLinkStub()
        connected = true
        foregroundAvailable = true
        protectionAvailable = true
        protectionGeneration = 0
        records.removeAll()
    }
}

@MainActor
private final class CaptureLinkStub: DriveCaptureLink {
    enum Step: CaseIterable { case sleep, session, drive }

    var calls: [Step] = []
    var hold: (Step, TestGate)?
    var sleepStatus = SleepRead.awake

    func readSleep() async -> SleepRead {
        await append(.sleep)
        return sleepStatus
    }

    func ensureInfotainmentSession() async -> StateSessionOutcome {
        await append(.session)
        return .ready
    }

    func readDrive() async -> DriveCaptureFetch {
        await append(.drive)
        return .success(.init(speed: 0, speedFloat: 0, odometer: 1000, timestamp: 1_700_000_000))
    }

    var holdProbe: TestGate?
    var probes: [Bool] = []
    func probeDrive(compressed: Bool) async throws -> DriveProbeReading {
        probes.append(compressed)
        if let holdProbe { await holdProbe.wait() }
        let compressedReply = compressed && probes.count.isMultiple(of: 4)
        return .init(outcome: "drive", wrapper: "car-server-response",
                     replyFlags: compressedReply ? 8 : 0, unverifiedMtuFaults: 1)
    }

    private func append(_ step: Step) async {
        calls.append(step)
        if let (held, gate) = hold, step == held { await gate.wait() }
    }
}
