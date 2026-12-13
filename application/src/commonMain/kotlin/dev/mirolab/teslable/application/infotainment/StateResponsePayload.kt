@file:OptIn(InternalTeslableApi::class)

package dev.mirolab.teslable.application.infotainment

import com.tesla.generated.universalmessage.Flags
import com.tesla.generated.universalmessage.RoutableMessage
import dev.mirolab.teslable.InternalTeslableApi
import dev.mirolab.teslable.application.vehicle.SendWithRetry
import dev.mirolab.teslable.transport.Framer
import okio.ByteString

// The BLE frame and the inflated application payload have separate resource bounds.
private const val MAX_INFLATED_STATE_BYTES = 16 * 1024

internal fun stateQueryFlags(requestCompression: Boolean): Int =
    SendWithRetry.DEFAULT_FLAGS or (if (requestCompression) 1 shl Flags.FLAG_SUPPORTS_COMPRESSION_ZLIB.value else 0)

/** Extracts a bounded payload after the caller verifies the receive policy for this query. */
internal inline fun RoutableMessage.statePayload(
    noinline inflate: ((ByteArray, Int) -> ProbeInflation)?,
    reject: (StatePayloadFailure) -> Nothing,
): ByteArray {
    val payload = protobuf_message_as_bytes ?: ByteString.EMPTY
    if (payload.size > Framer.MAX_MESSAGE_SIZE) reject(StatePayloadFailure.SIZE_LIMIT)
    if (flags and (1 shl Flags.FLAG_COMPRESSED_ZLIB.value) == 0) return payload.toByteArray()
    val decoder = inflate ?: reject(StatePayloadFailure.UNEXPECTED_COMPRESSION)
    return when (val decoded = decoder(payload.toByteArray(), MAX_INFLATED_STATE_BYTES)) {
        ProbeInflation.Invalid -> reject(StatePayloadFailure.INVALID_ZLIB)
        ProbeInflation.TooLarge -> reject(StatePayloadFailure.SIZE_LIMIT)
        is ProbeInflation.Complete -> decoded.bytes
    }
}
