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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import okio.ByteString.Companion.decodeHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** FR-033: 공개 `Vehicle.getState`. 응답 해석과 실패 경로는 `:application`의 `GetStateTest`·`GetStateFailureTest`가 고정하고, 여기서는 파사드의 몫만 본다. */
@OptIn(ExperimentalCoroutinesApi::class)
class VehicleStateTest {
    private val infotainment = Domain.DOMAIN_INFOTAINMENT

    private class Rig(
        val fake: FakeVehicle,
        val keys: FakeVehicleKeyStore,
        val ble: TeslaBle,
    )

    private fun TestScope.rig(
        config: TeslaBleConfig = TeslaBleConfig(),
        fake: FakeVehicle = FakeVehicle(timeSource = testTimeSource),
        cache: RecordingSessionCache = RecordingSessionCache(),
    ): Rig {
        val keys = FakeVehicleKeyStore()
        val ble =
            TeslaBle(
                transports = FakeTransportFactory(fake),
                keys = keys,
                sessionCache = cache,
                crypto = TestCrypto.primitives,
                random = TestCrypto.random,
                config = config,
                timeSource = testTimeSource,
                vehicleScope = { CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job])) },
            )
        return Rig(fake, keys, ble)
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
            val valid = "789c1362d562dec0c60800039e00fc"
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
