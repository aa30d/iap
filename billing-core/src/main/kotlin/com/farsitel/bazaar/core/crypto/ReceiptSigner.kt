package com.farsitel.bazaar.core.crypto

import com.farsitel.bazaar.core.model.PurchasePayload
import java.security.PrivateKey
import java.security.Signature

/** A signed v3 purchase receipt: the JSON body plus its base64 RSA signature. */
data class SignedReceipt(
    val signedData: String,
    val signatureBase64: String,
)

/** Raised when signing fails (normally only for invalid key/algorithm combinations). */
class ReceiptSigningException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/**
 * Signs purchase payloads exactly the way the billing backend does, so locally generated
 * receipts are indistinguishable from server-signed ones to [PurchaseVerifier].
 *
 * Uses `SHA1withRSA` over the UTF-8 JSON bytes, matching TrivialDrive's
 * `Security.verifyPurchase` expectations.
 */
class ReceiptSigner(
    private val privateKey: PrivateKey,
    private val algorithm: String = VerificationKeyConfig.DEFAULT_ALGORITHM,
) {
    init {
        require(algorithm in VerificationKeyConfig.SUPPORTED_SIGNATURE_ALGORITHMS) {
            "Unsupported signature algorithm '$algorithm'"
        }
    }

    /** Signs an already-serialized receipt body. */
    fun sign(signedData: String): String {
        return try {
            val signer = Signature.getInstance(algorithm)
            signer.initSign(privateKey)
            signer.update(signedData.toByteArray(Charsets.UTF_8))
            Base64Codec.encode(signer.sign())
        } catch (e: Exception) {
            throw ReceiptSigningException("Unable to sign receipt: ${e.message}", e)
        }
    }

    /** Serializes and signs [payload]. */
    fun sign(payload: PurchasePayload): SignedReceipt {
        val json = payload.toCanonicalJson()
        return SignedReceipt(signedData = json, signatureBase64 = sign(json))
    }

    companion object {
        /** Builds a signer from PKCS#8 PEM or base64 DER private key material. */
        fun fromPrivateKeyMaterial(
            privateKeyPemOrBase64: String,
            algorithm: String = VerificationKeyConfig.DEFAULT_ALGORITHM,
        ): ReceiptSigner = ReceiptSigner(RsaKeys.parsePrivateKey(privateKeyPemOrBase64), algorithm)
    }
}
