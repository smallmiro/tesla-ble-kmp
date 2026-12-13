package dev.mirolab.teslable.application.infotainment

import com.tesla.generated.carserver.vehicle.ChargeState
import com.tesla.generated.carserver.vehicle.DriveState
import com.tesla.generated.carserver.vehicle.VehicleData
import com.tesla.generated.universalmessage.Domain
import com.tesla.generated.universalmessage.MessageFault_E
import com.tesla.generated.universalmessage.MessageStatus
import com.tesla.generated.universalmessage.OperationStatus_E
import com.tesla.generated.universalmessage.RoutableMessage
import dev.mirolab.teslable.InternalTeslableApi
import dev.mirolab.teslable.application.dispatcher.Dispatcher
import dev.mirolab.teslable.application.dispatcher.DispatcherHarness
import dev.mirolab.teslable.application.dispatcher.dispatcherHarness
import dev.mirolab.teslable.application.dispatcher.encode
import dev.mirolab.teslable.application.dispatcher.replyTo
import dev.mirolab.teslable.application.vehicle.VehicleSession
import dev.mirolab.teslable.model.StateCategory
import dev.mirolab.teslable.model.VehicleError
import dev.mirolab.teslable.model.VehicleResult
import dev.mirolab.teslable.model.toResult
import dev.mirolab.teslable.port.GcmTagVerifier
import dev.mirolab.teslable.protocol.RequestHash
import dev.mirolab.teslable.testing.TestCrypto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

@OptIn(InternalTeslableApi::class, ExperimentalCoroutinesApi::class)
class CompressedDriveQueryTest {
    private val domain = Domain.DOMAIN_INFOTAINMENT
    private val wrapped = "12052a03b00601".decodeHex().toByteArray()
    private val zlib = "789c1362d562dec0c60800039e00fc".decodeHex().toByteArray()
    private val neverInflate: (ByteArray, Int) -> ProbeInflation = { _, _ -> error("unexpected inflater call") }

    private suspend fun DispatcherHarness.connect(): InfotainmentCommands {
        val session = VehicleSession(dispatcher)
        assertIs<VehicleResult.Success<Unit>>(session.startSession(timeout = 1.seconds))
        return session.infotainment
    }

    private fun DispatcherHarness.encrypt(
        request: RoutableMessage,
        plain: RoutableMessage,
    ): RoutableMessage = fake.verifier(domain).encryptResponse(plain, assertNotNull(RequestHash.of(request)), 1u)

    @Test
    fun disabledDriveReadRejectsAFlaggedPayloadEvenWhenOuterWaitOrParseableBytesSuggestOtherwise() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val request = h.fake.received.last()
            assertEquals(2, request.flags)
            val flagged = replyTo(request, wrapped).copy(flags = 8)
            val outerWait = MessageStatus(operation_status = OperationStatus_E.OPERATIONSTATUS_WAIT)
            h.transport.deliver(encode(h.encrypt(request, flagged).copy(signedMessageStatus = outerWait)))
            val report = query.await()
            assertIs<VehicleError.BadResponse>(assertIs<VehicleResult.Uncertain>(report.result).error)
            assertEquals(StatePayloadFailure.UNEXPECTED_COMPRESSION, report.decodingFailure)
            assertEquals(1, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun authenticatedFaultPrecedesAnUnexpectedCompressionFlagAndOuterWait() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getStateObserved(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val request = h.fake.received.last()
            val mtu = MessageFault_E.MESSAGEFAULT_ERROR_RESPONSE_MTU_EXCEEDED
            val fault = MessageStatus(signed_message_fault = mtu)
            val flagged = replyTo(request, wrapped).copy(flags = 8, signedMessageStatus = fault)
            val signed = h.encrypt(request, flagged)
            val outerWait = fault.copy(operation_status = OperationStatus_E.OPERATIONSTATUS_WAIT)
            h.transport.deliver(encode(signed.copy(signedMessageStatus = outerWait)))
            val report = query.await()
            assertEquals(VehicleError.ProtocolFault(mtu).toResult(), report.result)
            assertNull(report.decodingFailure)
            assertEquals(1, h.fake.authenticatedPayloads(domain).size)
        }

    private suspend fun TestScope.readReply(
        h: DispatcherHarness,
        commands: InfotainmentCommands,
        payload: ByteArray,
        flags: Int,
        inflate: (ByteArray, Int) -> ProbeInflation = neverInflate,
    ): ObservedStateQuery {
        h.fake.script(domain, emptyList())
        val query = async { commands.getDriveStateCompressed(1.seconds, inflate) }
        runCurrent()
        val request = h.fake.received.last()
        assertEquals(0x12, request.flags)
        val reply = replyTo(request, payload).copy(flags = flags)
        h.transport.deliver(encode(h.encrypt(request, reply)))
        return query.await()
    }

    @Test
    fun unverifiedCompressionFlagCannotTerminateAnOrdinaryRead() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getState(StateCategory.DRIVE, 1.seconds) }
            runCurrent()
            val request = h.fake.received.last()
            val reply = replyTo(request, wrapped)
            h.transport.deliver(encode(reply.copy(flags = 8)))
            h.transport.deliver(encode(h.encrypt(request, reply)))
            assertEquals(VehicleResult.Success(VehicleData(drive_state = DriveState(speed = 1))), query.await())
            assertEquals(1, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun compressedAndUncompressedResponsesReturnTheSameDriveStateOnOneConnection() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            val expected = VehicleResult.Success(VehicleData(drive_state = DriveState(speed = 1)))
            val compressed =
                readReply(h, commands, zlib, 8) { bytes, limit ->
                    assertContentEquals(zlib, bytes)
                    assertEquals(16_384, limit)
                    ProbeInflation.Complete(wrapped)
                }
            assertEquals(expected, compressed.result)
            assertNull(compressed.decodingFailure)
            assertEquals(expected, readReply(h, commands, wrapped, 0).result)
            assertEquals(2, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun plaintextAndInvalidAuthenticationCannotRevealDataOrCauseARetry() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList())
            val query = async { commands.getDriveStateCompressed(1.seconds, neverInflate) }
            runCurrent()
            val request = h.fake.received.last()
            val fakeBusy = MessageStatus(signed_message_fault = MessageFault_E.MESSAGEFAULT_ERROR_BUSY)
            val plain = replyTo(request, wrapped)
            h.transport.deliver(encode(plain.copy(signedMessageStatus = fakeBusy)))
            h.transport.deliver(encode(plain))
            h.transport.deliver(encode(plain.copy(flags = 8)))
            val signed = h.encrypt(request, plain)
            h.transport.deliver(encode(signed.copy(flags = 8)))
            h.transport.deliver(encode(signed.copy(signedMessageStatus = fakeBusy)))
            val report = query.await()
            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), report.result)
            assertTrue(report.observedResponse)
            assertNull(report.decodingFailure)
            assertEquals(1, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun onlyAVerifiedSizeFaultTerminatesTheCallAndUnverifiedObservationsKeepProviderPrecision() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            val mtu = MessageFault_E.MESSAGEFAULT_ERROR_RESPONSE_MTU_EXCEEDED
            val status = MessageStatus(signed_message_fault = mtu)
            for (authenticated in listOf(false, true)) {
                h.fake.script(domain, emptyList())
                val query = async { commands.getDriveStateCompressed(1.seconds, neverInflate) }
                runCurrent()
                val request = h.fake.received.last()
                val signed = h.encrypt(request, replyTo(request, byteArrayOf()).copy(signedMessageStatus = status))
                if (authenticated) {
                    h.transport.deliver(encode(signed))
                    assertEquals(VehicleError.ProtocolFault(mtu).toResult(), query.await().result)
                } else {
                    val sig = assertNotNull(signed.signature_data)
                    val gcm = assertNotNull(sig.AES_GCM_Response_data)
                    val missingTag = sig.copy(AES_GCM_Response_data = gcm.copy(tag = ByteString.EMPTY))
                    h.transport.deliver(encode(signed.copy(signature_data = missingTag)))
                    h.transport.deliver(encode(signed.copy(flags = signed.flags xor 8)))
                    val report = query.await()
                    assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), report.result)
                    assertTrue(report.observedResponse)
                    assertEquals(if (TestCrypto.primitives is GcmTagVerifier) 1 else 0, report.unverifiedMtuFaultCount)
                }
            }
            assertEquals(2, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun authenticatedBusyRetriesWithTheSameFlagsAndUnsignedOuterWaitCannotCauseARetry() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            h.fake.script(domain, emptyList(), emptyList())
            val query = async { commands.getDriveStateCompressed(1.seconds, neverInflate) }
            runCurrent()
            val first = h.fake.received.last()
            val busy = MessageStatus(signed_message_fault = MessageFault_E.MESSAGEFAULT_ERROR_BUSY)
            val transient = h.encrypt(first, replyTo(first, byteArrayOf()).copy(signedMessageStatus = busy))
            h.transport.deliver(encode(transient))
            advanceTimeBy(2.milliseconds)
            runCurrent()
            val second = h.fake.received.last()
            assertTrue(second.uuid != first.uuid)
            assertEquals(0x12, first.flags)
            assertEquals(0x12, second.flags)
            // Only signed_message_fault is authenticated from MessageStatus.
            val wait = MessageStatus(operation_status = OperationStatus_E.OPERATIONSTATUS_WAIT)
            val valid = h.encrypt(second, replyTo(second, wrapped))
            h.transport.deliver(encode(valid.copy(signedMessageStatus = wait)))
            assertEquals(VehicleResult.Success(VehicleData(drive_state = DriveState(speed = 1))), query.await().result)
            assertEquals(2, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun decodeErrorsAreTypedAndTheNextReadStillWorks() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            val cases =
                listOf(
                    ProbeInflation.Invalid to StatePayloadFailure.INVALID_ZLIB,
                    ProbeInflation.TooLarge to StatePayloadFailure.SIZE_LIMIT,
                    ProbeInflation.Complete(ByteArray(16_385)) to StatePayloadFailure.SIZE_LIMIT,
                    ProbeInflation.Complete(byteArrayOf(0x80.toByte())) to StatePayloadFailure.INVALID_RESPONSE,
                )
            for ((inflation, failure) in cases) {
                val report = readReply(h, commands, zlib, 8) { _, _ -> inflation }
                assertIs<VehicleError.BadResponse>(assertIs<VehicleResult.Uncertain>(report.result).error)
                assertEquals(failure, report.decodingFailure)
            }
            assertEquals(VehicleResult.Success(VehicleData(drive_state = DriveState(speed = 1))), readReply(h, commands, wrapped, 0).result)
            assertEquals(cases.size + 1, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun decodeTimeCountsAgainstTheSameQueryDeadline() =
        runTest {
            val h = dispatcherHarness(start = false)
            val clock = TestTimeSource()
            val dispatcher =
                Dispatcher(h.transport, TestCrypto.clientKey(), TestCrypto.primitives, TestCrypto.random, backgroundScope, clock)
            dispatcher.start()
            val session = VehicleSession(dispatcher)
            assertIs<VehicleResult.Success<Unit>>(session.startSession(timeout = 1.seconds))
            val result =
                readReply(h, session.infotainment, zlib, 8) { _, _ ->
                    clock += 1.seconds
                    ProbeInflation.Complete(wrapped)
                }
            assertEquals(VehicleResult.Uncertain(VehicleError.Timeout(true)), result.result)
            assertTrue(result.observedResponse)
            assertNull(result.decodingFailure)
        }

    @Test
    fun validatedWrapperReturnsAnyPresentVehicleDataAndPreservesApplicationRejection() =
        runTest {
            val h = dispatcherHarness()
            val commands = h.connect()
            for (flags in listOf(0, 8)) {
                suspend fun read(hex: String): ObservedStateQuery {
                    val bytes = hex.decodeHex().toByteArray()
                    return readReply(h, commands, if (flags == 0) bytes else zlib, flags) { _, _ -> ProbeInflation.Complete(bytes) }
                }
                assertEquals(StatePayloadFailure.INVALID_RESPONSE, read("2a03b00601").decodingFailure)
                assertEquals(StatePayloadFailure.INVALID_RESPONSE, read("0a02080212052a03b00601").decodingFailure)
                assertEquals(VehicleResult.Success(VehicleData()), read("1200").result)
                assertEquals(VehicleResult.Success(VehicleData(charge_state = ChargeState())), read("12021a00").result)
                val mixed = VehicleData(charge_state = ChargeState(), drive_state = DriveState(), unknownFields = "a00607".decodeHex())
                assertEquals(VehicleResult.Success(mixed), read("12071a002a00a00607").result)
                assertEquals(VehicleResult.Success(VehicleData(drive_state = DriveState())), read("12022a00").result)
                val rejected = read("0a020801")
                assertIs<VehicleError.InfotainmentRejected>(assertIs<VehicleResult.Failure>(rejected.result).error)
                assertNull(rejected.decodingFailure)
            }
        }
}
