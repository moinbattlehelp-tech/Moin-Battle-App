package com.example

import com.example.data.model.*
import org.junit.Assert.*
import org.junit.Test

class PaymentGatewayAndPrivacyUnitTest {

    @Test
    fun `PaymentGatewayResolver loads Manual UPI settings from Firestore without hardcoded credentials`() {
        // 1. Default empty Firestore docs -> Manual UPI enabled, no hardcoded UPI ID or QR
        val cfgEmpty = PaymentGatewayResolver.resolve(
            paymentSettingsDocs = emptyMap(),
            appSettingsData = emptyMap()
        )
        assertEquals(ActivePaymentGateway.MANUAL_UPI, cfgEmpty.activePaymentGateway)
        assertTrue(cfgEmpty.isManualUpiActive)
        assertEquals("", cfgEmpty.manualUpi.upiId)
        assertEquals("", cfgEmpty.manualUpi.merchantName)
        assertEquals("", cfgEmpty.manualUpi.qrCodeUrl)
        assertFalse(cfgEmpty.manualUpi.isConfigured)

        // 2. Admin-configured paymentSettings/manualUpi -> reads all required Manual UPI fields
        val cfgConfigured = PaymentGatewayResolver.resolve(
            paymentSettingsDocs = mapOf(
                "manualUpi" to mapOf(
                    "enabled" to true,
                    "upiId" to "adminpay@oksbi",
                    "merchantName" to "Moin Battle Esports",
                    "qrCodeUrl" to "https://cdn.example.com/qr.png",
                    "minimumAmount" to 100,
                    "maximumAmount" to 15000,
                    "instructions" to "Pay via UPI and upload screenshot.",
                    "supportEmail" to "support@moinbattle.in"
                )
            ),
            appSettingsData = mapOf(
                "activePaymentGateway" to "manual_upi"
            )
        )
        assertEquals(ActivePaymentGateway.MANUAL_UPI, cfgConfigured.activePaymentGateway)
        assertTrue(cfgConfigured.isManualUpiActive)
        assertTrue(cfgConfigured.manualUpi.isConfigured)
        assertEquals("adminpay@oksbi", cfgConfigured.manualUpi.upiId)
        assertEquals("Moin Battle Esports", cfgConfigured.manualUpi.merchantName)
        assertEquals("https://cdn.example.com/qr.png", cfgConfigured.manualUpi.qrCodeUrl)
        assertEquals(100, cfgConfigured.manualUpi.minimumAmount)
        assertEquals(15000, cfgConfigured.manualUpi.maximumAmount)
        assertEquals("Pay via UPI and upload screenshot.", cfgConfigured.manualUpi.instructions)
        assertEquals("support@moinbattle.in", cfgConfigured.manualUpi.supportEmail)

        // 3. Disabled ("none") -> Manual UPI unavailable
        val cfgNone = PaymentGatewayResolver.resolve(
            paymentSettingsDocs = mapOf(
                "manualUpi" to mapOf("upiId" to "adminpay@oksbi", "enabled" to false)
            ),
            appSettingsData = mapOf("activePaymentGateway" to "none")
        )
        assertEquals(ActivePaymentGateway.NONE, cfgNone.activePaymentGateway)
        assertTrue(cfgNone.isUnavailable)
        assertFalse(cfgNone.isManualUpiActive)
        assertFalse(cfgNone.manualUpi.enabled)
    }

    @Test
    fun `PaymentGatewayResolver supports Admin Panel field aliases nested maps and prevents blank appSettings from overwriting manualUpi`() {
        val cfg = PaymentGatewayResolver.resolve(
            paymentSettingsDocs = mapOf(
                "manualUpi" to mapOf(
                    "gatewayEnabled" to true,
                    "upi_id" to "moinbattle@ybl",
                    "accountName" to "MOIN BATTLE OFFICIAL",
                    "qrImageUrl" to "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/qr%2Fmanual.png?alt=media",
                    "minimumDeposit" to 50,
                    "maximumDeposit" to 10000,
                    "paymentInstructions" to "Scan QR or pay UPI ID and submit UTR.",
                    "helpEmail" to "support@moinbattle.com"
                )
            ),
            // Simulate appSettings/global having blank legacy upiId/qrCodeUrl fields
            appSettingsData = mapOf(
                "activePaymentGateway" to "manual_upi",
                "upiId" to "",
                "qrCodeUrl" to ""
            )
        )

        assertTrue(cfg.isManualUpiActive)
        assertTrue(cfg.manualUpi.enabled)
        assertTrue(cfg.manualUpi.isConfigured)
        assertEquals("moinbattle@ybl", cfg.manualUpi.upiId)
        assertEquals("MOIN BATTLE OFFICIAL", cfg.manualUpi.merchantName)
        assertEquals("MOIN BATTLE OFFICIAL", cfg.manualUpi.accountName)
        assertEquals(
            "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/qr%2Fmanual.png?alt=media",
            cfg.manualUpi.qrCodeUrl
        )
        assertEquals(50, cfg.manualUpi.minimumAmount)
        assertEquals(10000, cfg.manualUpi.maximumAmount)
        assertEquals(50, cfg.manualUpi.minDeposit)
        assertEquals(10000, cfg.manualUpi.maxDeposit)
        assertEquals("Scan QR or pay UPI ID and submit UTR.", cfg.manualUpi.instructions)
        assertEquals("support@moinbattle.com", cfg.manualUpi.supportEmail)
    }

    @Test
    fun `PaymentGatewayMutationPlanner produces Manual UPI-only patches`() {
        val ts = 1700000500000L

        val enablePlan = PaymentGatewayMutationPlanner.planSwitchActiveGateway(
            target = ActivePaymentGateway.MANUAL_UPI,
            timestampValue = ts
        )
        assertEquals("manual_upi", enablePlan.appSettingsPatch["activePaymentGateway"])
        assertEquals(true, enablePlan.appSettingsPatch["manualUpiEnabled"])
        assertEquals(true, enablePlan.manualUpiPatch["enabled"])

        val disablePlan = PaymentGatewayMutationPlanner.planSwitchActiveGateway(
            target = ActivePaymentGateway.NONE,
            timestampValue = ts
        )
        assertEquals("none", disablePlan.appSettingsPatch["activePaymentGateway"])
        assertEquals(false, disablePlan.appSettingsPatch["manualUpiEnabled"])
        assertEquals(false, disablePlan.manualUpiPatch["enabled"])

        val saveManual = PaymentGatewayMutationPlanner.planSaveManualUpiConfig(
            settings = ManualUpiSettings(
                enabled = true,
                upiId = "moinbattle@oksbi",
                merchantName = "Moin Battle",
                qrCodeUrl = "https://cdn.example.com/qr.png",
                minimumAmount = 50,
                maximumAmount = 25000,
                instructions = "Transfer via UPI and submit UTR.",
                supportEmail = "help@moinbattle.in"
            ),
            timestampValue = ts
        )
        assertEquals(ActivePaymentGateway.MANUAL_UPI, saveManual.activePaymentGateway)
        assertEquals("moinbattle@oksbi", saveManual.manualUpiPatch["upiId"])
        assertEquals("Moin Battle", saveManual.manualUpiPatch["merchantName"])
        assertEquals("Moin Battle", saveManual.manualUpiPatch["accountName"])
        assertEquals(50, saveManual.manualUpiPatch["minimumAmount"])
        assertEquals(25000, saveManual.manualUpiPatch["maximumAmount"])
        assertEquals("help@moinbattle.in", saveManual.manualUpiPatch["supportEmail"])
    }

    @Test
    fun `ManualUpiScreenshotValidator accepts PNG JPEG WEBP and rejects unsafe files`() {
        val validPng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D
        )
        val validJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01
        )
        val validWebp = byteArrayOf(
            'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
            0x24, 0x00, 0x00, 0x00,
            'W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte()
        )
        val pdfBytes = "%PDF-1.7 fake document".toByteArray()
        val svgBytes = "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>".toByteArray()

        val pngRes = ManualUpiScreenshotValidator.validate(validPng, "image/png")
        assertTrue(pngRes.isValid)
        assertEquals("image/png", pngRes.normalizedMimeType)
        assertEquals("png", pngRes.fileExtension)

        val jpgRes = ManualUpiScreenshotValidator.validate(validJpeg, "image/jpeg")
        assertTrue(jpgRes.isValid)
        assertEquals("image/jpeg", jpgRes.normalizedMimeType)
        assertEquals("jpg", jpgRes.fileExtension)

        val webpRes = ManualUpiScreenshotValidator.validate(validWebp, "image/webp")
        assertTrue(webpRes.isValid)
        assertEquals("image/webp", webpRes.normalizedMimeType)
        assertEquals("webp", webpRes.fileExtension)

        assertFalse(ManualUpiScreenshotValidator.validate(pdfBytes, "application/pdf").isValid)
        assertFalse(ManualUpiScreenshotValidator.validate(svgBytes, "image/svg+xml").isValid)
        assertFalse(ManualUpiScreenshotValidator.validate(svgBytes, "image/png").isValid)
        assertFalse(ManualUpiScreenshotValidator.validate(ByteArray(0), "image/png").isValid)
        assertFalse(ManualUpiScreenshotValidator.validate(null, "image/png").isValid)
    }

    @Test
    fun `DPDP CorrectableProfileField strictly allows profile fields and blocks protected financial and admin fields`() {
        assertTrue(CorrectableProfileField.isPermittedField("ffName"))
        assertTrue(CorrectableProfileField.isPermittedField("ffUid"))
        assertTrue(CorrectableProfileField.isPermittedField("fullName"))
        assertTrue(CorrectableProfileField.isPermittedField("mobileNumber"))

        val forbidden = listOf(
            "walletBalance",
            "mainBalance",
            "winningBalance",
            "bonusBalance",
            "transactionStatus",
            "role",
            "isAdmin",
            "paymentApprovalStatus",
            "tournamentResult",
            "matchResult",
            "referralRewardHistory"
        )
        forbidden.forEach { field ->
            assertFalse("Protected field $field must not be user-correctable", CorrectableProfileField.isPermittedField(field))
        }
    }

    @Test
    fun `DPDP PrivacyErrorSanitizer produces clean user-friendly messages without raw Firebase codes`() {
        val permMsg = PrivacyErrorSanitizer.toUserMessage(
            IllegalStateException("PERMISSION_DENIED: Missing or insufficient permissions.")
        )
        assertFalse(permMsg.contains("PERMISSION_DENIED"))
        assertTrue(permMsg.contains("do not have permission", ignoreCase = true))

        val netMsg = PrivacyErrorSanitizer.toUserMessage(
            IllegalStateException("UNAVAILABLE: Unable to resolve host firestore.googleapis.com")
        )
        assertTrue(netMsg.contains("Network connection is unavailable", ignoreCase = true))

        val activeDuplicateMsg = PrivacyErrorSanitizer.toUserMessage(
            IllegalStateException("You already have an active data copy request in progress.")
        )
        assertEquals("You already have an active data copy request in progress.", activeDuplicateMsg)
    }

    @Test
    fun `PaymentGatewayResolver supports Manual UPI Lumoupi PayU Razorpay Cashfree while stripping secrets and rejecting unknown gateways`() {
        // 1. PayU active -> reads public key, mode, limits, strips salt/secret_key, disables other gateways
        val payuCfg = PaymentGatewayResolver.resolve(
            paymentSettingsDocs = mapOf(
                "manualUpi" to mapOf("enabled" to false, "upiId" to "adminpay@oksbi"),
                "payu" to mapOf(
                    "enabled" to true,
                    "mode" to "sandbox",
                    "merchantKey" to "gtKFFx",
                    "hasSecretKey" to true,
                    "minimumAmount" to 25,
                    "maximumAmount" to 25000,
                    "salt" to "must_never_leak",
                    "merchantSalt" to "must_never_leak",
                    "secret_key" to "must_never_leak"
                ),
                "razorpay" to mapOf("enabled" to false, "keyId" to "rzp_test_123", "hasSecretKey" to true),
                "cashfree" to mapOf("enabled" to false, "appId" to "CF_APP_123", "hasSecretKey" to true),
                "lumoupi" to mapOf("enabled" to false, "displayName" to "Lumoupi UPI")
            ),
            appSettingsData = mapOf("activePaymentGateway" to "payu")
        )
        assertEquals(ActivePaymentGateway.PAYU, payuCfg.activePaymentGateway)
        assertTrue(payuCfg.isPayUActive)
        assertTrue(payuCfg.isOnlineGatewayActive)
        assertFalse(payuCfg.isManualUpiActive)
        assertEquals("gtKFFx", payuCfg.payu.merchantKey)
        assertTrue(payuCfg.payu.hasSecretKey)
        assertEquals(GatewayMode.SANDBOX, payuCfg.payu.mode)
        assertEquals(25, payuCfg.activeMinAmount)
        assertEquals(25000, payuCfg.activeMaxAmount)
        assertEquals("PayU", payuCfg.activeGatewayDisplayName)

        // 2. Razorpay & Cashfree switching
        val rzpCfg = PaymentGatewayResolver.resolve(
            paymentSettingsDocs = mapOf(
                "razorpay" to mapOf(
                    "enabled" to true,
                    "mode" to "production",
                    "keyId" to "rzp_live_999",
                    "hasSecretKey" to true,
                    "hasWebhookSecret" to true,
                    "keySecret" to "must_never_leak"
                )
            ),
            appSettingsData = mapOf("activePaymentGateway" to "razorpay")
        )
        assertEquals(ActivePaymentGateway.RAZORPAY, rzpCfg.activePaymentGateway)
        assertTrue(rzpCfg.isRazorpayActive)
        assertEquals("rzp_live_999", rzpCfg.razorpay.keyId)
        assertTrue(rzpCfg.razorpay.hasWebhookSecret)

        val cfCfg = PaymentGatewayResolver.resolve(
            paymentSettingsDocs = mapOf(
                "cashfree" to mapOf(
                    "enabled" to true,
                    "appId" to "TEST1001",
                    "hasSecretKey" to true,
                    "cashfree_secret_key" to "must_never_leak"
                )
            ),
            appSettingsData = mapOf("activePaymentGateway" to "cashfree")
        )
        assertEquals(ActivePaymentGateway.CASHFREE, cfCfg.activePaymentGateway)
        assertTrue(cfCfg.isCashfreeActive)
        assertEquals("TEST1001", cfCfg.cashfree.appId)

        // 3. Unknown/legacy gateway ("jadupe") falls back safely rather than activating unknown gateway
        val unknownCfg = PaymentGatewayResolver.resolve(
            paymentSettingsDocs = mapOf(
                "manualUpi" to mapOf("enabled" to false, "upiId" to "adminpay@oksbi")
            ),
            appSettingsData = mapOf("activePaymentGateway" to "jadupe")
        )
        assertEquals(ActivePaymentGateway.NONE, unknownCfg.activePaymentGateway)
        assertTrue(unknownCfg.isUnavailable)
    }

    @Test
    fun `PaymentGatewayResolver sanitizes Lumoupi endpoints and allows valid HTTPS gateway URLs`() {
        val cfg = PaymentGatewayResolver.resolve(
            paymentSettingsDocs = mapOf(
                "lumoupi" to mapOf(
                    "enabled" to true,
                    "createOrderUrl" to "https://lumoupi.online/api/create-order",
                    "statusCheckUrl" to "http://asia-south1-moinbattle.cloudfunctions.net/verifyPaymentStatus",
                    "functionsBaseUrl" to "https://127.0.0.1:8080"
                )
            ),
            appSettingsData = mapOf("activePaymentGateway" to "lumoupi")
        )
        assertTrue(cfg.isLumoupiActive)
        assertEquals("https://lumoupi.online/api/create-order", cfg.lumoupi.createOrderUrl)
        assertEquals("", cfg.lumoupi.statusCheckUrl) // non-HTTPS blocked
        assertEquals("", cfg.lumoupi.functionsBaseUrl) // loopback blocked

        // Verify mutation planner toggles strictly ONE gateway at a time
        val ts = 1700000900000L
        val razorpayPlan = PaymentGatewayMutationPlanner.planSwitchActiveGateway(
            target = ActivePaymentGateway.RAZORPAY,
            timestampValue = ts
        )
        assertEquals(ActivePaymentGateway.RAZORPAY, razorpayPlan.activePaymentGateway)
        assertEquals("razorpay", razorpayPlan.appSettingsPatch["activePaymentGateway"])
        assertEquals(true, razorpayPlan.razorpayPatch["enabled"])
        assertEquals(false, razorpayPlan.payuPatch["enabled"])
        assertEquals(false, razorpayPlan.cashfreePatch["enabled"])
        assertEquals(false, razorpayPlan.lumoupiPatch["enabled"])
        assertEquals(false, razorpayPlan.manualUpiPatch["enabled"])
    }

    @Test
    fun `PaymentDashboardStatsCalculator aggregates per-gateway and overall collection accurately`() {
        val deposits = listOf(
            Deposit(id = "d1", amount = 100.0, status = "APPROVED", gateway = "payu", balanceCredited = true),
            Deposit(id = "d2", amount = 250.0, status = "APPROVED", gateway = "razorpay", balanceCredited = true),
            Deposit(id = "d3", amount = 50.0, status = "PENDING", gateway = "cashfree"),
            Deposit(id = "d4", amount = 75.0, status = "REJECTED", gateway = "lumoupi"),
            Deposit(id = "d5", amount = 500.0, status = "APPROVED", gateway = "manual_upi", balanceCredited = true),
            Deposit(id = "d6", amount = 9999.0, status = "APPROVED", gateway = "payu", isTestUser = true)
        )

        val stats = PaymentDashboardStatsCalculator.calculate(deposits)
        assertEquals(5, stats.totalDeposits)
        assertEquals(3, stats.successfulDeposits)
        assertEquals(1, stats.pendingDeposits)
        assertEquals(1, stats.failedDeposits)
        assertEquals(850.0, stats.totalCollection, 0.01)

        val payuStat = stats.byGateway.first { it.gateway == ActivePaymentGateway.PAYU }
        assertEquals(1, payuStat.totalCount)
        assertEquals(100.0, payuStat.totalCollection, 0.01)

        val cfStat = stats.byGateway.first { it.gateway == ActivePaymentGateway.CASHFREE }
        assertEquals(1, cfStat.pendingCount)
        assertEquals(0.0, cfStat.totalCollection, 0.01)
    }
}


