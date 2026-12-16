package com.farsitel.bazaar.core.tools

import com.farsitel.bazaar.core.crypto.KeySource
import com.farsitel.bazaar.core.crypto.PurchaseVerifier
import com.farsitel.bazaar.core.crypto.ReceiptSigner
import com.farsitel.bazaar.core.crypto.RsaKeys
import com.farsitel.bazaar.core.crypto.VerificationKeyConfig
import com.farsitel.bazaar.core.crypto.VerificationResult
import com.farsitel.bazaar.core.ledger.BillingOutcome
import com.farsitel.bazaar.core.ledger.InMemoryPurchaseLedgerStore
import com.farsitel.bazaar.core.ledger.LocalBillingEngine
import com.farsitel.bazaar.core.model.DemoCatalog
import com.farsitel.bazaar.core.model.ProductDefinition
import com.farsitel.bazaar.core.model.ProductType
import com.farsitel.bazaar.core.model.PurchasePayload
import com.farsitel.bazaar.core.model.PurchaseState
import com.farsitel.bazaar.core.simulation.ReceiptSimulator
import com.farsitel.bazaar.core.simulation.TokenGenerator
import java.io.File

/**
 * Headless command-line companion for the Android app. Everything it does uses the same
 * [LocalBillingEngine] / [PurchaseVerifier] / [ReceiptSimulator] code paths as the UI, so
 * it doubles as a quick integration test and as a token-generation utility for CI.
 *
 * Usage:
 * ```
 *   keygen
 *   sign    --key <pem|base64> [--sku premium] [--type inapp|subs] [--pkg com.farsitel.bazaar]
 *           [--token <token>] [--payload <text>] [--state 0|1|2] [--time <millis>]
 *   verify  --pub <base64> --data <json> --sig <base64> [--alg SHA1withRSA] [--pkg <name>]
 *   demo
 * ```
 */
object BillingCli {
    @JvmStatic
    fun main(args: Array<String>) {
        if (args.isEmpty()) {
            printUsage()
            return
        }
        try {
            when (args[0]) {
                "keygen" -> keygen()
                "sign" -> sign(parseFlags(args.drop(1)))
                "verify" -> verify(parseFlags(args.drop(1)))
                "demo" -> demo()
                else -> {
                    println("Unknown command '${args[0]}'\n")
                    printUsage()
                }
            }
        } catch (e: IllegalArgumentException) {
            System.err.println("error: ${e.message}")
            kotlin.system.exitProcess(2)
        }
    }

    private fun printUsage() {
        println(
            """
            billing-core CLI - local Cafe Bazaar IAP token utilities

              keygen
                  Generate a 2048-bit RSA test key pair. Prints the base64 X.509 public
                  key (paste into Settings > Trusted key) and the PKCS#8 private key PEM
                  (paste into Settings > Test signing key).

              sign --key <pem|base64> [--sku premium] [--type inapp|subs]
                   [--pkg com.farsitel.bazaar] [--token <token>] [--payload <text>]
                   [--state 0|1|2] [--time <millis>] [--corrupt] [--tamper]
                  Build and sign a v3 purchase receipt. Prints the signed JSON, the
                  base64 SHA1withRSA signature and a ready-to-paste Token Lab form.
                  --corrupt flips signature bytes, --tamper edits the body after signing
                  (both must be rejected by the verifier).

              verify --pub <base64> --data <json> --sig <base64> [--alg SHA1withRSA]
                     [--pkg <expected package>]
                  Verify a receipt locally with the same code the app uses.

              demo
                  Run a scripted offline purchase / consume / refund / restart scenario
                  against the in-memory ledger and print the resulting entitlements.
            """.trimIndent()
        )
    }

    private data class Flags(val map: Map<String, String>, val switches: Set<String>) {
        fun value(name: String): String? = map[name]
        fun require(name: String): String = map[name] ?: throw IllegalArgumentException("missing --$name")
        fun has(name: String): Boolean = switches.contains(name) || map.containsKey(name)
    }

    private fun parseFlags(args: List<String>): Flags {
        val map = LinkedHashMap<String, String>()
        val switches = LinkedHashSet<String>()
        var i = 0
        while (i < args.size) {
            val arg = args[i]
            if (!arg.startsWith("--")) throw IllegalArgumentException("unexpected argument '$arg'")
            val name = arg.removePrefix("--")
            val next = args.getOrNull(i + 1)
            if (next == null || next.startsWith("--")) {
                switches.add(name)
                map[name] = "true"
                i++
            } else {
                map[name] = next
                i += 2
            }
        }
        return Flags(map, switches)
    }

    private fun keygen() {
        val pair = RsaKeys.generateKeyPair()
        val publicBase64 = RsaKeys.encodePublicKey(pair.public)
        println("# Test key pair generated (2048-bit RSA). Keep the private key local.")
        println("# Public key fingerprint: ${RsaKeys.fingerprint(publicBase64)}")
        println("PUBLIC_KEY=$publicBase64")
        println("PRIVATE_KEY_PEM:")
        print(RsaKeys.encodePrivateKeyPem(pair.private))
    }

    private fun sign(flags: Flags) {
        val keyMaterial = if (flags.value("key-file") != null) {
            File(flags.require("key-file")).readText()
        } else {
            flags.require("key")
        }
        val signer = ReceiptSigner.fromPrivateKeyMaterial(keyMaterial)
        val sku = flags.value("sku") ?: DemoCatalog.SKU_PREMIUM
        val type = ProductType.fromWire(flags.value("type") ?: "inapp")
            ?: throw IllegalArgumentException("--type must be inapp or subs")
        val pkg = flags.value("pkg") ?: "com.farsitel.bazaar"
        val token = flags.value("token") ?: TokenGenerator().newPurchaseToken()
        val payloadText = flags.value("payload") ?: ""
        val state = flags.value("state")?.toIntOrNull() ?: PurchaseState.PURCHASED
        val time = flags.value("time")?.toLongOrNull() ?: System.currentTimeMillis()
        val product = ProductDefinition(sku, type, sku, sku, "0", autoRenewing = type == ProductType.SUBS)

        val simulator = ReceiptSimulator(signer, pkg)
        val options = com.farsitel.bazaar.core.simulation.SimulationOptions(
            corruptSignature = flags.has("corrupt"),
            tamperPayloadAfterSigning = flags.has("tamper"),
        )
        var receipt = simulator.createReceipt(product, payloadText, options)
        if (flags.value("token") != null) {
            // Re-sign with the requested token so callers can create deterministic fixtures.
            val payload = PurchasePayload(
                orderId = TokenGenerator().newOrderId(),
                packageName = pkg,
                productId = sku,
                purchaseTime = time,
                purchaseState = state,
                developerPayload = payloadText,
                purchaseToken = token,
                autoRenewing = if (type == ProductType.SUBS) true else null,
            )
            receipt = signer.sign(payload)
            if (options.corruptSignature) receipt = receipt.copy(signatureBase64 = corrupt(receipt.signatureBase64))
            if (options.tamperPayloadAfterSigning) {
                val forged = payload.copy(productId = if (sku == "premium") "gas" else "premium").toCanonicalJson()
                receipt = receipt.copy(signedData = forged)
            }
        }
        println("SIGNED_DATA=${receipt.signedData}")
        println("SIGNATURE=${receipt.signatureBase64}")
        println("# Paste into Token Lab -> Verify:")
        println("#   signedData:  ${receipt.signedData}")
        println("#   signature:   ${receipt.signatureBase64}")
    }

    private fun corrupt(signatureBase64: String): String {
        val bytes = com.farsitel.bazaar.core.crypto.Base64Codec.decodeLenient(signatureBase64).copyOf()
        if (bytes.isNotEmpty()) bytes[0] = (bytes[0].toInt() xor 0xFF).toByte()
        return com.farsitel.bazaar.core.crypto.Base64Codec.encode(bytes)
    }

    private fun verify(flags: Flags) {
        val publicKey = if (flags.value("pub-file") != null) {
            File(flags.require("pub-file")).readText().trim()
        } else {
            flags.require("pub")
        }
        val config = VerificationKeyConfig(
            publicKeyBase64 = publicKey,
            source = KeySource.Custom("cli"),
            algorithm = flags.value("alg") ?: VerificationKeyConfig.DEFAULT_ALGORITHM,
            expectedPackageName = flags.value("pkg"),
        )
        val verifier = PurchaseVerifier(config)
        val result = verifier.verifyPurchase(flags.require("data"), flags.require("sig"))
        when (result) {
            is VerificationResult.Valid -> {
                println("VALID")
                println("  productId=${result.payload.productId}")
                println("  packageName=${result.payload.packageName}")
                println("  purchaseToken=${result.payload.purchaseToken}")
                println("  purchaseState=${PurchaseState.describe(result.payload.purchaseState)}")
                println("  algorithm=${result.algorithm}")
            }
            is VerificationResult.Invalid -> {
                println("INVALID reason=${result.reason} detail=${result.detail}")
                kotlin.system.exitProcess(1)
            }
        }
    }

    private fun demo() {
        val keyPair = RsaKeys.generateKeyPair()
        val publicBase64 = RsaKeys.encodePublicKey(keyPair.public)
        val config = VerificationKeyConfig.fromTestKey(publicBase64, expectedPackageName = "com.farsitel.bazaar")
        val store = InMemoryPurchaseLedgerStore()
        var fakeClock = 1_700_000_000_000L
        val engine = LocalBillingEngine(
            store = store,
            verifier = PurchaseVerifier(config),
            catalog = DemoCatalog.catalog,
            packageName = "com.farsitel.bazaar",
            signer = ReceiptSigner(keyPair.private),
            clock = { fakeClock },
        )

        println("== offline purchase: premium ==")
        report(engine.purchase(DemoCatalog.SKU_PREMIUM))

        println("== offline purchase: gas (consumable) ==")
        val gas = engine.purchase(DemoCatalog.SKU_GAS)
        report(gas)
        (gas as? BillingOutcome.Ok)?.let { outcome ->
            fakeClock += 1_000
            println("== consume gas ==")
            report(engine.consume(outcome.value.purchaseToken))
        }

        println("== offline purchase: infinite_gas (subscription) ==")
        report(engine.purchase(DemoCatalog.SKU_INFINITE_GAS))

        println("== snapshot after 3 purchases ==")
        printSnapshot(engine)

        println("== simulate app restart with no signing key (release build) ==")
        val restarted = LocalBillingEngine(
            store = store,
            verifier = PurchaseVerifier(config),
            catalog = DemoCatalog.catalog,
            packageName = "com.farsitel.bazaar",
            signer = null,
            clock = { fakeClock },
        )
        printSnapshot(restarted)

        println("== refund premium ==")
        val premiumEntry = restarted.refresh().activeEntry(DemoCatalog.SKU_PREMIUM)
        if (premiumEntry != null) {
            report(restarted.refund(premiumEntry.record.purchaseToken))
        }
        printSnapshot(restarted)
    }

    private fun report(outcome: BillingOutcome<*>) {
        when (outcome) {
            is BillingOutcome.Ok -> println("  OK  ${outcome.message}")
            is BillingOutcome.Failure -> println("  ERR ${outcome.code} ${outcome.message}")
        }
    }

    private fun printSnapshot(engine: LocalBillingEngine) {
        val snapshot = engine.refresh()
        println("  ownedSkus=${snapshot.ownedSkus()}")
        for (entry in snapshot.entries) {
            println(
                "  - ${entry.record.productId} [${entry.record.productType.wireName}] " +
                    "state=${entry.entitlementState} token=${entry.record.purchaseToken.take(8)}..."
            )
        }
    }
}
