package com.farsitel.bazaar.core.ledger

import com.farsitel.bazaar.core.crypto.VerificationResult

/**
 * Response codes returned by [LocalBillingEngine]. The 0..8 range matches the Cafe
 * Bazaar / Google Play v3 `IInAppBillingService` contract; the -1000.. range mirrors
 * TrivialDrive's `IabHelper.IABHELPER_*` helper-level codes so existing call sites keep
 * their meaning.
 */
object BillingResponse {
    const val OK = 0
    const val USER_CANCELED = 1
    const val BILLING_UNAVAILABLE = 3
    const val ITEM_UNAVAILABLE = 4
    const val DEVELOPER_ERROR = 5
    const val ERROR = 6
    const val ITEM_ALREADY_OWNED = 7
    const val ITEM_NOT_OWNED = 8

    // Helper-level codes (TrivialDrive IabHelper parity).
    const val ERROR_BASE = -1000
    const val REMOTE_EXCEPTION = -1001
    const val SEND_INTENT_FAILED = -1002
    const val VERIFICATION_FAILED = -1003
    const val SUBSCRIPTIONS_NOT_AVAILABLE = -1004
    const val MISSING_TOKEN = -1005
    const val UNKNOWN_PURCHASE_RESPONSE = -1006
    const val UNKNOWN_ERROR = -1007
    const val BAD_RESPONSE = -1008
    const val REFRESH_FAILED = -1009

    // Local-IAP specific codes.
    const val LOCAL_SIGNER_UNAVAILABLE = -1010
    const val DUPLICATE_TOKEN = -1011

    fun describe(code: Int): String = when (code) {
        OK -> "Success"
        USER_CANCELED -> "User canceled"
        BILLING_UNAVAILABLE -> "Billing unavailable"
        ITEM_UNAVAILABLE -> "Item unavailable"
        DEVELOPER_ERROR -> "Developer error"
        ERROR -> "Error"
        ITEM_ALREADY_OWNED -> "Item already owned"
        ITEM_NOT_OWNED -> "Item not owned"
        REMOTE_EXCEPTION -> "Remote exception"
        SEND_INTENT_FAILED -> "Failed to send intent"
        VERIFICATION_FAILED -> "Purchase signature verification failed"
        SUBSCRIPTIONS_NOT_AVAILABLE -> "Subscriptions not available"
        MISSING_TOKEN -> "Purchase is missing a token"
        UNKNOWN_PURCHASE_RESPONSE -> "Unknown purchase response"
        UNKNOWN_ERROR -> "Unknown error"
        BAD_RESPONSE -> "Invalid response"
        REFRESH_FAILED -> "Refresh failed"
        LOCAL_SIGNER_UNAVAILABLE -> "Local test signing key is not configured"
        DUPLICATE_TOKEN -> "A different receipt already uses this purchase token"
        else -> "Unknown response code $code"
    }
}

/** Result of a [LocalBillingEngine] operation. */
sealed interface BillingOutcome<out T> {
    val code: Int
    val message: String

    data class Ok<T>(val value: T, override val message: String = "Success") : BillingOutcome<T> {
        override val code: Int get() = BillingResponse.OK
    }

    data class Failure(
        override val code: Int,
        override val message: String,
        val verification: VerificationResult.Invalid? = null,
    ) : BillingOutcome<Nothing>

    val isOk: Boolean get() = this is Ok
}

fun <T> BillingOutcome<T>.valueOrNull(): T? = (this as? BillingOutcome.Ok)?.value

fun <T> BillingOutcome<T>.errorOrNull(): BillingOutcome.Failure? = this as? BillingOutcome.Failure

fun BillingOutcome<*>.describe(): String = "${BillingResponse.describe(code)} ($code): $message"
