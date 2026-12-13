import SwiftUI
import UIKit

/// 앱의 뼈대. 좁은 화면(폰, 접은 폰의 바깥 화면)은 다섯 탭(SFR-010, SFR-018): Live, Query, Log, Control, 키·제어.
/// regular 이고 너비가 충분한 화면은 두 영역이다. 반접힘에서는 힌지 한쪽에 탭 화면을 놓는다(SFR-024).
/// 화면이 보이는 동안(scene 이 active)만 화면을 켜 둔다(SFR-013).
struct ContentView: View {
    @ObservedObject var monitor: MonitorModel
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.layoutDirection) private var layoutDirection
    /// 폰 TabView 의 선택과 두 영역의 왼쪽 항목이 같은 값을 쓴다. 접거나 펼쳐도 보던 곳이 이어진다(SFR-024).
    @State private var nav = AppNavigation()
    /// 열린 시트와 입력 중인 글. 배치가 바뀌어 화면이 다시 만들어져도 이어지게 여기서 하나 든다.
    @State private var continuity = ScreenContinuity()
    /// 안전 영역을 뺀 쓸 수 있는 크기. 처음 그리기 전에는 크기 클래스로 정한다.
    @State private var size: CGSize?
    @State private var hinge = HingeState()

    var body: some View {
        let bounds = CGRect(origin: .zero, size: size ?? CGSize(width: CGFloat.greatestFiniteMagnitude, height: 0))
        let placement = DuoLayout.placement(
            isRegularWidth: sizeClass == .regular, in: bounds, halfOpen: hinge.halfOpen, division: hinge.division
        )
        let mode = placement.mode
        // 두 배치가 같은 TabView 를 쓴다. 탭 막대는 시스템이 그린다(접는 폰에서는 안전 영역 오른쪽 도크 아래 세로 막대).
        TabView(selection: Binding(get: { nav.tab }, set: { nav.tab = $0 })) {
            ForEach(AppTab.allCases, id: \.self) { tab in
                content(of: tab, mode: mode, width: placement.frame.width)
                    .tabItem { Label(tab.title, systemImage: tab.symbol) }
                    .tag(tab)
            }
        }
        .padding(insets(for: placement.frame, in: bounds))
        .background {
            // 패딩 바깥에서 재야 반접힘의 한쪽 너비가 전체 너비로 다시 들어오지 않는다.
            GeometryReader { proxy in
                Color.clear
                    .onAppear { size = proxy.size }
                    .onChange(of: proxy.size) { size = $0 }
#if compiler(>=6.4)
                if #available(iOS 27.1, *) {
                    HingeReader { hinge = $0 }
                        .frame(width: proxy.size.width, height: proxy.size.height)
                }
#endif
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
        // 공통 탭에 시트와 확인 창을 두어 접기·펼치기 전의 탭과 대기 중인 결정을 함께 유지한다.
        .liveSheets(monitor: monitor, continuity: continuity)
        .commandConfirmation(monitor.keyControl)
        .onAppear {
            monitor.start()
            monitor.scenePhaseChanged(Self.name(of: scenePhase)) // 처음 화면 상태도 남긴다
            keepScreenOn(scenePhase == .active)
            if mode == .twoPane { monitor.keyControl.tabAppeared() }
        }
        .onChange(of: scenePhase) {
            monitor.scenePhaseChanged(Self.name(of: $0))
            keepScreenOn($0 == .active)
        }
        // 키·제어 탭이 나타날 때와 같이, 두 영역이 되면 다른 곳에서 등록이 바뀌었을 수 있어 등록 상태를 다시 확인한다.
        .onChange(of: mode) { if $0 == .twoPane { monitor.keyControl.tabAppeared() } }
    }

    private func insets(for frame: CGRect, in bounds: CGRect) -> EdgeInsets {
        let left = frame.minX - bounds.minX
        let right = bounds.maxX - frame.maxX
        return EdgeInsets(
            top: frame.minY - bounds.minY,
            leading: layoutDirection == .leftToRight ? left : right,
            bottom: bounds.maxY - frame.maxY,
            trailing: layoutDirection == .leftToRight ? right : left
        )
    }

    /// 폰 배치는 탭마다 자기 화면. 두 영역은 고른 탭 하나만 두 영역 전체를 그리고 나머지는 비워 둔다(탭 막대만 쓴다).
    @ViewBuilder
    private func content(of tab: AppTab, mode: DuoLayout.Mode, width: CGFloat) -> some View {
        switch mode {
        case .phone: phonePage(tab)
        case .twoPane:
            if nav.tab == tab {
                TwoPaneView(monitor: monitor, continuity: continuity, nav: $nav, width: width)
            } else {
                Color.clear
            }
        }
    }

    @ViewBuilder
    private func phonePage(_ tab: AppTab) -> some View {
        switch tab {
        case .live: NavigationStack { LiveTab(monitor: monitor, diagnostics: monitor.diagnostics, continuity: continuity) }
        case .query: NavigationStack { QueryTab(monitor: monitor).navigationTitle("Query") }
        case .log: NavigationStack { LogTab(monitor: monitor, continuity: continuity).navigationTitle("Log") }
        case .control: NavigationStack { ControlTab(monitor: monitor, model: monitor.control).navigationTitle("Control") }
        case .keyControl: NavigationStack { KeyControlTab(monitor: monitor, model: monitor.keyControl).navigationTitle("키·제어") }
        }
    }

    /// 로그 `app` 줄(`scenePhase`)에 쓰는 이름.
    private static func name(of phase: ScenePhase) -> String {
        switch phase {
        case .active: return "active"
        case .inactive: return "inactive"
        case .background: return "background"
        @unknown default: return "unknown"
        }
    }

    /// SFR-013: 앱이 보일 때만 화면이 꺼지지 않게 한다. 백그라운드와 비활성에서는 시스템 기본으로 돌아간다.
    private func keepScreenOn(_ on: Bool) {
        UIApplication.shared.isIdleTimerDisabled = on
    }
}

private extension AppTab {
    var title: String {
        switch self {
        case .live: return "Live"
        case .query: return "Query"
        case .log: return "Log"
        case .control: return "Control"
        case .keyControl: return "키·제어"
        }
    }

    var symbol: String {
        switch self {
        case .live: return "dot.radiowaves.left.and.right"
        case .query: return "arrow.triangle.2.circlepath"
        case .log: return "doc.text"
        case .control: return "slider.horizontal.3"
        case .keyControl: return "key.fill"
        }
    }
}

private struct HingeState: Equatable {
    var halfOpen = false
    var division: CGRect?
}

#if compiler(>=6.4)
/// 각도나 화면 모델을 추측하지 않고 UIKit의 반접힘 상태와, 이 뷰 기준 힌지 금지 영역을 읽는다.
@available(iOS 27.1, *)
private struct HingeReader: UIViewRepresentable {
    let onChange: (HingeState) -> Void

    func makeUIView(context: Context) -> Probe { Probe(onChange: onChange) }

    func updateUIView(_ view: Probe, context: Context) {
        view.onChange = onChange
    }

    final class Probe: UIView {
        var onChange: (HingeState) -> Void
        private var halfOpen = false
        private var last = HingeState()

        init(onChange: @escaping (HingeState) -> Void) {
            self.onChange = onChange
            super.init(frame: .zero)
            addInteraction(UIHingeInteraction { [weak self] _, update in
                guard let self else { return }
                halfOpen = update.hinge?.status == .partiallyOpen
                publish()
                setNeedsLayout()
            })
        }

        required init?(coder: NSCoder) { nil }

        override func layoutSubviews() {
            super.layoutSubviews()
            publish() // 회전하면 같은 힌지도 다른 방향과 좌표에 놓인다.
        }

        private func publish() {
            let division = halfOpen ? reservedRegions(kind: .division).first {
                $0.isActive && !bounds.intersection($0.frame).isNull
            }?.frame : nil
            let state = HingeState(halfOpen: halfOpen, division: division)
            guard state != last else { return }
            last = state
            Task { @MainActor [weak self] in
                guard let self, last == state else { return }
                onChange(state)
            }
        }
    }
}
#endif
