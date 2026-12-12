import Foundation

/// 파일 첫 줄 `session` 에 들어가는 앱·기기 정보.
struct SessionInfo: Sendable, Equatable {
    let platform: String
    let app: String
    let os: String
    let phone: String
}

/// `Vehicle.events` 의 `VehicleStatus` 를 화면과 로그가 쓰는 문자열로 옮긴 값. 값은 Kotlin enum 이름(`LOCKED`, `PARK` …)이다.
struct StatusSnapshot: Sendable, Equatable {
    var lock = "LOCKED"
    var gear = "PARK"
    var presence = "NOT_PRESENT"
    var sleep = "AWAKE"
    var frontDriverDoor = "CLOSED"
    var frontPassengerDoor = "CLOSED"
    var rearDriverDoor = "CLOSED"
    var rearPassengerDoor = "CLOSED"
    var frunk = "CLOSED"
    var trunk = "CLOSED"
    var chargePort = "CLOSED"
}

/// `VehicleEvent` 를 Kotlin 타입 없이 다루기 위한 값. 매핑은 `MonitorEvent.init(_:)`(Kotlin 쪽) 한 곳에서만 한다.
struct MonitorEvent: Sendable, Equatable {
    enum Kind: Sendable, Equatable {
        case status(StatusSnapshot)
        case authenticationRequest(level: String, reasons: [String])
        case unrecognized
    }

    let kind: Kind
    /// 받은 프레임 전체(VIN 가리기 전).
    let raw: [UInt8]
    let unknownFields: [String]
}

/// 연결 루프 `start()` 를 부른 이유(로그 `app` 줄 `start` 의 `reason`).
enum StartReason: String, Sendable {
    /// 앱 시작 때 저장된 VIN 으로 하는 자동 연결.
    case launch
    /// 연결 버튼(Live·Control·키·제어 탭).
    case connectButton = "connect-button"
    /// 폰 잠금 해제(`protectedDataDidBecomeAvailable`)로 쉬던 재연결을 깨움.
    case protectedData = "protected-data"
    /// 키 삭제 후 다시 만들기가 끝나서 다시 연결.
    case keyReplaced = "key-replaced"
}

/// `connect` 가 스스로 스캔했을 때 링크를 연 광고에 대한 기록(`Vehicle.scanObservation`, 12-lib-getting-started.md §Connect scan observation).
/// `rssi` 는 플랫폼이 값을 주지 않으면 `nil`. 라이브러리 타입을 로그 코드에서 떼어 두려고 숫자만 옮긴다.
struct ScanHit: Sendable, Equatable {
    let hitAfterMs: Int
    let rssi: Int?
    let openAttempt: Int
}

/// 로그 한 줄(JSON Lines). 줄 형식의 정본은 `samples/documents/md/04-monitor-app.md` §Log format 이고 Android 앱과 같은 이름·순서를 쓴다.
/// 만들 때 VIN 모양 텍스트와 원본 바이트의 VIN 은 이미 가려진다(`VinMask`).
struct LogLine: Sendable {
    private enum Value: Sendable {
        case string(String)
        case strings([String])
        case bool(Bool)
        case int(Int)
        case number(Double)
    }

    let kind: String
    /// `unrecognized: true` 인 event 줄인지(Log 탭의 카운터용).
    let unrecognized: Bool
    private let fields: [(String, Value)]

    static let memoMax = 80

    private init(kind: String, fields: [(String, Value)], unrecognized: Bool = false) {
        self.kind = kind
        self.fields = fields
        self.unrecognized = unrecognized
    }

    private static func make(_ ts: String, _ kind: String, _ rest: [(String, Value?)], unrecognized: Bool = false) -> LogLine {
        var fields: [(String, Value)] = [("ts", .string(ts)), ("kind", .string(kind))]
        for (name, value) in rest { if let value { fields.append((name, value)) } }
        return LogLine(kind: kind, fields: fields, unrecognized: unrecognized)
    }

    /// 한 줄 JSON(줄바꿈 없음). 필드 순서는 만든 순서 그대로다.
    func toJSON() -> String {
        var out = "{"
        for (i, field) in fields.enumerated() {
            if i > 0 { out += "," }
            out += Self.quote(field.0) + ":"
            switch field.1 {
            case .string(let s): out += Self.quote(s)
            case .strings(let list): out += "[" + list.map(Self.quote).joined(separator: ",") + "]"
            case .bool(let b): out += b ? "true" : "false"
            case .int(let n): out += String(n)
            case .number(let n): out += String(n)
            }
        }
        return out + "}"
    }

    // MARK: - 줄 종류

    /// 파일의 첫 줄.
    static func session(ts: String, info: SessionInfo) -> LogLine {
        make(ts, "session", [("platform", .string(info.platform)), ("app", .string(info.app)), ("os", .string(info.os)), ("phone", .string(info.phone))])
    }

    /// 브로드캐스트 이벤트 한 줄. `raw` 는 VIN 을 가린 뒤의 소문자 16진수다.
    static func event(ts: String, _ event: MonitorEvent) -> LogLine {
        let (type, summary) = describe(event)
        var unrecognized = !event.unknownFields.isEmpty
        if case .unrecognized = event.kind { unrecognized = true }
        return make(ts, "event", [
            ("type", .string(type)),
            ("summary", .string(VinMask.maskText(summary))),
            ("unknownFields", .strings(event.unknownFields)),
            ("unrecognized", .bool(unrecognized)),
            ("raw", .string(hex(VinMask.maskBytes(event.raw)))),
        ], unrecognized: unrecognized)
    }

    /// 라이브러리 `observe` 줄. 라이브러리가 이미 VIN 을 가렸지만 한 번 더 가린다.
    static func observe(ts: String, text: String) -> LogLine {
        make(ts, "observe", [("line", .string(VinMask.maskText(text)))])
    }

    /// `ts` 는 결과가 나온 시각이고, `startedAt` 은 요청을 보낸 시각(같은 형식)이다. 둘의 차이가 걸린 시간이다. 없으면 뺀다.
    static func query(ts: String, call: String, result: String, summary: String, startedAt: String? = nil) -> LogLine {
        make(ts, "query", [
            ("call", .string(call)),
            ("result", .string(result)),
            ("summary", .string(VinMask.maskText(summary))),
            ("startedAt", startedAt.map { .string($0) }),
        ])
    }

    /// `getState` 진단 한 번(SFR-023). `kind` 는 `query` 이고 `call` 은 `getState(DRIVE)` 꼴이다.
    /// 인자는 `StateLogEntry`(범주, 결과, 소요 시간, 오류 종류, 성공이면 차가 보낸 필드의 이름)뿐이다:
    /// 값, 좌표, 위치 이름, 곡 제목은 이 줄로 올 길이 없다(`14-lib-reading-state.md` A8.3, FR-112).
    static func stateQuery(ts: String, entry: StateLogEntry, startedAt: String? = nil) -> LogLine {
        query(ts: ts, call: "getState(\(entry.category.logName))", result: entry.outcome, summary: entry.summary, startedAt: startedAt)
    }

    /// Opt-in Solo Drive (SFR-026). Only this typed projection can put speed values in the monitor file.
    static func driveCapture(ts: String, record: DriveCaptureRecord) -> LogLine {
        let event: String
        var kind = "driveCapture"
        var fields: [(String, Value?)] = []
        switch record.event {
        case .start:
            event = "start"
        case .sample(let sampleID, let durationMs, let outcome):
            event = "sample"
            fields = [("sampleId", .int(sampleID)), ("durationMs", .int(durationMs))]
            switch outcome {
            case .success(let measurement):
                fields += [
                    ("result", .string("Success")),
                    ("speed", measurement.speed.map(Value.int)),
                    ("speedFloat", finiteNumber(measurement.speedFloat)),
                    ("freshness", .string(measurement.freshness.rawValue)),
                    ("referenceMph", finiteNumber(measurement.referenceMph)),
                ]
            case .uncertain(let reason): fields += resultFields("Uncertain", reason)
            case .failure(let reason): fields += resultFields("Failure", reason)
            case .notSent(let reason): fields += resultFields("NotSent", reason)
            }
        case .probeStart(let firmware):
            kind = "driveProbe"
            event = "start"
            if !firmware.isEmpty, DriveProbeFirmware.isValid(firmware) { fields.append(("firmware", .string(firmware))) }
        case .probeSample(let compressed, let elapsedMs, let durationMs, let reading):
            kind = "driveProbe"
            event = "sample"
            fields = [("requestFlags", .int(compressed ? 18 : 2)), ("elapsedMs", .int(elapsedMs)),
                      ("durationMs", .int(durationMs)), ("outcome", .string(reading.outcome)),
                      ("wrapper", .string(reading.wrapper)), ("replyFlags", reading.replyFlags.map(Value.int)),
                      ("payloadBytes", reading.payloadBytes.map(Value.int)), ("decodedBytes", reading.decodedBytes.map(Value.int)),
                      ("unverifiedMtuFaults", .int(reading.unverifiedMtuFaults))]
        case .probeSummary(let compressed, let elapsedMs, let arm, let reason):
            kind = "driveProbe"
            event = "summary"
            let gaps = arm.gaps(elapsedMs: elapsedMs)
            fields = [("reason", .string(reason.rawValue)), ("requestFlags", .int(compressed ? 18 : 2)),
                      ("elapsedMs", .int(elapsedMs)), ("attempts", .int(arm.attempts)), ("completed", .int(arm.completed)),
                      ("successes", .int(arm.successes)), ("plainSuccesses", .int(arm.plainSuccesses)),
                      ("compressedSuccesses", .int(arm.compressedSuccesses)), ("timeouts", .int(arm.timeouts)),
                      ("timeoutsBeforeSend", .int(arm.timeoutsBeforeSend)),
                      ("authenticatedMtuFaults", .int(arm.authenticatedMtuFaults)), ("unverifiedMtuFaults", .int(arm.unverifiedMtuFaults)),
                      ("longestGapMs", gaps.longestMs.map(Value.int)), ("leadingGapMs", gaps.leadingMs.map(Value.int)),
                      ("trailingGapMs", gaps.trailingMs.map(Value.int)), ("noSuccessWindowMs", gaps.noSuccessMs.map(Value.int))]
        case .pause(let reason):
            event = "pause"
            fields = [("reason", .string(reason.rawValue))]
        case .resume:
            event = "resume"
        case .stop(let reason, let sampleCount, let driveAttempts):
            event = "stop"
            fields = [
                ("reason", .string(reason.rawValue)),
                ("sampleCount", .int(sampleCount)),
                ("driveAttempts", .int(driveAttempts)),
            ]
        }
        return make(ts, kind, [
            ("event", .string(event)), ("runId", .string(record.runID.uuidString)), ("route", .string(record.route.rawValue)),
        ] + fields)
    }

    private static func finiteNumber(_ value: Double?) -> Value? {
        guard let value, value.isFinite else { return nil }
        return .number(value)
    }

    private static func resultFields(_ result: String, _ reason: DriveCaptureReason) -> [(String, Value?)] {
        [("result", .string(result)), ("reason", .string(reason.rawValue))]
    }

    /// 앱 상태 줄(`kind: app`). `event` 로 가른다: `scenePhase`(`phase`: active, inactive, background),
    /// `protectedData`(`state`: available, unavailable), `start`(연결 루프 `start()` 가 불린 이유와 그 결과).
    static func scenePhase(ts: String, phase: String) -> LogLine {
        make(ts, "app", [("event", .string("scenePhase")), ("phase", .string(phase))])
    }

    static func protectedData(ts: String, available: Bool) -> LogLine {
        make(ts, "app", [("event", .string("protectedData")), ("state", .string(available ? "available" : "unavailable"))])
    }

    static func start(ts: String, reason: StartReason, effect: StartEffect) -> LogLine {
        make(ts, "app", [("event", .string("start")), ("reason", .string(reason.rawValue)), ("effect", .string(effect.rawValue))])
    }

    /// `state`: connecting, connected, disconnected, backoff, stopped. `reason`·`attempt`·`delayMs` 는 해당 없으면 뺀다.
    /// `scan`(connected 줄에만): `scanHitMs`(connect 시작부터 광고를 받기까지), `rssi`(값이 없으면 뺌), `openAttempt`. 기억하던 target 으로 연결했으면 셋 다 뺀다.
    static func link(ts: String, state: String, reason: String? = nil, attempt: Int? = nil, delayMs: Int? = nil, scan: ScanHit? = nil) -> LogLine {
        make(ts, "link", [
            ("state", .string(state)),
            ("reason", reason.map { .string(VinMask.maskText($0)) }),
            ("attempt", attempt.map { .int($0) }),
            ("delayMs", delayMs.map { .int($0) }),
            ("scanHitMs", scan.map { .int($0.hitAfterMs) }),
            ("rssi", scan?.rssi.map { .int($0) }),
            ("openAttempt", scan.map { .int($0.openAttempt) }),
        ])
    }

    /// 메모. 앞뒤 공백을 뗀 뒤 VIN 을 가리고 80자로 자른다(가린 뒤에 잘라야 잘린 VIN 조각이 남지 않는다). 비어 있으면 `nil`.
    static func mark(ts: String, memo: String) -> LogLine? {
        let text = String(VinMask.maskText(memo.trimmingCharacters(in: .whitespacesAndNewlines)).prefix(memoMax))
        return text.isEmpty ? nil : make(ts, "mark", [("memo", .string(text))])
    }

    // MARK: - 요약

    /// 이벤트의 `Status` 요약(`vehicleStatus()` 조회 요약과 같은 모양). 앞의 세 항목 순서는 04-monitor-app.md 예시와 같다.
    static func statusSummary(_ s: StatusSnapshot) -> String {
        "lock=\(s.lock) gear=\(s.gear) presence=\(s.presence) sleep=\(s.sleep) "
            + "doors=\(s.frontDriverDoor)/\(s.frontPassengerDoor)/\(s.rearDriverDoor)/\(s.rearPassengerDoor) "
            + "frunk=\(s.frunk) trunk=\(s.trunk) chargePort=\(s.chargePort)"
    }

    /// Kotlin `List.toString()` 모양(`[a, b]`). Android 로그와 같은 글자를 쓴다.
    static func listText(_ items: [String]) -> String { "[" + items.joined(separator: ", ") + "]" }

    private static func describe(_ event: MonitorEvent) -> (String, String) {
        switch event.kind {
        case .status(let s): return ("Status", statusSummary(s))
        case .authenticationRequest(let level, let reasons): return ("AuthenticationRequest", "level=\(level) reasons=\(listText(reasons))")
        case .unrecognized: return ("Unrecognized", "unknownFields=\(listText(event.unknownFields))")
        }
    }

    private static func hex(_ bytes: [UInt8]) -> String {
        let digits = Array("0123456789abcdef")
        var out = ""
        out.reserveCapacity(bytes.count * 2)
        for b in bytes {
            out.append(digits[Int(b >> 4)])
            out.append(digits[Int(b & 0x0f)])
        }
        return out
    }

    /// JSON 문자열 리터럴. 따옴표, 역슬래시, 줄바꿈, 제어 문자를 이스케이프한다(한 줄을 유지하려면 필수).
    private static func quote(_ text: String) -> String {
        var out = "\""
        for scalar in text.unicodeScalars {
            switch scalar {
            case "\"": out += "\\\""
            case "\\": out += "\\\\"
            case "\n": out += "\\n"
            case "\r": out += "\\r"
            case "\t": out += "\\t"
            default:
                if scalar.value < 0x20 { out += String(format: "\\u%04x", scalar.value) } else { out.unicodeScalars.append(scalar) }
            }
        }
        return out + "\""
    }
}
