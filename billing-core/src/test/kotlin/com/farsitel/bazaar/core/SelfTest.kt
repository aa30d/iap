package com.farsitel.bazaar.core

import com.farsitel.bazaar.core.crypto.InvalidKeyMaterialException
import com.farsitel.bazaar.core.crypto.KeySource
import com.farsitel.bazaar.core.crypto.PurchaseVerifier
import com.farsitel.bazaar.core.crypto.ReceiptSigner
import com.farsitel.bazaar.core.crypto.RsaKeys
import com.farsitel.bazaar.core.crypto.VerificationKeyConfig
import com.farsitel.bazaar.core.crypto.VerificationResult
import com.farsitel.bazaar.core.json.Json
import com.farsitel.bazaar.core.json.JsonParseException
import com.farsitel.bazaar.core.json.JsonValue
import com.farsitel.bazaar.core.ledger.BillingOutcome
import com.farsitel.bazaar.core.ledger.BillingResponse
import com.farsitel.bazaar.core.ledger.EntitlementState
import com.farsitel.bazaar.core.ledger.InMemoryPurchaseLedgerStore
import com.farsitel.bazaar.core.ledger.LocalBillingEngine
import com.farsitel.bazaar.core.ledger.PurchaseOrigin
import com.farsitel.bazaar.core.model.DemoCatalog
import com.farsitel.bazaar.core.model.ProductDefinition
import com.farsitel.bazaar.core.model.ProductType
import com.farsitel.bazaar.core.model.PurchasePayload
import com.farsitel.bazaar.core.model.PurchaseState
import com.farsitel.bazaar.core.simulation.SimulationOptions
import java.security.KeyPair

/**
 * Dependency-free assertion suite for billing-core. It is plain Kotlin so it can run on
 * any JVM (`./gradlew :billing-core:jvmSelfTest` or directly via `kotlinc`) and is also
 * invoked method-by-method from the JUnit test classes.
 *
 * Each `test*` function throws [AssertionError] on failure and returns normally on success.
 */
object SelfTest {
    private const val PACKAGE = "com.farsitel.bazaar"

    // ---- fixtures -------------------------------------------------------------------

    private val goldenPublicKey: String by lazy {
        resource("golden_test_public_key.txt").trim()
    }
    private val goldenSignature: String by lazy { resource("golden_receipt.sig").trim() }
    private val goldenReceiptJson: String by lazy { resource("golden_receipt.json").trim() }
    private val devPrivateKeyPem: String by lazy { resource("dev_signing_key_pkcs8.pem") }

    private fun resource(name: String): String =
        checkNotNull(SelfTest::class.java.classLoader?.getResourceAsStream(name)) {
            "Missing test resource $name"
        }.use { it.readBytes().toString(Charsets.UTF_8) }

    private fun assertTrue(condition: Boolean, message: String) {
        if (!condition) throw AssertionError(message)
    }

    private fun assertFalse(condition: Boolean, message: String) = assertTrue(!condition, message)

    private fun assertEquals(expected: Any?, actual: Any?, message: String) {
        if (expected != actual) throw AssertionError("$message: expected <$expected> but was <$actual>")
    }

    private fun config(algorithm: String = "SHA1withRSA", pkg: String? = PACKAGE) = VerificationKeyConfig(
        publicKeyBase64 = goldenPublicKey,
        source = KeySource.TestKeyOverride,
        algorithm = algorithm,
        expectedPackageName = pkg,
    )

    private fun signer(algorithm: String = "SHA1withRSA") =
        ReceiptSigner.fromPrivateKeyMaterial(devPrivateKeyPem, algorithm)

    private class Fixture(
        val engine: LocalBillingEngine,
        val store: InMemoryPurchaseLedgerStore,
        val verifier: PurchaseVerifier,
        val now: () -> Long,
    )

    private fun fixture(
        otherKey: KeyPair? = null,
        now: () -> Long = { 1_700_000_000_000L },
    ): Fixture {
        val publicKey = if (otherKey == null) goldenPublicKey else RsaKeys.encodePublicKey(otherKey.public)
        val keyConfig = VerificationKeyConfig(
            publicKeyBase64 = publicKey,
            source = KeySource.TestKeyOverride,
            algorithm = "SHA1withRSA",
            expectedPackageName = PACKAGE,
        )
        val verifier = PurchaseVerifier(keyConfig)
        val store = InMemoryPurchaseLedgerStore()
        val signer = if (otherKey == null) signer() else ReceiptSigner(otherKey.private)
        val engine = LocalBillingEngine(
            store = store,
            verifier = verifier,
            catalog = DemoCatalog.catalog,
            packageName = PACKAGE,
            signer = signer,
            clock = now,
        )
        return Fixture(engine, store, verifier, now)
    }

    private fun purchasePayload(
        sku: String = DemoCatalog.SKU_PREMIUM,
        token: String = "token-abc",
        packageName: String = PACKAGE,
        state: Int = PurchaseState.PURCHASED,
        time: Long = 1_700_000_000_000L,
    ) = PurchasePayload(
        orderId = "GPA.1.2",
        packageName = packageName,
        productId = sku,
        purchaseTime = time,
        purchaseState = state,
        developerPayload = "payload",
        purchaseToken = token,
    )

    // ---- JSON -------------------------------------------------------------------------

    fun testJsonRoundTrip() {
        val original = """{"orderId":"GPA.1","packageName":"com.farsitel.bazaar","productId":"gas","purchaseTime":1700000000000,"purchaseState":0,"developerPayload":"a\"b\\c\n","purchaseToken":"t-1"}"""
        val parsed = Json.parse(original)
        assertTrue(parsed is JsonValue.Obj, "root is object")
        val reserialized = Json.stringify(parsed)
        assertEquals(original, reserialized, "stringify(parse(x)) must be identity on canonical input")
        assertEquals(original, Json.stringify(Json.parse(reserialized)), "double round trip stable")
    }

    fun testJsonRejectsMalformedInput() {
        for (bad in listOf("", "{", "{\"a\":}", "[1,2", "{\"a\":1} trailing", "\"unterminated", "{'single':1}", "{\"a\":01}", "{\"a\":1,}")) {
            var threw = false
            try {
                Json.parse(bad)
            } catch (e: JsonParseException) {
                threw = true
            }
            assertTrue(threw, "Malformed JSON must be rejected: <$bad>")
        }
    }

    fun testJsonHandlesUnicodeEscapesAndNesting() {
        val parsed = Json.parse("""{"text":"\u0641\u0627\u0631\u0633\u064a\u062a\u0644","list":[true,false,null,-1.5e2]}""")
        val obj = parsed as JsonValue.Obj
        assertEquals("\u0641\u0627\u0631\u0633\u064a\u062a\u0644", (obj.fields["text"] as JsonValue.Str).value, "unicode escape decoding")
        val arr = (obj.fields["list"] as JsonValue.Arr).items
        assertEquals(4, arr.size, "array size")
        assertEquals("-1.5e2", (arr[3] as JsonValue.Num).raw, "number preserved verbatim")
    }

    // ---- Key + signature verification ---------------------------------------------------

    fun testGoldenOpenSslSignedReceiptVerifies() {
        // The golden receipt was signed by OpenSSL (`openssl dgst -sha1 -sign`), proving
        // the Kotlin verifier agrees with an independent implementation.
        val verifier = PurchaseVerifier(config())
        val result = verifier.verifyPurchase(goldenReceiptJson, goldenSignature)
        assertTrue(result is VerificationResult.Valid, "OpenSSL-signed receipt must verify: $result")
        val valid = result as VerificationResult.Valid
        assertEquals("premium", valid.payload.productId, "golden productId")
        assertEquals("test-token-123", valid.payload.purchaseToken, "golden token")
        assertEquals(1700000000000L, valid.payload.purchaseTime, "golden purchase time")
        assertEquals(KeySource.TestKeyOverride, valid.keySource, "key source propagated")
    }

    fun testGoldenReceiptTamperingIsRejected() {
        val verifier = PurchaseVerifier(config())
        val tamperedPayload = goldenReceiptJson.replace("\"productId\":\"premium\"", "\"productId\":\"infinite_gas\"")
        val result = verifier.verifyPurchase(tamperedPayload, goldenSignature)
        assertTrue(result is VerificationResult.Invalid, "tampered payload must fail")
        assertEquals(VerificationResult.Reason.SIGNATURE_MISMATCH, (result as VerificationResult.Invalid).reason, "reason")

        val flippedSig = Base64Flip.flipFirst(goldenSignature)
        val badSig = verifier.verifyPurchase(goldenReceiptJson, flippedSig)
        assertTrue(badSig is VerificationResult.Invalid, "flipped signature must fail")
        assertEquals(VerificationResult.Reason.SIGNATURE_MISMATCH, (badSig as VerificationResult.Invalid).reason, "reason")
    }

    fun testWrongKeyAndWrongAlgorithmFail() {
        val otherKey = RsaKeys.generateKeyPair()
        val verifierWithOtherKey = PurchaseVerifier(
            VerificationKeyConfig(RsaKeys.encodePublicKey(otherKey.public), KeySource.Custom("other"))
        )
        val wrongKey = verifierWithOtherKey.verifyPurchase(goldenReceiptJson, goldenSignature)
        assertTrue(wrongKey is VerificationResult.Invalid, "receipt signed with different key must fail")

        val sha256Verifier = PurchaseVerifier(config(algorithm = "SHA256withRSA"))
        val wrongAlgo = sha256Verifier.verifyPurchase(goldenReceiptJson, goldenSignature)
        assertTrue(wrongAlgo is VerificationResult.Invalid, "SHA-1 signature must fail under SHA256withRSA")
    }

    fun testSignerProducesReceiptsAcceptedByVerifier() {
        for (algo in VerificationKeyConfig.SUPPORTED_SIGNATURE_ALGORITHMS) {
            val signer = signer(algo)
            val payload = purchasePayload(token = "tok-$algo")
            val receipt = signer.sign(payload)
            val verifier = PurchaseVerifier(config(algorithm = algo))
            val result = verifier.verifyPurchase(receipt.signedData, receipt.signatureBase64)
            assertTrue(result is VerificationResult.Valid, "$algo receipt must verify: $result")
            assertEquals(payload, (result as VerificationResult.Valid).payload, "$algo payload round trip")
        }
    }

    fun testVerificationHandlesMalformedInputsGracefully() {
        val verifier = PurchaseVerifier(config())
        val cases = mapOf(
            Pair(null, goldenSignature) to VerificationResult.Reason.MISSING_DATA,
            Pair(goldenReceiptJson, null) to VerificationResult.Reason.MISSING_DATA,
            Pair(goldenReceiptJson, "") to VerificationResult.Reason.MISSING_DATA,
            Pair("", goldenSignature) to VerificationResult.Reason.MISSING_DATA,
            Pair(goldenReceiptJson, "!!!not-base64!!!") to VerificationResult.Reason.BAD_SIGNATURE_ENCODING,
        )
        for ((input, expected) in cases) {
            val result = verifier.verifyPurchase(input.first, input.second)
            assertTrue(result is VerificationResult.Invalid, "input $input must be Invalid")
            assertEquals(expected, (result as VerificationResult.Invalid).reason, "reason for $input")
        }
    }

    fun testSignedGarbagePayloadReportsMalformed() {
        val signer = signer()
        val garbage = "this is not json"
        val sig = signer.sign(garbage)
        val verifier = PurchaseVerifier(config())
        val result = verifier.verifyPurchase(garbage, sig)
        assertTrue(result is VerificationResult.Invalid, "signed garbage must be rejected")
        assertEquals(VerificationResult.Reason.MALFORMED_PAYLOAD, (result as VerificationResult.Invalid).reason, "reason")
    }

    fun testPackageMismatchIsRejected() {
        val signer = signer()
        val receipt = signer.sign(purchasePayload(packageName = "com.evil.app"))
        val verifier = PurchaseVerifier(config(pkg = PACKAGE))
        val result = verifier.verifyPurchase(receipt.signedData, receipt.signatureBase64)
        assertTrue(result is VerificationResult.Invalid, "foreign package receipt must fail")
        assertEquals(VerificationResult.Reason.WRONG_PACKAGE, (result as VerificationResult.Invalid).reason, "reason")
    }

    fun testKeyParsingAcceptsPemAndRejectsGarbage() {
        val pemPublic = "-----BEGIN PUBLIC KEY-----\n" + goldenPublicKey.chunked(64).joinToString("\n") + "\n-----END PUBLIC KEY-----"
        val fromPem = RsaKeys.parsePublicKey(pemPublic)
        val fromRaw = RsaKeys.parsePublicKey(goldenPublicKey)
        assertEquals(fromRaw.encoded.contentHashCode(), fromPem.encoded.contentHashCode(), "PEM and raw base64 parse identically")
        assertTrue(RsaKeys.keySizeBits(fromRaw) >= 2048, "key size")

        var threw = false
        try {
            RsaKeys.parsePublicKey("definitely not a key")
        } catch (e: InvalidKeyMaterialException) {
            threw = true
        }
        assertTrue(threw, "garbage key must throw InvalidKeyMaterialException")

        val pair = RsaKeys.generateKeyPair()
        assertTrue(RsaKeys.matches(pair.private, pair.public), "generated key pair matches")
        assertFalse(RsaKeys.matches(otherKeyPair().private, pair.public), "different keys do not match")
    }

    private fun otherKeyPair() = RsaKeys.generateKeyPair(1024)

    fun testPrivateKeyFromPemAndBase64RoundTrip() {
        val pemSigner = ReceiptSigner.fromPrivateKeyMaterial(devPrivateKeyPem)
        val b64 = devPrivateKeyPem.lines().filterNot { it.startsWith("-----") }.joinToString("")
        val b64Signer = ReceiptSigner.fromPrivateKeyMaterial(b64)
        val receiptA = pemSigner.sign(purchasePayload(token = "pem"))
        val receiptB = b64Signer.sign(purchasePayload(token = "pem"))
        assertTrue(receiptA.signedData == receiptB.signedData, "signers parse to identical payloads")
        val verifier = PurchaseVerifier(config())
        // PKCS#1 v1.5 signatures are deterministic, so both signatures are byte-identical.
        assertEquals(receiptA.signatureBase64, receiptB.signatureBase64, "PKCS#1 v1.5 signing is deterministic")
        assertTrue(verifier.verifyPurchase(receiptB.signedData, receiptB.signatureBase64) is VerificationResult.Valid, "b64 key verifies")
    }

    fun testKeyDerivationAndFingerprint() {
        val pair = RsaKeys.generateKeyPair()
        val derived = RsaKeys.publicKeyFromPrivate(pair.private)
        assertEquals(
            RsaKeys.encodePublicKey(pair.public),
            RsaKeys.encodePublicKey(derived),
            "derived public key matches generated public key",
        )
        assertTrue(RsaKeys.matches(pair.private, derived), "derived public key matches private key")

        val exported = RsaKeys.encodePrivateKey(pair.private)
        val reparsed = RsaKeys.parsePrivateKey(exported)
        assertEquals(RsaKeys.encodePublicKey(pair.public), RsaKeys.encodePublicKey(RsaKeys.publicKeyFromPrivate(reparsed)), "PKCS#8 export round trip")
        assertTrue(RsaKeys.encodePrivateKeyPem(pair.private).contains("BEGIN PRIVATE KEY"), "PEM armor present")
        RsaKeys.parsePrivateKey(RsaKeys.encodePrivateKeyPem(pair.private))
        assertTrue(RsaKeys.matches(RsaKeys.parsePrivateKey(RsaKeys.encodePrivateKeyPem(pair.private)), pair.public), "PEM parses back")

        val fp1 = RsaKeys.fingerprint(RsaKeys.encodePublicKey(pair.public))
        val fp2 = RsaKeys.fingerprint(RsaKeys.encodePublicKey(pair.public))
        val fp3 = RsaKeys.fingerprint(goldenPublicKey)
        assertEquals(fp1, fp2, "fingerprint is deterministic")
        assertTrue(fp1 != fp3, "different keys have different fingerprints")
        assertEquals(8, fp1.split(":").size, "fingerprint has 8 hex groups")
        assertTrue(fp1.split(":").all { it.length == 4 }, "each group has 4 hex chars")
    }

    // ---- Ledger engine -----------------------------------------------------------------

    fun testPurchaseStoresVerifiedRecordAndGrantsOwnership() {
        val fx = fixture()
        val outcome = fx.engine.purchase(DemoCatalog.SKU_PREMIUM)
        assertTrue(outcome is BillingOutcome.Ok, "purchase should succeed: $outcome")
        val record = (outcome as BillingOutcome.Ok).value
        assertEquals("premium", record.productId, "record sku")
        assertEquals(ProductType.INAPP, record.productType, "record type")
        assertEquals(PurchaseOrigin.SIMULATED, record.origin, "origin")

        val snapshot = fx.engine.refresh()
        assertTrue(snapshot.isOwned(DemoCatalog.SKU_PREMIUM), "premium owned")
        assertFalse(snapshot.isOwned(DemoCatalog.SKU_INFINITE_GAS), "infinite gas not owned")
        assertEquals(EntitlementState.OWNED, snapshot.entitlementState(DemoCatalog.SKU_PREMIUM), "state owned")
        assertEquals(EntitlementState.NOT_OWNED, snapshot.entitlementState(DemoCatalog.SKU_GAS), "gas not owned")
    }

    fun testNonConsumableCannotBeBoughtTwice() {
        val fx = fixture()
        assertTrue(fx.engine.purchase(DemoCatalog.SKU_PREMIUM) is BillingOutcome.Ok, "first purchase ok")
        val second = fx.engine.purchase(DemoCatalog.SKU_PREMIUM)
        assertTrue(second is BillingOutcome.Failure, "second purchase must fail")
        assertEquals(BillingResponse.ITEM_ALREADY_OWNED, (second as BillingOutcome.Failure).code, "already owned code")
        assertEquals(1, fx.store.getAll().size, "only one ledger row")
    }

    fun testConsumableCanBeReboughtAfterConsume() {
        val fx = fixture()
        val first = fx.engine.purchase(DemoCatalog.SKU_GAS)
        val record = (first as BillingOutcome.Ok).value
        assertTrue(fx.engine.refresh().isOwned(DemoCatalog.SKU_GAS), "gas owned after purchase")

        val consumed = fx.engine.consume(record.purchaseToken)
        assertTrue(consumed is BillingOutcome.Ok, "consume succeeds: $consumed")
        assertTrue(consumed is BillingOutcome.Ok && consumed.value.consumedAt != null, "consumedAt set")
        assertFalse(fx.engine.refresh().isOwned(DemoCatalog.SKU_GAS), "gas no longer owned after consume")
        assertEquals(EntitlementState.CONSUMED, fx.engine.refresh().entitlementState(DemoCatalog.SKU_GAS), "state consumed")

        val second = fx.engine.purchase(DemoCatalog.SKU_GAS)
        assertTrue(second is BillingOutcome.Ok, "gas can be re-purchased after consume")
        assertEquals(2, fx.store.getAll().size, "two ledger rows (audit trail keeps both)")
        assertTrue(fx.engine.refresh().isOwned(DemoCatalog.SKU_GAS), "gas owned again")
    }

    fun testConsumeTwiceAndConsumeUnknownFail() {
        val fx = fixture()
        val record = (fx.engine.purchase(DemoCatalog.SKU_GAS) as BillingOutcome.Ok).value
        assertTrue(fx.engine.consume(record.purchaseToken) is BillingOutcome.Ok, "first consume ok")
        val again = fx.engine.consume(record.purchaseToken)
        assertTrue(again is BillingOutcome.Failure && again.code == BillingResponse.ITEM_NOT_OWNED, "second consume fails ITEM_NOT_OWNED")
        val unknown = fx.engine.consume("nope")
        assertTrue(unknown is BillingOutcome.Failure && unknown.code == BillingResponse.ITEM_NOT_OWNED, "unknown token fails")
    }

    fun testRefundRevokesEntitlementButKeepsAuditRow() {
        val fx = fixture()
        val record = (fx.engine.purchase(DemoCatalog.SKU_PREMIUM) as BillingOutcome.Ok).value
        val refunded = fx.engine.refund(record.purchaseToken)
        assertTrue(refunded is BillingOutcome.Ok, "refund ok")
        val snapshot = fx.engine.refresh()
        assertFalse(snapshot.isOwned(DemoCatalog.SKU_PREMIUM), "premium no longer owned")
        assertEquals(EntitlementState.REFUNDED, snapshot.entitlementState(DemoCatalog.SKU_PREMIUM), "state refunded")
        assertEquals(1, fx.store.getAll().size, "audit row remains")
        assertTrue(fx.engine.purchase(DemoCatalog.SKU_PREMIUM) is BillingOutcome.Ok, "can buy premium again after refund")
    }

    fun testSubscriptionPurchaseCarriesAutoRenewing() {
        val fx = fixture()
        val outcome = fx.engine.purchase(DemoCatalog.SKU_INFINITE_GAS)
        val record = (outcome as BillingOutcome.Ok).value
        assertEquals(ProductType.SUBS, record.productType, "subs type")
        assertEquals(true, record.autoRenewing, "autoRenewing true")
        assertTrue(fx.engine.refresh().isOwned(DemoCatalog.SKU_INFINITE_GAS), "sub owned")
        val second = fx.engine.purchase(DemoCatalog.SKU_INFINITE_GAS)
        assertTrue(second is BillingOutcome.Failure && second.code == BillingResponse.ITEM_ALREADY_OWNED, "sub not repurchasable while active")
    }

    fun testCanceledPurchaseIsNotRecorded() {
        val fx = fixture()
        val product = DemoCatalog.catalog.find(DemoCatalog.SKU_PREMIUM)!!
        val intent = (fx.engine.beginPurchase(product) as BillingOutcome.Ok).value
        val canceled = fx.engine.completePurchase(intent, accepted = false)
        assertTrue(canceled is BillingOutcome.Failure && canceled.code == BillingResponse.USER_CANCELED, "canceled code")
        assertEquals(0, fx.store.getAll().size, "nothing stored on cancel")
    }

    fun testTamperedReceiptRejectedByImport() {
        val fx = fixture()
        val product = DemoCatalog.catalog.find(DemoCatalog.SKU_PREMIUM)!!
        val corrupted = fx.engine.beginPurchase(product, options = SimulationOptions(corruptSignature = true)) as BillingOutcome.Ok
        val result = fx.engine.completePurchase(corrupted.value, accepted = true)
        assertTrue(result is BillingOutcome.Failure, "corrupted signature must be rejected")
        val failure = result as BillingOutcome.Failure
        assertEquals(BillingResponse.VERIFICATION_FAILED, failure.code, "verification failed code")
        assertEquals(VerificationResult.Reason.SIGNATURE_MISMATCH, failure.verification?.reason, "reason mismatch")
        assertEquals(0, fx.store.getAll().size, "no ledger row for invalid receipt")

        val tampered = fx.engine.beginPurchase(product, options = SimulationOptions(tamperPayloadAfterSigning = true)) as BillingOutcome.Ok
        val tamperedResult = fx.engine.importReceipt(tampered.value.receipt.signedData, tampered.value.receipt.signatureBase64)
        assertTrue(tamperedResult is BillingOutcome.Failure, "post-signing tamper must be rejected")
        assertEquals(0, fx.store.getAll().size, "still no ledger rows")
    }

    fun testReceiptWithForeignKeyIsRejected() {
        val attackerKey = RsaKeys.generateKeyPair()
        val fx = fixture() // trusts golden key
        val attackerSigner = ReceiptSigner(attackerKey.private)
        val forged = attackerSigner.sign(purchasePayload(token = "forged-token"))
        val result = fx.engine.importReceipt(forged.signedData, forged.signatureBase64)
        assertTrue(result is BillingOutcome.Failure, "forged receipt must fail")
        assertEquals(BillingResponse.VERIFICATION_FAILED, (result as BillingOutcome.Failure).code, "code")
        assertEquals(0, fx.store.getAll().size, "no ledger rows")
    }

    fun testUnknownSkuAndBlankTokenAreRejected() {
        val fx = fixture()
        val signer = signer()
        val unknown = signer.sign(purchasePayload(sku = "not_in_catalog", token = "t-unknown"))
        val unknownResult = fx.engine.importReceipt(unknown.signedData, unknown.signatureBase64)
        assertTrue(unknownResult is BillingOutcome.Failure && unknownResult.code == BillingResponse.ITEM_UNAVAILABLE, "unknown sku rejected")

        val blank = signer.sign(purchasePayload(token = "   "))
        val blankResult = fx.engine.importReceipt(blank.signedData, blank.signatureBase64)
        assertTrue(blankResult is BillingOutcome.Failure && blankResult.code == BillingResponse.DEVELOPER_ERROR, "blank token rejected")
    }

    fun testDuplicateTokenCannotBeRebound() {
        val fx = fixture()
        val signer = signer()
        val receipt = signer.sign(purchasePayload(sku = "gas", token = "shared-token"))
        assertTrue(fx.engine.importReceipt(receipt.signedData, receipt.signatureBase64) is BillingOutcome.Ok, "first import ok")
        // Same token replayed: idempotent, returns existing row.
        val replay = fx.engine.importReceipt(receipt.signedData, receipt.signatureBase64)
        assertTrue(replay is BillingOutcome.Ok, "identical replay is idempotent")
        // Same token, different contents (different purchase time changes the signed body).
        val different = signer.sign(purchasePayload(sku = "gas", token = "shared-token", time = 1_700_000_000_999L))
        val conflict = fx.engine.importReceipt(different.signedData, different.signatureBase64)
        assertTrue(conflict is BillingOutcome.Failure && conflict.code == BillingResponse.DUPLICATE_TOKEN, "token rebind rejected")
        assertEquals(1, fx.store.getAll().size, "one row only")
    }

    fun testNonConsumableReceiptImportRequiresNoExistingOwnership() {
        val fx = fixture()
        val signer = signer()
        val first = signer.sign(purchasePayload(sku = "premium", token = "prem-1"))
        val second = signer.sign(purchasePayload(sku = "premium", token = "prem-2"))
        assertTrue(fx.engine.importReceipt(first.signedData, first.signatureBase64) is BillingOutcome.Ok, "first premium ok")
        val dup = fx.engine.importReceipt(second.signedData, second.signatureBase64)
        assertTrue(dup is BillingOutcome.Failure && dup.code == BillingResponse.ITEM_ALREADY_OWNED, "second live premium receipt rejected")
    }

    // ---- Offline persistence semantics ---------------------------------------------------

    fun testLedgerSurvivesEngineRestart() {
        val store = InMemoryPurchaseLedgerStore()
        val now = { 1_700_000_000_000L }
        val first = LocalBillingEngine(store, PurchaseVerifier(config()), DemoCatalog.catalog, PACKAGE, signer(), now)
        val record = (first.purchase(DemoCatalog.SKU_PREMIUM) as BillingOutcome.Ok).value

        // New process: fresh engine, fresh verifier, same database store.
        val second = LocalBillingEngine(store, PurchaseVerifier(config()), DemoCatalog.catalog, PACKAGE, signer(), now)
        val snapshot = second.refresh()
        assertTrue(snapshot.isOwned(DemoCatalog.SKU_PREMIUM), "ownership restored after restart")
        assertEquals(record.purchaseToken, snapshot.activeEntry(DemoCatalog.SKU_PREMIUM)?.record?.purchaseToken, "same token")
        // With no signer at all (release build without test key) previously verified rows still work.
        val readOnly = LocalBillingEngine(store, PurchaseVerifier(config()), DemoCatalog.catalog, PACKAGE, signer = null, clock = now)
        assertTrue(readOnly.refresh().isOwned(DemoCatalog.SKU_PREMIUM), "read-only engine sees entitlement")
        val denied = readOnly.purchase(DemoCatalog.SKU_GAS)
        assertTrue(denied is BillingOutcome.Failure && denied.code == BillingResponse.LOCAL_SIGNER_UNAVAILABLE, "no signer -> no new purchases")
    }

    fun testTamperedLedgerRowIsDetectedAndGrantsNothing() {
        val fx = fixture()
        val record = (fx.engine.purchase(DemoCatalog.SKU_GAS) as BillingOutcome.Ok).value
        // Simulate a rooted-device edit: flip the SKU column and the signed payload so the
        // row claims to be "premium".
        val forged = record.copy(
            productId = DemoCatalog.SKU_PREMIUM,
            signedData = record.signedData.replace("\"productId\":\"gas\"", "\"productId\":\"premium\""),
            purchaseState = PurchaseState.PURCHASED,
            consumedAt = null,
        )
        fx.store.update(forged)
        val snapshot = fx.engine.refresh()
        assertFalse(snapshot.isOwned(DemoCatalog.SKU_PREMIUM), "forged premium row grants nothing")
        assertEquals(EntitlementState.INVALID, snapshot.entitlementState(DemoCatalog.SKU_PREMIUM), "state invalid")
        assertEquals(1, snapshot.invalidEntries.size, "invalid entries surfaced")

        // Even a perfectly re-signed row cannot be consumed after an unverified edit.
        val consumeForged = fx.engine.consume(forged.purchaseToken)
        assertTrue(consumeForged is BillingOutcome.Failure && consumeForged.code == BillingResponse.VERIFICATION_FAILED, "consume verifies first")
    }

    fun testColumnMismatchWithValidSignatureIsDetected() {
        val fx = fixture()
        val record = (fx.engine.purchase(DemoCatalog.SKU_GAS) as BillingOutcome.Ok).value
        // Signature still valid, but the denormalized SKU column was edited.
        fx.store.update(record.copy(productId = DemoCatalog.SKU_PREMIUM))
        val snapshot = fx.engine.refresh()
        assertFalse(snapshot.isOwned(DemoCatalog.SKU_PREMIUM), "mismatched column grants nothing")
        assertFalse(snapshot.isOwned(DemoCatalog.SKU_GAS), "original sku does not match column either")
        assertEquals(EntitlementState.INVALID, snapshot.entitlementState(DemoCatalog.SKU_PREMIUM), "invalid detected")
    }

    fun testKeyRotationReEvaluatesLedger() {
        val fx = fixture()
        assertTrue(fx.engine.purchase(DemoCatalog.SKU_PREMIUM) is BillingOutcome.Ok, "purchase under golden key")

        val newKey = RsaKeys.generateKeyPair()
        fx.verifier.updateConfig(
            VerificationKeyConfig(RsaKeys.encodePublicKey(newKey.public), KeySource.Custom("rotated"))
        )
        val afterRotation = fx.engine.refresh()
        assertFalse(afterRotation.isOwned(DemoCatalog.SKU_PREMIUM), "old receipts no longer trusted after rotation")
        assertEquals(EntitlementState.INVALID, afterRotation.entitlementState(DemoCatalog.SKU_PREMIUM), "marked invalid")

        fx.verifier.updateConfig(config())
        assertTrue(fx.engine.refresh().isOwned(DemoCatalog.SKU_PREMIUM), "restoring the key restores entitlement")
    }

    fun testDeleteAndClearLedger() {
        val fx = fixture()
        val record = (fx.engine.purchase(DemoCatalog.SKU_PREMIUM) as BillingOutcome.Ok).value
        assertTrue(fx.engine.deleteRecord(record.purchaseToken) is BillingOutcome.Ok, "delete ok")
        assertFalse(fx.engine.deleteRecord(record.purchaseToken) is BillingOutcome.Ok, "second delete fails")
        assertTrue(fx.store.getAll().isEmpty(), "store empty")
        assertTrue(fx.engine.purchase(DemoCatalog.SKU_GAS) is BillingOutcome.Ok, "purchase after delete ok")
        assertTrue(fx.engine.clearLedger() is BillingOutcome.Ok, "clear ok")
        assertTrue(fx.store.getAll().isEmpty(), "store empty after clear")
    }

    fun testVerifyOnlyDoesNotPersist() {
        val fx = fixture()
        val receipt = signer().sign(purchasePayload(sku = "premium", token = "verify-only"))
        val valid = fx.engine.verifyOnly(receipt.signedData, receipt.signatureBase64)
        assertTrue(valid is VerificationResult.Valid, "verifyOnly valid")
        assertTrue(fx.store.getAll().isEmpty(), "verifyOnly leaves ledger untouched")
        val invalid = fx.engine.verifyOnly(receipt.signedData, Base64Flip.flipFirst(receipt.signatureBase64))
        assertTrue(invalid is VerificationResult.Invalid, "verifyOnly invalid")
    }

    fun testSnapshotQueries() {
        val fx = fixture()
        val gas = (fx.engine.purchase(DemoCatalog.SKU_GAS) as BillingOutcome.Ok).value
        val premium = (fx.engine.purchase(DemoCatalog.SKU_PREMIUM) as BillingOutcome.Ok).value
        fx.engine.consume(gas.purchaseToken)
        val snapshot = fx.engine.refresh()
        assertEquals(setOf(DemoCatalog.SKU_PREMIUM), snapshot.ownedSkus(), "owned skus")
        assertEquals(2, snapshot.entries.size, "both rows visible")
        assertEquals(1, snapshot.activeEntries.size, "one active entry")
        assertEquals(premium.purchaseToken, snapshot.activeEntry(DemoCatalog.SKU_PREMIUM)?.record?.purchaseToken, "active entry token")
        assertEquals(1, snapshot.entriesFor(DemoCatalog.SKU_GAS).size, "gas history kept")
        assertEquals(1_700_000_000_000L, snapshot.generatedAt, "snapshot timestamp from clock")
    }

    fun testCustomCatalogProduct() {
        val catalog = com.farsitel.bazaar.core.model.ProductCatalog(
            listOf(
                ProductDefinition("coins_100", ProductType.INAPP, "100 coins", "Starter pack", "$1", consumable = true),
                ProductDefinition("vip", ProductType.INAPP, "VIP", "Lifetime VIP", "$9"),
            )
        )
        val store = InMemoryPurchaseLedgerStore()
        val engine = LocalBillingEngine(store, PurchaseVerifier(config()), catalog, PACKAGE, signer())
        val outcome = engine.purchase("coins_100")
        assertTrue(outcome is BillingOutcome.Ok, "custom catalog purchase: $outcome")
        assertTrue(engine.refresh().isOwned("coins_100"), "custom sku owned")
        val missing = engine.purchase("nonexistent")
        assertTrue(missing is BillingOutcome.Failure && missing.code == BillingResponse.ITEM_UNAVAILABLE, "unknown sku unavailable")
    }

    // ---- Runner -------------------------------------------------------------------------

    /** All test functions in a stable order. */
    val allTests: List<Pair<String, () -> Unit>> = listOf(
        "testJsonRoundTrip" to ::testJsonRoundTrip,
        "testJsonRejectsMalformedInput" to ::testJsonRejectsMalformedInput,
        "testJsonHandlesUnicodeEscapesAndNesting" to ::testJsonHandlesUnicodeEscapesAndNesting,
        "testGoldenOpenSslSignedReceiptVerifies" to ::testGoldenOpenSslSignedReceiptVerifies,
        "testGoldenReceiptTamperingIsRejected" to ::testGoldenReceiptTamperingIsRejected,
        "testWrongKeyAndWrongAlgorithmFail" to ::testWrongKeyAndWrongAlgorithmFail,
        "testSignerProducesReceiptsAcceptedByVerifier" to ::testSignerProducesReceiptsAcceptedByVerifier,
        "testVerificationHandlesMalformedInputsGracefully" to ::testVerificationHandlesMalformedInputsGracefully,
        "testSignedGarbagePayloadReportsMalformed" to ::testSignedGarbagePayloadReportsMalformed,
        "testPackageMismatchIsRejected" to ::testPackageMismatchIsRejected,
        "testKeyParsingAcceptsPemAndRejectsGarbage" to ::testKeyParsingAcceptsPemAndRejectsGarbage,
        "testPrivateKeyFromPemAndBase64RoundTrip" to ::testPrivateKeyFromPemAndBase64RoundTrip,
        "testKeyDerivationAndFingerprint" to ::testKeyDerivationAndFingerprint,
        "testPurchaseStoresVerifiedRecordAndGrantsOwnership" to ::testPurchaseStoresVerifiedRecordAndGrantsOwnership,
        "testNonConsumableCannotBeBoughtTwice" to ::testNonConsumableCannotBeBoughtTwice,
        "testConsumableCanBeReboughtAfterConsume" to ::testConsumableCanBeReboughtAfterConsume,
        "testConsumeTwiceAndConsumeUnknownFail" to ::testConsumeTwiceAndConsumeUnknownFail,
        "testRefundRevokesEntitlementButKeepsAuditRow" to ::testRefundRevokesEntitlementButKeepsAuditRow,
        "testSubscriptionPurchaseCarriesAutoRenewing" to ::testSubscriptionPurchaseCarriesAutoRenewing,
        "testCanceledPurchaseIsNotRecorded" to ::testCanceledPurchaseIsNotRecorded,
        "testTamperedReceiptRejectedByImport" to ::testTamperedReceiptRejectedByImport,
        "testReceiptWithForeignKeyIsRejected" to ::testReceiptWithForeignKeyIsRejected,
        "testUnknownSkuAndBlankTokenAreRejected" to ::testUnknownSkuAndBlankTokenAreRejected,
        "testDuplicateTokenCannotBeRebound" to ::testDuplicateTokenCannotBeRebound,
        "testNonConsumableReceiptImportRequiresNoExistingOwnership" to ::testNonConsumableReceiptImportRequiresNoExistingOwnership,
        "testLedgerSurvivesEngineRestart" to ::testLedgerSurvivesEngineRestart,
        "testTamperedLedgerRowIsDetectedAndGrantsNothing" to ::testTamperedLedgerRowIsDetectedAndGrantsNothing,
        "testColumnMismatchWithValidSignatureIsDetected" to ::testColumnMismatchWithValidSignatureIsDetected,
        "testKeyRotationReEvaluatesLedger" to ::testKeyRotationReEvaluatesLedger,
        "testDeleteAndClearLedger" to ::testDeleteAndClearLedger,
        "testVerifyOnlyDoesNotPersist" to ::testVerifyOnlyDoesNotPersist,
        "testSnapshotQueries" to ::testSnapshotQueries,
        "testCustomCatalogProduct" to ::testCustomCatalogProduct,
    )

    /** Runs every test, prints a summary, returns process exit code (0 = all passed). */
    @JvmStatic
    fun main(args: Array<String>) {
        var passed = 0
        val failures = ArrayList<String>()
        for ((name, fn) in allTests) {
            try {
                fn()
                passed++
                println("PASS  $name")
            } catch (t: Throwable) {
                failures.add(name)
                println("FAIL  $name")
                println("      ${t::class.simpleName}: ${t.message}")
            }
        }
        println()
        println("billing-core self test: $passed/${allTests.size} passed, ${failures.size} failed")
        if (failures.isNotEmpty()) {
            println("Failed: ${failures.joinToString(", ")}")
            kotlin.system.exitProcess(1)
        }
    }
}

/** Test helper: flips the first bit of a base64 signature to simulate corruption. */
object Base64Flip {
    fun flipFirst(signatureBase64: String): String {
        val bytes = com.farsitel.bazaar.core.crypto.Base64Codec.decodeLenient(signatureBase64).copyOf()
        if (bytes.isEmpty()) return signatureBase64
        bytes[0] = (bytes[0].toInt() xor 0xFF).toByte()
        return com.farsitel.bazaar.core.crypto.Base64Codec.encode(bytes)
    }
}
