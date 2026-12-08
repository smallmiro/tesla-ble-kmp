package dev.mirolab.teslable.crypto

import dev.mirolab.teslable.InternalTeslableApi
import dev.mirolab.teslable.port.GcmTagVerifier
import dev.mirolab.teslable.protocol.Session
import dev.mirolab.teslable.protocol.SessionKeys
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

@OptIn(InternalTeslableApi::class)
class JcaGcmTagTest {
    @Test
    fun reportsMismatchOnlyWhenTagVerificationFails() {
        val crypto = platformCryptoPrimitives()
        val verifier = assertIs<GcmTagVerifier>(crypto)
        val key = ByteArray(SessionKeys.SHARED_KEY_SIZE)
        val nonce = ByteArray(Session.NONCE_SIZE)
        val data = "response".encodeToByteArray()
        val aad = "metadata".encodeToByteArray()
        val sealed = crypto.aesGcmEncrypt(key, nonce, data, aad)
        var mismatches = 0

        assertContentEquals(data, verifier.aesGcmDecrypt(key, nonce, sealed.ciphertext, sealed.tag, aad) { mismatches++ })
        assertEquals(0, mismatches)
        val changedTag = sealed.tag.apply { this[0] = (this[0].toInt() xor 1).toByte() }
        assertNull(verifier.aesGcmDecrypt(key, nonce, sealed.ciphertext, changedTag, aad) { mismatches++ })
        assertEquals(1, mismatches)
    }
}
