package com.farsitel.bazaar.core.ledger

import com.farsitel.bazaar.core.model.ProductType
import com.farsitel.bazaar.core.model.PurchasePayload
import com.farsitel.bazaar.core.model.PurchaseState

/** How a purchase record entered the local ledger. */
enum class PurchaseOrigin {
    /** Created by the in-app purchase simulator and signed with the configured test key. */
    SIMULATED,

    /** Verified receipt for the same SKU already owned (idempotent restore). */
    RESTORED,

    /** Imported through the token lab / receipt importer. */
    IMPORTED,
}

/**
 * One row of the local purchase ledger. It stores the signed receipt verbatim
 * ([signedData] + [signature]) next to denormalized columns for fast queries.
 *
 * The signed payload is always the source of truth: [LocalBillingEngine] re-verifies the
 * signature and cross-checks these columns against the payload before granting an
 * entitlement, so editing the database file (e.g. on a rooted device) cannot forge
 * ownership.
 */
data class PurchaseRecord(
    val purchaseToken: String,
    val orderId: String,
    val packageName: String,
    val productId: String,
    val productType: ProductType,
    val purchaseTime: Long,
    val purchaseState: Int,
    val developerPayload: String,
    val autoRenewing: Boolean?,
    val signedData: String,
    val signature: String,
    val storedAt: Long,
    val origin: PurchaseOrigin,
    val consumedAt: Long? = null,
    val refundedAt: Long? = null,
) {
    val isConsumed: Boolean get() = consumedAt != null
    val isRefunded: Boolean get() = purchaseState == PurchaseState.REFUNDED || refundedAt != null

    /** True when the record is eligible to grant an entitlement (ignoring signature validity). */
    val isLocallyActive: Boolean
        get() = purchaseState == PurchaseState.PURCHASED && consumedAt == null && refundedAt == null

    /** The parsed payload as originally signed. */
    fun payload(): PurchasePayload = PurchasePayload.parse(signedData)

    companion object {
        fun fromVerifiedPayload(
            payload: PurchasePayload,
            productType: ProductType,
            signature: String,
            storedAt: Long,
            origin: PurchaseOrigin,
            consumedAt: Long? = null,
            refundedAt: Long? = null,
        ): PurchaseRecord = PurchaseRecord(
            purchaseToken = payload.purchaseToken,
            orderId = payload.orderId,
            packageName = payload.packageName,
            productId = payload.productId,
            productType = productType,
            purchaseTime = payload.purchaseTime,
            purchaseState = payload.purchaseState,
            developerPayload = payload.developerPayload,
            autoRenewing = payload.autoRenewing,
            signedData = payload.toCanonicalJson(),
            signature = signature,
            storedAt = storedAt,
            origin = origin,
            consumedAt = consumedAt,
            refundedAt = refundedAt,
        )
    }
}
