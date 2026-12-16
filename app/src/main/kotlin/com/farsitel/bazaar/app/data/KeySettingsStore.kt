package com.farsitel.bazaar.app.data

import android.content.Context
import android.content.SharedPreferences
import com.farsitel.bazaar.core.crypto.KeySource
import com.farsitel.bazaar.core.crypto.RsaKeys
import com.farsitel.bazaar.core.crypto.VerificationKeyConfig

/**
 * Persisted billing key configuration.
 *
 * Keys are NOT secrets by themselves, but the test *private* key must stay on the
 * development machine / debug build. It is stored in app-private SharedPreferences
 * (`MODE_PRIVATE`) and this file is excluded from backup (see `backup_rules.xml`).
 */
data class KeySettings(
    /** Base64 X.509 RSA public key the verifier trusts ("" when unset). */
    val trustedPublicKey: String = "",
    val source: KeySource = KeySource.CafeBazaar,
    val algorithm: String = VerificationKeyConfig.DEFAULT_ALGORITHM,
    /** PKCS#8 PEM/base64 private key used ONLY to sign simulated receipts. */
    val testSigningKey: String = "",
    /** When true, ledger rows are re-verified with the test key override. */
    val useTestKeyOverride: Boolean = false,
) {
    val hasTrustedKey: Boolean get() = trustedPublicKey.isNotBlank()
    val hasTestSigningKey: Boolean get() = testSigningKey.isNotBlank()

    /**
     * Builds the config the verifier should use. Returns null when no key is configured.
     * When a test signing key is present but no public key, the public key is derived from
     * it so "generate + use test key" is a single step.
     */
    fun effectiveVerificationConfig(): VerificationKeyConfig? {
        if (useTestKeyOverride || !hasTrustedKey) {
            if (hasTestSigningKey) {
                val derived = runCatching {
                    RsaKeys.encodePublicKey(RsaKeys.publicKeyFromPrivate(RsaKeys.parsePrivateKey(testSigningKey)))
                }.getOrNull()
                if (derived != null) {
                    return VerificationKeyConfig(
                        publicKeyBase64 = derived,
                        source = KeySource.TestKeyOverride,
                        algorithm = algorithm,
                    )
                }
            }
            if (!hasTrustedKey) return null
        }
        return VerificationKeyConfig(
            publicKeyBase64 = trustedPublicKey,
            source = source,
            algorithm = algorithm,
        )
    }
}

/** Reads/writes [KeySettings] from app-private SharedPreferences. */
class KeySettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): KeySettings = KeySettings(
        trustedPublicKey = prefs.getString(KEY_TRUSTED_PUBLIC, "").orEmpty(),
        source = when (prefs.getString(KEY_SOURCE, null)) {
            // Explicit tokens (not class names) so R8 obfuscation cannot change them.
            SOURCE_CAFE_BAZAAR -> KeySource.CafeBazaar
            SOURCE_TEST_KEY_OVERRIDE -> KeySource.TestKeyOverride
            SOURCE_CUSTOM -> KeySource.Custom(prefs.getString(KEY_CUSTOM_LABEL, "custom").orEmpty())
            null -> KeySource.CafeBazaar
            // Older installs stored `KeySource::class.simpleName`; accept those too.
            KeySource.CafeBazaar::class.simpleName -> KeySource.CafeBazaar
            KeySource.TestKeyOverride::class.simpleName -> KeySource.TestKeyOverride
            else -> KeySource.Custom(prefs.getString(KEY_CUSTOM_LABEL, "custom").orEmpty())
        },
        algorithm = prefs.getString(KEY_ALGORITHM, VerificationKeyConfig.DEFAULT_ALGORITHM)
            ?: VerificationKeyConfig.DEFAULT_ALGORITHM,
        testSigningKey = prefs.getString(KEY_TEST_SIGNING, "").orEmpty(),
        useTestKeyOverride = prefs.getBoolean(KEY_TEST_OVERRIDE, false),
    )

    fun save(settings: KeySettings) {
        val editor = prefs.edit()
            .putString(KEY_TRUSTED_PUBLIC, settings.trustedPublicKey)
            .putString(KEY_SOURCE, settings.source.storageToken())
            .putString(
                KEY_CUSTOM_LABEL,
                (settings.source as? KeySource.Custom)?.label.orEmpty(),
            )
            .putString(KEY_ALGORITHM, settings.algorithm)
            .putString(KEY_TEST_SIGNING, settings.testSigningKey)
            .putBoolean(KEY_TEST_OVERRIDE, settings.useTestKeyOverride)
        editor.apply()
    }

    private fun KeySource.storageToken(): String = when (this) {
        KeySource.CafeBazaar -> SOURCE_CAFE_BAZAAR
        KeySource.TestKeyOverride -> SOURCE_TEST_KEY_OVERRIDE
        is KeySource.Custom -> SOURCE_CUSTOM
    }

    companion object {
        const val PREFS_NAME = "billing_settings"
        private const val SOURCE_CAFE_BAZAAR = "cafe_bazaar"
        private const val SOURCE_TEST_KEY_OVERRIDE = "test_key_override"
        private const val SOURCE_CUSTOM = "custom"
        private const val KEY_TRUSTED_PUBLIC = "trusted_public_key"
        private const val KEY_SOURCE = "key_source"
        private const val KEY_CUSTOM_LABEL = "key_custom_label"
        private const val KEY_ALGORITHM = "signature_algorithm"
        private const val KEY_TEST_SIGNING = "test_signing_key"
        private const val KEY_TEST_OVERRIDE = "use_test_key_override"
    }
}
