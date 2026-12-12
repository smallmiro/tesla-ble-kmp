import Combine
import Foundation

enum DriveCaptureRoute: String, CaseIterable, Identifiable {
    case unspecified, absent, active

    var id: Self { self }
    var title: String {
        switch self {
        case .unspecified: "지정 안 함"
        case .absent: "경로 없음"
        case .active: "경로 사용 중"
        }
    }
}

enum DriveCaptureReason: String {
    case inactive, locked, disconnected, notEnrolled, busy
    case asleep, sleepUnknown, sleepReadFailed, sessionFailed
    case responseTooLarge, timeoutBeforeSend, timeoutAfterSend, noSession, other
    case userEnded, identityChanged, comparisonComplete

    var title: String {
        switch self {
        case .inactive: "앱이 앞 화면에 있으면 수집을 재개합니다"
        case .locked: "폰을 잠금 해제하면 수집을 재개합니다"
        case .disconnected: "차량 연결을 기다리는 중"
        case .notEnrolled: "이 연결에서 등록된 키 확인을 기다리는 중"
        case .busy: "다른 차량 작업이 끝날 때까지 대기 중"
        case .asleep: "차량이 수면 중입니다"
        case .sleepUnknown: "차량의 수면 상태를 확인하지 못했습니다"
        case .sleepReadFailed: "차량 상태 조회에 실패했습니다"
        case .sessionFailed: "Infotainment 세션을 시작하지 못했습니다"
        case .responseTooLarge: "응답이 너무 큽니다"
        case .timeoutBeforeSend, .timeoutAfterSend: "조회 시간이 초과됐습니다"
        case .noSession: "Infotainment 세션이 없습니다"
        case .other: "조회에 실패했습니다"
        case .comparisonComplete: "압축 비교 30쌍을 완료했습니다"
        case .userEnded: "시나리오를 종료했습니다"
        case .identityChanged: "차량 또는 키가 바뀌어 시나리오를 종료했습니다"
        }
    }

    var probeEndTitle: String {
        switch self {
        case .inactive: "앱이 비활성화됐습니다"
        case .locked: "폰이 잠겼습니다"
        case .disconnected: "연결이 종료되거나 바뀌었습니다"
        case .notEnrolled: "키 등록 상태가 바뀌었습니다"
        case .busy: "다른 차량 작업이 진행 중입니다"
        default: title
        }
    }

    init(fault: StateFault) {
        switch fault {
        case .responseTooLarge: self = .responseTooLarge
        case .noReply(let afterSend): self = afterSend ? .timeoutAfterSend : .timeoutBeforeSend
        case .noSession: self = .noSession
        case .other: self = .other
        }
    }
}

/// SFR-026 reads only these four DRIVE fields. The absolute odometer and vehicle time stay in memory.
struct DriveCaptureReading: Sendable, Equatable {
    var speed: Int?
    var speedFloat: Double?
    var odometer: Int?
    var timestamp: Int64?
}

enum DriveCaptureFreshness: String, Sendable {
    case fresh, repeated, unknown
}

/// Only this projection goes to the capture serializer.
struct DriveCaptureMeasurement: Sendable, Equatable {
    let speed: Int?
    let speedFloat: Double?
    let freshness: DriveCaptureFreshness
    let referenceMph: Double?
}

struct DriveCaptureReference {
    private struct Point {
        let timestamp: Int64
        let odometer: Int
    }

    private var lastTimestamp: Int64?
    private var points: [Point] = []

    mutating func measure(_ reading: DriveCaptureReading) -> DriveCaptureMeasurement {
        let freshness: DriveCaptureFreshness
        var referenceMph: Double?
        if let timestamp = reading.timestamp {
            if let lastTimestamp, timestamp == lastTimestamp {
                freshness = .repeated
                points.removeAll()
            } else if let lastTimestamp, timestamp < lastTimestamp {
                freshness = .unknown
                points.removeAll()
            } else {
                freshness = lastTimestamp == nil ? .unknown : .fresh
                referenceMph = updateReference(timestamp: timestamp, odometer: reading.odometer)
            }
            lastTimestamp = timestamp
        } else {
            freshness = .unknown
            self = DriveCaptureReference()
        }
        return DriveCaptureMeasurement(
            speed: reading.speed,
            speedFloat: reading.speedFloat.flatMap { $0.isFinite ? $0 : nil },
            freshness: freshness, referenceMph: referenceMph
        )
    }

    private mutating func updateReference(timestamp: Int64, odometer: Int?) -> Double? {
        guard let odometer, odometer >= 0 else {
            points.removeAll()
            return nil
        }
        if let last = points.last, odometer < last.odometer { points.removeAll() }
        points.removeAll {
            let delta = timestamp.subtractingReportingOverflow($0.timestamp)
            return delta.overflow || delta.partialValue > 30
        }
        let start = points.first
        points.append(Point(timestamp: timestamp, odometer: odometer))
        guard let start, timestamp - start.timestamp >= 15 else { return nil }
        // Hundredths of a mile per second × 3,600 / 100.
        return 36 * Double(odometer - start.odometer) / Double(timestamp - start.timestamp)
    }
}

enum DriveCaptureOutcome: Sendable, Equatable {
    case success(DriveCaptureMeasurement)
    case uncertain(DriveCaptureReason)
    case failure(DriveCaptureReason)
    case notSent(DriveCaptureReason)
}

struct DriveCaptureRecord: Sendable {
    enum Event: Sendable {
        case start
        case sample(sampleID: Int, durationMs: Int, outcome: DriveCaptureOutcome)
        case probeStart(firmware: String)
        case probeSample(compressed: Bool, elapsedMs: Int, durationMs: Int, reading: DriveProbeReading)
        case probeSummary(compressed: Bool, elapsedMs: Int, arm: DriveProbeArm, reason: DriveCaptureReason)
        case pause(DriveCaptureReason)
        case resume
        case stop(reason: DriveCaptureReason, sampleCount: Int, driveAttempts: Int)
    }

    let runID: UUID
    let route: DriveCaptureRoute
    let event: Event
}

/// Run binding used only for comparisons in memory, including when the link is replaced.
struct DriveCaptureIdentity: Sendable, Equatable {
    let vehicle: String?
    let keyGeneration: Int
    let vehicleGeneration: Int

    init(vehicle: String?, keyGeneration: Int, vehicleGeneration: Int = 0) {
        self.vehicle = vehicle
        self.keyGeneration = keyGeneration
        self.vehicleGeneration = vehicleGeneration
    }
}

typealias DriveCaptureFetch = StateValue<DriveCaptureReading>

protocol DriveCaptureLink: Sendable {
    func readSleep() async -> SleepRead
    func ensureInfotainmentSession() async -> StateSessionOutcome
    func readDrive() async -> DriveCaptureFetch
    func probeDrive(compressed: Bool) async throws -> DriveProbeReading
}

struct DriveCaptureConnection: Sendable {
    let id: ObjectIdentifier
    let link: any DriveCaptureLink
    var protectionGeneration = 0
}

@MainActor
protocol DriveCaptureBackend {
    var identity: DriveCaptureIdentity { get }
    var connection: DriveCaptureConnection? { get }
    var foregroundAvailable: Bool { get }
    var protectionAvailable: Bool { get }
    func write(_ record: DriveCaptureRecord)
}

/// One app-owned, parked-to-parked run. View construction and layout changes do not start the task.
@MainActor
final class DriveCaptureModel: ObservableObject {
    enum Phase: Equatable {
        case idle, running, paused(DriveCaptureReason), finished(DriveCaptureReason)
    }

    private struct Run {
        let id = UUID()
        let identity: DriveCaptureIdentity
        let route: DriveCaptureRoute
        var probeLinkID: ObjectIdentifier? = nil
    }

    @Published var firmware = ""
    @Published private(set) var comparison: DriveProbeComparison?
    var canStartComparison: Bool {
        canStart && route != .unspecified && DriveProbeFirmware.isValid(firmware)
    }

    @Published var route = DriveCaptureRoute.unspecified
    @Published private(set) var phase = Phase.idle
    @Published private(set) var readiness: DriveCaptureReason? = .inactive
    @Published private(set) var draining = false
    @Published private(set) var sampleCount = 0
    @Published private(set) var driveAttempts = 0
    @Published private(set) var lastSampleAt: Date?

    var canStart: Bool { !isRunning && !draining && readiness == nil }
    var runningRoute: DriveCaptureRoute? { run?.route }
    var isRunning: Bool {
        switch phase {
        case .running, .paused: true
        case .idle, .finished: false
        }
    }

    private let backend: any DriveCaptureBackend
    private let gate: KeyOperationGate
    private let now: @Sendable () -> TimeInterval
    private let sleep: @Sendable (TimeInterval) async throws -> Void
    private let onSlotReleased: @MainActor () -> Void
    private var isForeground = false
    private var isUnlocked = true
    private var enrolledLink: ObjectIdentifier?
    private var protectionGeneration: Int?
    private var generation = 0
    private var run: Run?
    private var task: Task<Void, Never>?
    private var reference = DriveCaptureReference()

    init(
        backend: any DriveCaptureBackend, gate: KeyOperationGate,
        now: @escaping @Sendable () -> TimeInterval = ConnectionLoop<VehicleBox>.systemNow,
        sleep: @escaping @Sendable (TimeInterval) async throws -> Void = ConnectionLoop<VehicleBox>.systemSleep,
        onSlotReleased: @escaping @MainActor () -> Void = {}
    ) {
        self.backend = backend
        self.gate = gate
        self.now = now
        self.sleep = sleep
        self.onSlotReleased = onSlotReleased
    }

    func foregroundChanged(_ active: Bool) {
        isForeground = active
        refreshAvailability()
    }

    func protectionChanged(_ available: Bool) {
        isUnlocked = available
        refreshAvailability()
    }

    func enrollmentChanged(_ enrollment: Enrollment) {
        switch enrollment {
        case .enrolled: enrolledLink = backend.connection?.id
        case .checking: break // an automatic recheck does not invalidate a previously enrolled link
        case .unknown, .notEnrolled: enrolledLink = nil
        }
        refreshAvailability()
    }

    func linkChanged() {
        if backend.connection?.id != enrolledLink { enrolledLink = nil }
        refreshAvailability()
    }

    func start() {
        refreshAvailability()
        guard canStart else { return }
        let started = Run(identity: backend.identity, route: route)
        comparison = nil
        run = started
        phase = .running
        sampleCount = 0
        driveAttempts = 0
        lastSampleAt = nil
        reference = DriveCaptureReference()
        protectionGeneration = backend.connection?.protectionGeneration
        write(.start, run: started)
        task = Task { [weak self] in
            while !Task.isCancelled {
                guard let sleep = await self?.tick(started) else { break }
                do { try await sleep(10) } catch { break }
            }
            self?.task = nil
            self?.draining = false
        }
    }

    /// A single, foreground-only comparison on the currently enrolled connection.
    func startComparison() {
        refreshAvailability()
        guard canStartComparison, let connection = backend.connection else { return }
        let started = Run(identity: backend.identity, route: route, probeLinkID: connection.id)
        run = started
        comparison = DriveProbeComparison()
        phase = .running
        protectionGeneration = connection.protectionGeneration
        write(.probeStart(firmware: firmware), run: started)
        guard gate.beginCaptureOperation() else { finish(.busy); return }
        task = Task {
            defer {
                gate.endCaptureOperation()
                onSlotReleased()
                task = nil
                draining = false
            }
            await compare(started, connection: connection)
        }
    }

    private func compare(_ started: Run, connection: DriveCaptureConnection) async {
        let expectedGeneration = generation
        guard canContinue(started, connection, expectedGeneration) else { return }
        let status = await connection.link.readSleep()
        guard canContinue(started, connection, expectedGeneration) else { return }
        switch status {
        case .awake: break
        case .asleep: finish(.asleep); return
        case .unknown: finish(.sleepUnknown); return
        case .failed: finish(.sleepReadFailed); return
        }
        let session = await connection.link.ensureInfotainmentSession()
        guard canContinue(started, connection, expectedGeneration) else { return }
        guard case .ready = session else { finish(.sessionFailed); return }

        comparison?.startedAt = now()
        for index in 0..<60 {
            guard canContinue(started, connection, expectedGeneration) else { return }
            let compressed = !index.isMultiple(of: 2)
            let beganAt = now()
            comparison?[compressed].attempts += 1
            let reading: DriveProbeReading
            do {
                reading = try await connection.link.probeDrive(compressed: compressed)
            } catch {
                guard canContinue(started, connection, expectedGeneration) else { return }
                reading = DriveProbeReading(outcome: "error")
            }
            guard canContinue(started, connection, expectedGeneration), let comparison else { return }
            let endedAt = now()
            let elapsedMs = comparison.elapsedMs(at: endedAt)
            self.comparison?[compressed].record(reading, elapsedMs: elapsedMs)
            write(.probeSample(compressed: compressed, elapsedMs: elapsedMs,
                               durationMs: Int((max(0, endedAt - beganAt) * 1000).rounded()), reading: reading), run: started)
            if index < 59 {
                do { try await sleep(1) } catch { return }
            }
        }
        finish(.comparisonComplete)
    }

    func stop() { finish(.userEnded) }

    private func finish(_ reason: DriveCaptureReason) {
        guard let stopped = run else { return }
        run = nil
        phase = .finished(reason)
        draining = task != nil
        task?.cancel()
        if let comparison, stopped.probeLinkID != nil {
            let elapsedMs = comparison.elapsedMs(at: now())
            for compressed in [false, true] {
                write(.probeSummary(compressed: compressed, elapsedMs: elapsedMs, arm: comparison[compressed], reason: reason), run: stopped)
            }
        } else {
            write(.stop(reason: reason, sampleCount: sampleCount, driveAttempts: driveAttempts), run: stopped)
        }
    }

    private func refreshAvailability() {
        if let run, run.identity != backend.identity { finish(.identityChanged) }
        let connection = backend.connection
        if let expected = run?.probeLinkID, connection?.id != expected { finish(.disconnected) }
        if let connection {
            if let protectionGeneration, protectionGeneration != connection.protectionGeneration { pause(.locked) }
            protectionGeneration = connection.protectionGeneration
        }
        let reason: DriveCaptureReason?
        if !isForeground || !backend.foregroundAvailable { reason = .inactive }
        else if !isUnlocked || !backend.protectionAvailable { reason = .locked }
        else if let connection { reason = connection.id == enrolledLink ? nil : .notEnrolled }
        else { reason = .disconnected }
        if reason != readiness { readiness = reason }
        if let reason { pause(reason) }
    }

    private func pause(_ reason: DriveCaptureReason) {
        guard let run else { return }
        if run.probeLinkID != nil { finish(reason); return }
        if phase == .running {
            generation += 1
            reference = DriveCaptureReference()
            write(.pause(reason), run: run)
        }
        if phase != .paused(reason) { phase = .paused(reason) }
    }

    /// Returns the next delay only while this run may continue. The delay starts after the current slot completes.
    private func tick(_ started: Run) async -> (@Sendable (TimeInterval) async throws -> Void)? {
        refreshAvailability()
        guard run?.id == started.id else { return nil }
        if readiness == nil, let connection = backend.connection {
            if gate.beginCaptureOperation() {
                if case .paused = phase {
                    phase = .running
                    write(.resume, run: started)
                }
                await sample(started, connection: connection, generation: generation)
                gate.endCaptureOperation()
                onSlotReleased()
            } else {
                pause(.busy)
            }
        }
        return run?.id == started.id ? sleep : nil
    }

    private func sample(_ started: Run, connection: DriveCaptureConnection, generation: Int) async {
        guard canContinue(started, connection, generation) else { return }
        let beganAt = now()
        let status = await connection.link.readSleep()
        guard canContinue(started, connection, generation) else { return }
        switch status {
        case .awake: break
        case .asleep: record(.notSent(.asleep), beganAt, started); return
        case .unknown: record(.notSent(.sleepUnknown), beganAt, started); return
        case .failed: record(.notSent(.sleepReadFailed), beganAt, started); return
        }
        let session = await connection.link.ensureInfotainmentSession()
        guard canContinue(started, connection, generation) else { return }
        if case .failed = session {
            record(.notSent(.sessionFailed), beganAt, started)
            return
        }
        driveAttempts += 1
        let reply = await connection.link.readDrive()
        guard canContinue(started, connection, generation) else { return }
        switch reply {
        case .success(let reading): record(.success(reference.measure(reading)), beganAt, started)
        case .uncertain(let error): record(.uncertain(DriveCaptureReason(fault: error)), beganAt, started)
        case .failure(let error): record(.failure(DriveCaptureReason(fault: error)), beganAt, started)
        }
    }

    private func canContinue(_ started: Run, _ connection: DriveCaptureConnection, _ expectedGeneration: Int) -> Bool {
        refreshAvailability()
        guard !Task.isCancelled, run?.id == started.id, generation == expectedGeneration,
              readiness == nil, let current = backend.connection, current.id == connection.id else { return false }
        guard current.protectionGeneration == connection.protectionGeneration else {
            // Do not accept a pre-lock result even if unlock reached the engine before the UI received either event.
            pause(.locked)
            return false
        }
        return true
    }

    private func record(_ outcome: DriveCaptureOutcome, _ beganAt: TimeInterval, _ started: Run) {
        switch outcome {
        case .success: break
        case .uncertain, .failure, .notSent: reference = DriveCaptureReference()
        }
        sampleCount += 1
        lastSampleAt = Date()
        let durationMs = Int((max(0, now() - beganAt) * 1000).rounded())
        write(.sample(sampleID: sampleCount, durationMs: durationMs, outcome: outcome), run: started)
    }

    private func write(_ event: DriveCaptureRecord.Event, run: Run) {
        backend.write(DriveCaptureRecord(runID: run.id, route: run.route, event: event))
    }
}
