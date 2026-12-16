package com.farsitel.bazaar.core.ledger

import com.farsitel.bazaar.core.crypto.VerificationResult
import com.farsitel.bazaar.core.model.ProductType

/** High-level ownership state of one SKU, derived from the verified ledger. */
enum class EntitlementState {
    /** No record for this SKU at all. */
    NOT_OWNED,

    /** Verified receipt granting the entitlement. */
    OWNED,

    /** Verified consumable receipt that has been consumed (no entitlement right now). */
    CONSUMED,

    /** Verified receipt that was refunded or canceled. */
    REFUNDED,

    /** Ledger row exists but fails signature/integrity verification; never grants access. */
    INVALID,
}

/**
 * A ledger row plus the outcome of re-verifying its signature right now. Produced fresh on
 * every [LocalBillingEngine.refresh] call so the UI always reflects the current key config
 * (for example when the debug panel swaps a test key).
 */
data class LedgerEntry(
    val record: PurchaseRecord,
    val verification: VerificationResult,
) {
    val isSignatureValid: Boolean get() = verification is VerificationResult.Valid

    /** True when this row currently grants its entitlement. */
    val isActive: Boolean get() = isSignatureValid && record.isLocallyActive

    val entitlementState: EntitlementState
        get() = when {
            !isSignatureValid -> EntitlementState.INVALID
            record.consumedAt != null -> EntitlementState.CONSUMED
            record.isRefunded -> EntitlementState.REFUNDED
            !isActive -> EntitlementState.REFUNDED
            else -> EntitlementState.OWNED
        }

    val productType: ProductType get() = record.productType
}

/**
 * Immutable view of the local ledger. This is the single object the UI, repository, and
 * any integrator should read; it is rebuilt from the database on [LocalBillingEngine.refresh]
 * and requires no network access.
 */
data class LedgerSnapshot(
    val entries: List<LedgerEntry>,
    val generatedAt: Long,
) {
    private val entriesBySku: Map<String, List<LedgerEntry>> by lazy {
        entries.groupBy { it.record.productId }
    }

    val activeEntries: List<LedgerEntry> get() = entries.filter { it.isActive }

    val invalidEntries: List<LedgerEntry> get() = entries.filter { it.entitlementState == EntitlementState.INVALID }

    /** All SKUs with at least one active (verified, un-consumed, un-refunded) receipt. */
    fun ownedSkus(): Set<String> = activeEntries.mapTo(LinkedHashSet()) { it.record.productId }

    fun isOwned(sku: String): Boolean = entriesBySku[sku]?.any { it.isActive } == true

    fun activeEntry(sku: String): LedgerEntry? = entriesBySku[sku]?.firstOrNull { it.isActive }

    fun entriesFor(sku: String): List<LedgerEntry> = entriesBySku[sku].orEmpty()

    /** Ownership state for [sku]; reflects the most relevant row (active first, then latest). */
    fun entitlementState(sku: String): EntitlementState {
        val rows = entriesBySku[sku].orEmpty()
        if (rows.isEmpty()) return EntitlementState.NOT_OWNED
        if (rows.any { it.isActive }) return EntitlementState.OWNED
        // Prefer an invalid row over a consumed/refunded one: tampering should be visible.
        val latest = rows.maxByOrNull { it.record.storedAt } ?: rows.first()
        return latest.entitlementState
    }

    companion object {
        fun empty(now: Long) = LedgerSnapshot(emptyList(), now)
    }
}
