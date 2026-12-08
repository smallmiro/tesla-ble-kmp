package dev.mirolab.teslable.application.infotainment

import com.tesla.generated.carserver.vehicle.VehicleData
import com.tesla.generated.universalmessage.Destination
import com.tesla.generated.universalmessage.Domain
import com.tesla.generated.universalmessage.MessageFault_E
import com.tesla.generated.universalmessage.MessageStatus
import com.tesla.generated.universalmessage.RoutableMessage
import dev.mirolab.teslable.InternalTeslableApi
import dev.mirolab.teslable.application.dispatcher.CounterReservation
import dev.mirolab.teslable.application.dispatcher.Dispatcher
import dev.mirolab.teslable.application.dispatcher.DispatcherHarness
import dev.mirolab.teslable.application.dispatcher.dispatcherHarness
import dev.mirolab.teslable.application.dispatcher.encode
import dev.mirolab.teslable.application.dispatcher.replyTo
import dev.mirolab.teslable.application.vehicle.VehicleSession
import dev.mirolab.teslable.model.PublicKeyBytes
import dev.mirolab.teslable.model.StateCategory
import dev.mirolab.teslable.model.VehicleError
import dev.mirolab.teslable.model.VehicleResult
import dev.mirolab.teslable.port.EcdhPrivateKey
import dev.mirolab.teslable.port.GcmTagVerifier
import dev.mirolab.teslable.protocol.RequestHash
import dev.mirolab.teslable.testing.FakeVehicle
import dev.mirolab.teslable.testing.TestCrypto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(InternalTeslableApi::class, ExperimentalCoroutinesApi::class)
class ObservedStateQueryTest {
    private val domain = Domain.DOMAIN_INFOTAINMENT
    private val mtu = MessageFault_E.MESSAGEFAULT_ERROR_RESPONSE_MTU_EXCEEDED
    private val busy = MessageFault_E.MESSAGEFAULT_ERROR_BUSY
    private val expectedHints = if (TestCrypto.primitives is GcmTagVerifier) 1 else 0

    private suspend fun DispatcherHarness.connect(): InfotainmentCommands {
        val vehicle = VehicleSession(dispatcher)
        assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(timeout = 1.seconds))
        return vehicle.infotainment
    }

    private fun DispatcherHarness.reply(
        request: RoutableMessage,
        fault: MessageFault_E = mtu,
    ): RoutableMessage {
        val plain = replyTo(request, byteArrayOf()).copy(signedMessageStatus = MessageStatus(signed_message_fault = fault))
        return fake.verifier(domain).encryptResponse(plain, assertNotNull(RequestHash.of(request)), counter = 1u)
    }

    // The reported fault remains present, but the received flags differ from those authenticated in the reply.
    private fun RoutableMessage.withMismatchedTag(): RoutableMessage = copy(flags = flags xor 2)

    private fun RoutableMessage.withMissingTag(): RoutableMessage {
        val sig = assertNotNull(signature_data)
        val data = assertNotNull(sig.AES_GCM_Response_data)
        return copy(signature_data = sig.copy(AES_GCM_Response_data = data.copy(tag = ByteString.EMPTY)))
    }

    @Test
    fun silenceAfterWriteHasNoMatchedResponse() =
        runTest {
            val h = dispatcherHarness()
            val session = VehicleSession(h.dispatcher)
            assertIs<VehicleResult.Success<Unit>>(session.startSession(timeout = 1.seconds))
            h.fake.script(Domain.DOMAIN_INFOTAINMENT, emptyList())

            val report = session.infotainment.getStateObserved(StateCategory.DRIVE, 1.seconds)

            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(afterSend = true)), report.result)
            assertFalse(report.observedResponse)
            assertEquals(0, report.unverifiedMtuFaultCount)
            assertEquals(1, h.fake.authenticatedPayloads(Domain.DOMAIN_INFOTAINMENT).size)
        }

    @Test
    fun correlatedFaultsDuringWriteStayWithTheirOwnCallAndCountDuplicates() =
        runTest {
            val h = dispatcherHarness(start = false)
            // Observe with the production default NoOp logger.
            val dispatcher =
                Dispatcher(h.transport, TestCrypto.clientKey(), TestCrypto.primitives, TestCrypto.random, backgroundScope, testTimeSource)
            dispatcher.start()
            val vehicle = VehicleSession(dispatcher)
            assertIs<VehicleResult.Success<Unit>>(vehicle.startSession(timeout = 1.seconds))
            val commands = vehicle.infotainment
            h.fake.script(domain, emptyList(), emptyList())
            h.transport.writeGate = CompletableDeferred()
            val drive = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val driveRequest = h.fake.received.last()
            val charge = async { commands.getStateObserved(StateCategory.CHARGE, 1.seconds) }
            runCurrent()
            val invalid = h.reply(driveRequest).withMismatchedTag()
            repeat(2) { assertTrue(h.transport.deliver(encode(invalid))) }

            val observed = drive.await()
            val silent = charge.await()

            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), observed.result)
            assertEquals(silent.result, observed.result)
            assertTrue(observed.observedResponse)
            assertEquals(2 * expectedHints, observed.unverifiedMtuFaultCount)
            assertFalse(silent.observedResponse)
            assertEquals(0, silent.unverifiedMtuFaultCount)
            assertEquals(0, dispatcher.pendingCount())
            assertEquals(2, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun earlierHintSurvivesAuthenticatedBusyAndBackoffExpiry() =
        runTest {
            val h = dispatcherHarness(retryInterval = 1.seconds)
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 100.milliseconds) }
            runCurrent()
            val request = h.fake.received.last()
            h.transport.deliver(encode(h.reply(request).withMismatchedTag()))
            h.transport.deliver(encode(h.reply(request, busy)))

            val report = query.await()

            assertEquals(VehicleResult.Failure(VehicleError.Timeout(false)), report.result)
            assertTrue(report.observedResponse)
            assertEquals(expectedHints, report.unverifiedMtuFaultCount)
            assertEquals(1, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun malformedTagIsObservedWithoutAHint() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val reply = h.reply(h.fake.received.last())
            h.transport.deliver(encode(reply.withMissingTag()))
            val report = query.await()
            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), report.result)
            assertTrue(report.observedResponse)
            assertEquals(0, report.unverifiedMtuFaultCount)
        }

    @Test
    fun unlistedFaultWithMismatchedTagIsObservedWithoutAHint() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            h.transport.deliver(encode(h.reply(h.fake.received.last(), busy).withMismatchedTag()))
            val report = query.await()
            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), report.result)
            assertTrue(report.observedResponse)
            assertEquals(0, report.unverifiedMtuFaultCount)
        }

    @Test
    fun requestRegisteredAfterReceiverReplacementDuringReservationObservesItsReply() =
        runTest { checkReplyAfterReservation(startBeforeRegistration = true) }

    @Test
    fun requestRegisteredBetweenReceiverLifetimesCanObserveItsReplyAfterStart() =
        runTest { checkReplyAfterReservation(startBeforeRegistration = false) }

    private suspend fun TestScope.checkReplyAfterReservation(startBeforeRegistration: Boolean) {
        val h = dispatcherHarness()
        val commands = h.connect()
        val reserving = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        h.dispatcher.counterReservation =
            CounterReservation {
                reserving.complete(Unit)
                release.await()
                CounterReservation.Outcome.NOT_RESERVED
            }
        h.fake.script(domain, emptyList())
        val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
        reserving.await()
        assertEquals(0, h.dispatcher.pendingCount())
        h.dispatcher.stop()
        if (startBeforeRegistration) h.dispatcher.start()
        release.complete(Unit)
        runCurrent()
        assertEquals(1, h.dispatcher.pendingCount())
        if (!startBeforeRegistration) h.dispatcher.start()

        val reply = h.reply(h.fake.received.last())
        h.transport.deliver(encode(reply.withMissingTag()))
        val report = query.await()
        assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), report.result)
        assertTrue(report.observedResponse)
        assertEquals(0, report.unverifiedMtuFaultCount)
        assertEquals(1, h.fake.authenticatedPayloads(domain).size)
    }

    @Test
    fun retryRegisteredOnReplacementReceiverObservesOnlyItsOwnFrames() =
        runTest {
            val h = dispatcherHarness(retryInterval = 100.milliseconds)
            val commands = h.connect()
            h.fake.script(domain, listOf(FakeVehicle.ScriptedReply(fault = busy)), emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val first = h.fake.received.last()
            h.dispatcher.stop()
            h.dispatcher.start()
            advanceTimeBy(100.milliseconds)
            runCurrent()
            val second = h.fake.received.last()
            assertTrue(first.uuid != second.uuid)
            h.transport.deliver(encode(h.reply(first).withMismatchedTag()))
            h.transport.deliver(encode(h.reply(second).withMismatchedTag()))

            val report = query.await()
            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), report.result)
            assertTrue(report.observedResponse)
            assertEquals(expectedHints, report.unverifiedMtuFaultCount)
            assertEquals(2, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun receiverReplacementDoesNotAttributeAnotherConnectionsFrames() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val reply = h.reply(h.fake.received.last()).withMismatchedTag()

            h.dispatcher.stop()
            h.dispatcher.start()
            assertTrue(h.transport.deliver(encode(reply)))
            val report = query.await()

            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), report.result)
            assertFalse(report.observedResponse)
            assertEquals(0, report.unverifiedMtuFaultCount)
        }

    @Test
    fun authenticatedFaultAfterBadTagUsesOriginalResult() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val genuine = h.reply(h.fake.received.last())
            h.transport.deliver(encode(genuine.withMismatchedTag()))
            h.transport.deliver(encode(genuine))

            val report = query.await()
            assertEquals(VehicleResult.Uncertain(VehicleError.ProtocolFault(mtu)), report.result)
            assertFalse(report.observedResponse)
            assertEquals(0, report.unverifiedMtuFaultCount)
            assertEquals(1, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun cancelledAttemptCannotContributeToFollowingRead() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList(), emptyList())
            val old = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val late = h.reply(h.fake.received.last()).withMismatchedTag()
            old.cancelAndJoin()
            assertTrue(old.isCancelled)
            assertEquals(0, h.dispatcher.pendingCount())

            val next = async { commands.getStateObserved(StateCategory.CHARGE, 1.seconds) }
            runCurrent()
            assertTrue(h.transport.deliver(encode(late)))
            val report = next.await()
            assertFalse(report.observedResponse)
            assertEquals(0, report.unverifiedMtuFaultCount)
        }

    @Test
    fun sessionLostAfterRequestAllowsObservationOnly() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val encrypted = h.reply(h.fake.received.last())
            assertNotNull(h.dispatcher.session(domain)).invalidate()
            assertTrue(h.transport.deliver(encode(encrypted)))
            val received = query.await()
            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), received.result)
            assertTrue(received.observedResponse)
            assertEquals(0, received.unverifiedMtuFaultCount)

            val unsent = commands.getStateObserved(StateCategory.DRIVE, 1.seconds)
            assertEquals(VehicleResult.Failure(VehicleError.NoSession), unsent.result)
            assertFalse(unsent.observedResponse)
        }

    @Test
    fun untaggedBusyIsOnlyAnObservedResponseWhenRetryWaitExpires() =
        runTest {
            val h = dispatcherHarness(retryInterval = 1.seconds)
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 100.milliseconds) }
            runCurrent()
            val request = h.fake.received.last()
            val plain = replyTo(request, byteArrayOf()).copy(signedMessageStatus = MessageStatus(signed_message_fault = busy))
            assertTrue(h.transport.deliver(encode(plain)))
            val report = query.await()
            assertEquals(VehicleResult.Failure(VehicleError.Timeout(false)), report.result)
            assertTrue(report.observedResponse)
            assertEquals(0, report.unverifiedMtuFaultCount)
        }

    @Test
    fun validReplyAfterBadTagWinsAndDiscardsTimeoutEvidence() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val request = h.fake.received.last()
            assertTrue(h.transport.deliver(encode(h.reply(request).withMismatchedTag())))
            val ok = h.reply(request, MessageFault_E.MESSAGEFAULT_ERROR_NONE)
            assertTrue(h.transport.deliver(encode(ok)))
            val report = query.await()
            assertEquals(VehicleResult.Success(VehicleData()), report.result)
            assertFalse(report.observedResponse)
            assertEquals(0, report.unverifiedMtuFaultCount)
        }

    @Test
    fun matchedFrameStillUnderSessionVerificationAtDeadlineIsOtherObserved() =
        runTest {
            val delegate = TestCrypto.clientKey()
            var pause = false
            val release = CompletableDeferred<Unit>()
            val key =
                object : EcdhPrivateKey by delegate {
                    override suspend fun sharedX(peer: PublicKeyBytes): ByteArray {
                        if (pause) release.await()
                        return delegate.sharedX(peer)
                    }
                }
            val h = dispatcherHarness(privateKey = key)
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val request = h.fake.received.last()
            assertNotNull(h.dispatcher.session(domain)).invalidate()
            pause = true
            val sessionInfo = h.fake.verifier(domain).setSessionInfo(request.uuid.toByteArray(), replyTo(request, byteArrayOf()))
            assertTrue(h.transport.deliver(encode(sessionInfo)))
            val report = query.await()
            release.complete(Unit)
            runCurrent()

            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), report.result)
            assertTrue(report.observedResponse)
            assertEquals(0, report.unverifiedMtuFaultCount)
        }

    @Test
    fun mismatchedRoutingFieldsDoNotContributeEvenWhenTheFrameReportsASizeFault() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val invalid = h.reply(h.fake.received.last()).withMismatchedTag()
            val other = ByteArray(16) { 7 }.toByteString()
            h.transport.deliver(encode(invalid.copy(request_uuid = other)))
            h.transport.deliver(encode(invalid.copy(to_destination = Destination(routing_address = other))))
            h.transport.deliver(encode(invalid.copy(from_destination = Destination(domain = Domain.DOMAIN_VEHICLE_SECURITY))))
            val report = query.await()
            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), report.result)
            assertFalse(report.observedResponse)
            assertEquals(0, report.unverifiedMtuFaultCount)
        }

    @Test
    fun authenticatedDecodeFailureEndsTheCallAndNextQuerySucceeds() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList(), emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val request = h.fake.received.last()
            val malformed = replyTo(request, byteArrayOf(0x80.toByte()))
            h.transport.deliver(encode(h.fake.verifier(domain).encryptResponse(malformed, assertNotNull(RequestHash.of(request)), 1u)))
            val report = query.await()
            assertIs<VehicleError.BadResponse>(assertIs<VehicleResult.Uncertain>(report.result).error)
            assertFalse(report.observedResponse)
            assertEquals(0, report.unverifiedMtuFaultCount)

            val next = async { commands.getStateObserved(StateCategory.CHARGE, 1.seconds) }
            runCurrent()
            h.transport.deliver(encode(h.reply(h.fake.received.last(), MessageFault_E.MESSAGEFAULT_ERROR_NONE)))
            assertEquals(VehicleResult.Success(VehicleData()), next.await().result)
        }
}
