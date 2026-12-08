package dev.mirolab.teslable.port

import dev.mirolab.teslable.InternalTeslableApi

/** Optional provider capability for preserving the cause of a failed AES-GCM response verification (FR-106). */
@InternalTeslableApi
public interface GcmTagVerifier {
    /**
     * Same plaintext and failure contract as [CryptoPrimitives.aesGcmDecrypt]. Invoke [onTagMismatch] once,
     * synchronously, only when verification of a well-formed tag specifically fails in the provider.
     */
    @Suppress("LongParameterList") // The five AES-GCM inputs match CryptoPrimitives; the callback preserves the provider verdict.
    public fun aesGcmDecrypt(
        key: ByteArray,
        nonce: ByteArray,
        ciphertext: ByteArray,
        tag: ByteArray,
        aad: ByteArray,
        onTagMismatch: () -> Unit,
    ): ByteArray?
}
