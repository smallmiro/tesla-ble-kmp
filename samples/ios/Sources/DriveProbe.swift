import Foundation

/// A manually transcribed Tesla software version, for example 2026.44.1. Empty means unknown.
enum DriveProbeFirmware {
    static func isValid(_ text: String) -> Bool {
        if text.isEmpty { return true }
        let parts = text.split(separator: ".", omittingEmptySubsequences: false)
        guard (2...5).contains(parts.count), parts[0].count == 4,
              parts.allSatisfy({ !$0.isEmpty && $0.utf8.allSatisfy { (48...57).contains($0) } }),
              parts.dropFirst().allSatisfy({ $0.count <= 3 }),
              let year = Int(parts[0]), (2012...2099).contains(year),
              let week = Int(parts[1]), (1...53).contains(week) else { return false }
        return true
    }
}

/// Only the bounded metadata published by the experimental SDK enters the comparison log.
struct DriveProbeReading: Sendable {
    let outcome: String
    let wrapper: String
    let replyFlags: Int?
    let payloadBytes: Int?
    let decodedBytes: Int?
    let unverifiedMtuFaults: Int

    init(outcome: String, wrapper: String = "unavailable", replyFlags: Int = -1, payloadBytes: Int = -1,
         decodedBytes: Int = -1, unverifiedMtuFaults: Int = 0) {
        let outcomes = ["drive", "ambiguous", "unknown-wrapper", "invalid-zlib", "size-limit", "unexpected-compression",
                        "authenticated-mtu-fault", "authenticated-fault", "timeout-before-send", "timeout-no-response", "timeout-observed",
                        "timeout-unverified-mtu", "unavailable", "error"]
        self.outcome = outcomes.contains(outcome) ? outcome : "error"
        self.wrapper = ["car-server-response", "vehicle-data", "both", "unknown"].contains(wrapper) ? wrapper : "unavailable"
        self.replyFlags = replyFlags >= 0 ? replyFlags : nil
        self.payloadBytes = payloadBytes >= 0 ? payloadBytes : nil
        self.decodedBytes = decodedBytes >= 0 ? decodedBytes : nil
        self.unverifiedMtuFaults = max(0, unverifiedMtuFaults)
    }
}

struct DriveProbeGaps: Sendable {
    let longestMs: Int?
    let leadingMs: Int?
    let trailingMs: Int?
    let noSuccessMs: Int?
}

/// All timestamps are milliseconds on the same monotonic clock, relative to the first probe call.
struct DriveProbeArm: Sendable {
    var attempts = 0
    private(set) var completed = 0
    private(set) var successes = 0
    private(set) var plainSuccesses = 0
    private(set) var compressedSuccesses = 0
    private(set) var timeouts = 0
    private(set) var timeoutsBeforeSend = 0
    private(set) var authenticatedMtuFaults = 0
    private(set) var unverifiedMtuFaults = 0
    private var firstSuccessMs: Int?
    private var lastSuccessMs: Int?
    private var longestMs: Int?

    mutating func record(_ reading: DriveProbeReading, elapsedMs: Int) {
        completed += 1
        unverifiedMtuFaults += reading.unverifiedMtuFaults
        if reading.outcome.hasPrefix("timeout-") { timeouts += 1 }
        if reading.outcome == "timeout-before-send" { timeoutsBeforeSend += 1 }
        if reading.outcome == "authenticated-mtu-fault" { authenticatedMtuFaults += 1 }
        guard reading.outcome == "drive" else { return }
        successes += 1
        if let flags = reading.replyFlags {
            if flags & 0x08 == 0 { plainSuccesses += 1 } else { compressedSuccesses += 1 }
        }
        if let previous = lastSuccessMs { longestMs = max(longestMs ?? 0, elapsedMs - previous) }
        if firstSuccessMs == nil { firstSuccessMs = elapsedMs }
        lastSuccessMs = elapsedMs
    }

    func gaps(elapsedMs: Int) -> DriveProbeGaps {
        DriveProbeGaps(longestMs: longestMs, leadingMs: firstSuccessMs,
                       trailingMs: lastSuccessMs.map { elapsedMs - $0 },
                       noSuccessMs: attempts > 0 && successes == 0 ? elapsedMs : nil)
    }
}

struct DriveProbeComparison: Sendable {
    var off = DriveProbeArm()
    var on = DriveProbeArm()
    var startedAt: TimeInterval?

    subscript(compressed: Bool) -> DriveProbeArm {
        get { compressed ? on : off }
        set {
            if compressed { on = newValue } else { off = newValue }
        }
    }

    func elapsedMs(at now: TimeInterval) -> Int {
        startedAt.map { Int((max(0, now - $0) * 1000).rounded()) } ?? 0
    }
}
