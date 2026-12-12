@file:OptIn(InternalTeslableApi::class)

package dev.mirolab.teslable

import dev.mirolab.teslable.application.infotainment.ProbeInflation
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_OK
import platform.zlib.uncompress2

@OptIn(ExperimentalForeignApi::class)
internal actual fun inflateProbe(
    input: ByteArray,
    limit: Int,
): ProbeInflation =
    memScoped {
        if (input.isEmpty()) return@memScoped ProbeInflation.Invalid
        val output = ByteArray(limit + 1)
        val consumed = alloc<ULongVar>().apply { value = input.size.toULong() }
        val written = alloc<ULongVar>().apply { value = output.size.toULong() }
        val status =
            input.usePinned { src ->
                output.usePinned { dest ->
                    uncompress2(dest.addressOf(0).reinterpret(), written.ptr, src.addressOf(0).reinterpret(), consumed.ptr)
                }
            }
        when {
            (status == Z_OK || status == Z_BUF_ERROR) && written.value > limit.toULong() -> ProbeInflation.TooLarge
            status != Z_OK || consumed.value != input.size.toULong() -> ProbeInflation.Invalid
            else -> ProbeInflation.Complete(output.copyOf(written.value.toInt()))
        }
    }
