package dev.mirolab.teslable.application.dispatcher

import com.tesla.generated.universalmessage.Flags
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** One observed read across its sequential retries. Receiver replacement retires its open attempt. */
internal class QueryObservation(
    val mode: Mode = Mode.STANDARD,
) {
    enum class Mode { STANDARD, COMPRESSED_DRIVE, DRIVE_PROBE }

    internal data class State(
        val attempt: Long? = null,
        val observed: Boolean = false,
        val unverifiedMtuFaults: Int = 0,
    ) {
        fun record(unverifiedMtuFault: Boolean): State {
            val count = if (unverifiedMtuFault && unverifiedMtuFaults < Int.MAX_VALUE) unverifiedMtuFaults + 1 else unverifiedMtuFaults
            return copy(observed = true, unverifiedMtuFaults = count)
        }
    }

    // close() cannot suspend. Checking attempt and updating the count must linearize with retirement.
    private val state = MutableStateFlow(State())
    val snapshot: State get() = state.value

    fun open(attempt: Long) {
        state.update { it.copy(attempt = attempt) }
    }

    fun record(
        attempt: Long,
        unverifiedMtuFault: Boolean,
    ) {
        state.update { if (it.attempt == attempt) it.record(unverifiedMtuFault) else it }
    }

    fun retire(attempt: Long) {
        state.update { if (it.attempt == attempt) it.copy(attempt = null) else it }
    }
}

/** The same policy gates reply delivery and restricts fault interpretation to fields covered by response AAD. */
internal fun QueryObservation.Mode?.requiresAuthenticatedReply(flags: Int): Boolean =
    when (this) {
        null -> false
        QueryObservation.Mode.STANDARD -> flags and (1 shl Flags.FLAG_COMPRESSED_ZLIB.value) != 0
        else -> true
    }
