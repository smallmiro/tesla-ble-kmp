import Teslable
import XCTest

final class StateQueryConsumerTests: XCTestCase {
    func testQueryOptionsPreserveBoxedTimeouts() {
        let defaults = StateQueryOptions.companion.create(timeout: nil)
        let timed = StateQueryOptions.companion.create(timeout: Timeouts.shared.seconds(seconds: 8))
        XCTAssertEqual(Timeouts.shared.millisecondsOf(timeout: defaults.timeout), -1)
        XCTAssertEqual(Timeouts.shared.millisecondsOf(timeout: timed.timeout), 8_000)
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
