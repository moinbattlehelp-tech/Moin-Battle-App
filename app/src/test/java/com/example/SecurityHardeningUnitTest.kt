package com.example

import com.example.data.model.ActivePaymentGateway
import com.example.data.model.ManualUpiScreenshotValidator
import com.example.data.model.PaymentGatewayResolver
import com.example.data.repository.AuthValidation
import com.example.security.AppIntegrityGuard
import com.example.security.ClientIntegritySignals
import com.example.security.IntentSecuritySanitizer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecurityHardeningUnitTest {

    @Test
    fun `IntentSecuritySanitizer blocks Admin escalation and injection payloads while allowing safe public routes`() {
        assertEquals("", IntentSecuritySanitizer.sanitizeTargetScreen("ADMIN"))
        assertEquals("", IntentSecuritySanitizer.sanitizeTargetScreen("admin_panel"))
        assertEquals("", IntentSecuritySanitizer.sanitizeTargetScreen("super-admin"))
        assertEquals("", IntentSecuritySanitizer.sanitizeTargetScreen("../WALLET"))
        assertEquals("", IntentSecuritySanitizer.sanitizeTargetScreen("javascript:alert(1)"))

        assertEquals("WALLET", IntentSecuritySanitizer.sanitizeTargetScreen("wallet"))
        assertEquals("MY_MATCHES", IntentSecuritySanitizer.sanitizeTargetScreen("my-matches"))
        assertEquals("MATCHES", IntentSecuritySanitizer.sanitizeTargetScreen("MATCHES"))

        assertEquals("", IntentSecuritySanitizer.sanitizeTargetId("../../etc/passwd"))
        assertEquals("", IntentSecuritySanitizer.sanitizeTargetId("match1; DROP TABLE"))
        assertEquals("", IntentSecuritySanitizer.sanitizeTargetId("a".repeat(200)))
        assertEquals("match_cs_2v2_01", IntentSecuritySanitizer.sanitizeTargetId("match_cs_2v2_01"))

        assertEquals("", IntentSecuritySanitizer.sanitizeNotificationType("ADMIN_OVERRIDE"))
        assertEquals("MATCH", IntentSecuritySanitizer.sanitizeNotificationType("match"))
    }

    @Test
    fun `AppIntegrityGuard binds nonces deterministically to uid, action, and entropy and flags tampered signals`() {
        val n1 = AppIntegrityGuard.buildRequestBoundNonce(uid = "u_1", action = "join_tournament", entropyHex = "deadbeef01")
        val n2 = AppIntegrityGuard.buildRequestBoundNonce(uid = "u_1", action = "join_tournament", entropyHex = "deadbeef01")
        val nDifferentAction = AppIntegrityGuard.buildRequestBoundNonce(uid = "u_1", action = "submit_withdrawal", entropyHex = "deadbeef01")
        val nDifferentUid = AppIntegrityGuard.buildRequestBoundNonce(uid = "u_2", action = "join_tournament", entropyHex = "deadbeef01")

        assertTrue(n1.length >= 32)
        assertEquals(n1, n2)
        assertNotEquals(n1, nDifferentAction)
        assertNotEquals(n1, nDifferentUid)
        assertFalse(n1.contains("+"))
        assertFalse(n1.contains("/"))
        assertFalse(n1.contains("="))

        val cleanSignals = ClientIntegritySignals(
            packageNameMatches = true,
            isDebuggableFlagSet = false,
            isDebuggerAttached = false,
            hasHookArtifacts = false,
            signingCertSha256 = "AB".repeat(32)
        )
        assertFalse(cleanSignals.hasTamperRisk)
        assertEquals("", cleanSignals.toCompactWireString())

        val tamperedSignals = ClientIntegritySignals(
            packageNameMatches = false,
            isDebuggableFlagSet = true,
            isDebuggerAttached = true,
            hasHookArtifacts = true,
            signingCertSha256 = "00".repeat(32)
        )
        assertTrue(tamperedSignals.hasTamperRisk)
        val wire = tamperedSignals.toCompactWireString()
        assertTrue(wire.contains("pkg_mismatch"))
        assertTrue(wire.contains("debugger"))
        assertTrue(wire.contains("hook_detected"))
    }

    @Test
    fun `AuthValidation hashes Free Fire UID into privacy-safe 64-char SHA-256 registry key`() {
        val h1 = AuthValidation.hashFfUidForRegistry("1234567890")
        val h2 = AuthValidation.hashFfUidForRegistry(" 1234567890 ")
        val h3 = AuthValidation.hashFfUidForRegistry("9876543210")

        assertEquals(64, h1.length)
        assertTrue(h1.matches(Regex("^[0-9a-f]{64}$")))
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)
        assertEquals("", AuthValidation.hashFfUidForRegistry("   "))
    }

    @Test
    fun `ManualUpiScreenshotValidator rejects APK ZIP binaries and HTML masquerading as PNG`() {
        val apkZipMagic = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00, 0x08, 0x00, 0x00, 0x00)
        val htmlPayload = "<html><script>alert(1)</script></html>".toByteArray()
        assertFalse(ManualUpiScreenshotValidator.validate(apkZipMagic, "image/png").isValid)
        assertFalse(ManualUpiScreenshotValidator.validate(htmlPayload, "image/jpeg").isValid)
    }

    @Test
    fun `PaymentGatewayResolver enforces single active gateway and never activates unsupported gateway ids`() {
        val resolvedSupported = PaymentGatewayResolver.resolve(
            paymentSettingsDocs = mapOf(
                "manualUpi" to mapOf("enabled" to true, "upiId" to "official@oksbi"),
                "payu" to mapOf("enabled" to true, "merchantKey" to "test_key", "hasSecretKey" to true, "salt" to "leaked_salt")
            ),
            appSettingsData = mapOf("activePaymentGateway" to "payu")
        )
        assertEquals(ActivePaymentGateway.PAYU, resolvedSupported.activePaymentGateway)
        assertFalse(resolvedSupported.isManualUpiActive)
        assertTrue(resolvedSupported.isPayUActive)

        val resolvedUnsupported = PaymentGatewayResolver.resolve(
            paymentSettingsDocs = mapOf(
                "manualUpi" to mapOf("enabled" to true, "upiId" to "official@oksbi")
            ),
            appSettingsData = mapOf("activePaymentGateway" to "jadupe")
        )
        assertEquals(ActivePaymentGateway.MANUAL_UPI, resolvedUnsupported.activePaymentGateway)
    }
}
