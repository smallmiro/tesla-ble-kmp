package dev.mirolab.teslable

import com.tesla.generated.carserver.server.Action
import com.tesla.generated.carserver.server.GetClimateState
import com.tesla.generated.carserver.server.GetDriveState
import com.tesla.generated.carserver.server.GetVehicleData
import com.tesla.generated.carserver.server.Response
import com.tesla.generated.carserver.vehicle.DriveState
import com.tesla.generated.carserver.vehicle.VehicleData
import com.tesla.generated.universalmessage.Domain
import com.tesla.generated.universalmessage.MessageFault_E
import dev.mirolab.teslable.application.dispatcher.Dispatcher
import dev.mirolab.teslable.application.vehicle.VehicleSession
import dev.mirolab.teslable.model.StateCategory
import dev.mirolab.teslable.model.VehicleDomain
import dev.mirolab.teslable.model.VehicleError
import dev.mirolab.teslable.model.VehicleResult
import dev.mirolab.teslable.port.AesGcmOutput
import dev.mirolab.teslable.port.CryptoPrimitives
import dev.mirolab.teslable.port.GcmTagVerifier
import dev.mirolab.teslable.port.VehicleKey
import dev.mirolab.teslable.testing.FakeTransportFactory
import dev.mirolab.teslable.testing.FakeVehicle
import dev.mirolab.teslable.testing.FakeVehicleKeyStore
import dev.mirolab.teslable.testing.RecordingSessionCache
import dev.mirolab.teslable.testing.TestCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import okio.ByteString.Companion.decodeHex
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** FR-033: 공개 `Vehicle.getState`. 응답 해석과 실패 경로는 `:application`의 `GetStateTest`·`GetStateFailureTest`가 고정하고, 여기서는 파사드의 몫만 본다. */
@OptIn(ExperimentalCoroutinesApi::class)
class VehicleStateTest {
    private val infotainment = Domain.DOMAIN_INFOTAINMENT

    // RFC 1950 encoding of Response(vehicleData = VehicleData(drive_state = DriveState(speed = 1))).
    private val speedOneZlib = "789c1362d562dec0c60800039e00fc"

    private fun compressedSpeedOne() = FakeVehicle.ScriptedReply(speedOneZlib.decodeHex().toByteArray(), flags = 8)

    @Test
    fun syntheticDriveRepliesMatchTheObservedSizeProfiles() {
        with(DriveReplyFixtures) {
            assertEquals(231, parked.encodeByteString().size)
            assertEquals(259, driving.encodeByteString().size)
            assertEquals(319, navigating.encodeByteString().size)
            assertEquals(25, navigating.active_route_destination?.encodeToByteArray()?.size)
            assertEquals(322, VehicleData(drive_state = navigating).encodeByteString().size)
            assertEquals(375, navigatingWithLocation.encodeByteString().size)
            assertEquals(378, Response(vehicleData = navigatingWithLocation).encodeByteString().size)
            assertEquals(51, navigatingWithLocation.location_state?.encodeByteString()?.size)

            val shortReply = Response(vehicleData = VehicleData(drive_state = navigating))
            val longerDestination = navigating.copy(active_route_destination = "Sample Station — Café! — North Observatory Annex")
            val longReply = Response(vehicleData = VehicleData(drive_state = longerDestination))
            assertTrue(shortReply.encodeByteString().size < 350)
            assertTrue(longReply.encodeByteString().size > 350)
        }
    }

    @Test
    fun observedSizeProfilesDecodeWithBothReplyFormatsOnOneInfotainmentSession() =
        runTest {
            val r = rig()
            val vehicle = r.connected()
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT)))
            val options = StateQueryOptions.create(1.seconds)
            assertTrue(StateQueries.setDriveCompression(vehicle, enabled = true))

            for ((data, zlibHex) in DriveReplyFixtures.zlibReplies) {
                val response = Response(vehicleData = data)
                val plain = listOf(FakeVehicle.infotainmentPayload(response))
                val zlib = zlibHex.decodeHex().toByteArray()
                val compressed = listOf(FakeVehicle.ScriptedReply(zlib, flags = 0x08))
                val expected = VehicleResult.Success(data)
                r.fake.script(infotainment, plain, compressed, plain, compressed)

                val original = StateQueries.read(vehicle, StateCategory.DRIVE, options.withDriveCompression(false))
                val inflated = StateQueries.read(vehicle, StateCategory.DRIVE, options)
                val fallback = StateQueries.read(vehicle, StateCategory.DRIVE, options)
                for (report in listOf(original, inflated, fallback)) {
                    assertEquals(expected, report.result)
                    assertNull(report.compressionFailure)
                    assertNull(report.timeoutObservation)
                }
                assertEquals(expected, vehicle.getState(StateCategory.DRIVE))
                val requests = r.fake.received.takeLast(4)
                assertEquals(listOf(0x02, 0x12, 0x12, 0x12), requests.map { it.flags })
                assertTrue(zlib.size < response.encodeByteString().size)
            }
            assertEquals(DriveReplyFixtures.zlibReplies.size * 4, r.fake.authenticatedPayloads(infotainment).size)
            assertEquals(1, r.fake.sessionInfoRequests)
        }

    @Test
    fun compressedDriveReadDistinguishesCorruptRepliesFromMissingRepliesAndRecovers() =
        runTest {
            val r = rig()
            val vehicle = r.connected()
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT)))
            assertTrue(StateQueries.setDriveCompression(vehicle, enabled = true))
            val options = StateQueryOptions.create(1.seconds)
            val (data, zlibHex) = DriveReplyFixtures.zlibReplies.last()
            val complete = FakeVehicle.ScriptedReply(zlibHex.decodeHex().toByteArray(), flags = 0x08)
            val missingChecksum = FakeVehicle.ScriptedReply(zlibHex.dropLast(2).decodeHex().toByteArray(), flags = 0x08)
            // RFC 1950 stream with a lone continuation byte (0x80) that cannot be a complete protobuf field key.
            val malformedResponse = FakeVehicle.ScriptedReply("789c6b000000810081".decodeHex().toByteArray(), flags = 0x08)
            r.fake.script(infotainment, listOf(missingChecksum), listOf(malformedResponse), emptyList(), listOf(complete))

            for (failure in listOf(StateQueryCompressionFailure.INVALID_ZLIB, StateQueryCompressionFailure.INVALID_RESPONSE)) {
                val report = StateQueries.read(vehicle, StateCategory.DRIVE, options)
                assertIs<VehicleError.BadResponse>(assertIs<VehicleResult.Uncertain>(report.result).error)
                assertEquals(failure, report.compressionFailure)
                assertNull(report.timeoutObservation)
            }
            val unanswered = StateQueries.read(vehicle, StateCategory.DRIVE, options)
            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(afterSend = true)), unanswered.result)
            assertEquals(StateQueryTimeoutObservation.NoResponseObserved, unanswered.timeoutObservation)
            assertNull(unanswered.compressionFailure)
            assertEquals(VehicleResult.Success(data), vehicle.getState(StateCategory.DRIVE))
            assertEquals(4, r.fake.authenticatedPayloads(infotainment).size)
        }

    private class Rig(
        val fake: FakeVehicle,
        val keys: FakeVehicleKeyStore,
        val ble: TeslaBle,
        val transports: FakeTransportFactory,
    )

    private fun TestScope.rig(
        config: TeslaBleConfig = TeslaBleConfig(),
        fake: FakeVehicle = FakeVehicle(timeSource = testTimeSource),
        cache: RecordingSessionCache = RecordingSessionCache(),
    ): Rig {
        val keys = FakeVehicleKeyStore()
        val transports = FakeTransportFactory(fake)
        val ble =
            TeslaBle(
                transports = transports,
                keys = keys,
                sessionCache = cache,
                crypto = TestCrypto.primitives,
                random = TestCrypto.random,
                config = config,
                timeSource = testTimeSource,
                vehicleScope = { CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job])) },
            )
        return Rig(fake, keys, ble, transports)
    }

    private suspend fun FakeVehicleKeyStore.key(): VehicleKey = assertIs<VehicleResult.Success<VehicleKey>>(getOrCreate()).value

    private suspend fun Rig.connected(): Vehicle = assertIs<VehicleResult.Success<Vehicle>>(ble.connect(fake.vin, keys.key())).value

    private fun selector(payload: ByteArray): GetVehicleData? {
        val action = Action.ADAPTER.decode(payload)
        return action.vehicleAction?.getVehicleData
    }

    private class ExternalVehicle(
        delegate: Vehicle,
        private val read: (StateCategory, Duration?) -> VehicleResult<VehicleData>,
    ) : Vehicle by delegate {
        override suspend fun getState(
            category: StateCategory,
            timeout: Duration?,
        ): VehicleResult<VehicleData> = read(category, timeout)
    }

    @Test
    fun linkClosureEndsAnUnansweredDetectionAndItsQueuedCallerImmediately() =
        runTest {
            for (explicit in listOf(false, true)) {
                val r = rig()
                val vehicle = r.connected()
                assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT)))
                r.fake.script(infotainment, emptyList())
                val start = testTimeSource.markNow()
                val pending = async { StateQueries.detectDriveCompression(vehicle, Duration.INFINITE) }
                val queued = async { StateQueries.detectDriveCompression(vehicle, Duration.INFINITE) }
                runCurrent()
                assertEquals(1, r.fake.authenticatedPayloads(infotainment).size)

                if (explicit) vehicle.disconnect() else requireNotNull(r.transports.lastTransport).close()
                runCurrent()
                assertTrue(pending.isCompleted, "unanswered detection still suspended on a closed link")
                assertTrue(queued.isCompleted, "queued detection still waiting for a closed link")
                assertEquals(DriveCompressionDetection.UNAVAILABLE, pending.await())
                assertEquals(DriveCompressionDetection.UNAVAILABLE, queued.await())
                assertEquals(Duration.ZERO, start.elapsedNow())
                assertEquals(1, r.fake.authenticatedPayloads(infotainment).size)
            }
        }

    @Test
    fun cancellingAnUnansweredDetectionKeepsTheLiveLinkUsable() =
        runTest {
            val r = rig()
            val vehicle = r.connected()
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT)))
            r.fake.script(infotainment, emptyList())
            val pending = async { StateQueries.detectDriveCompression(vehicle, Duration.INFINITE) }
            runCurrent()
            assertEquals(1, r.fake.authenticatedPayloads(infotainment).size)
            pending.cancelAndJoin()
            assertTrue(pending.isCancelled)
            val data = VehicleData(drive_state = DriveState(speed = 1))
            val plain = listOf(FakeVehicle.infotainmentPayload(Response(vehicleData = data)))
            r.fake.script(infotainment, plain, listOf(compressedSpeedOne()))
            assertEquals(DriveCompressionDetection.ENABLED, StateQueries.detectDriveCompression(vehicle, null))
            assertEquals(3, r.fake.authenticatedPayloads(infotainment).size)
        }

    @Test
    fun cancellingAfterTheOnReplyBeforeCallerResumptionLeavesNoAppliedOrCachedDecision() =
        runTest {
            val r = rig()
            val vehicle = r.connected()
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT)))
            val plain = listOf(FakeVehicle.infotainmentPayload(Response(vehicleData = VehicleData(drive_state = DriveState(speed = 1)))))
            r.fake.script(infotainment, plain, listOf(compressedSpeedOne()))
            val scheduled = StandardTestDispatcher(testScheduler)
            var holdCaller = false
            lateinit var caller: Job
            val held = mutableListOf<() -> Unit>()
            val controlled =
                object : CoroutineDispatcher() {
                    override fun dispatch(
                        context: CoroutineContext,
                        block: Runnable,
                    ) {
                        if (holdCaller && context[Job] === caller) {
                            held += { scheduled.dispatch(context, block) }
                        } else {
                            scheduled.dispatch(context, block)
                        }
                    }
                }
            val transport = requireNotNull(r.transports.lastTransport)
            val handle = requireNotNull(transport.onSend)
            transport.onSend = { bytes ->
                handle(bytes)
                if (r.fake.received
                        .last()
                        .flags == 18
                ) {
                    holdCaller = true
                }
            }
            val detection = async(controlled, start = CoroutineStart.LAZY) { StateQueries.detectDriveCompression(vehicle, null) }
            caller = detection
            detection.start()
            runCurrent()
            assertTrue(held.isNotEmpty(), "the probe completed while its caller was paused")
            detection.cancel()
            holdCaller = false
            held.forEach { it() }
            runCurrent()
            assertTrue(detection.isCancelled)

            vehicle.getState(StateCategory.DRIVE)
            assertEquals(
                2,
                r.fake.received
                    .last()
                    .flags,
                "the cancelled call changed the connection preference",
            )
            r.fake.script(infotainment, plain, plain)
            assertEquals(DriveCompressionDetection.DISABLED, StateQueries.detectDriveCompression(vehicle, null))
            assertEquals(5, r.fake.authenticatedPayloads(infotainment).size)
        }

    @Test
    fun automaticSelectionUsesOnePairOnThisLinkAndTestsAgainOnANewLink() =
        runTest {
            val r = rig()
            val vehicle = r.connected()
            val external = ExternalVehicle(vehicle) { _, _ -> error("external vehicle was queried") }
            assertEquals(DriveCompressionDetection.UNAVAILABLE, StateQueries.detectDriveCompression(external, null))
            assertEquals(DriveCompressionDetection.NO_SESSION, StateQueries.detectDriveCompression(vehicle, null))
            assertTrue(r.fake.received.isEmpty())
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT)))
            val data = VehicleData(drive_state = DriveState(speed = 1))
            val plain = listOf(FakeVehicle.infotainmentPayload(Response(vehicleData = data)))
            // A missing OFF response during an outage still allows the ON comparison to complete.
            r.fake.script(infotainment, emptyList(), listOf(compressedSpeedOne()), listOf(compressedSpeedOne()))
            val first = async { StateQueries.detectDriveCompression(vehicle, 100.milliseconds) }
            val concurrent = async { StateQueries.detectDriveCompression(vehicle, 100.milliseconds) }
            assertEquals(DriveCompressionDetection.ENABLED, first.await())
            assertEquals(DriveCompressionDetection.ENABLED, concurrent.await())
            assertTrue(StateQueries.setDriveCompression(vehicle, false))
            assertEquals(DriveCompressionDetection.ENABLED, StateQueries.detectDriveCompression(vehicle, null))
            assertEquals(VehicleResult.Success(data), vehicle.getState(StateCategory.DRIVE))
            assertEquals(
                listOf(2, 18, 18),
                r.fake.received
                    .takeLast(3)
                    .map { it.flags },
            )
            assertEquals(3, r.fake.authenticatedPayloads(infotainment).size)

            vehicle.disconnect()
            assertEquals(DriveCompressionDetection.UNAVAILABLE, StateQueries.detectDriveCompression(vehicle, null))
            val newLink = r.connected()
            assertIs<VehicleResult.Success<Unit>>(newLink.startSession(setOf(VehicleDomain.INFOTAINMENT)))
            r.fake.script(infotainment, plain, plain, plain)
            assertEquals(DriveCompressionDetection.DISABLED, StateQueries.detectDriveCompression(newLink, null))
            assertEquals(VehicleResult.Success(data), newLink.getState(StateCategory.DRIVE))
            assertEquals(
                listOf(2, 18, 2),
                r.fake.received
                    .takeLast(3)
                    .map { it.flags },
            )
        }

    @Test
    fun connectionSettingAppliesToBothDriveReadsAndPerCallOverrideExpires() =
        runTest {
            val r = rig()
            val vehicle = r.connected()
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT)))
            val data = VehicleData(drive_state = DriveState(speed = 1))
            val plain = listOf(FakeVehicle.infotainmentPayload(Response(vehicleData = data)))
            val compressed = listOf(compressedSpeedOne())
            val empty = listOf(FakeVehicle.infotainmentPayload(Response(vehicleData = VehicleData())))
            r.fake.script(infotainment, plain, compressed, plain, compressed, empty, plain)
            val defaults = StateQueryOptions.create(2.seconds)
            val off = defaults.withDriveCompression(enabled = false)

            assertEquals(VehicleResult.Success(data), vehicle.getState(StateCategory.DRIVE))
            assertTrue(StateQueries.setDriveCompression(vehicle, enabled = true))
            assertEquals(VehicleResult.Success(data), vehicle.getState(StateCategory.DRIVE))
            assertEquals(VehicleResult.Success(data), StateQueries.read(vehicle, StateCategory.DRIVE, off).result)
            val inherited = StateQueries.read(vehicle, StateCategory.DRIVE, defaults)
            assertEquals(VehicleResult.Success(data), inherited.result)
            assertNull(inherited.compressionFailure)
            assertEquals(VehicleResult.Success(VehicleData()), vehicle.getState(StateCategory.CLIMATE))
            assertTrue(StateQueries.setDriveCompression(vehicle, enabled = false))
            assertEquals(VehicleResult.Success(data), vehicle.getState(StateCategory.DRIVE))
            assertEquals(
                listOf(2, 18, 2, 18, 2, 2),
                r.fake.received
                    .takeLast(6)
                    .map { it.flags },
            )
        }

    @Test
    fun settingChangeDuringRetryAffectsOnlySubsequentDriveCalls() =
        runTest {
            val r = rig()
            val vehicle = r.connected()
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT)))
            val busy = FakeVehicle.ScriptedReply(fault = MessageFault_E.MESSAGEFAULT_ERROR_BUSY)
            r.fake.script(infotainment, listOf(busy), listOf(compressedSpeedOne()))

            assertTrue(StateQueries.setDriveCompression(vehicle, enabled = true))
            val pending = async { vehicle.getState(StateCategory.DRIVE) }
            runCurrent()
            assertEquals(1, r.fake.authenticatedPayloads(infotainment).size)
            assertTrue(StateQueries.setDriveCompression(vehicle, enabled = false))

            val data = VehicleData(drive_state = DriveState(speed = 1))
            assertEquals(VehicleResult.Success(data), pending.await())
            vehicle.getState(StateCategory.DRIVE)
            assertEquals(
                listOf(18, 18, 2),
                r.fake.received
                    .takeLast(3)
                    .map { it.flags },
            )
        }

    @Test
    fun perCallDriveOptionReportsDecodeFailureAndLeavesConnectionDefaultOffAcrossReconnects() =
        runTest {
            val r = rig()
            val vehicle = r.connected()
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT)))
            val opts = StateQueryOptions.create().withDriveCompression(enabled = true)
            val bad = FakeVehicle.ScriptedReply("789c".decodeHex().toByteArray(), flags = 8)
            r.fake.script(infotainment, listOf(bad))

            val report = StateQueries.read(vehicle, StateCategory.DRIVE, opts)
            assertIs<VehicleError.BadResponse>(assertIs<VehicleResult.Uncertain>(report.result).error)
            assertEquals(StateQueryCompressionFailure.INVALID_ZLIB, report.compressionFailure)
            assertNull(report.timeoutObservation)
            vehicle.getState(StateCategory.DRIVE)
            assertEquals(
                listOf(18, 2),
                r.fake.received
                    .takeLast(2)
                    .map { it.flags },
            )

            assertTrue(StateQueries.setDriveCompression(vehicle, enabled = true))
            vehicle.disconnect()
            val reconnected = r.connected()
            assertIs<VehicleResult.Success<Unit>>(reconnected.startSession(setOf(VehicleDomain.INFOTAINMENT)))
            reconnected.getState(StateCategory.DRIVE)
            assertEquals(
                2,
                r.fake.received
                    .last()
                    .flags,
            )
        }

    @Test
    fun externalVehicleRejectsEnabledDriveBeforeSendingAndDelegatesOtherCategories() =
        runTest {
            val calls = mutableListOf<Pair<StateCategory, Duration?>>()
            val data = VehicleResult.Success(VehicleData())
            val external =
                ExternalVehicle(rig().connected()) { category, timeout ->
                    calls += category to timeout
                    data
                }
            val options = StateQueryOptions.create(2.seconds).withDriveCompression(enabled = true)
            assertFalse(StateQueries.setDriveCompression(external, enabled = true))

            val unsupported = StateQueries.read(external, StateCategory.DRIVE, options)
            assertIs<VehicleError.InvalidArgument>(assertIs<VehicleResult.Failure>(unsupported.result).error)
            assertEquals(StateQueryCompressionFailure.UNSUPPORTED_VEHICLE, unsupported.compressionFailure)
            assertNull(unsupported.timeoutObservation)
            assertTrue(calls.isEmpty())
            assertSame(data, StateQueries.read(external, StateCategory.CHARGE, options).result)
            assertSame(data, StateQueries.read(external, StateCategory.DRIVE, options.withDriveCompression(false)).result)
            assertEquals(listOf<Pair<StateCategory, Duration?>>(StateCategory.CHARGE to 2.seconds, StateCategory.DRIVE to 2.seconds), calls)
        }

    @Test
    fun driveProbeUsesConfiguredDeadlineWithoutStartingASessionOrFallingBackToAnExternalVehicle() =
        runTest {
            val r = rig(config = TeslaBleConfig(commandTimeout = 2.seconds))
            val vehicle = r.connected()
            val external = ExternalVehicle(vehicle) { _, _ -> error("probe delegated to getState") }
            assertEquals("unavailable", StateQueries.probeDrive(external, true, null).outcome)
            assertEquals("error", StateQueries.probeDrive(vehicle, true, null).outcome)
            assertEquals(emptyList(), r.fake.received)
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT), 1.seconds))
            r.fake.script(infotainment, emptyList())
            val start = testTimeSource.markNow()
            assertEquals("timeout-no-response", StateQueries.probeDrive(vehicle, false, null).outcome)
            assertEquals(2.seconds, start.elapsedNow())
            assertEquals(1, r.fake.authenticatedPayloads(infotainment).size)
        }

    @Test
    fun driveProbeThroughSdkRecoversAfterMalformedAuthenticatedZlibOnTheSameLink() =
        runTest {
            val r = rig()
            val vehicle = r.connected()
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT), 1.seconds))

            fun compressed(hex: String) = listOf(FakeVehicle.ScriptedReply(payload = hex.decodeHex().toByteArray(), flags = 8))
            val valid = speedOneZlib
            r.fake.script(infotainment, compressed(valid.dropLast(2)), compressed(valid))
            assertEquals("invalid-zlib", StateQueries.probeDrive(vehicle, true, null).outcome)
            val report = StateQueries.probeDrive(vehicle, true, null)
            assertEquals("drive", report.outcome)
            assertEquals("car-server-response", report.wrapper)
            assertEquals(8, report.replyFlags)
            assertEquals(valid.decodeHex().size, report.payloadBytes)
            assertEquals(7, report.decodedBytes)
            assertEquals(
                listOf(18, 18),
                r.fake.received
                    .takeLast(2)
                    .map { it.flags },
            )
        }

    @Test
    fun externalVehicleTimeoutIsUnavailableAndForwardsItsArgumentsOnce() =
        runTest {
            val calls = mutableListOf<Pair<StateCategory, Duration?>>()
            val timedOut = VehicleResult.Uncertain(VehicleError.Timeout(afterSend = true))
            val external =
                ExternalVehicle(rig().connected()) { category, timeout ->
                    calls += category to timeout
                    timedOut
                }

            val report = StateQueries.read(external, StateCategory.DRIVE, StateQueryOptions.create(timeout = 8.seconds))

            assertSame(timedOut, report.result)
            assertEquals(StateQueryTimeoutObservation.Unavailable, report.timeoutObservation)
            assertEquals(listOf<Pair<StateCategory, Duration?>>(StateCategory.DRIVE to 8.seconds), calls)
        }

    @Test
    fun externalResultIsPreservedAndOnlyTimeoutsHaveObservations() =
        runTest {
            val marker = "route-field-test"
            val results =
                listOf(
                    VehicleResult.Success(VehicleData(drive_state = DriveState(active_route_destination = marker))),
                    VehicleResult.Failure(VehicleError.NoSession),
                    VehicleResult.Uncertain(VehicleError.BadResponse("malformed", mayHaveSucceeded = true)),
                    VehicleResult.Failure(VehicleError.Timeout(afterSend = false)),
                )
            val pending = ArrayDeque(results)
            val external =
                ExternalVehicle(rig().connected()) { category, timeout ->
                    assertEquals(StateCategory.DRIVE, category)
                    assertNull(timeout)
                    pending.removeFirst()
                }

            for (expected in results) {
                val report = StateQueries.read(external, StateCategory.DRIVE, StateQueryOptions.create())
                assertSame(expected, report.result)
                if (expected is VehicleResult.Failure && expected.error is VehicleError.Timeout) {
                    assertEquals(StateQueryTimeoutObservation.Unavailable, report.timeoutObservation)
                } else {
                    assertNull(report.timeoutObservation)
                }
                assertFalse(report.toString().contains(marker))
            }
            assertEquals(0, pending.size)
        }

    @Test
    fun externalCancellationPropagates() =
        runTest {
            val cancelled = CancellationException("caller cancelled")
            val external = ExternalVehicle(rig().connected()) { _, _ -> throw cancelled }

            val thrown =
                assertFailsWith<CancellationException> {
                    StateQueries.read(external, StateCategory.DRIVE, StateQueryOptions.create())
                }

            assertSame(cancelled, thrown)
        }

    @Test
    fun builtInStateQueryUsesConfigTimeoutAndDistinguishesBusyFromSilence() =
        runTest {
            val r = rig(config = TeslaBleConfig(commandTimeout = 2.seconds))
            val vehicle = r.connected()
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(timeout = 1.seconds))
            r.fake.dropNextReplies(1)
            val before = testTimeSource.markNow()

            val silent = StateQueries.read(vehicle, StateCategory.DRIVE, StateQueryOptions.create())

            assertEquals(2.seconds, before.elapsedNow())
            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(afterSend = true)), silent.result)
            assertEquals(StateQueryTimeoutObservation.NoResponseObserved, silent.timeoutObservation)

            r.fake.script(infotainment, listOf(FakeVehicle.ScriptedReply(fault = MessageFault_E.MESSAGEFAULT_ERROR_BUSY)))
            val busyStart = testTimeSource.markNow()
            val busy = StateQueries.read(vehicle, StateCategory.CLIMATE, StateQueryOptions.create(timeout = 1.milliseconds))

            assertEquals(1.milliseconds, busyStart.elapsedNow())
            assertEquals(VehicleResult.Failure(VehicleError.Timeout(afterSend = false)), busy.result)
            assertEquals(StateQueryTimeoutObservation.OtherResponseObserved, busy.timeoutObservation)
            assertEquals(2, r.fake.authenticatedPayloads(infotainment).size)
        }

    @Test
    @OptIn(InternalTeslableApi::class)
    fun reportedSizeFaultRequiresSpecificProviderEvidenceAndCountsCorrelatedReplies() =
        runTest {
            val badReplyTags =
                object : CryptoPrimitives by TestCrypto.primitives {
                    override fun aesGcmEncrypt(
                        key: ByteArray,
                        nonce: ByteArray,
                        plaintext: ByteArray,
                        aad: ByteArray,
                    ): AesGcmOutput {
                        val valid = TestCrypto.primitives.aesGcmEncrypt(key, nonce, plaintext, aad)
                        val tag = valid.tag
                        tag[0] = tag[0].inc()
                        return AesGcmOutput(valid.ciphertext, tag)
                    }
                }
            val r = rig(fake = FakeVehicle(crypto = badReplyTags, timeSource = testTimeSource))
            val vehicle = r.connected()
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(timeout = 1.seconds))
            val sizeFault = FakeVehicle.ScriptedReply(fault = MessageFault_E.MESSAGEFAULT_ERROR_RESPONSE_MTU_EXCEEDED)
            r.fake.script(infotainment, listOf(sizeFault, sizeFault))

            val report = StateQueries.read(vehicle, StateCategory.DRIVE, StateQueryOptions.create())

            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), report.result)
            if (TestCrypto.primitives is GcmTagVerifier) {
                val hint = assertIs<StateQueryTimeoutObservation.UnverifiedFault>(report.timeoutObservation)
                assertEquals(StateQueryReportedFault.RESPONSE_MTU_EXCEEDED, hint.reportedFault)
                assertEquals(2, hint.count)
            } else {
                assertEquals(StateQueryTimeoutObservation.OtherResponseObserved, report.timeoutObservation)
            }
        }

    @Test
    fun getStateUsesTheCommandTimeoutAndReturnsVehicleData() =
        // ADR-0010: timeout = null → TeslaBleConfig.commandTimeout. 넘겨준 시간은 그대로 쓴다
        runTest {
            val r = rig(config = TeslaBleConfig(commandTimeout = 2.seconds))
            val vehicle = r.connected()
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(timeout = 1.seconds))
            val data = VehicleData(drive_state = DriveState(speed = 0))
            r.fake.script(infotainment, listOf(FakeVehicle.infotainmentPayload(Response(vehicleData = data))))

            assertEquals(VehicleResult.Success(data), vehicle.getState(StateCategory.DRIVE))
            assertEquals(VehicleResult.Success(VehicleData()), vehicle.getState(StateCategory.CLIMATE))

            assertEquals(
                listOf(GetVehicleData(getDriveState = GetDriveState()), GetVehicleData(getClimateState = GetClimateState())),
                r.fake.authenticatedPayloads(infotainment).map(::selector),
            )

            r.fake.sleep(setOf(infotainment))
            val timedOut = VehicleResult.Uncertain(VehicleError.Timeout(afterSend = true))
            val sentBefore = r.fake.received.size
            val byConfig = testTimeSource.markNow()
            assertEquals(timedOut, vehicle.getState(StateCategory.CHARGE))
            assertEquals(2.seconds, byConfig.elapsedNow())
            val byArgument = testTimeSource.markNow()
            assertEquals(timedOut, vehicle.getState(StateCategory.CHARGE, timeout = 300.milliseconds))
            assertEquals(300.milliseconds, byArgument.elapsedNow())
            assertEquals(sentBefore + 2, r.fake.received.size) // 조회마다 프레임 하나: 다시 보내지도 깨우지도 않는다
        }

    @Test
    fun noSessionResultReconcilesTheInfotainmentStatus() =
        // SDD "세션 표시": 사건이 유실돼도 NoSession 결과가 표시를 맞춘다. TeslaBle로 연결하면 사건이 명령보다 먼저 수집되어 이 보정을 볼 수 없다
        // (TeslaBleTest.noSessionResultKeepsAnUnreadyDomainNone). 복원됐다고 표시만 하고 실제 세션은 없는 차량을 직접 만들어 사건이 없는 상태를 재현한다
        runTest {
            val fake = FakeVehicle(timeSource = testTimeSource)
            val transport = fake.transport()
            val key = FakeVehicleKeyStore().key()
            val dispatcher = Dispatcher(transport, key, TestCrypto.primitives, TestCrypto.random, backgroundScope, testTimeSource)
            val session = VehicleSession(dispatcher)
            session.connect()

            fun restoredVehicle() =
                DefaultVehicle(
                    fake.vin,
                    hasKey = true,
                    transport,
                    session,
                    restored = VehicleDomain.ALL,
                    backgroundScope,
                    TeslaBleConfig(),
                    broadcasts = dispatcher.plainBroadcasts,
                )
            val vehicle = restoredVehicle()
            val cached = SessionStatus.Ready(fromCache = true)
            assertEquals(cached, vehicle.sessions.value[VehicleDomain.INFOTAINMENT])

            assertEquals(VehicleResult.Failure(VehicleError.NoSession), vehicle.getState(StateCategory.CHARGE))

            assertEquals(SessionStatus.None, vehicle.sessions.value[VehicleDomain.INFOTAINMENT])
            assertEquals(cached, vehicle.sessions.value[VehicleDomain.VCSEC]) // 조회한 도메인만 맞춘다

            val observed = restoredVehicle()
            assertEquals(cached, observed.sessions.value[VehicleDomain.INFOTAINMENT])
            val report = StateQueries.read(observed, StateCategory.CHARGE, StateQueryOptions.create())
            assertEquals(VehicleResult.Failure(VehicleError.NoSession), report.result)
            assertNull(report.timeoutObservation)
            assertEquals(SessionStatus.None, observed.sessions.value[VehicleDomain.INFOTAINMENT])
            assertEquals(cached, observed.sessions.value[VehicleDomain.VCSEC])
            assertEquals(emptyList(), fake.received) // 세션을 시작하지 않는다
        }

    @Test
    fun staleCachedInfotainmentSessionEndsInNoSessionAndStartSessionRecovers() =
        // TeslaBleTest.staleCacheTurnsTheDomainBackToNone의 Infotainment 경로(SendWithRetry): 다른 차량 키로 저장된 캐시
        runTest {
            val cache = RecordingSessionCache()
            val other = rig(fake = FakeVehicle(vehicleKey = TestCrypto.goKnownVerifierKey(), timeSource = testTimeSource), cache = cache)
            val first = other.connected()
            assertIs<VehicleResult.Success<Unit>>(first.startSession(timeout = 1.seconds))
            first.disconnect()
            val r = rig(cache = cache)
            val vehicle = r.connected()
            assertEquals(SessionStatus.Ready(fromCache = true), vehicle.sessions.value[VehicleDomain.INFOTAINMENT])

            assertEquals(VehicleResult.Failure(VehicleError.NoSession), vehicle.getState(StateCategory.CHARGE))

            assertEquals(SessionStatus.None, vehicle.sessions.value[VehicleDomain.INFOTAINMENT])
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(setOf(VehicleDomain.INFOTAINMENT), timeout = 1.seconds))
            assertIs<VehicleResult.Success<VehicleData>>(vehicle.getState(StateCategory.CHARGE))
        }
}
