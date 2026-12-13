@file:OptIn(InternalTeslableApi::class)

package dev.mirolab.teslable.application.infotainment

import com.tesla.generated.carserver.vehicle.VehicleData
import com.tesla.generated.universalmessage.Flags
import com.tesla.generated.universalmessage.RoutableMessage
import dev.mirolab.teslable.InternalTeslableApi
import dev.mirolab.teslable.application.dispatcher.valueOr
import dev.mirolab.teslable.application.vehicle.SendWithRetry
import dev.mirolab.teslable.model.VehicleError
import dev.mirolab.teslable.model.VehicleResult
import dev.mirolab.teslable.model.toResult
import dev.mirolab.teslable.protocol.unknownVarint
import dev.mirolab.teslable.transport.Framer
import okio.ByteString

// The BLE frame and the inflated application payload have separate resource bounds.
private const val MAX_INFLATED_STATE_BYTES = 16 * 1024

internal fun stateQueryFlags(requestCompression: Boolean): Int =
    SendWithRetry.DEFAULT_FLAGS or (if (requestCompression) 1 shl Flags.FLAG_SUPPORTS_COMPRESSION_ZLIB.value else 0)

/** Both callers requesting compression use a receive channel restricted to GCM/replay-verified replies. */
internal inline fun RoutableMessage.statePayload(
    noinline inflate: ((ByteArray, Int) -> ProbeInflation)?,
    reject: (StatePayloadFailure) -> Nothing,
): ByteArray {
    val payload = protobuf_message_as_bytes ?: ByteString.EMPTY
    if (payload.size > Framer.MAX_MESSAGE_SIZE) reject(StatePayloadFailure.SIZE_LIMIT)
    if (flags and (1 shl Flags.FLAG_COMPRESSED_ZLIB.value) == 0) return payload.toByteArray()
    val decoder = inflate ?: reject(StatePayloadFailure.UNEXPECTED_COMPRESSION)
    val bytes =
        when (val decoded = decoder(payload.toByteArray(), MAX_INFLATED_STATE_BYTES)) {
            ProbeInflation.Invalid -> reject(StatePayloadFailure.INVALID_ZLIB)
            ProbeInflation.TooLarge -> reject(StatePayloadFailure.SIZE_LIMIT)
            is ProbeInflation.Complete -> decoded.bytes
        }
    if (bytes.size > MAX_INFLATED_STATE_BYTES) reject(StatePayloadFailure.SIZE_LIMIT)
    return bytes
}

internal fun decodeStateReply(
    reply: RoutableMessage,
    inflate: ((ByteArray, Int) -> ProbeInflation)?,
): ObservedStateQuery {
    val bytes = reply.statePayload(inflate) { return it.badResponse() }
    val response =
        InfotainmentResponses.interpret(bytes).valueOr { error ->
            val failure = StatePayloadFailure.INVALID_RESPONSE.takeIf { inflate != null && error is VehicleError.BadResponse }
            return ObservedStateQuery(error.toResult(), decodingFailure = failure)
        }
    val data = response.vehicleData
    if (inflate != null && (data == null || response.actionStatus?.unknownFields?.unknownVarint(1) != null)) {
        return StatePayloadFailure.INVALID_RESPONSE.badResponse()
    }
    return ObservedStateQuery(VehicleResult.Success(data ?: VehicleData()))
}

private fun StatePayloadFailure.badResponse(): ObservedStateQuery =
    ObservedStateQuery(VehicleError.BadResponse("state payload: $code", mayHaveSucceeded = true).toResult(), decodingFailure = this)
