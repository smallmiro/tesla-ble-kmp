@file:OptIn(InternalTeslableApi::class)

package dev.mirolab.teslable

import dev.mirolab.teslable.application.infotainment.ProbeInflation
import java.util.zip.DataFormatException
import java.util.zip.Inflater

internal actual fun inflateProbe(
    input: ByteArray,
    limit: Int,
): ProbeInflation {
    val inflater = Inflater()
    val output = ByteArray(limit + 1)
    try {
        inflater.setInput(input)
        var written = 0
        while (!inflater.finished()) {
            val count = inflater.inflate(output, written, output.size - written)
            written += count
            if (written > limit) return ProbeInflation.TooLarge
            if (count == 0 && !inflater.finished()) return ProbeInflation.Invalid
        }
        return if (inflater.remaining == 0) ProbeInflation.Complete(output.copyOf(written)) else ProbeInflation.Invalid
    } catch (_: DataFormatException) {
        return ProbeInflation.Invalid
    } finally {
        inflater.end()
    }
}
