package com.farsitel.bazaar.core.ledger

import com.farsitel.bazaar.core.crypto.PurchaseVerifier
import com.farsitel.bazaar.core.crypto.ReceiptSigner
import com.farsitel.bazaar.core.crypto.SignedReceipt
import com.farsitel.bazaar.core.crypto.VerificationResult
import com.farsitel.bazaar.core.model.ProductCatalog
import com.farsitel.bazaar.core.model.ProductDefinition
import com.farsitel.bazaar.core.model.ProductType
import com.farsitel.bazaar.core.model.PurchasePayload
import com.farsitel.bazaar.core.model.PurchasePayloadFormatException
import com.farsitel.bazaar.core.model.PurchaseState
import com.farsitel.bazaar.core.simulation.ReceiptSimulator
import com.farsitel.bazaar.core.simulation.SimulationOptions

/**
 * A purchase awaiting user confirmation: the signed receipt that *would* be delivered if
 * the user taps "Buy", mirroring the `BUY_INTENT` step of the standard billing flow.
 */
data class PurchaseIntent(
    val product: ProductDefinition,
    val receipt: SignedReceipt,
    val payload: PurchasePayload,
)

/**
 * The local in-app billing engine. It is the offline equivalent of TrivialDrive's
 * `IabHelper`:
 *
 *  - `queryPurchases()`  -> [refresh] / [snapshot] (getPurchases)
 *  - `launchPurchaseFlow()` -> [beginPurchase] then [completePurchase] (getBuyIntent + onActivityResult)
 *  - `consumeAsync()`    -> [consume]
 *  - refunds/imports     -> [refund], [importReceipt]
 *
 * Every receipt is authenticated with [PurchaseVerifier] before a row is written, and the
 * ledger is re-verified on every [refresh], so the database alone can never grant an
 * entitlement that the configured key does not vouch for.
 */
class LocalBillingEngine(
    private val store: PurchaseLedgerStore,
    private val verifier: PurchaseVerifier,
    private val catalog: ProductCatalog,
    private val packageName: String,
    private val signer: ReceiptSigner? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()

    /** Simulator used for locally generated receipts; null when no test key is configured. */
    val simulator: ReceiptSimulator? = signer?.let { ReceiptSimulator(it, packageName, clock) }

    // ---------------------------------------------------------------------------------
    // Queries
    // ---------------------------------------------------------------------------------

    /** Re-verifies every ledger row against the current key and returns a fresh snapshot. */
    fun refresh(): LedgerSnapshot = synchronized(lock) {
        val entries = store.getAll()
            .sortedByDescending { it.storedAt }
            .map { record -> LedgerEntry(record, verifyRecord(record)) }
        LedgerSnapshot(entries, clock())
    }

    /** Alias for [refresh] kept for TrivialDrive `queryPurchases` parity. */
    fun queryPurchases(): LedgerSnapshot = refresh()

    /** Last-known snapshot without hitting the store. */
    fun snapshot(): LedgerSnapshot = refresh()

    fun getRecord(purchaseToken: String): PurchaseRecord? = synchronized(lock) { store.get(purchaseToken) }

    /**
     * Verifies the signature on a stored row *and* the payload/column consistency. Returns
     * an [VerificationResult.Invalid] if anything disagrees.
     */
    private fun verifyRecord(record: PurchaseRecord): VerificationResult {
        val result = verifier.verifyPurchase(record.signedData, record.signature)
        if (result !is VerificationResult.Valid) return result
        val payload = result.payload
        if (payload.productId != record.productId ||
            payload.purchaseToken != record.purchaseToken ||
            payload.packageName != record.packageName
        ) {
            return VerificationResult.Invalid(
                VerificationResult.Reason.MALFORMED_PAYLOAD,
                "Ledger columns do not match the signed payload",
            )
        }
        return result
    }

    // ---------------------------------------------------------------------------------
    // Purchase flow
    // ---------------------------------------------------------------------------------

    /**
     * Step 1 of the purchase flow (`getBuyIntent`): builds and signs the receipt the
     * simulated store would return, without touching the ledger yet.
     */
    fun beginPurchase(
        product: ProductDefinition,
        developerPayload: String = "",
        options: SimulationOptions = SimulationOptions(),
    ): BillingOutcome<PurchaseIntent> = synchronized(lock) {
        val simulator = simulator ?: return BillingOutcome.Failure(
            BillingResponse.LOCAL_SIGNER_UNAVAILABLE,
            "No local signing key is configured; configure a test key in Settings first",
        )
        if (!catalog.contains(product.sku)) {
            return BillingOutcome.Failure(BillingResponse.ITEM_UNAVAILABLE, "SKU '${product.sku}' is not in the catalog")
        }
        if (!product.consumable && refresh().isOwned(product.sku)) {
            return BillingOutcome.Failure(
                BillingResponse.ITEM_ALREADY_OWNED,
                "SKU '${product.sku}' is already owned",
            )
        }
        val receipt = simulator.createReceipt(product, developerPayload, options)
        val payload = try {
            PurchasePayload.parse(receipt.signedData)
        } catch (e: PurchasePayloadFormatException) {
            return BillingOutcome.Failure(BillingResponse.DEVELOPER_ERROR, e.message ?: "Malformed payload")
        }
        BillingOutcome.Ok(PurchaseIntent(product, receipt, payload), "Purchase ready for confirmation")
    }

    /**
     * Step 2 of the purchase flow (`onActivityResult`): the user accepted or canceled.
     * On accept, the receipt is verified and persisted; cancel returns USER_CANCELED.
     */
    fun completePurchase(intent: PurchaseIntent, accepted: Boolean): BillingOutcome<PurchaseRecord> {
        if (!accepted) {
            return BillingOutcome.Failure(BillingResponse.USER_CANCELED, "Purchase canceled by user")
        }
        return importReceipt(
            signedData = intent.receipt.signedData,
            signature = intent.receipt.signatureBase64,
            origin = PurchaseOrigin.SIMULATED,
            expectedSku = intent.product.sku,
        )
    }

    /**
     * One-shot convenience: begin + auto-accept, for tests and headless callers. The UI
     * uses [beginPurchase] + [completePurchase] so the user sees a confirmation sheet.
     */
    fun purchase(
        sku: String,
        developerPayload: String = "",
        options: SimulationOptions = SimulationOptions(),
    ): BillingOutcome<PurchaseRecord> {
        val product = catalog.find(sku)
            ?: return BillingOutcome.Failure(BillingResponse.ITEM_UNAVAILABLE, "SKU '$sku' is not in the catalog")
        return when (val begun = beginPurchase(product, developerPayload, options)) {
            is BillingOutcome.Failure -> begun
            is BillingOutcome.Ok -> completePurchase(begun.value, accepted = true)
        }
    }

    // ---------------------------------------------------------------------------------
    // Receipt import / verification (Token Lab, restore)
    // ---------------------------------------------------------------------------------

    /**
     * Verifies a receipt locally (signature + payload + package + catalog) and, when it is
     * valid, stores it in the ledger. This is the single entry point used by simulated
     * purchases, the token lab, and receipt restore.
     *
     * @param expectedSku when set, the signed payload's productId must equal it.
     */
    fun importReceipt(
        signedData: String?,
        signature: String?,
        origin: PurchaseOrigin = PurchaseOrigin.IMPORTED,
        expectedSku: String? = null,
    ): BillingOutcome<PurchaseRecord> = synchronized(lock) {
        val verification = verifier.verifyPurchase(signedData, signature)
        val invalid = verification as? VerificationResult.Invalid
        if (invalid != null) {
            return BillingOutcome.Failure(
                BillingResponse.VERIFICATION_FAILED,
                invalid.detail,
                verification = invalid,
            )
        }
        val valid = verification as VerificationResult.Valid
        val payload = valid.payload

        if (expectedSku != null && payload.productId != expectedSku) {
            val mismatch = VerificationResult.Invalid(
                VerificationResult.Reason.MALFORMED_PAYLOAD,
                "Receipt is for '${payload.productId}', expected '$expectedSku'",
            )
            return BillingOutcome.Failure(BillingResponse.VERIFICATION_FAILED, mismatch.detail, mismatch)
        }

        val product = catalog.find(payload.productId)
            ?: return BillingOutcome.Failure(
                BillingResponse.ITEM_UNAVAILABLE,
                "SKU '${payload.productId}' is not in the local catalog",
            )

        val structural = verifier.validatePayload(payload)
        if (structural is VerificationResult.Invalid) {
            return BillingOutcome.Failure(
                BillingResponse.DEVELOPER_ERROR,
                structural.detail,
                structural,
            )
        }

        val existing = store.get(payload.purchaseToken)
        if (existing != null) {
            // Same token, identical receipt -> idempotent replay, return the stored row.
            if (existing.signedData == payload.toCanonicalJson() && existing.signature == signature) {
                return BillingOutcome.Ok(existing, "Receipt already in the ledger")
            }
            return BillingOutcome.Failure(
                BillingResponse.DUPLICATE_TOKEN,
                "Purchase token is already bound to a different receipt",
            )
        }

        // Non-consumable ownership is exclusive: only one live receipt per SKU.
        if (!product.consumable && payload.purchaseState == PurchaseState.PURCHASED) {
            val alreadyOwned = refresh().activeEntry(payload.productId)
            if (alreadyOwned != null) {
                return BillingOutcome.Failure(
                    BillingResponse.ITEM_ALREADY_OWNED,
                    "SKU '${payload.productId}' is already owned by token ${alreadyOwned.record.purchaseToken.take(8)}...",
                )
            }
        }

        val record = PurchaseRecord.fromVerifiedPayload(
            payload = payload,
            productType = product.type,
            signature = signature!!,
            storedAt = clock(),
            origin = origin,
        )
        if (!store.insert(record)) {
            return BillingOutcome.Failure(
                BillingResponse.DUPLICATE_TOKEN,
                "Purchase token is already present in the ledger",
            )
        }
        BillingOutcome.Ok(record, "Receipt verified and stored")
    }

    /** Parses + verifies a receipt without storing it (Token Lab "Verify" button). */
    fun verifyOnly(signedData: String?, signature: String?): VerificationResult = verifier.verifyPurchase(signedData, signature)

    // ---------------------------------------------------------------------------------
    // Consume / refund / revoke
    // ---------------------------------------------------------------------------------

    /**
     * Consumes a purchased token (`consumePurchase`). Consumables (e.g. "gas") are
     * consumed right after delivery; the row stays in the ledger as an audit trail but no
     * longer grants ownership.
     */
    fun consume(purchaseToken: String): BillingOutcome<PurchaseRecord> = synchronized(lock) {
        val record = store.get(purchaseToken)
            ?: return BillingOutcome.Failure(BillingResponse.ITEM_NOT_OWNED, "No ledger record for that token")
        if (record.consumedAt != null) {
            return BillingOutcome.Failure(BillingResponse.ITEM_NOT_OWNED, "Purchase was already consumed")
        }
        if (record.isRefunded) {
            return BillingOutcome.Failure(BillingResponse.ITEM_NOT_OWNED, "Purchase was refunded")
        }
        val verification = verifyRecord(record)
        if (verification is VerificationResult.Invalid) {
            return BillingOutcome.Failure(
                BillingResponse.VERIFICATION_FAILED,
                verification.detail,
                verification,
            )
        }
        val updated = record.copy(consumedAt = clock())
        if (!store.update(updated)) {
            return BillingOutcome.Failure(BillingResponse.ERROR, "Unable to update ledger")
        }
        BillingOutcome.Ok(updated, "Purchase consumed")
    }

    /**
     * Marks a purchase as refunded/canceled, mirroring a Bazaar refund notification. The
     * row remains for auditing and is excluded from ownership queries.
     */
    fun refund(purchaseToken: String): BillingOutcome<PurchaseRecord> = synchronized(lock) {
        val record = store.get(purchaseToken)
            ?: return BillingOutcome.Failure(BillingResponse.ITEM_NOT_OWNED, "No ledger record for that token")
        if (record.isRefunded) {
            return BillingOutcome.Ok(record, "Purchase was already refunded")
        }
        val updated = record.copy(
            purchaseState = PurchaseState.REFUNDED,
            refundedAt = clock(),
        )
        if (!store.update(updated)) {
            return BillingOutcome.Failure(BillingResponse.ERROR, "Unable to update ledger")
        }
        BillingOutcome.Ok(updated, "Purchase refunded")
    }

    /** Removes a row entirely (debug tool: "delete record"). */
    fun deleteRecord(purchaseToken: String): BillingOutcome<Unit> = synchronized(lock) {
        if (store.delete(purchaseToken)) {
            BillingOutcome.Ok(Unit, "Record deleted")
        } else {
            BillingOutcome.Failure(BillingResponse.ITEM_NOT_OWNED, "No ledger record for that token")
        }
    }

    /** Wipes the ledger (debug tool). Does not change keys or configuration. */
    fun clearLedger(): BillingOutcome<Unit> = synchronized(lock) {
        store.clear()
        BillingOutcome.Ok(Unit, "Ledger cleared")
    }
}
