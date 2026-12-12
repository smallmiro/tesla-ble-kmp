package dev.mirolab.teslable

import dev.mirolab.teslable.application.infotainment.ProbeInflation
import okio.ByteString.Companion.decodeHex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(InternalTeslableApi::class)
class ProbeInflationTest {
    @Test
    fun requiresOneCompleteChecksummedStreamAndCapsItsExpansion() {
        fun inflate(hex: String) = inflateProbe(hex.decodeHex().toByteArray(), 16384)
        val valid = "789cd362dec0c60800030000e5"
        for (malformed in listOf("", "0102", valid.dropLast(2), valid.dropLast(2) + "00", valid + "00", valid + valid)) {
            assertEquals(ProbeInflation.Invalid, inflate(malformed))
        }
        val exact = "789cedc13101000000c2a0f54f6d0c1fa000000000000000000000000000000080b70140000001"
        val over = "789cedc13101000000c2a0f54f6d0c1fa000000000000000000000000000000080bb0140010001"
        assertEquals(16384, assertIs<ProbeInflation.Complete>(inflate(exact)).bytes.size)
        assertEquals(ProbeInflation.TooLarge, inflate(over))
        assertContentEquals("2a03b00601".decodeHex().toByteArray(), assertIs<ProbeInflation.Complete>(inflate(valid)).bytes)
    }
}
