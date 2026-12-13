import SwiftUI
import XCTest
@testable import TeslableSample

@MainActor
final class ScreenContinuityTests: XCTestCase {
    func testFirstLaunchWithoutVinShowsHomeUntilUserOpensSettings() throws {
        let monitor = MonitorModel()
        monitor.vinKnown = true
        monitor.savedVin = nil
        let continuity = ScreenContinuity()
        let appeared = expectation(description: "Live appears")
        let home = NavigationStack {
            LiveTab(monitor: monitor, diagnostics: monitor.diagnostics, continuity: continuity)
                .onAppear { appeared.fulfill() }
        }
        .liveSheets(monitor: monitor, continuity: continuity)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: home)
        window.isHidden = false
        defer { window.isHidden = true }
        wait(for: [appeared], timeout: 5)
        XCTAssertFalse(continuity.showsSettings)
        XCTAssertFalse(continuity.showsDetail)

        continuity.showsSettings = true
        monitor.vinKnown = true
        XCTAssertTrue(continuity.showsSettings)
        continuity.showsSettings = false
        monitor.vinKnown = true
        XCTAssertFalse(continuity.showsSettings)
    }

    func testHintAppearsOnlyAfterLookupConfirmsThereIsNoSavedVin() {
        let monitor = MonitorModel()
        XCTAssertFalse(monitor.needsVinSetup)
        monitor.vinKnown = true
        XCTAssertTrue(monitor.needsVinSetup)
        monitor.savedVin = "SAVED"
        XCTAssertFalse(monitor.needsVinSetup)
        monitor.savedVin = nil
        XCTAssertTrue(monitor.needsVinSetup)
    }
}
