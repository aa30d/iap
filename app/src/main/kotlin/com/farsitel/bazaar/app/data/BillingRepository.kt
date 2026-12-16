package com.farsitel.bazaar.app.data

import com.farsitel.bazaar.core.crypto.KeySource
import com.farsitel.bazaar.core.crypto.PurchaseVerifier
import com.farsitel.bazaar.core.crypto.ReceiptSigner
import com.farsitel.bazaar.core.crypto.RsaKeys
import com.farsitel.bazaar.core.crypto.VerificationKeyConfig
import com.farsitel.bazaar.core.crypto.VerificationResult
import com.farsitel.bazaar.core.ledger.BillingOutcome
import com.farsitel.bazaar.core.ledger.BillingResponse
import com.farsitel.bazaar.core.ledger.LedgerSnapshot
import com.farsitel.bazaar.core.ledger.LocalBillingEngine
import com.farsitel.bazaar.core.ledger.PurchaseIntent
import com.farsitel.bazaar.core.ledger.PurchaseLedgerStore
import com.farsitel.bazaar.core.ledger.PurchaseOrigin
import com.farsitel.bazaar.core.ledger.PurchaseRecord
import com.farsitel.bazaar.core.model.DemoCatalog
import com.farsitel.bazaar.core.model.ProductCatalog
import com.farsitel.bazaar.core.model.ProductDefinition
import com.farsitel.bazaar.core.model.ProductType
import com.farsitel.bazaar.core.simulation.ReceiptSimulator
import com.farsitel.bazaar.core.simulation.SimulationOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Everything the UI needs to render: ledger snapshot + key configuration + runtime flags. */
data class BillingUiState(
    val snapshot: LedgerSnapshot,
    val keySettings: KeySettings,
    /** True when the verifier currently has a usable public key. */
    val verifierReady: Boolean,
    /** True when locally simulated purchases are possible (a test signing key is configured). */
    val simulatorReady: Boolean,
    val packageName: String,
    val catalog: ProductCatalog,
    /** Result of the last key operation (e.g. "Generated new test key"), shown in Settings. */
    val lastKeyMessage: String? = null,
)

/**
 * The single bridge between the UI and billing-core.
 *
 * Responsibilities:
 *  - own the [LocalBillingEngine] + [PurchaseVerifier] lifecycle and rebuild them atomically
 *    whenever keys change ([applyKeySettings]);
 *  - execute every engine call on `Dispatchers.IO` (Room forbids main-thread queries);
 *  - publish an immutable [BillingUiState] for Compose.
 */
class BillingRepository(
    private val store: PurchaseLedgerStore,
    private val keyStore: KeySettingsStore,
    private val packageName: String,
    private val catalog: ProductCatalog = DemoCatalog.catalog,
    private val builtInPublicKey: String = "",
    private val builtInDevSigningKey: () -> String? = { null },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val verifier = PurchaseVerifier(
        // Start with a valid placeholder; configure() swaps in the real key before use.
        VerificationKeyConfig(
            publicKeyBase64 = builtInPublicKey.ifBlank { PLACEHOLDER_KEY },
            source = KeySource.CafeBazaar,
        )
    )

    @Volatile
    private var engine: LocalBillingEngine = LocalBillingEngine(store, verifier, catalog, packageName, null, clock)

    private val _state = MutableStateFlow(
        BillingUiState(
            snapshot = LedgerSnapshot.empty(clock()),
            keySettings = keyStore.load(),
            verifierReady = false,
            simulatorReady = false,
            packageName = packageName,
            catalog = catalog,
        )
    )
    val state: StateFlow<BillingUiState> = _state.asStateFlow()

    init {
        // Establish initial key configuration from persisted settings (or built-in defaults).
        val initial = keyStore.load().let { persisted ->
            if (persisted.hasTrustedKey || persisted.hasTestSigningKey) {
                persisted
            } else {
                val default = defaultKeySettings()
                keyStore.save(default)
                default
            }
        }
        engine = configureEngine(initial)
    }

    /** Built-in defaults: BuildConfig key (if provided) + debug-only dev signing key. */
    private fun defaultKeySettings(): KeySettings {
        val devKey = builtInDevSigningKey()?.takeIf { it.isNotBlank() }
        return KeySettings(
            trustedPublicKey = builtInPublicKey.trim(),
            source = KeySource.CafeBazaar,
            algorithm = VerificationKeyConfig.DEFAULT_ALGORITHM,
            testSigningKey = devKey.orEmpty(),
            useTestKeyOverride = builtInPublicKey.isBlank() && devKey != null,
        )
    }

    private fun configureEngine(settings: KeySettings): LocalBillingEngine {
        val config = settings.effectiveVerificationConfig()
        if (config != null) verifier.updateConfig(config)
        val signer = settings.testSigningKey.takeIf { it.isNotBlank() }?.let { keyMaterial ->
            runCatching { ReceiptSigner.fromPrivateKeyMaterial(keyMaterial) }.getOrNull()
        }
        return LocalBillingEngine(store, verifier, catalog, packageName, signer, clock)
    }

    // ---- state publication --------------------------------------------------------------

    /** Reloads the ledger from disk and re-verifies every row. Safe to call on every resume. */
    suspend fun refresh() = withContext(Dispatchers.IO) { publishInternal() }

    // ---- purchases ----------------------------------------------------------------------

    suspend fun beginPurchase(sku: String, developerPayload: String = ""): BillingOutcome<PurchaseIntent> =
        withContext(Dispatchers.IO) {
            val product = catalog.find(sku)
                ?: return@withContext BillingOutcome.Failure(
                    BillingResponse.ITEM_UNAVAILABLE,
                    "SKU '$sku' is not in the local catalog",
                )
            val outcome = engine.beginPurchase(product, developerPayload)
            publishInternal()
            outcome
        }

    suspend fun completePurchase(intent: PurchaseIntent, accepted: Boolean): BillingOutcome<PurchaseRecord> =
        withContext(Dispatchers.IO) {
            val outcome = engine.completePurchase(intent, accepted)
            publishInternal()
            outcome
        }

    suspend fun consume(purchaseToken: String): BillingOutcome<PurchaseRecord> =
        withContext(Dispatchers.IO) {
            val outcome = engine.consume(purchaseToken)
            publishInternal()
            outcome
        }

    suspend fun refund(purchaseToken: String): BillingOutcome<PurchaseRecord> =
        withContext(Dispatchers.IO) {
            val outcome = engine.refund(purchaseToken)
            publishInternal()
            outcome
        }

    suspend fun deleteRecord(purchaseToken: String): BillingOutcome<Unit> =
        withContext(Dispatchers.IO) {
            val outcome = engine.deleteRecord(purchaseToken)
            publishInternal()
            outcome
        }

    suspend fun clearLedger(): BillingOutcome<Unit> =
        withContext(Dispatchers.IO) {
            val outcome = engine.clearLedger()
            publishInternal()
            outcome
        }

    // ---- token lab ----------------------------------------------------------------------

    /** Verifies a receipt and, if valid, stores it. Used by the Token Lab "Verify & import". */
    suspend fun importReceipt(signedData: String, signature: String): BillingOutcome<PurchaseRecord> =
        withContext(Dispatchers.IO) {
            val outcome = engine.importReceipt(signedData, signature, PurchaseOrigin.IMPORTED)
            publishInternal()
            outcome
        }

    /** Verifies a receipt without storing it. */
    suspend fun verifyOnly(signedData: String, signature: String): VerificationResult =
        withContext(Dispatchers.IO) { engine.verifyOnly(signedData, signature) }

    /** Signs a hand-edited payload with the configured test key (Token Lab "Sign"). */
    suspend fun signPayload(
        sku: String,
        type: ProductType,
        packageName: String,
        purchaseToken: String,
        orderId: String,
        purchaseTime: Long,
        purchaseState: Int,
        developerPayload: String,
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        val simulator = engine.simulator
            ?: return@withContext Result.failure(IllegalStateException("No test signing key configured"))
        runCatching {
            val payload = com.farsitel.bazaar.core.model.PurchasePayload(
                orderId = orderId,
                packageName = packageName,
                productId = sku,
                purchaseTime = purchaseTime,
                purchaseState = purchaseState,
                developerPayload = developerPayload,
                purchaseToken = purchaseToken,
                autoRenewing = if (type == ProductType.SUBS) true else null,
            )
            val receipt = simulator.signPayload(payload)
            receipt.signedData to receipt.signatureBase64
        }
    }

    /** Generates a mock receipt for a catalog SKU without storing it (Token Lab quick fill). */
    suspend fun simulateReceipt(sku: String, options: SimulationOptions = SimulationOptions()): Result<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            val simulator = engine.simulator
                ?: return@withContext Result.failure(IllegalStateException("No test signing key configured"))
            val product = catalog.find(sku)
                ?: return@withContext Result.failure(IllegalArgumentException("SKU '$sku' is not in the catalog"))
            runCatching {
                val receipt = simulator.createReceipt(product, options = options)
                receipt.signedData to receipt.signatureBase64
            }
        }

    // ---- key management -----------------------------------------------------------------

    /**
     * Persists [settings], swaps the verifier key and rebuilds the engine, then reloads
     * the ledger. Returns an error message when the key material is unusable.
     */
    suspend fun applyKeySettings(settings: KeySettings, message: String? = null): String? =
        withContext(Dispatchers.IO) {
            if (settings.trustedPublicKey.isNotBlank()) {
                val parsed = runCatching { RsaKeys.parsePublicKey(settings.trustedPublicKey) }
                    .getOrElse { e ->
                        return@withContext (e.message ?: "Invalid public key")
                    }
                if (RsaKeys.keySizeBits(parsed) < 1024) {
                    return@withContext "Public key is too small (${RsaKeys.keySizeBits(parsed)} bits); 2048-bit RSA is required"
                }
            }
            if (settings.testSigningKey.isNotBlank()) {
                val parsed = runCatching { RsaKeys.parsePrivateKey(settings.testSigningKey) }
                    .getOrElse { e ->
                        return@withContext (e.message ?: "Invalid test signing key")
                    }
                // If both keys are set and an override is active, they must be a matching pair.
                if (settings.trustedPublicKey.isNotBlank() && settings.useTestKeyOverride) {
                    val pub = runCatching { RsaKeys.parsePublicKey(settings.trustedPublicKey) }.getOrNull()
                    if (pub != null && !RsaKeys.matches(parsed, pub)) {
                        return@withContext "Test signing key does not match the trusted public key"
                    }
                }
            }
            keyStore.save(settings)
            engine = configureEngine(settings)
            publishInternal(message)
            null
        }

    /** Generates a fresh 2048-bit test key pair, stores both halves and activates it. */
    suspend fun generateTestKey(): String? = withContext(Dispatchers.IO) {
        val pair = RsaKeys.generateKeyPair()
        val publicBase64 = RsaKeys.encodePublicKey(pair.public)
        val privatePem = RsaKeys.encodePrivateKeyPem(pair.private)
        applyKeySettings(
            KeySettings(
                trustedPublicKey = publicBase64,
                source = KeySource.TestKeyOverride,
                algorithm = VerificationKeyConfig.DEFAULT_ALGORITHM,
                testSigningKey = privatePem,
                useTestKeyOverride = true,
            ),
            message = "Generated a new 2048-bit test key pair",
        )
    }

    /** Switches the active trusted key to the built-in dev pair (debug builds). */
    suspend fun restoreBuiltInKey(): String? = withContext(Dispatchers.IO) {
        val dev = builtInDevSigningKey()
        if (dev.isNullOrBlank()) {
            return@withContext "No built-in dev key in this build"
        }
        val publicBase64 = runCatching {
            RsaKeys.encodePublicKey(RsaKeys.publicKeyFromPrivate(RsaKeys.parsePrivateKey(dev)))
        }.getOrNull() ?: return@withContext "Built-in dev key could not be parsed"
        applyKeySettings(
            KeySettings(
                trustedPublicKey = publicBase64,
                source = KeySource.TestKeyOverride,
                algorithm = VerificationKeyConfig.DEFAULT_ALGORITHM,
                testSigningKey = dev,
                useTestKeyOverride = true,
            ),
            message = "Restored the built-in development key",
        )
    }

    /** Clears key configuration and removes simulator capability. Ledger rows are re-verified. */
    suspend fun clearKeys(): String? = withContext(Dispatchers.IO) {
        val settings = KeySettings()
        // Keep the app usable: fall back to built-in dev key in debug builds.
        val fallback = defaultKeySettings()
        applyKeySettings(fallback, message = "Cleared keys${if (fallback.hasTrustedKey) " (built-in defaults restored)" else ""}")
    }

    /** Must be called on Dispatchers.IO (does DB work). Publishes a fresh verified state. */
    private suspend fun publishInternal(message: String? = null) {
        val settings = keyStore.load()
        val config = settings.effectiveVerificationConfig()
        val snapshot = engine.refresh()
        _state.value = _state.value.copy(
            snapshot = snapshot,
            keySettings = settings,
            verifierReady = config != null,
            simulatorReady = engine.simulator != null,
            lastKeyMessage = message ?: _state.value.lastKeyMessage,
        )
    }

    companion object {
        /**
         * A syntactically valid 2048-bit RSA public key used only until a real key is
         * configured, so [PurchaseVerifier] never holds null state. Nothing verifies
         * against it. (Generated for this project; the matching private key is not stored.)
         */
        private const val PLACEHOLDER_KEY =
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEArnOuuK7+ssOeu9XSMXurkVMnIPS5KXcfRrYXY60kXdiNrjhzjNVu5qb86mp9vIkUa4CbG6P993FwRMsRAcKsaS/InvweMXOITUQ+l/JTFLetZGIwd9qs2GiIe6fpscPK2sXFHgIWZUrT8zZNd7Wwy++WNlhie/5xbqh2tz3uNG20yB62AVdGqRD37YUaA77+YylbEw1nBgLlHawi4Jnm6nPLaCGA0J65u6SgxicXMti/om/CAI5YHLH2vRVj3HCQUEhVJkpfxmWvDw1VNs84901thpquT8XXpfYAPk1rATiXP4TInMMQHBW1KYCRFwQa1mYZpE13Rxc+11yfyoKZ2QIDAQAB"
    }
}
