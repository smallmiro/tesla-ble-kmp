import SwiftUI

/// 넓은 화면에서 왼쪽은 선택한 페이지, 오른쪽은 폰과 같은 차량 상태 목록이다(SFR-024).
struct TwoPaneView: View {
    @ObservedObject var monitor: MonitorModel
    let continuity: ScreenContinuity
    @Binding var nav: AppNavigation
    let width: CGFloat

    var body: some View {
        HStack(spacing: 0) {
            NavigationStack {
                if let section = nav.pane {
                    page(section)
                        .navigationTitle(section.title)
                        .navigationBarTitleDisplayMode(.inline)
                        .toolbar {
                            ToolbarItem(placement: .navigationBarLeading) {
                                Button("목록") { nav.pane = nil }
                            }
                        }
                } else {
                    HomeMenu(
                        monitor: monitor, control: monitor.control, keyControl: monitor.keyControl,
                        diagnostics: monitor.diagnostics, select: { nav.pane = $0 }
                    )
                }
            }
            .frame(width: DuoLayout.leftPaneWidth(total: width))
            Divider()
            NavigationStack {
                LiveTab(monitor: monitor, diagnostics: monitor.diagnostics, continuity: continuity, showsQuickControls: true)
            }
            .frame(minWidth: DuoLayout.rightPaneMinWidth, maxWidth: .infinity)
        }
    }

    @ViewBuilder
    private func page(_ section: PaneSection) -> some View {
        switch section {
        case .liveDetail: ClusterDetailForm(monitor: monitor)
        case .query: QueryTab(monitor: monitor)
        case .log: LogTab(monitor: monitor, continuity: continuity)
        case .control: ControlTab(monitor: monitor, model: monitor.control)
        case .keyControl: KeyControlTab(monitor: monitor, model: monitor.keyControl)
        }
    }
}

private struct HomeMenu: View {
    @ObservedObject var monitor: MonitorModel
    @ObservedObject var control: SampleModel
    @ObservedObject var keyControl: KeyControlModel
    @ObservedObject var diagnostics: StateDiagnosticsModel
    let select: (PaneSection) -> Void
    @State private var now = Date()

    var body: some View {
        let nickname = control.keyRows.first(where: \.isOwn).flatMap { control.nickname(for: $0) }
        let drive = DriveSummary(reading: diagnostics.lastDrive, now: now)
        List {
            Section {
                ForEach([PaneSection.liveDetail, .keyControl, .query, .log, .control], id: \.self) { section in
                    Button { select(section) } label: {
                        LabeledContent(section.title, value: summary(section))
                    }
                }
            } header: {
                if let vin = monitor.maskedVin { Text(vin) }
            } footer: {
                let info = Bundle.main.infoDictionary
                let version = info?["CFBundleShortVersionString"] as? String ?? "?"
                let build = info?["CFBundleVersion"] as? String ?? "?"
                ForEach(HomeFooter.lines(version: "\(version) (\(build))", drive: drive), id: \.self) { Text($0) }
            }
        }
        .navigationTitle(HomeHeader.title(ownKeyNickname: nickname))
        .navigationBarTitleDisplayMode(.inline)
        .tickingNow($now)
    }

    private func summary(_ section: PaneSection) -> String {
        switch section {
        case .liveDetail: return MenuSummary.liveDetail(lastEventAt: monitor.live.recent.first?.at)
        case .query: return MenuSummary.query(monitor.queries["vehicleStatus"], now: now)
        case .log: return MenuSummary.log(totalLines: monitor.logStats.totalLines)
        case .control: return MenuSummary.control(connected: monitor.isConnected)
        case .keyControl: return MenuSummary.keyControl(keyControl.steps)
        }
    }
}

private extension PaneSection {
    var title: String {
        switch self {
        case .liveDetail: return "Live 상세"
        case .query: return "Query"
        case .log: return "Log"
        case .control: return "Control"
        case .keyControl: return "키·제어"
        }
    }
}
