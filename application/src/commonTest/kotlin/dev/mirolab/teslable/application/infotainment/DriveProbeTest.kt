package dev.mirolab.teslable.application.infotainment

import com.tesla.generated.universalmessage.Domain
import com.tesla.generated.universalmessage.MessageFault_E
import com.tesla.generated.universalmessage.MessageStatus
import com.tesla.generated.universalmessage.RoutableMessage
import dev.mirolab.teslable.InternalTeslableApi
import dev.mirolab.teslable.application.dispatcher.dispatcherHarness
import dev.mirolab.teslable.application.dispatcher.encode
import dev.mirolab.teslable.application.dispatcher.replyTo
import dev.mirolab.teslable.application.vehicle.VehicleSession
import dev.mirolab.teslable.model.VehicleResult
import dev.mirolab.teslable.protocol.RequestHash
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.decodeHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds

@OptIn(InternalTeslableApi::class, ExperimentalCoroutinesApi::class)
class DriveProbeTest {
    @Test
    fun switchesFlagsOnTheSameSessionAndAcceptsOnlyAuthenticatedDriveData() =
        runTest {
            val h = dispatcherHarness()
            val session = VehicleSession(h.dispatcher)
            val domain = Domain.DOMAIN_INFOTAINMENT
            assertIs<VehicleResult.Success<Unit>>(session.startSession(timeout = 1.seconds))
            val wrapped = "12052a03b00601".decodeHex().toByteArray()
            val modes = listOf(false to false, true to true, true to false)
            for ((enabled, compressed) in modes) {
                h.fake.script(domain, emptyList())
                val query =
                    async {
                        session.infotainment.probeDrive(enabled, 1.seconds) { input, _ ->
                            assertEquals("789c1362d562dec0c60800039e00fc".decodeHex().toByteArray().toList(), input.toList())
                            ProbeInflation.Complete(wrapped)
                        }
                    }
                runCurrent()
                val request = h.fake.received.last()
                assertEquals(if (enabled) 18 else 2, request.flags)
                val payload = if (compressed) "789c1362d562dec0c60800039e00fc".decodeHex().toByteArray() else wrapped
                val plain = replyTo(request, payload).copy(flags = if (compressed) 8 else 0)
                h.transport.deliver(encode(replyTo(request, byteArrayOf())))
                val encrypted = h.fake.verifier(domain).encryptResponse(plain, assertNotNull(RequestHash.of(request)), 1u)
                val unverified =
                    encrypted.copy(
                        signedMessageStatus = MessageStatus(signed_message_fault = MessageFault_E.MESSAGEFAULT_ERROR_RESPONSE_MTU_EXCEEDED),
                    )
                h.transport.deliver(encode(unverified))
                h.transport.deliver(encode(encrypted))
                val report = query.await()
                assertEquals("drive", report.outcome)
                assertEquals(1, report.unverifiedMtuFaults)
                assertEquals("car-server-response", report.wrapper)
                assertEquals(plain.flags, report.replyFlags)
                assertEquals(payload.size, report.payloadBytes)
                assertEquals(wrapped.size, report.decodedBytes)
            }
            assertEquals(3, h.fake.authenticatedPayloads(domain).size)
        }

    @Test
    fun deadlineBeforeFirstWriteIsDistinctFromSilenceAfterSend() =
        runTest {
            val h = dispatcherHarness()
            val session = VehicleSession(h.dispatcher)
            assertIs<VehicleResult.Success<Unit>>(session.startSession(timeout = 1.seconds))
            val initialWrites = h.transport.writesInvoked
            h.transport.preWriteGate = CompletableDeferred()
            val before = session.infotainment.probeDrive(true, 1.seconds, neverInflate)
            assertEquals("timeout-before-send", before.outcome)
            assertEquals(initialWrites, h.transport.writesInvoked)
            assertEquals(-1, before.replyFlags)
            assertEquals(0, before.unverifiedMtuFaults)

            h.transport.preWriteGate = null
            h.fake.script(Domain.DOMAIN_INFOTAINMENT, emptyList())
            val after = session.infotainment.probeDrive(true, 1.seconds, neverInflate)
            assertEquals("timeout-no-response", after.outcome)
            assertEquals(initialWrites + 1, h.transport.writesInvoked)
            assertEquals(-1, after.replyFlags)
        }

    @Test
    fun deadlineDuringWriteAcknowledgementCanObserveAReplyWithoutInspectingIt() =
        runTest {
            val h = dispatcherHarness()
            val session = VehicleSession(h.dispatcher)
            assertIs<VehicleResult.Success<Unit>>(session.startSession(timeout = 1.seconds))
            h.transport.writeGate = CompletableDeferred()
            val result = session.infotainment.probeDrive(true, 1.seconds, neverInflate)
            assertEquals("timeout-observed", result.outcome)
            assertEquals(-1, result.replyFlags)
            assertEquals(-1, result.payloadBytes)
            assertEquals(-1, result.decodedBytes)
        }

    @Test
    fun probeCountsUnverifiedMtuAfterGenericGcmFailureWithoutExposingUnauthenticatedSizes() =
        runTest {
            val h = dispatcherHarness()
            val session = VehicleSession(h.dispatcher)
            val domain = Domain.DOMAIN_INFOTAINMENT
            assertIs<VehicleResult.Success<Unit>>(session.startSession(timeout = 1.seconds))
            h.fake.script(domain, emptyList())
            val query =
                async { session.infotainment.probeDrive(true, 1.seconds) { _, _ -> error("unverified input reached the inflater") } }
            runCurrent()
            val request = h.fake.received.last()
            val fault = MessageStatus(signed_message_fault = MessageFault_E.MESSAGEFAULT_ERROR_RESPONSE_MTU_EXCEEDED)
            val unsigned = replyTo(request, byteArrayOf()).copy(signedMessageStatus = fault)
            h.transport.deliver(encode(unsigned))
            val encrypted = h.fake.verifier(domain).encryptResponse(unsigned, assertNotNull(RequestHash.of(request)), 1u)
            h.transport.deliver(encode(encrypted.copy(flags = encrypted.flags xor 8)))
            val report = query.await()
            assertEquals("timeout-unverified-mtu", report.outcome)
            assertEquals(1, report.unverifiedMtuFaults)
            assertEquals(-1, report.replyFlags)
            assertEquals(-1, report.payloadBytes)
            assertEquals(-1, report.decodedBytes)
        }

    private val neverInflate: (ByteArray, Int) -> ProbeInflation = { _, _ -> error("unexpected inflation") }

    @Test
    fun enforcesInputLimitAndOptInBeforeCallingInflater() {
        fun inspect(
            hex: String,
            enabled: Boolean,
            inflater: (ByteArray, Int) -> ProbeInflation,
        ) = inspectDriveReply(RoutableMessage(flags = 8, protobuf_message_as_bytes = hex.decodeHex()), enabled, inflater)
        assertEquals("unexpected-compression", inspect("01", false, neverInflate).outcome)
        assertEquals("size-limit", inspect("00".repeat(1025), true, neverInflate).outcome)
        val exact =
            inspect("00".repeat(1024), true) { bytes, limit ->
                assertEquals(1024, bytes.size)
                assertEquals(16384, limit)
                ProbeInflation.Invalid
            }
        assertEquals("invalid-zlib", exact.outcome)
        assertEquals(-1, exact.decodedBytes)
    }

    @Test
    fun acceptsOnlyPositiveDriveEvidenceAndChecksWrappedApplicationStatus() {
        fun plain(hex: String) = inspectDriveReply(RoutableMessage(protobuf_message_as_bytes = hex.decodeHex()), false, neverInflate)
        assertEquals("unknown-wrapper", plain("12022a00").outcome)
        assertEquals("unknown-wrapper", plain("2a00").outcome)
        assertEquals("vehicle-data", plain("2a03b00601").wrapper)
        val ambiguous = plain("2a03b0060112052a03b00601")
        assertEquals("ambiguous", ambiguous.outcome)
        assertEquals("both", ambiguous.wrapper)
        assertEquals("authenticated-fault", plain("0a02080112052a03b00601").outcome)
        assertEquals("unknown-wrapper", plain("0a02080212052a03b00601").outcome)
        val busy = MessageStatus(signed_message_fault = MessageFault_E.MESSAGEFAULT_ERROR_BUSY)
        val mtu = busy.copy(signed_message_fault = MessageFault_E.MESSAGEFAULT_ERROR_RESPONSE_MTU_EXCEEDED)
        assertEquals("authenticated-fault", inspectDriveReply(RoutableMessage(signedMessageStatus = busy), false, neverInflate).outcome)
        assertEquals("authenticated-mtu-fault", inspectDriveReply(RoutableMessage(signedMessageStatus = mtu), false, neverInflate).outcome)
    }
}
