package com.farsitel.bazaar.app.data

import com.farsitel.bazaar.core.crypto.KeySource
import com.farsitel.bazaar.core.crypto.RsaKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM checks for [KeySettings] (no Android dependency), run by `:app:testDebugUnitTest`.
 */
class KeySettingsTest {

    @Test
    fun emptySettingsHaveNoConfig() {
        val settings = KeySettings()
        assertFalse(settings.hasTrustedKey)
        assertFalse(settings.hasTestSigningKey)
        assertNull(settings.effectiveVerificationConfig())
    }

    @Test
    fun cafeBazaarKeyIsUsedWhenNoOverride() {
        val pair = RsaKeys.generateKeyPair()
        val pub = RsaKeys.encodePublicKey(pair.public)
        val cfg = KeySettings(trustedPublicKey = pub, source = KeySource.CafeBazaar)
            .effectiveVerificationConfig()
        assertNotNull(cfg)
        assertEquals(pub, cfg!!.publicKeyBase64)
        assertEquals(KeySource.CafeBazaar, cfg.source)
    }

    @Test
    fun testSigningKeyDerivesPublicKeyWhenNoTrustedKey() {
        val pair = RsaKeys.generateKeyPair()
        val privPem = RsaKeys.encodePrivateKeyPem(pair.private)
        val cfg = KeySettings(testSigningKey = privPem, useTestKeyOverride = true)
            .effectiveVerificationConfig()
        assertNotNull(cfg)
        assertEquals(RsaKeys.encodePublicKey(pair.public), cfg!!.publicKeyBase64)
        assertEquals(KeySource.TestKeyOverride, cfg.source)
    }

    @Test
    fun overridePrefersDerivedKeyOverTrustedKey() {
        val real = RsaKeys.generateKeyPair()
        val test = RsaKeys.generateKeyPair()
        val cfg = KeySettings(
            trustedPublicKey = RsaKeys.encodePublicKey(real.public),
            source = KeySource.CafeBazaar,
            testSigningKey = RsaKeys.encodePrivateKeyPem(test.private),
            useTestKeyOverride = true,
        ).effectiveVerificationConfig()
        assertNotNull(cfg)
        assertEquals(RsaKeys.encodePublicKey(test.public), cfg!!.publicKeyBase64)
        assertEquals(KeySource.TestKeyOverride, cfg.source)
    }

    @Test
    fun garbageTestKeyFallsBackToTrustedKey() {
        val pair = RsaKeys.generateKeyPair()
        val pub = RsaKeys.encodePublicKey(pair.public)
        val cfg = KeySettings(
            trustedPublicKey = pub,
            testSigningKey = "not a key",
            useTestKeyOverride = false,
        ).effectiveVerificationConfig()
        assertNotNull(cfg)
        assertEquals(pub, cfg!!.publicKeyBase64)
    }
}
