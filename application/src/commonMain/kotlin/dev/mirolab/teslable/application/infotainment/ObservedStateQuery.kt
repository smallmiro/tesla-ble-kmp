package dev.mirolab.teslable.application.infotainment

import com.tesla.generated.carserver.vehicle.VehicleData
import dev.mirolab.teslable.InternalTeslableApi
import dev.mirolab.teslable.model.VehicleResult

/** Module bridge for the SDK state-query report. Only timeouts carry observations. */
@InternalTeslableApi
public class ObservedStateQuery internal constructor(
    /** The ordinary getState outcome. */
    public val result: VehicleResult<VehicleData>,
    /** Whether a response was correlated to an open attempt of this timed-out call. */
    public val observedResponse: Boolean = false,
    /** Count of correlated, unverified size faults with a proven tag mismatch. */
    public val unverifiedMtuFaultCount: Int = 0,
    /** Finite payload decoding failure, when a state query rejected a reply. */
    public val decodingFailure: StatePayloadFailure? = null,
)

/** Payload errors exported to the SDK's query diagnostics. */
@InternalTeslableApi
public enum class StatePayloadFailure(
    internal val code: String,
) {
    /** Reply requested decompression on a call which did not enable it. */
    UNEXPECTED_COMPRESSION("unexpected-compression"),

    /** Invalid, incomplete or trailing RFC 1950 stream. */
    INVALID_ZLIB("invalid-zlib"),

    /** Compressed input or inflated output exceeded a resource bound. */
    SIZE_LIMIT("size-limit"),

    /** A verified reply could not be interpreted as the expected CarServer.Response. */
    INVALID_RESPONSE("invalid-response"),
}
