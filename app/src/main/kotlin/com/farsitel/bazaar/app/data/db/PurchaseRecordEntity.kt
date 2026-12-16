package com.farsitel.bazaar.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.farsitel.bazaar.core.ledger.PurchaseOrigin
import com.farsitel.bazaar.core.ledger.PurchaseRecord
import com.farsitel.bazaar.core.model.ProductType

/**
 * Room row for a purchase receipt. The signed payload ([signedData] + [signature]) is
 * stored verbatim; the remaining columns are a denormalized index for queries and are
 * cross-checked against the payload on every verification
 * (see `LocalBillingEngine.verifyRecord`).
 */
@Entity(tableName = "purchase_records")
data class PurchaseRecordEntity(
    @PrimaryKey val purchaseToken: String,
    val orderId: String,
    val packageName: String,
    val productId: String,
    val productType: String,
    val purchaseTime: Long,
    val purchaseState: Int,
    val developerPayload: String,
    val autoRenewing: Boolean?,
    val signedData: String,
    val signature: String,
    val storedAt: Long,
    val origin: String,
    val consumedAt: Long?,
    val refundedAt: Long?,
)

fun PurchaseRecordEntity.toDomain(): PurchaseRecord = PurchaseRecord(
    purchaseToken = purchaseToken,
    orderId = orderId,
    packageName = packageName,
    productId = productId,
    productType = ProductType.fromWire(productType) ?: ProductType.INAPP,
    purchaseTime = purchaseTime,
    purchaseState = purchaseState,
    developerPayload = developerPayload,
    autoRenewing = autoRenewing,
    signedData = signedData,
    signature = signature,
    storedAt = storedAt,
    origin = PurchaseOrigin.entries.firstOrNull { it.name == origin } ?: PurchaseOrigin.IMPORTED,
    consumedAt = consumedAt,
    refundedAt = refundedAt,
)

fun PurchaseRecord.toEntity(): PurchaseRecordEntity = PurchaseRecordEntity(
    purchaseToken = purchaseToken,
    orderId = orderId,
    packageName = packageName,
    productId = productId,
    productType = productType.wireName,
    purchaseTime = purchaseTime,
    purchaseState = purchaseState,
    developerPayload = developerPayload,
    autoRenewing = autoRenewing,
    signedData = signedData,
    signature = signature,
    storedAt = storedAt,
    origin = origin.name,
    consumedAt = consumedAt,
    refundedAt = refundedAt,
)
