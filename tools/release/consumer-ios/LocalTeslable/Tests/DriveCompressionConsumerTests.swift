import Teslable
import XCTest

final class DriveCompressionConsumerTests: XCTestCase {
    func testDriveCompressionOverridePreservesThePollTimeout() {
        let timeout = Timeouts.shared.seconds(seconds: 1.8)
        let defaults = StateQueryOptions.companion.create(timeout: timeout)
        let enabled = defaults.withDriveCompression(enabled: true)
        let disabled = enabled.withDriveCompression(enabled: false)
        XCTAssertEqual(Timeouts.shared.millisecondsOf(timeout: enabled.timeout), 1_800)
        XCTAssertEqual(Timeouts.shared.millisecondsOf(timeout: disabled.timeout), 1_800)
    }

    // Both entry points compile against the published SwiftPM product. A telemetry read needs an open session.
    private func readDrive(vehicle: Vehicle, enabled: Bool) async throws {
        let detection: DriveCompressionDetection = try await StateQueries.shared.detectDriveCompression(vehicle: vehicle, timeout: nil)
        switch detection {
        case .enabled, .disabled, .inconclusive, .noSession, .unavailable, .superseded: break
        }
        guard StateQueries.shared.setDriveCompression(vehicle: vehicle, enabled: enabled) else { return }
        _ = try await vehicle.getState(category: .drive, timeout: nil)
        let options = StateQueryOptions.companion.create(timeout: nil).withDriveCompression(enabled: enabled)
        let report = try await StateQueries.shared.read(vehicle: vehicle, category: .drive, options: options)
        let _: StateQueryCompressionFailure? = report.compressionFailure
        _ = report.result
    }
}
