package dev.mirolab.teslable

import dev.mirolab.teslable.application.infotainment.ProbeInflation

/** Scalar evidence from one experimental authenticated DRIVE query. */
public class DriveProbeReport internal constructor(
    /** Finite outcome code documented in the reading-state manual. A unique DRIVE interpretation is `drive`. */
    public val outcome: String,
    /** DRIVE interpretation: car-server-response, vehicle-data, both, unknown or unavailable. */
    public val wrapper: String = "unavailable",
    /** Authenticated reply flags, or -1 without a verified reply. */
    public val replyFlags: Int = -1,
    /** Authenticated payload size before optional inflation, or -1 if unavailable. */
    public val payloadBytes: Int = -1,
    /** Plain or completely inflated byte count, or -1 if unavailable. */
    public val decodedBytes: Int = -1,
    /** Correlated GCM-failed replies reporting fault 25 during the open probe. */
    public val unverifiedMtuFaults: Int = 0,
)

/** A single complete RFC 1950 stream within the caller's output limit. */
@OptIn(InternalTeslableApi::class)
internal expect fun inflateProbe(
    input: ByteArray,
    limit: Int,
): ProbeInflation
