package com.farsitel.bazaar.core.crypto

import java.util.Base64

/**
 * Base64 decoding with Android-`Base64`-compatible leniency (whitespace and line breaks
 * inside the payload are ignored). Encoding is standard Base64 with padding, matching
 * what the Cafe Bazaar billing service produces in `INAPP_DATA_SIGNATURE`.
 */
object Base64Codec {
    private val whitespace = Regex("\\s+")

    fun decodeStrict(encoded: String): ByteArray = Base64.getDecoder().decode(encoded.trim())

    fun decodeLenient(encoded: String): ByteArray {
        val compact = encoded.replace(whitespace, "")
        return try {
            Base64.getDecoder().decode(compact)
        } catch (e: IllegalArgumentException) {
            // Some receipts arrive as URL-safe base64; fall back to that alphabet.
            Base64.getUrlDecoder().decode(compact)
        }
    }

    fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
}
