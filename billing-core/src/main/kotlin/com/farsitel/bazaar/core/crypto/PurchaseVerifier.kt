package com.farsitel.bazaar.core.crypto

import com.farsitel.bazaar.core.model.PurchasePayload
import com.farsitel.bazaar.core.model.PurchasePayloadFormatException
import com.farsitel.bazaar.core.model.PurchaseState
import java.security.Signature

/** Outcome of verifying a signed purchase receipt. */
sealed interface VerificationResult {
    data class Valid(
        val payload: PurchasePayload,
        val keySource: KeySource,
        val algorithm: String,
    ) : VerificationResult

    data class Invalid(
        val reason: Reason,
        val detail: String,
    ) : VerificationResult

    enum class Reason {
        MISSING_DATA,
        BAD_SIGNATURE_ENCODING,
        SIGNATURE_MISMATCH,
        MALFORMED_PAYLOAD,
        WRONG_PACKAGE,
        WRONG_SIGNATURE_ALGORITHM,
        KEY_ERROR,
    }
}

/**
 * Local RSA signature verification for Cafe Bazaar v3 purchase receipts.
 *
 * This mirrors TrivialDrive's `Security.verifyPurchase(base64PublicKey, signedData,
 * signature)` step-for-step (RSA key from base64 X.509, `Signature` over the UTF-8 bytes
 * of the JSON payload, signature decoded from base64) while adding structured failure
 * reporting and input hardening so a malicious receipt cannot crash the caller.
 *
 * The verifier is intentionally pure/stateless and thread-safe: the public key is parsed
 * once on construction (or when configuration changes) and reused.
 */
class PurchaseVerifier(config: VerificationKeyConfig) {
    @Volatile
    private var activeConfig: VerificationKeyConfig = config

    @Volatile
    private var cachedPublicKey = parseOrNullKey(config)

    val currentConfig: VerificationKeyConfig get() = activeConfig

    private fun parseOrNullKey(config: VerificationKeyConfig): java.security.PublicKey? = try {
        RsaKeys.parsePublicKey(config.publicKeyBase64)
    } catch (e: InvalidKeyMaterialException) {
        null
    }

    /** Swaps the trusted key at runtime (debug panel, key rotation). */
    fun updateConfig(newConfig: VerificationKeyConfig) {
        cachedPublicKey = parseOrNullKey(newConfig)
        activeConfig = newConfig
    }

    /**
     * Convenience overload for the TrivialDrive-style call signature:
     * `verifyPurchase(signedData, signature)` using the configured key.
     */
    fun verifyPurchase(signedData: String?, signature: String?): VerificationResult =
        verifyPurchase(activeConfig.publicKeyBase64, signedData, signature)

    /**
     * Verifies [signedData] against [signature] using an explicit base64 public key.
     * The key is looked up from the cache when it matches the active configuration.
     */
    fun verifyPurchase(publicKeyBase64: String?, signedData: String?, signature: String?): VerificationResult {
        if (signedData.isNullOrBlank() || signature.isNullOrBlank() || publicKeyBase64.isNullOrBlank()) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.MISSING_DATA,
                "signedData, signature and public key are all required",
            )
        }

        val config = activeConfig
        val publicKey = if (publicKeyBase64 == config.publicKeyBase64) {
            cachedPublicKey
        } else {
            try {
                RsaKeys.parsePublicKey(publicKeyBase64)
            } catch (e: InvalidKeyMaterialException) {
                null
            }
        } ?: return VerificationResult.Invalid(
            VerificationResult.Reason.KEY_ERROR,
            "Configured public key could not be parsed as an RSA X.509 key",
        )

        val signatureBytes = try {
            Base64Codec.decodeLenient(signature)
        } catch (e: IllegalArgumentException) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.BAD_SIGNATURE_ENCODING,
                "Signature is not valid base64",
            )
        }
        if (signatureBytes.isEmpty()) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.BAD_SIGNATURE_ENCODING,
                "Signature decodes to zero bytes",
            )
        }

        val verified = try {
            val verifier = Signature.getInstance(config.algorithm)
            verifier.initVerify(publicKey)
            verifier.update(signedData.toByteArray(Charsets.UTF_8))
            verifier.verify(signatureBytes)
        } catch (e: java.security.SignatureException) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.SIGNATURE_MISMATCH,
                "Signature does not match the payload (${e.message})",
            )
        } catch (e: Exception) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.SIGNATURE_MISMATCH,
                "Signature verification failed: ${e.message}",
            )
        }
        if (!verified) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.SIGNATURE_MISMATCH,
                "Signature does not match the payload",
            )
        }

        val payload = try {
            PurchasePayload.parse(signedData)
        } catch (e: PurchasePayloadFormatException) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.MALFORMED_PAYLOAD,
                e.message ?: "Malformed purchase payload",
            )
        }

        val expectedPackage = config.expectedPackageName
        if (expectedPackage != null && payload.packageName != expectedPackage) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.WRONG_PACKAGE,
                "Receipt is for package '${payload.packageName}', expected '$expectedPackage'",
            )
        }

        return VerificationResult.Valid(payload, config.source, config.algorithm)
    }

    /**
     * Structural check used by callers that already verified the raw signature and just
     * need a parsed payload. Returns a [VerificationResult.Valid] only when the payload
     * is well-formed and passes basic sanity rules.
     */
    fun validatePayload(payload: PurchasePayload): VerificationResult {
        if (payload.productId.isBlank()) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.MALFORMED_PAYLOAD,
                "productId must not be blank",
            )
        }
        if (payload.purchaseToken.isBlank()) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.MALFORMED_PAYLOAD,
                "purchaseToken must not be blank",
            )
        }
        if (payload.purchaseState < PurchaseState.PURCHASED || payload.purchaseState > PurchaseState.REFUNDED) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.MALFORMED_PAYLOAD,
                "Unknown purchaseState ${payload.purchaseState}",
            )
        }
        val expectedPackage = activeConfig.expectedPackageName
        if (expectedPackage != null && payload.packageName != expectedPackage) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.WRONG_PACKAGE,
                "Receipt is for package '${payload.packageName}', expected '$expectedPackage'",
            )
        }
        return VerificationResult.Valid(payload, activeConfig.source, activeConfig.algorithm)
    }
}
