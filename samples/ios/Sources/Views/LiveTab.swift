import SwiftUI

/// 폰 Live 탭과 넓은 화면 오른쪽이 같은 연결·차량 정보를 표시한다.
struct LiveTab: View {
    @ObservedObject var monitor: MonitorModel
    @ObservedObject var diagnostics: StateDiagnosticsModel
    @ObservedObject var continuity: ScreenContinuity
    var showsQuickControls = false
    @State private var now = Date()

    var body: some View {
        let state = ClusterState(live: monitor.live, link: monitor.link, now: now)
        let drive = DriveSummary(reading: diagnostics.lastDrive, now: now)
        Form {
            Section {
                LabeledContent("연결", value: state.headline)
                    .accessibilityIdentifier("linkBanner")
            } footer: {
                if let freshness = state.freshness { Text(freshness) }
                if monitor.needsVinSetup { Text("연결 설정에서 VIN을 입력하세요.") }
            }
            Section {
                ForEach(HomeStatus.rows(state: state, drive: drive)) { row in
                    LabeledContent {
                        VStack(alignment: .trailing) {
                            Text(row.subtitle)
                            if let note = row.note {
                                Text(note).font(.footnote).foregroundStyle(.secondary)
                            }
                        }
                        .multilineTextAlignment(.trailing)
                    } label: {
                        Text(row.title)
                    }
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier(row.id == "speed" ? "clusterSpeed" : row.id)
                }
                Button("상태 상세 및 최근 이벤트") { continuity.showsDetail = true }
            }
            if showsQuickControls {
                QuickControlSection(
                    model: monitor.keyControl,
                    lockAction: QuickControls.lockAction(for: monitor.live.items[.lock]?.value, isStale: state.isStale)
                )
            }
        }
        .navigationTitle("차량 상태")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                Button("연결 설정") { continuity.showsSettings = true }
            }
        }
        .tickingNow($now)
    }
}

private struct QuickControlSection: View {
    @ObservedObject var model: KeyControlModel
    let lockAction: ControlButton?

    var body: some View {
        let control = model.steps.control
        Section {
            DisclosureGroup("빠른 제어") {
                Button(lockAction?.title ?? "잠금 전환") {
                    if let lockAction { model.press(lockAction) }
                }
                .disabled(!control.buttonEnabled || lockAction == nil)
                ForEach(QuickControls.actions) { button in
                    Button(button.title) { model.press(button) }
                        .disabled(!control.buttonEnabled)
                }
                if control.state == .blocked { Text(control.hint).font(.footnote) }
                if let last = model.results.first {
                    Text("\(last.title): \(last.text)").font(.footnote).foregroundStyle(last.tone.color)
                }
            }
        }
    }
}

/// 사용자가 연 설정·상세 시트를 배치와 선택한 탭에 관계없이 유지한다.
private struct LiveSheets: ViewModifier {
    @ObservedObject var monitor: MonitorModel
    @ObservedObject var continuity: ScreenContinuity

    func body(content: Content) -> some View {
        content
            .sheet(isPresented: $continuity.showsSettings) { ClusterSettingsSheet(monitor: monitor) }
            .sheet(isPresented: $continuity.showsDetail) { ClusterDetailSheet(monitor: monitor) }
    }
}

extension View {
    func liveSheets(monitor: MonitorModel, continuity: ScreenContinuity) -> some View {
        modifier(LiveSheets(monitor: monitor, continuity: continuity))
    }
}

/// Live의 연결 설정에서 VIN을 저장하거나 지우고 연결을 시작하거나 끊는다.
struct ClusterSettingsSheet: View {
    @ObservedObject var monitor: MonitorModel
    @State private var vinText = ""
    @State private var vinError = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section { LinkBanner(monitor: monitor).listRowInsets(EdgeInsets()).listRowBackground(Color.clear) }
                Section("차량") {
                    if let masked = monitor.maskedVin {
                        Text("저장된 VIN: \(masked)")
                    } else {
                        TextField("VIN (17자, 한 번만 입력하면 저장됩니다)", text: $vinText)
                            .textInputAutocapitalization(.characters)
                            .autocorrectionDisabled()
                        if vinError { Text("VIN 형식이 맞지 않습니다").font(.footnote).foregroundStyle(.red) }
                        Button("VIN 저장") { vinError = !monitor.saveVin(vinText) }
                    }
                    Button("연결") { _ = monitor.connect() }
                        .disabled(monitor.savedVin == nil)
                    Button("연결 끊기", role: .destructive) { Task { await monitor.disconnect() } }
                    Button("VIN 지우기", role: .destructive) { Task { await monitor.clearVin() } }
                        .disabled(monitor.savedVin == nil)
                    if monitor.isStopped {
                        Text("자동 재연결이 멈춰 있습니다. 연결 버튼을 누르면 다시 시작합니다.").font(.footnote)
                    }
                }
            }
            .navigationTitle("VIN과 연결")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("닫기") { dismiss() } }
        }
    }
}

/// 항목별 원본 값과 마지막 변경 시각, 최근 이벤트(SFR-014)를 시트로 보여 준다.
struct ClusterDetailSheet: View {
    @ObservedObject var monitor: MonitorModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ClusterDetailForm(monitor: monitor)
                .navigationTitle("차량 상태")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { Button("닫기") { dismiss() } }
        }
    }
}

/// 항목별 원본 값과 마지막 변경 시각, 최근 이벤트(SFR-014). 시트와 넓은 화면의 왼쪽 영역(SFR-024)이 같이 쓴다.
struct ClusterDetailForm: View {
    @ObservedObject var monitor: MonitorModel
    @State private var now = Date()

    var body: some View {
        Form {
            Section("차량 상태 (방송 또는 조회)") {
                if let last = monitor.live.lastStatusAt {
                    Text("마지막 수신 \(Formatting.clockText(last)) (\(Formatting.ago(since: last, now: now)))").font(.footnote)
                } else {
                    Text("아직 받은 상태가 없습니다").font(.footnote)
                }
                ForEach(LiveItemKey.allCases, id: \.self) { key in
                    LabeledContent(key.label) {
                        if let item = monitor.live.items[key] {
                            Text("\(item.value)  ·  \(item.changed ? "바뀜" : "처음 관측") \(Formatting.clockText(item.since))")
                                .font(.footnote)
                        } else {
                            Text(ClusterText.none)
                        }
                    }
                }
                Text("참고: 실내 버튼으로 트렁크를 열고 닫으면 방송이 오지 않을 수 있습니다. 트렁크는 Query 탭의 vehicleStatus() 로 확인하세요.")
                    .font(.footnote)
            }
            Section("최근 이벤트 (바뀐 것, 인증 요청, 알 수 없는 방송)") {
                if monitor.live.recent.isEmpty { Text("없음").font(.footnote) }
                ForEach(monitor.live.recent) { MonoSmall("\(Formatting.clockText($0.at))  \($0.text)") }
            }
        }
        .tickingNow($now)
    }
}
