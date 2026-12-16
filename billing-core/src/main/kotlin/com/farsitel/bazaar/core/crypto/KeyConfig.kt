package com.farsitel.bazaar.core.crypto

/**
 * Where the verifier's public key comes from.
 *
 * Selection order inside [com.farsitel.bazaar.core.crypto.PurchaseVerifier]:
 *  1. `TEST_KEY_OVERRIDE` - a key pinned from the debug panel / build config for
 *     development. Never shipped in release builds by the demo app.
 *  2. `CAFE_BAZAAR` - the app's *app-specific* public key from the Cafe Bazaar
 *     developer console (RSA public key, base64 of X.509 SubjectPublicKeyInfo).
 *  3. `CUSTOM` - any other RSA public key (white-label stores, self-hosted backends).
 */
sealed interface KeySource {
    data object CafeBazaar : KeySource
    data class Custom(val label: String) : KeySource
    data object TestKeyOverride : KeySource
}

/**
 * Immutable description of the key the verifier should trust.
 *
 * `publicKeyBase64` is a base64-encoded X.509 `SubjectPublicKeyInfo` (the same string the
 * Bazaar developer console shows as "RSA public key" and that TrivialDrive pastes into
 * `base64EncodedPublicKey`).
 */
data class VerificationKeyConfig(
    val publicKeyBase64: String,
    val source: KeySource,
    val algorithm: String = "SHA1withRSA",
    val expectedPackageName: String? = null,
) {
    init {
        require(publicKeyBase64.isNotBlank()) { "publicKeyBase64 must not be blank" }
        require(algorithm in SUPPORTED_SIGNATURE_ALGORITHMS) {
            "Unsupported signature algorithm '$algorithm'. Supported: $SUPPORTED_SIGNATURE_ALGORITHMS"
        }
    }

    fun withAlgorithm(algorithm: String): VerificationKeyConfig = copy(algorithm = algorithm)

    fun withExpectedPackageName(packageName: String): VerificationKeyConfig = copy(expectedPackageName = packageName)

    companion object {
        /**
         * Algorithms accepted by the verifier. `SHA1withRSA` is what Cafe Bazaar's
         * billing service signs with (and what TrivialDrive's `Security.java` uses);
         * the SHA-256 variants are offered for environments that have migrated.
         */
        val SUPPORTED_SIGNATURE_ALGORITHMS: Set<String> = setOf(
            "SHA1withRSA",
            "SHA256withRSA",
            "SHA512withRSA",
        )

        const val DEFAULT_ALGORITHM: String = "SHA1withRSA"

        /**
         * Builds a config straight from a Cafe Bazaar developer console "RSA public key".
         * Throws [IllegalArgumentException] if the key is blank or not a valid RSA key.
         */
        fun fromCafeBazaarKey(
            publicKeyBase64: String,
            algorithm: String = DEFAULT_ALGORITHM,
            expectedPackageName: String? = null,
        ): VerificationKeyConfig {
            val config = VerificationKeyConfig(
                publicKeyBase64 = publicKeyBase64,
                source = KeySource.CafeBazaar,
                algorithm = algorithm,
                expectedPackageName = expectedPackageName,
            )
            // Validate eagerly so misconfiguration surfaces at startup, not at purchase time.
            RsaKeys.parsePublicKey(config.publicKeyBase64)
            return config
        }

        fun fromTestKey(
            publicKeyBase64: String,
            algorithm: String = DEFAULT_ALGORITHM,
            expectedPackageName: String? = null,
        ): VerificationKeyConfig {
            val config = VerificationKeyConfig(
                publicKeyBase64 = publicKeyBase64,
                source = KeySource.TestKeyOverride,
                algorithm = algorithm,
                expectedPackageName = expectedPackageName,
            )
            RsaKeys.parsePublicKey(config.publicKeyBase64)
            return config
        }
    }
}
