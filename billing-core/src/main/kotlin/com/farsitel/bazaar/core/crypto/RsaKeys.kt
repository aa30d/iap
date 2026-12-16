package com.farsitel.bazaar.core.crypto

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.security.spec.X509EncodedKeySpec

/** Raised when key material cannot be parsed. */
class InvalidKeyMaterialException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

/**
 * RSA key helpers built on `java.security` ("standard Android security libraries").
 * No BouncyCastle, no spongycastle: PKCS#8 private keys in PEM or base64 DER form and
 * X.509 `SubjectPublicKeyInfo` public keys in base64 or PEM form.
 */
object RsaKeys {
    private const val KEY_ALGORITHM = "RSA"
    private const val TEST_KEY_SIZE_BITS = 2048

    private val privateKeyBlock = Regex(
        "-----BEGIN (?:(?:RSA )?PRIVATE KEY)-----([\\s\\S]*?)-----END (?:(?:RSA )?PRIVATE KEY)-----"
    )
    private val publicKeyBlock = Regex(
        "-----BEGIN PUBLIC KEY-----([\\s\\S]*?)-----END PUBLIC KEY-----"
    )

    /**
     * Parses a base64-encoded X.509 `SubjectPublicKeyInfo` (with or without PEM armor,
     * with or without line breaks) into an RSA public key.
     */
    fun parsePublicKey(encoded: String): RSAPublicKey {
        val body = stripPemArmor(encoded, publicKeyBlock)
        val der = try {
            Base64Codec.decodeLenient(body)
        } catch (e: IllegalArgumentException) {
            throw InvalidKeyMaterialException("Public key is not valid base64", e)
        }
        return try {
            val key = KeyFactory.getInstance(KEY_ALGORITHM)
                .generatePublic(X509EncodedKeySpec(der)) as? RSAPublicKey
                ?: throw InvalidKeyMaterialException("Key is not an RSA public key")
            key
        } catch (e: InvalidKeyMaterialException) {
            throw e
        } catch (e: Exception) {
            throw InvalidKeyMaterialException("Public key is not a valid X.509 RSA public key: ${e.message}", e)
        }
    }

    /** Parses a PKCS#8 RSA private key from PEM or base64 DER form. */
    fun parsePrivateKey(encoded: String): PrivateKey {
        val body = stripPemArmor(encoded, privateKeyBlock)
        val der = try {
            Base64Codec.decodeLenient(body)
        } catch (e: IllegalArgumentException) {
            throw InvalidKeyMaterialException("Private key is not valid base64", e)
        }
        return try {
            KeyFactory.getInstance(KEY_ALGORITHM).generatePrivate(PKCS8EncodedKeySpec(der))
        } catch (e: Exception) {
            throw InvalidKeyMaterialException(
                "Private key is not a valid PKCS#8 RSA key (PKCS#1 'BEGIN RSA PRIVATE KEY' PEM must be converted): ${e.message}",
                e,
            )
        }
    }

    /** Encodes a public key the way the Bazaar developer console shows it: one-line base64. */
    fun encodePublicKey(key: PublicKey): String = Base64Codec.encode(key.encoded)

    /** Encodes a private key as PKCS#8 DER, one-line base64 (the format [parsePrivateKey] accepts). */
    fun encodePrivateKey(privateKey: PrivateKey): String = Base64Codec.encode(privateKey.encoded)

    /** Encodes a private key as a PKCS#8 PEM block. */
    fun encodePrivateKeyPem(privateKey: PrivateKey): String =
        "-----BEGIN PRIVATE KEY-----\n" +
            encodePrivateKey(privateKey).chunked(64).joinToString("\n") +
            "\n-----END PRIVATE KEY-----\n"

    /**
     * Derives the public key that corresponds to an RSA private key (requires the CRT
     * parameters, which [generateKeyPair], [parsePrivateKey] and the bundled dev key all
     * provide).
     */
    fun publicKeyFromPrivate(privateKey: PrivateKey): RSAPublicKey {
        val crt = privateKey as? RSAPrivateCrtKey
            ?: throw InvalidKeyMaterialException("Private key does not expose CRT parameters")
        return try {
            KeyFactory.getInstance(KEY_ALGORITHM)
                .generatePublic(RSAPublicKeySpec(crt.modulus, crt.publicExponent)) as RSAPublicKey
        } catch (e: Exception) {
            throw InvalidKeyMaterialException("Unable to derive public key from private key: ${e.message}", e)
        }
    }

    /**
     * Short, stable fingerprint of a base64 X.509 public key: the first 128 bits of
     * SHA-256 over the DER encoding, rendered as colon-separated hex groups
     * (e.g. `3fa1:9c02:...`). Used by the UI to show *which* key is trusted.
     */
    fun fingerprint(publicKeyBase64: String): String {
        val key = parsePublicKey(publicKeyBase64)
        val digest = MessageDigest.getInstance("SHA-256").digest(key.encoded)
        val hex = digest.joinToString("") { byte -> "%02x".format(byte) }
        return hex.take(32).chunked(4).joinToString(":")
    }

    /** Generates a fresh 2048-bit RSA key pair for development/test signing. */
    fun generateKeyPair(bits: Int = TEST_KEY_SIZE_BITS): KeyPair {
        val generator = KeyPairGenerator.getInstance(KEY_ALGORITHM)
        generator.initialize(bits)
        return generator.generateKeyPair()
    }

    /**
     * Compatibility check used by the settings UI: a 2048-bit key is the minimum the
     * billing service uses; smaller keys are rejected as test-only.
     */
    fun keySizeBits(key: PublicKey): Int = (key as? RSAPublicKey)?.modulus?.bitLength() ?: 0

    /** True when [privateKey] mathematically matches [publicKey]. */
    fun matches(privateKey: PrivateKey, publicKey: PublicKey): Boolean {
        val priv = privateKey as? RSAPrivateCrtKey ?: return false
        val pub = publicKey as? RSAPublicKey ?: return false
        return priv.modulus == pub.modulus && priv.publicExponent == pub.publicExponent
    }

    private fun stripPemArmor(text: String, blockPattern: Regex): String {
        val trimmed = text.trim()
        val match = blockPattern.find(trimmed)
        return if (match != null) match.groupValues[1] else trimmed
    }
}
