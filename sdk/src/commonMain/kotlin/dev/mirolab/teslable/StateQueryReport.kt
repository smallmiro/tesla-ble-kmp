package dev.mirolab.teslable

import com.tesla.generated.carserver.vehicle.VehicleData
import dev.mirolab.teslable.application.infotainment.StatePayloadFailure
import dev.mirolab.teslable.model.VehicleError
import dev.mirolab.teslable.model.VehicleResult
import kotlin.time.Duration

/** Options for a single [StateQueries.read], including all of its attempts. */
public class StateQueryOptions private constructor(
    /** Total query time limit. A null value uses the vehicle's configured command timeout. */
    public val timeout: Duration?,
    internal val driveCompressionOverride: Boolean?,
) {
    private constructor(timeout: Duration?) : this(timeout, null)

    /**
     * Returns a copy that requests or disables compression on this DRIVE read and its retries.
     * Other categories ignore this setting. The connection's preference is unaffected.
     */
    public fun withDriveCompression(enabled: Boolean): StateQueryOptions = StateQueryOptions(timeout, enabled)

    /** Factory also available to Swift callers. */
    public companion object {
        /** Uses [Vehicle.getState] timeout semantics and the current connection's DRIVE preference. */
        public fun create(timeout: Duration? = null): StateQueryOptions = StateQueryOptions(timeout)
    }
}

/** Reason a query could not use or decode a response under the DRIVE compression policy. */
public enum class StateQueryCompressionFailure {
    /** Explicitly requested on an external [Vehicle] implementation. The call ended before sending. */
    UNSUPPORTED_VEHICLE,

    /** A reply carried a compression flag when the read did not request compression. */
    UNEXPECTED_COMPRESSION,

    /** The payload did not contain exactly one complete, checksummed zlib stream. */
    INVALID_ZLIB,

    /** The input or expanded payload exceeded the SDK limit. */
    SIZE_LIMIT,

    /** The verified payload could not be interpreted as the expected DRIVE response. */
    INVALID_RESPONSE,
}

@OptIn(InternalTeslableApi::class)
internal fun StatePayloadFailure.toPublic(): StateQueryCompressionFailure =
    when (this) {
        StatePayloadFailure.UNEXPECTED_COMPRESSION -> StateQueryCompressionFailure.UNEXPECTED_COMPRESSION
        StatePayloadFailure.INVALID_ZLIB -> StateQueryCompressionFailure.INVALID_ZLIB
        StatePayloadFailure.SIZE_LIMIT -> StateQueryCompressionFailure.SIZE_LIMIT
        StatePayloadFailure.INVALID_RESPONSE -> StateQueryCompressionFailure.INVALID_RESPONSE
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
    /** Present for a compression policy or payload failure. */
    public val compressionFailure: StateQueryCompressionFailure?,
) {
    internal constructor(result: VehicleResult<VehicleData>, observation: StateQueryTimeoutObservation) : this(result, observation, null)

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
