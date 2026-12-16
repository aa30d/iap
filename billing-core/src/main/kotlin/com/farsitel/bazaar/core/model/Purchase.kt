package com.farsitel.bazaar.core.model

import com.farsitel.bazaar.core.json.Json
import com.farsitel.bazaar.core.json.JsonValue
import com.farsitel.bazaar.core.json.buildJsonObject
import com.farsitel.bazaar.core.json.intOrNull
import com.farsitel.bazaar.core.json.longOrNull
import com.farsitel.bazaar.core.json.stringOrNull

/** Raised when a purchase payload is missing required fields or has wrong field types. */
class PurchasePayloadFormatException(message: String) : IllegalArgumentException(message)

/**
 * The JSON body of a Cafe Bazaar / Google Play v3 purchase, mirroring the field set
 * consumed by TrivialDrive's `Purchase` class:
 *
 * ```
 * {"orderId":"...","packageName":"...","productId":"...","purchaseTime":1345678900000,
 *  "purchaseState":0,"developerPayload":"...","purchaseToken":"..."}
 * ```
 *
 * Subscriptions additionally carry `autoRenewing`.
 */
data class PurchasePayload(
    val orderId: String,
    val packageName: String,
    val productId: String,
    val purchaseTime: Long,
    val purchaseState: Int,
    val developerPayload: String,
    val purchaseToken: String,
    val autoRenewing: Boolean? = null,
) {
    /**
     * Deterministic serialization (fixed field order, no insignificant whitespace).
     * This exact string is what gets UTF-8 encoded, signed by the receipt signer and
     * verified byte-for-byte by [com.farsitel.bazaar.core.crypto.PurchaseVerifier].
     */
    fun toCanonicalJson(): String = Json.stringify(toJsonValue())

    fun toJsonValue(): JsonValue.Obj = buildJsonObject {
        put("orderId", orderId)
        put("packageName", packageName)
        put("productId", productId)
        put("purchaseTime", purchaseTime)
        put("purchaseState", purchaseState)
        put("developerPayload", developerPayload)
        put("purchaseToken", purchaseToken)
        putIfNotNull("autoRenewing", autoRenewing)
    }

    companion object {
        /**
         * Parses a purchase payload. Accepts the legacy `token` field as an alias for
         * `purchaseToken` (Bazaar's `Purchase.java` does `optString("token",
         * optString("purchaseToken"))`).
         *
         * @throws PurchasePayloadFormatException when the document is malformed or a
         * required field is missing / has the wrong JSON type.
         */
        fun parse(json: String): PurchasePayload {
            val root = try {
                Json.parse(json)
            } catch (e: IllegalArgumentException) {
                throw PurchasePayloadFormatException("Payload is not valid JSON: ${e.message}")
            }
            return fromJsonValue(root)
        }

        fun fromJsonValue(value: JsonValue): PurchasePayload {
            val obj = value as? JsonValue.Obj
                ?: throw PurchasePayloadFormatException("Payload root must be a JSON object")

            val packageName = obj.stringOrNull("packageName")
                ?: throw PurchasePayloadFormatException("Missing required string field 'packageName'")
            val productId = obj.stringOrNull("productId")
                ?: throw PurchasePayloadFormatException("Missing required string field 'productId'")
            val purchaseTime = obj.longOrNull("purchaseTime")
                ?: throw PurchasePayloadFormatException("Missing required integer field 'purchaseTime'")
            val purchaseState = obj.intOrNull("purchaseState")
                ?: throw PurchasePayloadFormatException("Missing required integer field 'purchaseState'")
            val purchaseToken = obj.stringOrNull("purchaseToken") ?: obj.stringOrNull("token")
                ?: throw PurchasePayloadFormatException("Missing required string field 'purchaseToken'")
            val orderId = obj.stringOrNull("orderId") ?: ""
            val developerPayload = obj.stringOrNull("developerPayload") ?: ""
            val autoRenewing = obj.fields["autoRenewing"]?.let { raw ->
                when (raw) {
                    is JsonValue.Bool -> raw.value
                    JsonValue.Null -> null
                    else -> throw PurchasePayloadFormatException("Field 'autoRenewing' must be a boolean when present")
                }
            }
            return PurchasePayload(
                orderId = orderId,
                packageName = packageName,
                productId = productId,
                purchaseTime = purchaseTime,
                purchaseState = purchaseState,
                developerPayload = developerPayload,
                purchaseToken = purchaseToken,
                autoRenewing = autoRenewing,
            )
        }
    }
}

/** Purchase state values used by the v3 billing protocol. */
object PurchaseState {
    const val PURCHASED = 0
    const val CANCELED = 1
    const val REFUNDED = 2

    fun describe(state: Int): String = when (state) {
        PURCHASED -> "purchased"
        CANCELED -> "canceled"
        REFUNDED -> "refunded"
        else -> "unknown($state)"
    }
}
