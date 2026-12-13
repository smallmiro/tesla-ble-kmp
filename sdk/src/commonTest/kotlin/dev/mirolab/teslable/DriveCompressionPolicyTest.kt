package dev.mirolab.teslable

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DriveCompressionPolicyTest {
    private val plain = DriveProbeReport("drive", "car-server-response", replyFlags = 0)
    private val compressed = DriveProbeReport("drive", "car-server-response", replyFlags = 8)

    @Test
    fun onlyVerifiedDriveInTheObservedWrapperChangesThePreference() =
        runTest {
            val policy = DriveCompressionPolicy()
            policy.select(true)
            val replies =
                listOf(
                    DriveProbeReport("timeout-observed"),
                    DriveProbeReport("invalid-zlib", "car-server-response", replyFlags = 8),
                    DriveProbeReport("drive", "car-server-response", replyFlags = -1),
                    DriveProbeReport("drive", "vehicle-data", replyFlags = 8),
                )
            for (onReply in replies) {
                val modes = mutableListOf<Boolean>()
                val result =
                    policy.detect({ null }) { enabled ->
                        modes += enabled
                        if (enabled) onReply else plain
                    }
                assertEquals(listOf(false, true), modes)
                assertEquals(DriveCompressionDetection.INCONCLUSIVE, result)
                assertTrue(policy.enabled)
            }
            assertEquals(DriveCompressionDetection.DISABLED, policy.detect({ null }) { plain })
            assertFalse(policy.enabled)
        }

    @Test
    fun aManualSelectionDuringTheOnProbeWinsEvenWhenItRepeatsTheOldSetting() =
        runTest {
            val policy = DriveCompressionPolicy()
            val onStarted = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val reading =
                async {
                    policy.detect({ null }) { enabled ->
                        if (enabled) {
                            onStarted.complete(Unit)
                            resume.await()
                        }
                        if (enabled) compressed else plain
                    }
                }
            onStarted.await()
            val queued =
                async(start = CoroutineStart.UNDISPATCHED) {
                    policy.detect({ null }) { error("a queued comparison survived manual selection") }
                }
            policy.select(false)
            resume.complete(Unit)
            assertEquals(DriveCompressionDetection.SUPERSEDED, reading.await())
            assertEquals(DriveCompressionDetection.SUPERSEDED, queued.await())
            assertFalse(policy.enabled)
        }

    @Test
    fun cancellationPreservesThePreviousSettingAndDoesNotCacheAPartialRun() =
        runTest {
            val policy = DriveCompressionPolicy()
            policy.select(true)
            val onStarted = CompletableDeferred<Unit>()
            val reading =
                async {
                    policy.detect({ null }) { enabled ->
                        if (enabled) {
                            onStarted.complete(Unit)
                            awaitCancellation()
                        }
                        plain
                    }
                }
            onStarted.await()
            reading.cancelAndJoin()
            assertTrue(policy.enabled)
            val modes = mutableListOf<Boolean>()
            assertEquals(
                DriveCompressionDetection.DISABLED,
                policy.detect({ null }) { enabled ->
                    modes += enabled
                    plain
                },
            )
            assertEquals(listOf(false, true), modes)
        }

    @Test
    fun overlappingInconclusiveCallsShareAPairAndTheNextCallCanRetry() =
        runTest {
            val policy = DriveCompressionPolicy()
            val resume = CompletableDeferred<Unit>()
            val modes = mutableListOf<Boolean>()

            suspend fun compare() =
                policy.detect({ null }) { enabled ->
                    modes += enabled
                    resume.await()
                    DriveProbeReport("unknown-wrapper")
                }
            val first = async(start = CoroutineStart.UNDISPATCHED) { compare() }
            val second = async(start = CoroutineStart.UNDISPATCHED) { compare() }
            resume.complete(Unit)
            assertEquals(DriveCompressionDetection.INCONCLUSIVE, first.await())
            assertEquals(DriveCompressionDetection.INCONCLUSIVE, second.await())
            assertEquals(listOf(false, true), modes)
            assertEquals(DriveCompressionDetection.INCONCLUSIVE, compare())
            assertEquals(listOf(false, true, false, true), modes)
        }

    @Test
    fun anUnavailableCallerReturnsBeforeWaitingForTheCurrentComparison() =
        runTest {
            val policy = DriveCompressionPolicy()
            val owner = async(start = CoroutineStart.UNDISPATCHED) { policy.detect({ null }) { awaitCancellation() } }
            try {
                val queued =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        policy.detect({ DriveCompressionDetection.NO_SESSION }) { error("an unready session was probed") }
                    }
                assertTrue(queued.isCompleted)
                assertEquals(DriveCompressionDetection.NO_SESSION, queued.await())
            } finally {
                owner.cancelAndJoin()
            }
        }

    @Test
    fun aDisconnectDuringTheOffProbeStopsBeforeTheOnRequest() =
        runTest {
            val policy = DriveCompressionPolicy()
            var unavailable: DriveCompressionDetection? = null
            val modes = mutableListOf<Boolean>()
            val result =
                policy.detect({ unavailable }) { enabled ->
                    modes += enabled
                    unavailable = DriveCompressionDetection.UNAVAILABLE
                    plain
                }
            assertEquals(DriveCompressionDetection.UNAVAILABLE, result)
            assertEquals(listOf(false), modes)
            assertFalse(policy.enabled)
        }

    @Test
    fun lossOfInfotainmentReadinessBeforeCommitKeepsThePreviousSetting() =
        runTest {
            val policy = DriveCompressionPolicy()
            var unavailable: DriveCompressionDetection? = null
            val result =
                policy.detect({ unavailable }) { enabled ->
                    if (enabled) unavailable = DriveCompressionDetection.NO_SESSION
                    if (enabled) compressed else plain
                }
            assertEquals(DriveCompressionDetection.NO_SESSION, result)
            assertFalse(policy.enabled)
            assertEquals(DriveCompressionDetection.DISABLED, policy.detect({ null }) { plain })
        }
}
