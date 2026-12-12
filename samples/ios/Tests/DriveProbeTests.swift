import XCTest
@testable import TeslableSample

final class DriveProbeTests: XCTestCase {
    func testGapsSeparateCompletedIntervalsFromCensoredRunEdges() {
        var arm = DriveProbeArm()
        XCTAssertNil(arm.gaps(elapsedMs: 2000).noSuccessMs)
        arm.attempts += 1
        let empty = arm.gaps(elapsedMs: 2000)
        XCTAssertEqual(empty.noSuccessMs, 2000)
        XCTAssertNil(empty.longestMs)
        XCTAssertNil(empty.leadingMs)
        XCTAssertNil(empty.trailingMs)
        arm.record(.init(outcome: "drive", wrapper: "vehicle-data", replyFlags: 8), elapsedMs: 100)
        let single = arm.gaps(elapsedMs: 2000)
        XCTAssertEqual(single.leadingMs, 100)
        XCTAssertEqual(single.trailingMs, 1900)
        XCTAssertNil(single.longestMs)
        XCTAssertNil(single.noSuccessMs)

        arm.record(.init(outcome: "timeout-unverified-mtu", unverifiedMtuFaults: 3), elapsedMs: 500)
        arm.record(.init(outcome: "drive", wrapper: "car-server-response", replyFlags: 0), elapsedMs: 700)
        arm.record(.init(outcome: "drive", wrapper: "vehicle-data", replyFlags: 8), elapsedMs: 1000)
        let multiple = arm.gaps(elapsedMs: 2000)
        XCTAssertEqual(multiple.longestMs, 600)
        XCTAssertEqual(multiple.trailingMs, 1000)
        XCTAssertEqual(arm.successes, 3)
        XCTAssertEqual(arm.compressedSuccesses, 2)
        XCTAssertEqual(arm.plainSuccesses, 1)
        XCTAssertEqual(arm.timeouts, 1)
        XCTAssertEqual(arm.unverifiedMtuFaults, 3)
    }

    func testFirmwareOnlyAcceptsANumericVehicleSoftwareVersion() {
        XCTAssertTrue(DriveProbeFirmware.isValid(""))
        XCTAssertTrue(DriveProbeFirmware.isValid("2026.44.1"))
        for value in ["2026", "2026..1", "2026.99.1", "2026.44.abc", String(repeating: "0", count: 17), "2026.44.1\n", "더미"] {
            XCTAssertFalse(DriveProbeFirmware.isValid(value), value)
        }
    }
}
