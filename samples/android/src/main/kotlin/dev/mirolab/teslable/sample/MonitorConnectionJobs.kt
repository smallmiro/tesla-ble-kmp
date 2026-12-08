package dev.mirolab.teslable.sample

import dev.mirolab.teslable.port.TransportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 연결 하나에서 이벤트와 주기 조회를 실행한다. */
internal class MonitorConnectionJobs(
    private val scope: CoroutineScope,
) {
    private data class Running(
        val connection: StateFlow<TransportState>,
        val events: Job,
        val poll: Job,
    )

    private var current: Running? = null

    @Synchronized
    fun start(
        connection: StateFlow<TransportState>,
        collectEvents: suspend CoroutineScope.() -> Unit,
        poll: suspend CoroutineScope.() -> Unit,
    ) {
        stop()
        val eventsJob = scope.launch(start = CoroutineStart.LAZY, block = collectEvents)
        val pollJob = scope.launch(start = CoroutineStart.LAZY, block = poll)
        current = Running(connection, eventsJob, pollJob)
        eventsJob.start()
        pollJob.start()
    }

    @Synchronized
    fun stop() {
        val previous = current
        current = null
        previous?.events?.cancel()
        previous?.poll?.cancel()
    }

    suspend fun awaitLoss(connection: StateFlow<TransportState>): String? {
        val lost = connection.first { it is TransportState.Disconnected } as TransportState.Disconnected
        synchronized(this) {
            val running = current
            if (running?.connection === connection) running.poll.cancel()
        }
        return lost.reason?.message
    }

    @Synchronized
    fun publishPoll(
        connection: StateFlow<TransportState>,
        update: () -> Unit,
    ): Boolean {
        val active = current ?: return false
        if (active.connection !== connection || !active.poll.isActive || connection.value !is TransportState.Connected) return false
        update()
        return true
    }
}
