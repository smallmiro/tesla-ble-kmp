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
    public val observedResponse: Boolean,
    /** Count of correlated, unverified size faults with a proven tag mismatch. */
    public val unverifiedMtuFaultCount: Int,
)

internal enum class StatePayloadFailure(
    val code: String,
) {
    UNEXPECTED_COMPRESSION("unexpected-compression"),
    INVALID_ZLIB("invalid-zlib"),
    SIZE_LIMIT("size-limit"),
}
