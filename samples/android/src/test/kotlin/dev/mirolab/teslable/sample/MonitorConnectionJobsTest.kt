package dev.mirolab.teslable.sample

import dev.mirolab.teslable.port.TransportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MonitorConnectionJobsTest {
    @Test
    fun disconnectStopsPollWhileBroadcastsDrainDuringRelease() =
        runTest {
            val connection = MutableStateFlow<TransportState>(TransportState.Connected)
            val jobs = MonitorConnectionJobs(backgroundScope)
            val nextPoll = Channel<Unit>(Channel.CONFLATED)
            val events = Channel<Unit>(Channel.CONFLATED)
            val releaseStarted = CompletableDeferred<Unit>()
            val finishRelease = CompletableDeferred<Unit>()
            var polls = 0
            var pollActive = true
            var broadcastCount = 0
            val loop =
                ConnectionLoop(
                    scope = backgroundScope,
                    connect = { ConnectOutcome.Connected(connection) },
                    awaitLoss = jobs::awaitLoss,
                    release = {
                        releaseStarted.complete(Unit)
                        finishRelease.await()
                    },
                    onTransition = { state ->
                        if (state is LinkState.Connected) {
                            jobs.start(state.vehicle, collectEvents = { events.consumeEach { broadcastCount++ } }) {
                                try {
                                    while (isActive) {
                                        polls++
                                        nextPoll.receive()
                                    }
                                } finally {
                                    pollActive = false
                                }
                            }
                        } else if (state is LinkState.Backoff) {
                            jobs.stop()
                        }
                    },
                )
            loop.start()
            runCurrent()
            assertEquals(1, polls)
            try {
                connection.value = TransportState.Disconnected(null)
                runCurrent()
                assertTrue(releaseStarted.isCompleted)
                assertIs<LinkState.Connected<*>>(loop.state.value)
                nextPoll.trySend(Unit)
                events.trySend(Unit)
                runCurrent()
                assertEquals(1, polls)
                assertFalse(pollActive)
                assertEquals(1, broadcastCount)
            } finally {
                finishRelease.complete(Unit)
                runCurrent()
            }
            events.trySend(Unit)
            runCurrent()
            assertEquals(1, broadcastCount)
        }

    @Test
    fun lateLossFromOldConnectionLeavesReplacementJobsActive() =
        runTest {
            val old = MutableStateFlow<TransportState>(TransportState.Connected)
            val replacement = MutableStateFlow<TransportState>(TransportState.Connected)
            val jobs = MonitorConnectionJobs(backgroundScope)
            val running = CompletableDeferred<Unit>()
            val waiting = CompletableDeferred<Unit>()
            var replacementActive = false

            jobs.start(old, collectEvents = {}) { waiting.await() }
            backgroundScope.launch { jobs.awaitLoss(old) }
            runCurrent()
            jobs.start(replacement, collectEvents = {}) {
                replacementActive = true
                running.complete(Unit)
                try {
                    waiting.await()
                } finally {
                    replacementActive = false
                }
            }
            runCurrent()
            assertTrue(running.isCompleted)

            old.value = TransportState.Disconnected(null)
            runCurrent()
            assertTrue(replacementActive)
        }

    @Test
    fun resultFromDisconnectedLinkCannotPublishWhileLossObserverIsPending() =
        runTest {
            val connection = MutableStateFlow<TransportState>(TransportState.Connected)
            val jobs = MonitorConnectionJobs(backgroundScope)
            val finishQuery = CompletableDeferred<Unit>()
            var publications = 0

            jobs.start(connection, collectEvents = {}) {
                jobs.publishPoll(connection) { publications++ }
                finishQuery.await()
                jobs.publishPoll(connection) { publications++ }
            }
            runCurrent()
            assertEquals(1, publications)

            connection.value = TransportState.Disconnected(null)
            finishQuery.complete(Unit)
            runCurrent()
            assertEquals(1, publications)
        }
}
