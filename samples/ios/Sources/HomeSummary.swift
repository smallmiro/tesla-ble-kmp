import Foundation

/// 마지막 수동 Drive 조회(SFR-023)에서 속도와 주행거리를 읽은 요약. 자동으로 조회하지 않으므로 값마다 "몇 초 전 조회"를 붙인다.
/// 속도는 원시 숫자이고 단위는 확인되지 않았다(`14-lib-reading-state.md` A8.5): km/h 로 바꾸지 않는다.
struct DriveSummary: Equatable {
    let speedText: String
    /// 속도 값이 있을 때만 "단위 미확인".
    let unitNote: String?
    /// 조회한 지 얼마나 됐는지("12초 전 조회"). 조회한 적이 없으면 `nil`.
    let ageText: String?
    /// `odometer_in_hundredths_of_a_mile` 의 원시 값. 없으면 `nil`.
    let odometerText: String?

    init(reading: StateReading?, now: Date) {
        guard let reading, reading.category == .drive, reading.outcome == .success else {
            speedText = ClusterText.none
            unitNote = nil
            ageText = nil
            odometerText = nil
            return
        }
        func field(_ name: String) -> String? {
            reading.fields.first { $0.label == name && $0.value != StateDiagnostics.absent }?.value
        }
        let raw = field("speed") ?? field("speed_float")
        let suffix = " (\(StateDiagnostics.unitUnknown))"
        if let raw {
            speedText = raw.hasSuffix(suffix) ? String(raw.dropLast(suffix.count)) : raw
            unitNote = StateDiagnostics.unitUnknown
        } else {
            speedText = ClusterText.none
            unitNote = nil
        }
        ageText = Formatting.ago(since: reading.at, now: now) + " 조회"
        odometerText = field("odometer_in_hundredths_of_a_mile")
    }
}

/// 넓은 화면 목록의 차량 이름.
enum HomeHeader {
    /// 이 폰 키의 별명이 있으면 그것, 없으면 "Tesla". VIN은 쓰지 않는다.
    static func title(ownKeyNickname: String?) -> String {
        let trimmed = ownKeyNickname?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return trimmed.isEmpty ? "Tesla" : trimmed
    }
}

/// 왼쪽 메뉴 줄의 한 줄 요약. 이미 있는 상태에서만 만든다.
enum MenuSummary {
    static func query(_ result: QueryResult?, now: Date) -> String {
        guard let result else { return "아직 조회하지 않았습니다" }
        return "\(result.outcome) · \(Formatting.clockText(result.at)) (\(Formatting.ago(since: result.at, now: now)))"
    }

    static func log(totalLines: Int) -> String {
        totalLines == 0 ? "아직 쓴 줄 없음" : "쓴 줄 \(totalLines)"
    }

    static func control(connected: Bool) -> String { connected ? "연결됨" : "연결 안 됨" }

    /// 끝나지 않은 첫 단계의 안내 문구. 네 단계가 모두 되면 "등록됨".
    static func keyControl(_ steps: KeyControlSteps) -> String {
        if steps.key.state != .done { return steps.key.hint }
        if steps.connect.state != .done { return steps.connect.hint }
        if steps.enroll.state != .done { return steps.enroll.hint }
        return "등록됨 · 제어할 수 있습니다"
    }

    static func liveDetail(lastEventAt: Date?) -> String {
        lastEventAt.map { "마지막 이벤트 \(Formatting.clockText($0))" } ?? "이벤트 없음"
    }
}

/// 두 화면이 공유하는 상태 줄. 속도의 출처와 조회 시각은 방송 상태의 수신 시각과 따로 표시한다.
struct HomeStatusRow: Equatable, Identifiable {
    let id: String
    let title: String
    let subtitle: String
    var note: String?
}

enum HomeStatus {
    static func rows(state: ClusterState, drive: DriveSummary) -> [HomeStatusRow] {
        let speed = drive.unitNote.map { "\(drive.speedText) (\($0))" } ?? drive.speedText
        return [
            HomeStatusRow(id: "gear", title: "기어", subtitle: state.gear?.letter ?? ClusterText.none),
            HomeStatusRow(id: "speed", title: "속도 (Drive 조회)", subtitle: speed, note: drive.ageText),
            HomeStatusRow(id: "lock", title: "잠금", subtitle: state.lockText),
            HomeStatusRow(id: "closures", title: "문·트렁크·충전구", subtitle: state.closureSummary),
            HomeStatusRow(id: "sleep", title: "수면", subtitle: state.sleepText),
            HomeStatusRow(id: "presence", title: "재실", subtitle: state.presenceText),
        ]
    }
}

/// 왼쪽 바닥 줄: 앱 빌드, 그리고 수동 Drive 조회가 가져온 주행거리가 있을 때만 그 값.
enum HomeFooter {
    static func lines(version: String, drive: DriveSummary) -> [String] {
        var lines = [version]
        if let odometer = drive.odometerText {
            // 단위는 필드 이름이 말하는 것(1/100마일)을 그대로 적고 바꾸지 않는다.
            lines.append("주행거리 \(odometer) (1/100마일)" + (drive.ageText.map { " · \($0)" } ?? ""))
        }
        return lines
    }
}
