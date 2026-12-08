package dev.mirolab.teslable

import com.tesla.generated.carserver.vehicle.VehicleData
import dev.mirolab.teslable.model.VehicleError
import dev.mirolab.teslable.model.VehicleResult
import kotlin.time.Duration

/** Options for a single [StateQueries.read], including all of its attempts. */
public class StateQueryOptions private constructor(
    /** Total query time limit. A null value uses the vehicle's configured command timeout. */
    public val timeout: Duration?,
) {
    /** Factory also available to Swift callers. */
    public companion object {
        /** Creates options with the same timeout semantics as [Vehicle.getState]. */
        public fun create(timeout: Duration? = null): StateQueryOptions = StateQueryOptions(timeout)
    }
}

/** Allowlisted fault reported by a reply whose authentication tag failed verification. */
public enum class StateQueryReportedFault {
    /** The reply reported protocol fault 25, concerning the size of the vehicle response. */
    RESPONSE_MTU_EXCEEDED,
}

/** Bounded evidence from replies correlated to the open attempts of a timed-out state query. */
public sealed interface StateQueryTimeoutObservation {
    /** No reply was correlated to an open attempt of this call. */
    public data object NoResponseObserved : StateQueryTimeoutObservation

    /** At least one reply was correlated, including a reply that led to a retry before timeout. */
    public data object OtherResponseObserved : StateQueryTimeoutObservation

    /** A correlated reply reported an allowlisted fault and the crypto provider identified a tag mismatch. */
    public class UnverifiedFault internal constructor(
        /** The unauthenticated claim from the reply. Its value does not establish the cause of the timeout. */
        public val reportedFault: StateQueryReportedFault,
        /** Number of qualifying replies, including duplicates, saturated at [Int.MAX_VALUE]. */
        public val count: Int,
    ) : StateQueryTimeoutObservation

    /** The vehicle implementation has no per-query observations. */
    public data object Unavailable : StateQueryTimeoutObservation
}

/** Result of one state query and its optional timeout diagnostic. */
public class StateQueryReport internal constructor(
    /** The ordinary [Vehicle.getState] result. Successful data may contain private route information. */
    public val result: VehicleResult<VehicleData>,
    observation: StateQueryTimeoutObservation,
) {
    /** Present only when [result] carries [VehicleError.Timeout], before or after sending. */
    public val timeoutObservation: StateQueryTimeoutObservation? =
        observation.takeIf {
            when (result) {
                is VehicleResult.Success -> false
                is VehicleResult.Failure -> result.error is VehicleError.Timeout
                is VehicleResult.Uncertain -> result.error is VehicleError.Timeout
            }
        }
}
