@file:OptIn(InternalTeslableApi::class)

package dev.mirolab.teslable.application.infotainment

import com.tesla.generated.carserver.server.OperationStatus_E
import com.tesla.generated.carserver.server.Response
import com.tesla.generated.carserver.vehicle.DriveState
import com.tesla.generated.carserver.vehicle.VehicleData
import com.tesla.generated.universalmessage.Destination
import com.tesla.generated.universalmessage.Domain
import com.tesla.generated.universalmessage.Flags
import com.tesla.generated.universalmessage.MessageFault_E
import com.tesla.generated.universalmessage.RoutableMessage
import dev.mirolab.teslable.InternalTeslableApi
import dev.mirolab.teslable.application.dispatcher.Dispatcher
import dev.mirolab.teslable.application.dispatcher.QueryObservation
import dev.mirolab.teslable.application.dispatcher.valueOr
import dev.mirolab.teslable.application.dispatcher.withAttemptTimeout
import dev.mirolab.teslable.application.vehicle.SendWithRetry
import dev.mirolab.teslable.model.StateCategory
import dev.mirolab.teslable.model.VehicleError
import dev.mirolab.teslable.model.VehicleResult
import dev.mirolab.teslable.model.toResult
import dev.mirolab.teslable.port.AuthMethod
import dev.mirolab.teslable.protocol.ResponseClassifier
import dev.mirolab.teslable.protocol.decodeOrNull
import dev.mirolab.teslable.protocol.unknownVarint
import dev.mirolab.teslable.transport.Framer
import okio.ByteString
import kotlin.time.Duration

/** Internal module bridge carrying only scalars for the SDK measurement report. */
@InternalTeslableApi
public class DriveProbeEvidence internal constructor(
    /** Finite terminal outcome code. */
    public val outcome: String,
    /** Detected DRIVE wrapper or a bounded absence/ambiguity code. */
    public val wrapper: String = "unavailable",
    /** Verified reply flags, or -1 if unavailable. */
    public val replyFlags: Int = -1,
    /** Verified payload size before inflation, or -1. */
    public val payloadBytes: Int = -1,
    /** Completed output size, or -1. */
    public val decodedBytes: Int = -1,
    /** Number of correlated GCM-failed responses reporting fault 25. */
    public val unverifiedMtuFaults: Int = 0,
)

internal suspend fun runDriveProbe(
    dispatcher: Dispatcher,
    lifetime: Duration,
    requestCompression: Boolean,
    timeout: Duration,
    inflate: (ByteArray, Int) -> ProbeInflation,
): DriveProbeEvidence {
    val observation = QueryObservation(driveProbe = true)
    val support = if (requestCompression) 1 shl Flags.FLAG_SUPPORTS_COMPRESSION_ZLIB.value else 0
    val request =
        RoutableMessage(
            to_destination = Destination(domain = Domain.DOMAIN_INFOTAINMENT),
            protobuf_message_as_bytes = StateCategory.DRIVE.toAction().encodeByteString(),
            flags = SendWithRetry.DEFAULT_FLAGS or support,
        )
    val result =
        withAttemptTimeout(timeout) { afterSend ->
            val pending =
                dispatcher
                    .send(request, AuthMethod.GCM, lifetime, observation) { afterSend(true) }
                    .valueOr { return@withAttemptTimeout it.toResult() }
            // A successful send has completed its write even if the transport omitted its callback.
            afterSend(true)
            val reply = pending.use { it.receive() }
            VehicleResult.Success(inspectDriveReply(reply, requestCompression, inflate, observation.snapshot.unverifiedMtuFaults))
        }
    return result.valueOr { error ->
        val observed = observation.snapshot
        val outcome =
            when {
                error !is VehicleError.Timeout -> "error"
                !error.afterSend -> "timeout-before-send"
                observed.unverifiedMtuFaults > 0 -> "timeout-unverified-mtu"
                observed.observed -> "timeout-observed"
                else -> "timeout-no-response"
            }
        return DriveProbeEvidence(outcome, unverifiedMtuFaults = observed.unverifiedMtuFaults)
    }
}

/** Only the probe's GCM- and replay-verified receive channel calls this function. */
internal fun inspectDriveReply(
    reply: RoutableMessage,
    requestCompression: Boolean,
    inflate: (ByteArray, Int) -> ProbeInflation,
    unverifiedMtuFaults: Int = 0,
): DriveProbeEvidence {
    val flags = reply.flags
    val payload = reply.protobuf_message_as_bytes ?: ByteString.EMPTY
    val size = payload.size

    fun stopped(outcome: String) =
        DriveProbeEvidence(outcome, replyFlags = flags, payloadBytes = size, unverifiedMtuFaults = unverifiedMtuFaults)
    probeFault(reply)?.let { return stopped(it) }
    if (size > Framer.MAX_MESSAGE_SIZE) return stopped("size-limit")
    val compressed = (flags and (1 shl Flags.FLAG_COMPRESSED_ZLIB.value)) != 0
    if (compressed && !requestCompression) return stopped("unexpected-compression")
    val input = payload.toByteArray()
    val bytes =
        if (compressed) {
            when (val inflated = inflate(input, MAX_PROBE_OUTPUT)) {
                ProbeInflation.Invalid -> return stopped("invalid-zlib")
                ProbeInflation.TooLarge -> return stopped("size-limit")
                is ProbeInflation.Complete -> inflated.bytes
            }
        } else {
            input
        }
    return classifyDrive(bytes, flags, size, unverifiedMtuFaults)
}

private fun probeFault(reply: RoutableMessage): String? {
    val error = ResponseClassifier.protocolError(reply) ?: return null
    // Outer operation_status is outside the response AAD.
    val fault = reply.signedMessageStatus?.signed_message_fault
    return when {
        fault == MessageFault_E.MESSAGEFAULT_ERROR_RESPONSE_MTU_EXCEEDED -> "authenticated-mtu-fault"
        fault != null && fault != MessageFault_E.MESSAGEFAULT_ERROR_NONE -> "authenticated-fault"
        error is VehicleError.UnknownFault -> "authenticated-fault"
        else -> "error"
    }
}

private fun classifyDrive(
    bytes: ByteArray,
    flags: Int,
    size: Int,
    unverifiedMtuFaults: Int,
): DriveProbeEvidence {
    fun report(
        outcome: String,
        wrapper: String,
    ) = DriveProbeEvidence(outcome, wrapper, flags, size, bytes.size, unverifiedMtuFaults)
    val response = Response.ADAPTER.decodeOrNull(bytes)
    if (response?.actionStatus?.result == OperationStatus_E.OPERATIONSTATUS_ERROR) return report("authenticated-fault", "unavailable")
    if (response?.actionStatus?.unknownFields?.unknownVarint(1) != null) return report("unknown-wrapper", "unknown")
    val wrapped = response?.vehicleData?.drive_state.hasDriveSignal()
    val direct =
        VehicleData.ADAPTER
            .decodeOrNull(bytes)
            ?.drive_state
            .hasDriveSignal()
    return when {
        wrapped && direct -> report("ambiguous", "both")
        wrapped -> report("drive", "car-server-response")
        direct -> report("drive", "vehicle-data")
        else -> report("unknown-wrapper", "unknown")
    }
}

// Both candidate schemas accept unknown fields. Require a populated, DRIVE-specific telemetry field.
private fun DriveState?.hasDriveSignal(): Boolean =
    this != null && (speed != null || speed_float != null || power != null || odometer_in_hundredths_of_a_mile != null)

/** Probe allocation cap, independent of BLE frame limits and firmware-specific observed sizes. */
internal const val MAX_PROBE_OUTPUT = 16 * 1024

/** Result of the platform's bounded, single-stream RFC 1950 decoder for experimental measurements. */
@InternalTeslableApi
public sealed interface ProbeInflation {
    /** Invalid or incomplete compressed input. */
    public data object Invalid : ProbeInflation

    /** The complete output would exceed the supplied capacity. */
    public data object TooLarge : ProbeInflation

    /** A fully verified stream. */
    public class Complete(
        /** Complete output within the supplied capacity. */
        public val bytes: ByteArray,
    ) : ProbeInflation
}
