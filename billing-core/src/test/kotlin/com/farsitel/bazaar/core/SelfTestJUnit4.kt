package com.farsitel.bazaar.core

import org.junit.Assert.fail
import org.junit.Test

/**
 * JUnit 4 bridge over [SelfTest] so `./gradlew :billing-core:test` picks up every check
 * without duplicating the assertions. Each test method delegates and turns any
 * [AssertionError] into a JUnit failure with the original message.
 */
class SelfTestJUnit4 {
    private fun run(name: String) {
        val fn = SelfTest.allTests.first { it.first == name }.second
        try {
            fn()
        } catch (t: Throwable) {
            fail("$name: ${t::class.simpleName}: ${t.message}")
        }
    }

    @Test fun jsonRoundTrip() = run("testJsonRoundTrip")
    @Test fun jsonRejectsMalformedInput() = run("testJsonRejectsMalformedInput")
    @Test fun jsonHandlesUnicodeEscapesAndNesting() = run("testJsonHandlesUnicodeEscapesAndNesting")

    @Test fun goldenOpenSslSignedReceiptVerifies() = run("testGoldenOpenSslSignedReceiptVerifies")
    @Test fun goldenReceiptTamperingIsRejected() = run("testGoldenReceiptTamperingIsRejected")
    @Test fun wrongKeyAndWrongAlgorithmFail() = run("testWrongKeyAndWrongAlgorithmFail")
    @Test fun signerProducesReceiptsAcceptedByVerifier() = run("testSignerProducesReceiptsAcceptedByVerifier")
    @Test fun verificationHandlesMalformedInputsGracefully() = run("testVerificationHandlesMalformedInputsGracefully")
    @Test fun signedGarbagePayloadReportsMalformed() = run("testSignedGarbagePayloadReportsMalformed")
    @Test fun packageMismatchIsRejected() = run("testPackageMismatchIsRejected")
    @Test fun keyParsingAcceptsPemAndRejectsGarbage() = run("testKeyParsingAcceptsPemAndRejectsGarbage")
    @Test fun privateKeyFromPemAndBase64RoundTrip() = run("testPrivateKeyFromPemAndBase64RoundTrip")
    @Test fun keyDerivationAndFingerprint() = run("testKeyDerivationAndFingerprint")

    @Test fun purchaseStoresVerifiedRecordAndGrantsOwnership() = run("testPurchaseStoresVerifiedRecordAndGrantsOwnership")
    @Test fun nonConsumableCannotBeBoughtTwice() = run("testNonConsumableCannotBeBoughtTwice")
    @Test fun consumableCanBeReboughtAfterConsume() = run("testConsumableCanBeReboughtAfterConsume")
    @Test fun consumeTwiceAndConsumeUnknownFail() = run("testConsumeTwiceAndConsumeUnknownFail")
    @Test fun refundRevokesEntitlementButKeepsAuditRow() = run("testRefundRevokesEntitlementButKeepsAuditRow")
    @Test fun subscriptionPurchaseCarriesAutoRenewing() = run("testSubscriptionPurchaseCarriesAutoRenewing")
    @Test fun canceledPurchaseIsNotRecorded() = run("testCanceledPurchaseIsNotRecorded")
    @Test fun tamperedReceiptRejectedByImport() = run("testTamperedReceiptRejectedByImport")
    @Test fun receiptWithForeignKeyIsRejected() = run("testReceiptWithForeignKeyIsRejected")
    @Test fun unknownSkuAndBlankTokenAreRejected() = run("testUnknownSkuAndBlankTokenAreRejected")
    @Test fun duplicateTokenCannotBeRebound() = run("testDuplicateTokenCannotBeRebound")
    @Test fun nonConsumableReceiptImportRequiresNoExistingOwnership() = run("testNonConsumableReceiptImportRequiresNoExistingOwnership")

    @Test fun ledgerSurvivesEngineRestart() = run("testLedgerSurvivesEngineRestart")
    @Test fun tamperedLedgerRowIsDetectedAndGrantsNothing() = run("testTamperedLedgerRowIsDetectedAndGrantsNothing")
    @Test fun columnMismatchWithValidSignatureIsDetected() = run("testColumnMismatchWithValidSignatureIsDetected")
    @Test fun keyRotationReEvaluatesLedger() = run("testKeyRotationReEvaluatesLedger")
    @Test fun deleteAndClearLedger() = run("testDeleteAndClearLedger")
    @Test fun verifyOnlyDoesNotPersist() = run("testVerifyOnlyDoesNotPersist")
    @Test fun snapshotQueries() = run("testSnapshotQueries")
    @Test fun customCatalogProduct() = run("testCustomCatalogProduct")
}
