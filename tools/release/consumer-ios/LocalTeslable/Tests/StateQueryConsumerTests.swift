import Teslable
import XCTest

final class StateQueryConsumerTests: XCTestCase {
    func testQueryOptionsPreserveBoxedTimeouts() {
        let defaults = StateQueryOptions.companion.create(timeout: nil)
        let timed = StateQueryOptions.companion.create(timeout: Timeouts.shared.seconds(seconds: 8))
        XCTAssertEqual(Timeouts.shared.millisecondsOf(timeout: defaults.timeout), -1)
        XCTAssertEqual(Timeouts.shared.millisecondsOf(timeout: timed.timeout), 8_000)
    }

    // Compile Roadmo's public off/on call against the exact resolved package in the beta check.
    private func probeDrive(vehicle: Vehicle, requestCompression: Bool) async throws -> (String, String, Int32, Int32, Int32, Int32) {
        let report = try await StateQueries.shared.probeDrive(vehicle: vehicle, requestCompression: requestCompression, timeout: nil)
        return (report.outcome, report.wrapper, report.replyFlags, report.payloadBytes, report.decodedBytes, report.unverifiedMtuFaults)
    }

    // Compile the complete Swift call against the release framework. A live read requires a vehicle.
    private func unverifiedSizeFaultCount(vehicle: Vehicle, options: StateQueryOptions) async throws -> Int32? {
        let report = try await StateQueries.shared.read(vehicle: vehicle, category: .drive, options: options)
        guard let observation = report.timeoutObservation else { return nil }
        switch onEnum(of: observation) {
        case .noResponseObserved, .otherResponseObserved, .unavailable:
            return nil
        case .unverifiedFault(let hint):
            XCTAssertEqual(hint.reportedFault, .responseMtuExceeded)
            return hint.count
        }
    }
}
