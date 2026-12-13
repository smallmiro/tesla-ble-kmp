package dev.mirolab.teslable

import com.tesla.generated.universalmessage.Flags
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Per-connection policy for ordinary DRIVE calls. Only an explicit detection call runs probes. */
internal class DriveCompressionPolicy {
    private data class Selection(
        val enabled: Boolean = false,
        val cached: DriveCompressionDetection? = null,
        // A repeated manual choice still takes priority over an in-flight comparison.
        val manualRevision: Any = Any(),
        // Only callers already waiting for the same inconclusive comparison reuse that outcome.
        val lastInconclusive: Any? = null,
    )

    private val selection = MutableStateFlow(Selection())
    private val comparison = Mutex()

    val enabled: Boolean get() = selection.value.enabled

    fun select(enabled: Boolean) {
        selection.update { it.copy(enabled = enabled, manualRevision = Any()) }
    }

    suspend fun detect(
        unavailableReason: () -> DriveCompressionDetection?,
        probe: suspend (enabled: Boolean) -> DriveProbeReport,
    ): DriveCompressionDetection {
        val atStart = selection.value
        val context = currentCoroutineContext()

        fun interruption(): DriveCompressionDetection? {
            context.ensureActive()
            unavailableReason()?.let { return it }
            return DriveCompressionDetection.SUPERSEDED.takeIf { selection.value.manualRevision !== atStart.manualRevision }
        }

        interruption()?.let { return it }
        return comparison.withLock {
            val previous = selection.value
            interruption()?.let { return@withLock it }
            val observed =
                previous.cached ?: run {
                    if (previous.lastInconclusive !== atStart.lastInconclusive) return@withLock DriveCompressionDetection.INCONCLUSIVE
                    probe(false)
                    interruption()?.let { return@withLock it }
                    probe(true).detection()
                }
            interruption()?.let { return@withLock it }
            val next =
                if (observed == DriveCompressionDetection.INCONCLUSIVE) {
                    previous.copy(lastInconclusive = Any())
                } else {
                    previous.copy(enabled = observed == DriveCompressionDetection.ENABLED, cached = observed)
                }
            if (selection.compareAndSet(previous, next)) observed else DriveCompressionDetection.SUPERSEDED
        }
    }

    private fun DriveProbeReport.detection(): DriveCompressionDetection =
        when {
            outcome != "drive" || wrapper != "car-server-response" || replyFlags < 0 -> DriveCompressionDetection.INCONCLUSIVE
            replyFlags and (1 shl Flags.FLAG_COMPRESSED_ZLIB.value) != 0 -> DriveCompressionDetection.ENABLED
            else -> DriveCompressionDetection.DISABLED
        }
}
