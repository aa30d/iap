package com.farsitel.bazaar.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.farsitel.bazaar.app.IapApplication
import com.farsitel.bazaar.app.data.BillingRepository
import com.farsitel.bazaar.app.data.BillingUiState
import com.farsitel.bazaar.app.player.PlayerStateStore
import com.farsitel.bazaar.core.crypto.VerificationResult
import com.farsitel.bazaar.core.ledger.BillingOutcome
import com.farsitel.bazaar.core.ledger.BillingResponse
import com.farsitel.bazaar.core.ledger.PurchaseIntent
import com.farsitel.bazaar.core.ledger.PurchaseRecord
import com.farsitel.bazaar.core.model.DemoCatalog
import com.farsitel.bazaar.core.model.ProductType
import com.farsitel.bazaar.core.simulation.SimulationOptions
import com.farsitel.bazaar.core.simulation.TokenGenerator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A transient message shown as a snackbar. */
data class UiMessage(val text: String, val isError: Boolean = false, val id: Long = System.nanoTime())

/** State owned by the purchase-confirmation sheet. */
sealed interface PurchaseSheetState {
    data object Hidden : PurchaseSheetState
    data class Confirming(val intent: PurchaseIntent, val sku: String) : PurchaseSheetState
    data class Working(val sku: String) : PurchaseSheetState
    data class Result(
        val sku: String,
        val code: Int,
        val message: String,
        val success: Boolean,
        val detail: String? = null,
    ) : PurchaseSheetState
}

/** Token Lab form state. */
data class TokenLabState(
    val signedData: String = "",
    val signature: String = "",
    val sku: String = DemoCatalog.SKU_PREMIUM,
    val type: ProductType = ProductType.INAPP,
    val packageName: String = "com.farsitel.bazaar",
    val purchaseToken: String = TokenGenerator().newPurchaseToken(),
    val orderId: String = "",
    val purchaseTime: Long = System.currentTimeMillis(),
    val purchaseState: Int = 0,
    val developerPayload: String = "",
    val lastVerification: VerificationResult? = null,
    val lastMessage: String? = null,
) {
    fun normalizedOrderId(): String =
        orderId.ifBlank { "GPA.${purchaseTime * 1000}.${(purchaseToken.hashCode().toLong() and 0xFFFFFFFFFFL).toString().padStart(16, '0')}" }
}

/** Settings form state (keys + test toggles). */
data class SettingsState(
    val trustedPublicKeyDraft: String = "",
    val testSigningKeyDraft: String = "",
    val algorithm: String = "SHA1withRSA",
    val useTestKeyOverride: Boolean = false,
    val lastMessage: String? = null,
    val lastMessageIsError: Boolean = false,
    val fingerprint: String? = null,
)

class BillingViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as IapApplication).container
    private val repository: BillingRepository = container.billingRepository
    private val playerStore: PlayerStateStore = container.playerStateStore

    val billing: StateFlow<BillingUiState> = repository.state
    val gasUnits: StateFlow<Int> = playerStore.gasUnits

    private val _sheet = MutableStateFlow<PurchaseSheetState>(PurchaseSheetState.Hidden)
    val sheet: StateFlow<PurchaseSheetState> = _sheet.asStateFlow()

    private val _message = MutableStateFlow<UiMessage?>(null)
    val message: StateFlow<UiMessage?> = _message.asStateFlow()

    private val _tokenLab = MutableStateFlow(TokenLabState())
    val tokenLab: StateFlow<TokenLabState> = _tokenLab.asStateFlow()

    private val _settings = MutableStateFlow(SettingsState())
    val settings: StateFlow<SettingsState> = _settings.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private var refreshScheduled = false
    private val pendingGasDeliveries = mutableSetOf<String>()

    init {
        // Sync forms with persisted settings once, then refresh the ledger.
        viewModelScope.launch {
            repository.refresh()
            syncSettingsFromState()
        }
    }

    // ---- navigation-driven refresh ------------------------------------------------------

    /** Called when any screen resumes: re-verifies the ledger against the current key. */
    fun onScreenResumed() {
        if (refreshScheduled) return
        refreshScheduled = true
        viewModelScope.launch {
            refreshScheduled = false
            repository.refresh()
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    private fun post(text: String, isError: Boolean = false) {
        _message.value = UiMessage(text, isError)
    }

    // ---- purchase flow ------------------------------------------------------------------

    /**
     * TrivialDrive parity: if a pending `gas` purchase is already owned (app killed between
     * purchase and consume), deliver and consume it on startup before anything else.
     */
    fun recoverPendingConsumables() {
        viewModelScope.launch {
            val snapshot = billing.value.snapshot
            val pendingGas = snapshot.activeEntry(DemoCatalog.SKU_GAS) ?: return@launch
            val token = pendingGas.record.purchaseToken
            // Only one recovery attempt per token per process; a failure leaves the row
            // visible in the ledger for manual retry instead of looping forever.
            if (!pendingGasDeliveries.add(token)) return@launch
            val outcome = repository.consume(token)
            if (outcome is BillingOutcome.Ok) {
                val newLevel = playerStore.addGas(PlayerStateStore.GAS_PER_PURCHASE)
                post("Delivered pending gas purchase. Tank: $newLevel/${PlayerStateStore.MAX_GAS}")
            } else {
                pendingGasDeliveries.remove(token)
            }
        }
    }

    /** "Buy" tapped on a product tile: build the receipt and show the confirmation sheet. */
    fun beginPurchase(sku: String) {
        viewModelScope.launch {
            val outcome = repository.beginPurchase(sku)
            when (outcome) {
                is BillingOutcome.Ok -> {
                    _sheet.value = PurchaseSheetState.Confirming(outcome.value, sku)
                }
                is BillingOutcome.Failure -> {
                    val detail = outcome.verification?.let { "${it.reason}: ${it.detail}" }
                    _sheet.value = PurchaseSheetState.Result(sku, outcome.code, outcome.message, false, detail)
                }
            }
        }
    }

    /** Confirmation sheet: user tapped "Pay" or "Cancel". */
    fun resolvePurchase(accepted: Boolean) {
        when (val current = _sheet.value) {
            is PurchaseSheetState.Confirming -> {
                val intent = current.intent
                val sku = current.sku
                _sheet.value = PurchaseSheetState.Working(sku)
                viewModelScope.launch {
                    _busy.value = true
                    val outcome = repository.completePurchase(intent, accepted)
                    _busy.value = false
                    finishPurchase(sku, outcome, accepted)
                }
            }
            is PurchaseSheetState.Result -> {
                if (!current.success && accepted) {
                    // "Try again" rebuilds the receipt from scratch.
                    val sku = current.sku
                    _sheet.value = PurchaseSheetState.Hidden
                    beginPurchase(sku)
                } else {
                    _sheet.value = PurchaseSheetState.Hidden
                }
            }
            else -> _sheet.value = PurchaseSheetState.Hidden
        }
    }

    private suspend fun finishPurchase(sku: String, outcome: BillingOutcome<PurchaseRecord>, accepted: Boolean) {
        when (outcome) {
            is BillingOutcome.Ok -> {
                deliverEntitlement(outcome.value)
                _sheet.value = PurchaseSheetState.Result(
                    sku = sku,
                    code = BillingResponse.OK,
                    message = "Purchase complete. Receipt verified locally.",
                    success = true,
                )
            }
            is BillingOutcome.Failure -> {
                _sheet.value = PurchaseSheetState.Result(
                    sku = sku,
                    code = outcome.code,
                    message = outcome.message,
                    success = false,
                    detail = outcome.verification?.let { "${it.reason}: ${it.detail}" }
                        ?: if (accepted) null else "You canceled the purchase.",
                )
            }
        }
    }

    /** Applies product effects right after a verified purchase lands in the ledger. */
    private suspend fun deliverEntitlement(record: PurchaseRecord) {
        when (record.productId) {
            DemoCatalog.SKU_GAS -> {
                val outcome = repository.consume(record.purchaseToken)
                if (outcome is BillingOutcome.Ok) {
                    val level = playerStore.addGas(PlayerStateStore.GAS_PER_PURCHASE)
                    post("Gas delivered. Tank: $level/${PlayerStateStore.MAX_GAS}")
                } else {
                    post("Purchase stored, but gas delivery failed: ${(outcome as? BillingOutcome.Failure)?.message}", isError = true)
                }
            }
            DemoCatalog.SKU_PREMIUM -> {
                playerStore.refill()
                post("Premium unlocked: the car is upgraded and the tank is full.")
            }
            DemoCatalog.SKU_INFINITE_GAS -> {
                post("Infinite gas subscription active. Drive as much as you like.")
            }
            else -> post("Purchased ${record.productId}.")
        }
    }

    fun dismissSheet() {
        _sheet.value = PurchaseSheetState.Hidden
    }

    // ---- ledger actions -----------------------------------------------------------------

    fun consumeRecord(token: String) {
        viewModelScope.launch {
            val outcome = repository.consume(token)
            when (outcome) {
                is BillingOutcome.Ok -> post("Consumed receipt ${token.take(8)}...")
                is BillingOutcome.Failure -> post(outcome.message, isError = true)
            }
        }
    }

    fun refundRecord(token: String) {
        viewModelScope.launch {
            val outcome = repository.refund(token)
            when (outcome) {
                is BillingOutcome.Ok -> post("Marked receipt ${token.take(8)}... as refunded")
                is BillingOutcome.Failure -> post(outcome.message, isError = true)
            }
        }
    }

    fun deleteRecord(token: String) {
        viewModelScope.launch {
            val outcome = repository.deleteRecord(token)
            when (outcome) {
                is BillingOutcome.Ok -> post("Deleted ledger record")
                is BillingOutcome.Failure -> post(outcome.message, isError = true)
            }
        }
    }

    fun clearLedger() {
        viewModelScope.launch {
            val outcome = repository.clearLedger()
            when (outcome) {
                is BillingOutcome.Ok -> post("Ledger cleared")
                is BillingOutcome.Failure -> post(outcome.message, isError = true)
            }
        }
    }

    // ---- TrivialDrive game loop ---------------------------------------------------------

    fun drive() {
        val owned = billing.value.snapshot
        if (!billing.value.verifierReady) {
            post("Configure a trusted key in Settings before driving.", isError = true)
            return
        }
        val infinite = owned.isOwned(DemoCatalog.SKU_INFINITE_GAS)
        if (infinite) {
            post("Infinite gas: driving for free.")
            return
        }
        if (playerStore.spendGas(PlayerStateStore.GAS_PER_DRIVE)) {
            post("Drove 1 km. Gas left: ${playerStore.gasUnits.value}/${PlayerStateStore.MAX_GAS}")
        } else {
            post("Out of gas. Buy gas or subscribe to infinite gas.", isError = true)
        }
    }

    fun refillTankDebug() {
        playerStore.refill()
        post("Tank refilled (debug).")
    }

    // ---- Token Lab ----------------------------------------------------------------------

    fun updateTokenLab(transform: (TokenLabState) -> TokenLabState) {
        _tokenLab.value = transform(_tokenLab.value)
    }

    /** Fills the lab form with a freshly simulated receipt for the selected SKU. */
    fun simulateIntoLab(options: SimulationOptions = SimulationOptions()) {
        val form = _tokenLab.value
        viewModelScope.launch {
            val result = repository.simulateReceipt(form.sku, options)
            result.onSuccess { (data, sig) ->
                _tokenLab.value = _tokenLab.value.copy(
                    signedData = data,
                    signature = sig,
                    lastMessage = "Generated mock receipt for ${form.sku}" +
                        (if (options.corruptSignature) " (corrupted signature)" else "") +
                        (if (options.tamperPayloadAfterSigning) " (tampered payload)" else ""),
                    lastVerification = null,
                )
            }.onFailure { e ->
                _tokenLab.value = _tokenLab.value.copy(lastMessage = e.message ?: "Simulation failed")
            }
        }
    }

    /** Signs the form's current fields with the configured test key (for hand-crafted tokens). */
    fun signLabForm() {
        val form = _tokenLab.value
        viewModelScope.launch {
            val result = repository.signPayload(
                sku = form.sku,
                type = form.type,
                packageName = form.packageName,
                purchaseToken = form.purchaseToken,
                orderId = form.normalizedOrderId(),
                purchaseTime = form.purchaseTime,
                purchaseState = form.purchaseState,
                developerPayload = form.developerPayload,
            )
            result.onSuccess { (data, sig) ->
                _tokenLab.value = _tokenLab.value.copy(
                    signedData = data,
                    signature = sig,
                    lastMessage = "Signed payload with the configured test key",
                    lastVerification = null,
                )
            }.onFailure { e ->
                _tokenLab.value = _tokenLab.value.copy(lastMessage = e.message ?: "Signing failed")
            }
        }
    }

    /** Verifies the form's receipt without storing it. */
    fun verifyLabReceipt() {
        val form = _tokenLab.value
        viewModelScope.launch {
            val result = repository.verifyOnly(form.signedData, form.signature)
            _tokenLab.value = _tokenLab.value.copy(
                lastVerification = result,
                lastMessage = when (result) {
                    is VerificationResult.Valid -> "Signature valid (${result.algorithm})"
                    is VerificationResult.Invalid -> "Rejected: ${result.reason} - ${result.detail}"
                },
            )
        }
    }

    /** Verifies and stores the form's receipt (same path as a real purchase import). */
    fun importLabReceipt() {
        val form = _tokenLab.value
        viewModelScope.launch {
            val outcome = repository.importReceipt(form.signedData, form.signature)
            when (outcome) {
                is BillingOutcome.Ok -> {
                    val v = repository.verifyOnly(form.signedData, form.signature)
                    _tokenLab.value = _tokenLab.value.copy(
                        lastVerification = v,
                        lastMessage = outcome.message,
                    )
                    deliverEntitlement(outcome.value)
                }
                is BillingOutcome.Failure -> {
                    val v = repository.verifyOnly(form.signedData, form.signature)
                    _tokenLab.value = _tokenLab.value.copy(
                        lastVerification = v,
                        lastMessage = "${BillingResponse.describe(outcome.code)} (${outcome.code}): ${outcome.message}",
                    )
                }
            }
        }
    }

    fun regenerateLabToken() {
        _tokenLab.value = _tokenLab.value.copy(
            purchaseToken = TokenGenerator().newPurchaseToken(),
            purchaseTime = System.currentTimeMillis(),
        )
    }

    // ---- Settings -----------------------------------------------------------------------

    private fun syncSettingsFromState() {
        val current = billing.value.keySettings
        _settings.value = _settings.value.copy(
            trustedPublicKeyDraft = current.trustedPublicKey,
            testSigningKeyDraft = current.testSigningKey,
            algorithm = current.algorithm,
            useTestKeyOverride = current.useTestKeyOverride,
        )
        refreshFingerprint(current.trustedPublicKey)
    }

    fun updateSettings(transform: (SettingsState) -> SettingsState) {
        _settings.value = transform(_settings.value)
    }

    private fun refreshFingerprint(publicKey: String) {
        val fp = if (publicKey.isBlank()) null else runCatching {
            com.farsitel.bazaar.core.crypto.RsaKeys.fingerprint(publicKey)
        }.getOrNull()
        _settings.value = _settings.value.copy(fingerprint = fp)
    }

    /** Persists the Settings form. Shows validation errors inline. */
    fun saveSettings() {
        val form = _settings.value
        viewModelScope.launch {
            val error = repository.applyKeySettings(
                com.farsitel.bazaar.app.data.KeySettings(
                    trustedPublicKey = form.trustedPublicKeyDraft.trim(),
                    source = if (form.useTestKeyOverride) com.farsitel.bazaar.core.crypto.KeySource.TestKeyOverride
                    else com.farsitel.bazaar.core.crypto.KeySource.CafeBazaar,
                    algorithm = form.algorithm,
                    testSigningKey = form.testSigningKeyDraft.trim(),
                    useTestKeyOverride = form.useTestKeyOverride,
                ),
                message = "Key configuration saved",
            )
            if (error != null) {
                _settings.value = _settings.value.copy(lastMessage = error, lastMessageIsError = true)
            } else {
                _settings.value = _settings.value.copy(
                    lastMessage = "Key configuration saved. Ledger re-verified.",
                    lastMessageIsError = false,
                )
                refreshFingerprint(form.trustedPublicKeyDraft.trim())
                repository.refresh()
            }
        }
    }

    fun generateTestKey() {
        viewModelScope.launch {
            val error = repository.generateTestKey()
            if (error != null) {
                _settings.value = _settings.value.copy(lastMessage = error, lastMessageIsError = true)
            } else {
                syncSettingsFromState()
                _settings.value = _settings.value.copy(
                    lastMessage = "Generated a new 2048-bit test key pair and activated it.",
                    lastMessageIsError = false,
                )
            }
        }
    }

    fun restoreBuiltInKey() {
        viewModelScope.launch {
            val error = repository.restoreBuiltInKey()
            if (error != null) {
                _settings.value = _settings.value.copy(lastMessage = error, lastMessageIsError = true)
            } else {
                syncSettingsFromState()
                _settings.value = _settings.value.copy(
                    lastMessage = "Restored the built-in development key.",
                    lastMessageIsError = false,
                )
            }
        }
    }

    fun clearKeys() {
        viewModelScope.launch {
            val error = repository.clearKeys()
            if (error != null) {
                _settings.value = _settings.value.copy(lastMessage = error, lastMessageIsError = true)
            } else {
                syncSettingsFromState()
                _settings.value = _settings.value.copy(
                    lastMessage = "Keys cleared.",
                    lastMessageIsError = false,
                )
            }
        }
    }
}
