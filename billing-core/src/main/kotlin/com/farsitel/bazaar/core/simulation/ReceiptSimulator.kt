package com.farsitel.bazaar.core.simulation

import com.farsitel.bazaar.core.crypto.ReceiptSigner
import com.farsitel.bazaar.core.crypto.SignedReceipt
import com.farsitel.bazaar.core.model.ProductDefinition
import com.farsitel.bazaar.core.model.ProductType
import com.farsitel.bazaar.core.model.PurchasePayload
import com.farsitel.bazaar.core.model.PurchaseState
import java.security.SecureRandom

/**
 * Generates opaque purchase tokens with the same shape constraints as real billing
 * tokens: 43 characters of URL-safe base64 (256 bits of randomness), never reused.
 */
class TokenGenerator(
    private val random: SecureRandom = SecureRandom(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    fun newPurchaseToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** Google/Bazaar-style order id: `<epochMillis-ish>.<random 16 digits>`. */
    fun newOrderId(): String {
        val millis = clock() * 1000 + random.nextInt(1000)
        val suffix = (random.nextLong() and Long.MAX_VALUE) % 10_000_000_000_000_000L
        return "GPA.$millis.${suffix.toString().padStart(16, '0')}"
    }
}

/** Knobs that let the Token Lab demonstrate failure modes deterministically. */
data class SimulationOptions(
    /** Flip a byte in the signature before it reaches the verifier -> SIGNATURE_MISMATCH. */
    val corruptSignature: Boolean = false,

    /** Edit the payload after signing -> signature no longer covers it. */
    val tamperPayloadAfterSigning: Boolean = false,

    /** Override the payload's productId (e.g. to test catalog checks). */
    val overrideProductId: String? = null,
)

/**
 * Local stand-in for the Cafe Bazaar billing service: builds a v3 purchase payload and
 * signs it with the configured test key so it passes [com.farsitel.bazaar.core.crypto.PurchaseVerifier]
 * exactly like an official receipt.
 */
class ReceiptSimulator(
    private val signer: ReceiptSigner,
    private val packageName: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val tokenGenerator: TokenGenerator = TokenGenerator(clock = clock),
) {
    /** Signs an arbitrary payload body (used by the token lab when the payload is hand-edited). */
    fun signPayload(payload: PurchasePayload): SignedReceipt = signer.sign(payload)

    /** Builds and signs a purchase payload for [product]. */
    fun createReceipt(
        product: ProductDefinition,
        developerPayload: String = "",
        options: SimulationOptions = SimulationOptions(),
    ): SignedReceipt {
        val now = clock()
        val payload = PurchasePayload(
            orderId = tokenGenerator.newOrderId(),
            packageName = packageName,
            productId = options.overrideProductId ?: product.sku,
            purchaseTime = now,
            purchaseState = PurchaseState.PURCHASED,
            developerPayload = developerPayload,
            purchaseToken = tokenGenerator.newPurchaseToken(),
            autoRenewing = if (product.type == ProductType.SUBS) product.autoRenewing else null,
        )
        var receipt = signer.sign(payload)

        if (options.tamperPayloadAfterSigning) {
            // The signature is computed over the original body; swap in a modified body
            // that claims a different SKU. Verification must reject this.
            val forgedSku = if (payload.productId == "premium") "gas" else "premium"
            val tampered = payload.copy(productId = forgedSku).toCanonicalJson()
            receipt = receipt.copy(signedData = tampered)
        }
        if (options.corruptSignature) {
            receipt = receipt.copy(signatureBase64 = flipFirstByte(receipt.signatureBase64))
        }
        return receipt
    }

    /** Returns the payload for a receipt body (handy for the token lab preview). */
    fun payloadOf(receipt: SignedReceipt): PurchasePayload = PurchasePayload.parse(receipt.signedData)

    private fun flipFirstByte(signatureBase64: String): String {
        val bytes = com.farsitel.bazaar.core.crypto.Base64Codec.decodeLenient(signatureBase64).copyOf()
        if (bytes.isEmpty()) return signatureBase64
        bytes[0] = (bytes[0].toInt() xor 0xFF).toByte()
        return com.farsitel.bazaar.core.crypto.Base64Codec.encode(bytes)
    }
}
