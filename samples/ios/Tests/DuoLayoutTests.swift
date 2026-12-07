import XCTest
@testable import TeslableSample

/// SFR-024: 넓은 화면(접는 폰의 안쪽 화면 등)에서 두 영역으로 나누는 규칙과, 폰 탭 ↔ 왼쪽 영역 항목의 대응.
/// 반접힘에서는 힌지 방향과 남은 영역도 확인한다.
final class DuoLayoutTests: XCTestCase {
    // MARK: 모드

    func testCompactWidthIsAlwaysPhone() {
        XCTAssertEqual(DuoLayout.mode(isRegularWidth: false, width: 390), .phone)
        XCTAssertEqual(DuoLayout.mode(isRegularWidth: false, width: 1_200), .phone)
    }

    func testRegularWidthThatFitsBothPanesIsTwoPane() {
        XCTAssertEqual(DuoLayout.mode(isRegularWidth: true, width: DuoLayout.twoPaneMinWidth), .twoPane)
        XCTAssertEqual(DuoLayout.mode(isRegularWidth: true, width: 1_024), .twoPane)
    }

    func testRegularWidthThatIsTooNarrowStaysPhone() {
        XCTAssertEqual(DuoLayout.mode(isRegularWidth: true, width: DuoLayout.twoPaneMinWidth - 1), .phone)
    }

    func testHostDeclaresPortraitAndBothLandscapeOrientations() throws {
        let file = Bundle.main.bundleURL.appendingPathComponent("Info.plist")
        let declarations = try XCTUnwrap(
            PropertyListSerialization.propertyList(from: Data(contentsOf: file), options: [], format: nil) as? [String: Any]
        )
        let required: Set<String> = [
            "UIInterfaceOrientationPortrait", "UIInterfaceOrientationLandscapeLeft", "UIInterfaceOrientationLandscapeRight"
        ]
        for key in ["UISupportedInterfaceOrientations", "UISupportedInterfaceOrientations~ipad"] {
            let declared = declarations[key] as? [String] ?? []
            XCTAssertTrue(required.isSubset(of: declared), "\(key) is missing a Duo orientation")
        }
    }

    func testTwoPaneMinimumLeavesRoomForBothPanes() {
        XCTAssertGreaterThanOrEqual(DuoLayout.twoPaneMinWidth, DuoLayout.leftPaneMinWidth + DuoLayout.rightPaneMinWidth)
    }

    func testFoldedAndFullyOpenedDisplaysUseTheAvailableWidth() {
        let outer = CGRect(x: 0, y: 0, width: 466, height: 678)
        let innerPortrait = CGRect(x: 0, y: 0, width: 669, height: 951)
        let innerLandscape = CGRect(x: 0, y: 0, width: 951, height: 669)

        XCTAssertEqual(DuoLayout.placement(isRegularWidth: false, in: outer).mode, .phone)
        for bounds in [innerPortrait, innerLandscape] {
            let layout = DuoLayout.placement(isRegularWidth: true, in: bounds)
            XCTAssertEqual(layout.mode, .twoPane)
            XCTAssertEqual(layout.frame, bounds)
        }
    }

    func testHalfOpenPortraitKeepsThePhoneLayoutOnOneSideOfTheHinge() {
        let bounds = CGRect(x: 0, y: 0, width: 669, height: 951)
        let hinge = CGRect(x: 329, y: 0, width: 11, height: 951)

        let layout = DuoLayout.placement(isRegularWidth: true, in: bounds, halfOpen: true, division: hinge)

        XCTAssertEqual(layout.mode, .phone)
        XCTAssertEqual(layout.frame, CGRect(x: 0, y: 0, width: 329, height: 951))
        XCTAssertTrue(layout.frame.intersection(hinge).isEmpty)
    }

    func testHalfOpenLandscapeKeepsThePhoneLayoutClearOfTheHorizontalHinge() {
        let bounds = CGRect(x: 0, y: 0, width: 951, height: 669)
        let hinge = CGRect(x: 0, y: 311, width: 951, height: 14)

        let layout = DuoLayout.placement(isRegularWidth: true, in: bounds, halfOpen: true, division: hinge)

        XCTAssertEqual(layout.mode, .phone)
        XCTAssertEqual(layout.frame, CGRect(x: 0, y: 325, width: 951, height: 344))
        XCTAssertTrue(layout.frame.intersection(hinge).isEmpty)
    }

    func testHalfOpenWithoutDivisionGeometryUsesAScrollableSinglePane() {
        let bounds = CGRect(x: 0, y: 0, width: 669, height: 951)
        let layout = DuoLayout.placement(isRegularWidth: true, in: bounds, halfOpen: true)

        XCTAssertEqual(layout.mode, .phone)
        XCTAssertEqual(layout.frame, bounds)
    }

    func testShallowHalfOpenLandscapeKeepsTheScrollablePhoneLayout() {
        let bounds = CGRect(x: 0, y: 0, width: 951, height: 340)
        let hinge = CGRect(x: 0, y: 166, width: 951, height: 8)

        let layout = DuoLayout.placement(isRegularWidth: true, in: bounds, halfOpen: true, division: hinge)

        XCTAssertEqual(layout.mode, .phone)
        XCTAssertEqual(layout.frame, CGRect(x: 0, y: 0, width: 951, height: 166))
    }

    func testQueryRemainsSelectedAcrossDuoPosturesAndRotation() {
        var nav = AppNavigation()
        nav.tab = .query
        let portrait = CGRect(x: 0, y: 0, width: 669, height: 951)
        let landscape = CGRect(x: 0, y: 0, width: 951, height: 669)
        let layouts = [
            DuoLayout.placement(isRegularWidth: false, in: CGRect(x: 0, y: 0, width: 466, height: 678)),
            DuoLayout.placement(isRegularWidth: true, in: portrait),
            DuoLayout.placement(isRegularWidth: true, in: portrait, halfOpen: true),
            DuoLayout.placement(isRegularWidth: true, in: landscape)
        ]

        XCTAssertEqual(layouts.map(\.mode), [.phone, .twoPane, .phone, .twoPane])
        for layout in layouts {
            if layout.mode == .phone {
                let selectedTab = nav.tab
                nav.tab = selectedTab // SwiftUI 탭이 현재 선택을 다시 써도 같은 Query가 열린다.
            }
            XCTAssertEqual(nav.tab, .query)
            XCTAssertEqual(nav.pane, .query)
        }
    }

    // MARK: 왼쪽 너비

    func testLeftPaneIsFortyPercentWithinLimits() {
        XCTAssertEqual(DuoLayout.leftPaneWidth(total: 1_000), 400)
        XCTAssertEqual(DuoLayout.leftPaneWidth(total: DuoLayout.twoPaneMinWidth), DuoLayout.leftPaneMinWidth)
        XCTAssertEqual(DuoLayout.leftPaneWidth(total: 3_000), DuoLayout.leftPaneMaxWidth)
    }

    func testRightPaneKeepsItsMinimumAtTheSmallestTwoPaneWidth() {
        let total = DuoLayout.twoPaneMinWidth
        XCTAssertGreaterThanOrEqual(total - DuoLayout.leftPaneWidth(total: total), DuoLayout.rightPaneMinWidth)
    }

    // MARK: 선택 유지

    func testStartsOnLiveWithMenuOpen() {
        let nav = AppNavigation()
        XCTAssertEqual(nav.tab, .live)
        XCTAssertNil(nav.pane)
    }

    func testPhoneTabChoiceIsTheLeftPaneSectionAfterUnfolding() {
        var nav = AppNavigation()
        nav.tab = .keyControl
        XCTAssertEqual(nav.pane, .keyControl)
        nav.tab = .log
        XCTAssertEqual(nav.pane, .log)
    }

    func testLeftPaneSectionIsThePhoneTabAfterFolding() {
        var nav = AppNavigation()
        nav.pane = .query
        XCTAssertEqual(nav.tab, .query)
        nav.pane = .control
        XCTAssertEqual(nav.tab, .control)
    }

    func testLiveDetailFoldsToTheLiveTabButIsRemembered() {
        var nav = AppNavigation()
        nav.pane = .liveDetail
        XCTAssertEqual(nav.tab, .live)
        XCTAssertEqual(nav.pane, .liveDetail) // 폰 TabView 가 같은 값을 다시 써도 지워지지 않는다
        nav.tab = .live
        XCTAssertEqual(nav.pane, .liveDetail)
    }

    func testChoosingLiveFromAnotherTabShowsTheMenu() {
        var nav = AppNavigation()
        nav.pane = .log
        nav.tab = .live
        XCTAssertNil(nav.pane)
    }

    func testEveryTabRoundTrips() {
        for tab in AppTab.allCases {
            var nav = AppNavigation()
            nav.tab = tab
            XCTAssertEqual(nav.tab, tab)
        }
    }
}
