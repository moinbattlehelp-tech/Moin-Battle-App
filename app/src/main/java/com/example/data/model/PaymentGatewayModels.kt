package com.example.data.model

import com.google.firebase.Timestamp
import com.google.firebase.firestore.IgnoreExtraProperties
import java.util.Locale

/**
 * Authoritative single-source-of-truth payment gateway state.
 * The Moin Battle User App supports Admin-selected deposit gateways:
 * - MANUAL_UPI ("manual_upi")
 * - LUMOUPI ("lumoupi")
 * - NONE ("none")
 */
enum class ActivePaymentGateway(val wireValue: String, val displayName: String) {
    MANUAL_UPI("manual_upi", "Manual UPI"),
    LUMOUPI("lumoupi", "Lumoupi UPI"),
    PAYU("payu", "PayU"),
    RAZORPAY("razorpay", "Razorpay"),
    CASHFREE("cashfree", "Cashfree"),
    NONE("none", "Disabled");

    val isOnlineGateway: Boolean
        get() = this == LUMOUPI || this == PAYU || this == RAZORPAY || this == CASHFREE

    companion object {
        fun fromWireValue(raw: String?): ActivePaymentGateway? {
            val normalized = raw?.trim()?.lowercase(Locale.US)?.replace("-", "_") ?: return null
            return when (normalized) {
                "manual_upi", "manualupi", "manual", "upi", "manual_qr", "qr", "qrcode", "qr_code" -> MANUAL_UPI
                "lumoupi", "lumoupi_upi", "lumoupiupi", "lumo_upi", "lumo" -> LUMOUPI
                "payu", "payu_india", "payubiz", "payumoney" -> PAYU
                "razorpay", "razor_pay", "rzp" -> RAZORPAY
                "cashfree", "cash_free", "cashfree_pg" -> CASHFREE
                "none", "disabled", "off", "inactive", "false" -> NONE
                else -> null
            }
        }
    }
}

enum class GatewayMode(val wireValue: String, val label: String) {
    SANDBOX("sandbox", "Sandbox / Test"),
    PRODUCTION("production", "Production / Live");

    companion object {
        fun fromWireValue(raw: String?): GatewayMode {
            val lower = raw?.trim()?.lowercase(Locale.US).orEmpty()
            return if (lower == "production" || lower == "prod" || lower == "live") PRODUCTION else SANDBOX
        }
    }
}

/**
 * Admin-controlled Manual UPI configuration read from Firestore (`paymentSettings/manualUpi`
 * with fallback fields from `appSettings/global`).
 * SECURITY: Never hardcode UPI credentials in the app.
 */
@IgnoreExtraProperties
data class ManualUpiSettings(
    val enabled: Boolean = true,
    val upiId: String = "",
    val merchantName: String = "",
    val accountName: String = merchantName,
    val qrCodeUrl: String = "",
    val minimumAmount: Int = 50,
    val maximumAmount: Int = 50000,
    val minDeposit: Int = minimumAmount,
    val maxDeposit: Int = maximumAmount,
    val instructions: String = "Pay using any UPI app, enter the 12-digit UTR / Transaction ID, upload your payment screenshot, and tap Submit Payment.",
    val supportEmail: String = "",
    val connectionStatus: String = "UNTESTED",
    val lastTestedAtMs: Long = 0L,
    val lastError: String = ""
) {
    val isConfigured: Boolean
        get() = upiId.isNotBlank() || qrCodeUrl.isNotBlank()
}

/**
 * Admin-controlled Lumoupi UPI Gateway public configuration (`paymentSettings/lumoupi`).
 * SECURITY: Secret API tokens exist strictly on backend (`paymentGatewaySecrets/lumoupi`).
 */
@IgnoreExtraProperties
data class LumoupiSettings(
    val enabled: Boolean = false,
    val mode: GatewayMode = GatewayMode.PRODUCTION,
    val displayName: String = "Lumoupi UPI",
    val minimumAmount: Int = 10,
    val maximumAmount: Int = 50000,
    val minDeposit: Int = minimumAmount,
    val maxDeposit: Int = maximumAmount,
    val instructions: String = "Enter deposit amount and tap Add Money to complete instant UPI payment via Lumoupi.",
    val supportEmail: String = "",
    val createOrderUrl: String = "",
    val statusCheckUrl: String = "",
    val functionsBaseUrl: String = "",
    val createOrderEndpoint: String = "https://lumoupi.online/api/create-order",
    val statusEndpoint: String = "https://lumoupi.online/api/check-order-status",
    val hasSecretKey: Boolean = false,
    val connectionStatus: String = "UNTESTED",
    val lastTestedAtMs: Long = 0L,
    val lastError: String = ""
)

/**
 * Admin-controlled PayU public configuration (`paymentSettings/payu`).
 * SECURITY: PayU Merchant Salt is stored strictly on backend (`paymentGatewaySecrets/payu`).
 */
@IgnoreExtraProperties
data class PayUSettings(
    val enabled: Boolean = false,
    val mode: GatewayMode = GatewayMode.SANDBOX,
    val displayName: String = "PayU",
    val merchantKey: String = "",
    val hasSecretKey: Boolean = false,
    val minimumAmount: Int = 10,
    val maximumAmount: Int = 50000,
    val instructions: String = "Complete instant deposit securely using PayU Checkout (UPI, Cards, NetBanking).",
    val connectionStatus: String = "UNTESTED",
    val lastTestedAtMs: Long = 0L,
    val lastError: String = ""
) {
    val isConfigured: Boolean
        get() = merchantKey.isNotBlank() && hasSecretKey
}

/**
 * Admin-controlled Razorpay public configuration (`paymentSettings/razorpay`).
 * SECURITY: Razorpay Key Secret & Webhook Secret live strictly on backend (`paymentGatewaySecrets/razorpay`).
 */
@IgnoreExtraProperties
data class RazorpaySettings(
    val enabled: Boolean = false,
    val mode: GatewayMode = GatewayMode.SANDBOX,
    val displayName: String = "Razorpay",
    val keyId: String = "",
    val hasSecretKey: Boolean = false,
    val hasWebhookSecret: Boolean = false,
    val minimumAmount: Int = 10,
    val maximumAmount: Int = 50000,
    val instructions: String = "Complete instant deposit securely via Razorpay Checkout (UPI, Cards, Wallets).",
    val connectionStatus: String = "UNTESTED",
    val lastTestedAtMs: Long = 0L,
    val lastError: String = ""
) {
    val isConfigured: Boolean
        get() = keyId.isNotBlank() && hasSecretKey
}

/**
 * Admin-controlled Cashfree public configuration (`paymentSettings/cashfree`).
 * SECURITY: Cashfree Secret Key & Webhook Secret live strictly on backend (`paymentGatewaySecrets/cashfree`).
 */
@IgnoreExtraProperties
data class CashfreeSettings(
    val enabled: Boolean = false,
    val mode: GatewayMode = GatewayMode.SANDBOX,
    val displayName: String = "Cashfree",
    val appId: String = "",
    val hasSecretKey: Boolean = false,
    val hasWebhookSecret: Boolean = false,
    val minimumAmount: Int = 10,
    val maximumAmount: Int = 50000,
    val instructions: String = "Complete instant deposit securely via Cashfree Payment Gateway.",
    val connectionStatus: String = "UNTESTED",
    val lastTestedAtMs: Long = 0L,
    val lastError: String = ""
) {
    val isConfigured: Boolean
        get() = appId.isNotBlank() && hasSecretKey
}

data class LumoupiOrderResponse(
    val orderId: String,
    val depositId: String,
    val transactionId: String,
    val amount: Double,
    val status: String,
    val paymentUrl: String,
    val gateway: String = "lumoupi",
    val gatewayName: String = ActivePaymentGateway.fromWireValue(gateway)?.displayName ?: "Online Gateway"
)

typealias GatewayOrderResponse = LumoupiOrderResponse

data class LumoupiStatusResponse(
    val orderId: String,
    val depositId: String,
    val transactionId: String,
    val amount: Double,
    val status: String, // PENDING, SUCCESS, FAILED
    val balanceCredited: Boolean = false,
    val utr: String = "",
    val message: String = "",
    val gateway: String = ""
) {
    val isSuccess: Boolean
        get() = status.equals("SUCCESS", ignoreCase = true) ||
            status.equals("APPROVED", ignoreCase = true) ||
            balanceCredited

    val isFailed: Boolean
        get() = status.equals("FAILED", ignoreCase = true) ||
            status.equals("REJECTED", ignoreCase = true)

    val isPending: Boolean
        get() = !isSuccess && !isFailed
}

typealias GatewayStatusResponse = LumoupiStatusResponse

data class GatewayConnectionTestResult(
    val gateway: ActivePaymentGateway,
    val connected: Boolean,
    val status: String,
    val message: String,
    val lastTestedAtMs: Long = System.currentTimeMillis()
)

data class GatewayStatsSummary(
    val gateway: ActivePaymentGateway,
    val totalCount: Int = 0,
    val successCount: Int = 0,
    val pendingCount: Int = 0,
    val failedCount: Int = 0,
    val totalCollection: Double = 0.0
)

data class PaymentDashboardStats(
    val totalDeposits: Int = 0,
    val successfulDeposits: Int = 0,
    val pendingDeposits: Int = 0,
    val failedDeposits: Int = 0,
    val totalCollection: Double = 0.0,
    val byGateway: List<GatewayStatsSummary> = emptyList()
)

object PaymentDashboardStatsCalculator {
    private val TRACKED_GATEWAYS = listOf(
        ActivePaymentGateway.MANUAL_UPI,
        ActivePaymentGateway.LUMOUPI,
        ActivePaymentGateway.PAYU,
        ActivePaymentGateway.RAZORPAY,
        ActivePaymentGateway.CASHFREE
    )

    fun calculate(deposits: List<Deposit>): PaymentDashboardStats {
        val buckets = TRACKED_GATEWAYS.associateWith { gw ->
            mutableListOf<Deposit>()
        }

        var totalCount = 0
        var successCount = 0
        var pendingCount = 0
        var failedCount = 0
        var totalCollection = 0.0

        deposits.forEach { dep ->
            if (dep.isFromTestUser || dep.amount <= 0.0) return@forEach
            val gw = dep.effectiveGateway
            val bucketGw = if (gw in buckets) gw else ActivePaymentGateway.MANUAL_UPI
            buckets[bucketGw]?.add(dep)

            totalCount++
            when {
                dep.isApproved -> {
                    successCount++
                    totalCollection += dep.amount
                }
                dep.isRejected -> failedCount++
                else -> pendingCount++
            }
        }

        val perGateway = TRACKED_GATEWAYS.map { gw ->
            val list = buckets[gw].orEmpty()
            val succ = list.filter { it.isApproved }
            GatewayStatsSummary(
                gateway = gw,
                totalCount = list.size,
                successCount = succ.size,
                pendingCount = list.count { it.isPending },
                failedCount = list.count { it.isRejected },
                totalCollection = succ.sumOf { it.amount }
            )
        }

        return PaymentDashboardStats(
            totalDeposits = totalCount,
            successfulDeposits = successCount,
            pendingDeposits = pendingCount,
            failedDeposits = failedCount,
            totalCollection = totalCollection,
            byGateway = perGateway
        )
    }
}

/**
 * Unified payment gateway configuration consumed by Admin Dashboard and User App Add Cash screen.
 * Supports Manual UPI, Lumoupi UPI, PayU, Razorpay, and Cashfree (strictly one active at a time).
 */
data class PaymentGatewayConfig(
    val activePaymentGateway: ActivePaymentGateway = ActivePaymentGateway.MANUAL_UPI,
    val manualUpi: ManualUpiSettings = ManualUpiSettings(enabled = activePaymentGateway == ActivePaymentGateway.MANUAL_UPI),
    val lumoupi: LumoupiSettings = LumoupiSettings(enabled = activePaymentGateway == ActivePaymentGateway.LUMOUPI),
    val payu: PayUSettings = PayUSettings(enabled = activePaymentGateway == ActivePaymentGateway.PAYU),
    val razorpay: RazorpaySettings = RazorpaySettings(enabled = activePaymentGateway == ActivePaymentGateway.RAZORPAY),
    val cashfree: CashfreeSettings = CashfreeSettings(enabled = activePaymentGateway == ActivePaymentGateway.CASHFREE),
    val isLoading: Boolean = false,
    val isLoaded: Boolean = false,
    val errorMessage: String? = null
) {
    val isManualUpiActive: Boolean
        get() = activePaymentGateway == ActivePaymentGateway.MANUAL_UPI && manualUpi.enabled

    val isLumoupiActive: Boolean
        get() = activePaymentGateway == ActivePaymentGateway.LUMOUPI && lumoupi.enabled

    val isPayUActive: Boolean
        get() = activePaymentGateway == ActivePaymentGateway.PAYU && payu.enabled

    val isRazorpayActive: Boolean
        get() = activePaymentGateway == ActivePaymentGateway.RAZORPAY && razorpay.enabled

    val isCashfreeActive: Boolean
        get() = activePaymentGateway == ActivePaymentGateway.CASHFREE && cashfree.enabled

    val isOnlineGatewayActive: Boolean
        get() = isLumoupiActive || isPayUActive || isRazorpayActive || isCashfreeActive

    val isUnavailable: Boolean
        get() = !isManualUpiActive && !isOnlineGatewayActive

    val activeGatewayDisplayName: String
        get() = when {
            isManualUpiActive -> ActivePaymentGateway.MANUAL_UPI.displayName
            isLumoupiActive -> lumoupi.displayName.ifBlank { ActivePaymentGateway.LUMOUPI.displayName }
            isPayUActive -> payu.displayName.ifBlank { ActivePaymentGateway.PAYU.displayName }
            isRazorpayActive -> razorpay.displayName.ifBlank { ActivePaymentGateway.RAZORPAY.displayName }
            isCashfreeActive -> cashfree.displayName.ifBlank { ActivePaymentGateway.CASHFREE.displayName }
            else -> ActivePaymentGateway.NONE.displayName
        }

    val activeMinAmount: Int
        get() = when (activePaymentGateway) {
            ActivePaymentGateway.MANUAL_UPI -> manualUpi.minimumAmount
            ActivePaymentGateway.LUMOUPI -> lumoupi.minimumAmount
            ActivePaymentGateway.PAYU -> payu.minimumAmount
            ActivePaymentGateway.RAZORPAY -> razorpay.minimumAmount
            ActivePaymentGateway.CASHFREE -> cashfree.minimumAmount
            ActivePaymentGateway.NONE -> 10
        }.coerceAtLeast(1)

    val activeMaxAmount: Int
        get() = when (activePaymentGateway) {
            ActivePaymentGateway.MANUAL_UPI -> manualUpi.maximumAmount
            ActivePaymentGateway.LUMOUPI -> lumoupi.maximumAmount
            ActivePaymentGateway.PAYU -> payu.maximumAmount
            ActivePaymentGateway.RAZORPAY -> razorpay.maximumAmount
            ActivePaymentGateway.CASHFREE -> cashfree.maximumAmount
            ActivePaymentGateway.NONE -> 50000
        }.coerceAtLeast(activeMinAmount)

    val activeInstructions: String
        get() = when (activePaymentGateway) {
            ActivePaymentGateway.MANUAL_UPI -> manualUpi.instructions
            ActivePaymentGateway.LUMOUPI -> lumoupi.instructions
            ActivePaymentGateway.PAYU -> payu.instructions
            ActivePaymentGateway.RAZORPAY -> razorpay.instructions
            ActivePaymentGateway.CASHFREE -> cashfree.instructions
            ActivePaymentGateway.NONE -> ""
        }
}

/**
 * Validates payment screenshot uploads so only safe image formats (PNG, JPG/JPEG, WEBP)
 * are accepted and unsafe file types are rejected.
 */
object ManualUpiScreenshotValidator {
    val ALLOWED_MIME_TYPES = setOf(
        "image/png",
        "image/jpeg",
        "image/jpg",
        "image/webp"
    )

    const val MAX_SCREENSHOT_BYTES: Int = 5 * 1024 * 1024 // 5 MB

    data class ValidationResult(
        val isValid: Boolean,
        val normalizedMimeType: String = "",
        val fileExtension: String = "",
        val errorMessage: String? = null
    )

    fun detectMimeTypeFromMagicBytes(bytes: ByteArray): String? {
        if (bytes.size < 12) return null
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() &&
            bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0x0A.toByte()
        ) {
            return "image/png"
        }
        // JPEG: FF D8 FF
        if (bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return "image/jpeg"
        }
        // WEBP: RIFF....WEBP
        if (bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
        ) {
            return "image/webp"
        }
        return null
    }

    fun validate(bytes: ByteArray?, declaredMimeType: String?): ValidationResult {
        if (bytes == null || bytes.isEmpty()) {
            return ValidationResult(
                isValid = false,
                errorMessage = "Please upload your payment screenshot (PNG, JPG, or WEBP)."
            )
        }
        if (bytes.size > MAX_SCREENSHOT_BYTES) {
            return ValidationResult(
                isValid = false,
                errorMessage = "Screenshot is too large. Please choose an image under 5 MB."
            )
        }
        val normalizedDeclared = declaredMimeType?.trim()?.lowercase(Locale.US).orEmpty()
        if (normalizedDeclared.isNotBlank() && normalizedDeclared !in ALLOWED_MIME_TYPES) {
            return ValidationResult(
                isValid = false,
                errorMessage = "Only PNG, JPG/JPEG, and WEBP screenshots are allowed."
            )
        }
        val detectedMime = detectMimeTypeFromMagicBytes(bytes)
            ?: return ValidationResult(
                isValid = false,
                errorMessage = "Unsupported or unsafe file. Please upload a valid PNG, JPG, or WEBP image."
            )
        val ext = when (detectedMime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> "jpg"
        }
        return ValidationResult(
            isValid = true,
            normalizedMimeType = detectedMime,
            fileExtension = ext
        )
    }
}

/**
 * Pure deterministic resolver for authoritative Manual UPI-only payment configuration.
 * Reads `paymentSettings/manualUpi` (and legacy aliases) plus `appSettings/global`,
 * resolving strictly to MANUAL_UPI (when enabled) or NONE (when explicitly disabled).
 */
object PaymentGatewayResolver {

    val FORBIDDEN_SECRET_KEYS = setOf(
        "apitoken",
        "api_token",
        "apisecret",
        "api_secret",
        "secretkey",
        "secret_key",
        "publickey",
        "public_key",
        "lumoupisecretkey",
        "lumoupi_secret_key",
        "lumoupipublickey",
        "lumoupi_public_key",
        "privatekey",
        "private_key",
        "salt",
        "payusalt",
        "payu_salt",
        "merchantsalt",
        "merchant_salt",
        "keysecret",
        "key_secret",
        "razorpaysecret",
        "razorpay_secret",
        "razorpaykeysecret",
        "razorpay_key_secret",
        "webhooksecret",
        "webhook_secret",
        "cashfreesecretkey",
        "cashfree_secret_key",
        "clientsecret",
        "client_secret"
    )

    private val UPI_ID_KEYS = listOf(
        "upiId",
        "upi_id",
        "upiID",
        "vpa",
        "upi",
        "manualUpiId",
        "manual_upi_id",
        "merchantUpi",
        "merchant_upi",
        "merchantUpiId",
        "merchant_upi_id",
        "accountUpi",
        "account_upi",
        "upiAddress",
        "upi_address",
        "upiVpa",
        "upi_vpa",
        "upiHandle",
        "upi_handle",
        "adminUpiId",
        "admin_upi_id",
        "officialUpiId",
        "official_upi_id",
        "payeeVpa",
        "payeeUpi",
        "receiverUpi"
    )

    private val MERCHANT_NAME_KEYS = listOf(
        "merchantName",
        "accountName",
        "account_name",
        "merchant_name",
        "upiName",
        "upi_name",
        "accountHolderName",
        "account_holder_name",
        "holderName",
        "holder_name",
        "upiAccountName",
        "upi_account_name",
        "payeeName",
        "payee_name",
        "beneficiaryName",
        "beneficiary_name",
        "receiverName",
        "receiver_name",
        "businessName",
        "business_name",
        "displayName",
        "display_name",
        "title",
        "name"
    )

    private val QR_CODE_URL_KEYS = listOf(
        "qrCodeUrl",
        "qr_code_url",
        "qrCodeURL",
        "qrImageUrl",
        "qr_image_url",
        "qrUrl",
        "qr_url",
        "upiQrUrl",
        "upi_qr_url",
        "upiQrCodeUrl",
        "upi_qr_code_url",
        "qrCode",
        "qr_code",
        "qrImage",
        "qr_image",
        "qrCodeImage",
        "qr_code_image",
        "qrCodeImageUrl",
        "qr_code_image_url",
        "qrDownloadUrl",
        "qr_download_url",
        "downloadUrl",
        "download_url",
        "imageUrl",
        "image_url",
        "image",
        "qr",
        "qrDataUrl",
        "qrStoragePath",
        "storagePath",
        "qrPath"
    )

    private val MIN_AMOUNT_KEYS = listOf(
        "minimumAmount",
        "minimum_amount",
        "minAmount",
        "min_amount",
        "minDeposit",
        "min_deposit",
        "minimumDeposit",
        "minimum_deposit",
        "minDepositAmount",
        "min_deposit_amount",
        "minLimit",
        "min_limit",
        "min"
    )

    private val MAX_AMOUNT_KEYS = listOf(
        "maximumAmount",
        "maximum_amount",
        "maxAmount",
        "max_amount",
        "maxDeposit",
        "max_deposit",
        "maximumDeposit",
        "maximum_deposit",
        "maxDepositAmount",
        "max_deposit_amount",
        "maxLimit",
        "max_limit",
        "max"
    )

    private val INSTRUCTIONS_KEYS = listOf(
        "instructions",
        "paymentInstructions",
        "payment_instructions",
        "upiInstructions",
        "upi_instructions",
        "manualUpiInstructions",
        "manual_upi_instructions",
        "depositInstructions",
        "deposit_instructions",
        "note",
        "notes",
        "description",
        "steps",
        "helpText",
        "message"
    )

    private val SUPPORT_EMAIL_KEYS = listOf(
        "supportEmail",
        "support_email",
        "helpEmail",
        "help_email",
        "contactEmail",
        "contact_email",
        "supportContact",
        "support_contact",
        "email",
        "adminEmail"
    )

    private val NESTED_CONTAINER_KEYS = listOf(
        "manualUpi",
        "manual_upi",
        "manual-upi",
        "upi",
        "config",
        "settings",
        "data",
        "details",
        "payment"
    )

    fun resolve(
        paymentSettingsDocs: Map<String, Map<String, Any?>>,
        appSettingsData: Map<String, Any?>?
    ): PaymentGatewayConfig {
        val normalizedDocs = LinkedHashMap<String, Map<String, Any?>>()
        paymentSettingsDocs.forEach { (k, v) ->
            val lower = k.trim().lowercase(Locale.US)
            normalizedDocs[lower] = v
            normalizedDocs[normalizeKey(k)] = v
        }

        val rawManualDoc = firstDoc(
            normalizedDocs,
            listOf("manualupi", "manual_upi", "manual-upi", "upi", "default", "global")
        )
        val rawLumoupiDoc = firstDoc(
            normalizedDocs,
            listOf("lumoupi", "lumoupi_upi", "lumoupiupi", "lumoupi-upi", "lumo_upi", "lumo")
        )
        val rawGatewayDoc = firstDoc(
            normalizedDocs,
            listOf("gateway", "config", "activegateway", "active_gateway", "gateways", "settings")
        )
        val appDoc = appSettingsData.orEmpty()

        val manualDoc = flattenDocWithNestedContainers(rawManualDoc)
        val lumoupiDoc = flattenDocWithNestedContainers(rawLumoupiDoc)
        val gatewayDoc = flattenDocWithNestedContainers(rawGatewayDoc)
        val nestedManualFromGateway = extractNestedMap(rawGatewayDoc, NESTED_CONTAINER_KEYS)
        val nestedManualFromApp = extractNestedMap(appDoc, listOf("manualUpi", "manual_upi", "manual-upi", "upi", "paymentSettings"))
        val nestedLumoupiFromGateway = extractNestedMap(
            rawGatewayDoc,
            listOf("lumoupi", "lumoupiUpi", "lumoupi_upi", "lumoupiGateway", "lumoUpi")
        )
        val nestedLumoupiFromApp = extractNestedMap(
            appDoc,
            listOf("lumoupi", "lumoupiUpi", "lumoupi_upi", "lumoupiGateway", "lumoUpi")
        )

        // Merge in order from lowest priority to highest priority (manualDoc has highest priority)
        val manualMerged = mergeMaps(
            nestedManualFromApp,
            nestedManualFromGateway,
            gatewayDoc,
            manualDoc
        )
        val lumoupiMerged = mergeMaps(
            nestedLumoupiFromApp,
            nestedLumoupiFromGateway,
            lumoupiDoc
        )

        val defaultManual = ManualUpiSettings()
        val defaultLumoupi = LumoupiSettings()

        val parsedUpiId = firstString(manualDoc, UPI_ID_KEYS)
            ?: firstString(manualMerged, UPI_ID_KEYS)
            ?: firstString(appDoc, UPI_ID_KEYS)
            ?: ""

        val parsedMerchantName = firstString(manualDoc, MERCHANT_NAME_KEYS)
            ?: firstString(manualMerged, MERCHANT_NAME_KEYS)
            ?: firstString(appDoc, listOf("upiName", "merchantName", "accountName", "accountHolderName", "upiAccountName"))
            ?: ""

        val parsedQrCodeUrl = firstString(manualDoc, QR_CODE_URL_KEYS)
            ?: firstString(manualMerged, QR_CODE_URL_KEYS)
            ?: firstString(appDoc, QR_CODE_URL_KEYS)
            ?: ""

        val parsedMinAmount = firstPositiveInt(manualDoc, MIN_AMOUNT_KEYS)
            ?: firstPositiveInt(manualMerged, MIN_AMOUNT_KEYS)
            ?: firstPositiveInt(appDoc, MIN_AMOUNT_KEYS)
            ?: defaultManual.minimumAmount

        val parsedMaxAmount = firstPositiveInt(manualDoc, MAX_AMOUNT_KEYS)
            ?: firstPositiveInt(manualMerged, MAX_AMOUNT_KEYS)
            ?: firstPositiveInt(appDoc, MAX_AMOUNT_KEYS)
            ?: defaultManual.maximumAmount

        val parsedInstructions = firstString(manualDoc, INSTRUCTIONS_KEYS)
            ?: firstString(manualMerged, INSTRUCTIONS_KEYS)
            ?: firstString(appDoc, listOf("paymentInstructions", "upiInstructions", "manualUpiInstructions", "depositInstructions"))
            ?: defaultManual.instructions

        val parsedSupportEmail = firstString(manualDoc, SUPPORT_EMAIL_KEYS)
            ?: firstString(manualMerged, SUPPORT_EMAIL_KEYS)
            ?: firstString(appDoc, SUPPORT_EMAIL_KEYS)
            ?: ""

        val parsedLumoMin = firstPositiveInt(lumoupiDoc, MIN_AMOUNT_KEYS)
            ?: firstPositiveInt(lumoupiMerged, MIN_AMOUNT_KEYS)
            ?: firstPositiveInt(appDoc, listOf("lumoupiMinDeposit", "lumoupi_min_deposit") + MIN_AMOUNT_KEYS)
            ?: defaultLumoupi.minimumAmount
        val parsedLumoMax = firstPositiveInt(lumoupiDoc, MAX_AMOUNT_KEYS)
            ?: firstPositiveInt(lumoupiMerged, MAX_AMOUNT_KEYS)
            ?: firstPositiveInt(appDoc, listOf("lumoupiMaxDeposit", "lumoupi_max_deposit") + MAX_AMOUNT_KEYS)
            ?: defaultLumoupi.maximumAmount
        val parsedLumoName = firstString(lumoupiMerged, listOf("displayName", "display_name", "title", "name", "gatewayName"))
            ?: defaultLumoupi.displayName
        val parsedLumoInstructions = firstString(lumoupiMerged, INSTRUCTIONS_KEYS)
            ?: defaultLumoupi.instructions
        val parsedLumoSupport = firstString(lumoupiMerged, SUPPORT_EMAIL_KEYS)
            ?: parsedSupportEmail
        val parsedLumoCreateUrl = sanitizeBackendEndpointUrl(
            firstString(
                lumoupiMerged,
                listOf("createOrderUrl", "create_order_url", "createPaymentUrl", "create_payment_url", "orderEndpointUrl")
            ) ?: firstString(
                appDoc,
                listOf("lumoupiCreateOrderUrl", "lumoupi_create_order_url", "lumoupiCreatePaymentUrl")
            )
        )
        val parsedLumoStatusUrl = sanitizeBackendEndpointUrl(
            firstString(
                lumoupiMerged,
                listOf("statusCheckUrl", "status_check_url", "checkStatusUrl", "check_status_url", "statusEndpointUrl")
            ) ?: firstString(
                appDoc,
                listOf("lumoupiStatusCheckUrl", "lumoupi_status_check_url", "lumoupiCheckStatusUrl")
            )
        )
        val parsedLumoFunctionsBaseUrl = sanitizeBackendEndpointUrl(
            firstString(
                lumoupiMerged,
                listOf("functionsBaseUrl", "functions_base_url", "cloudFunctionsUrl", "cloud_functions_url", "backendUrl", "backend_url")
            ) ?: firstString(
                appDoc,
                listOf("lumoupiFunctionsBaseUrl", "functionsBaseUrl", "cloudFunctionsBaseUrl")
            )
        )

        val rawPayuDoc = firstDoc(normalizedDocs, listOf("payu", "payu_india", "payubiz"))
        val rawRazorpayDoc = firstDoc(normalizedDocs, listOf("razorpay", "razor_pay", "rzp"))
        val rawCashfreeDoc = firstDoc(normalizedDocs, listOf("cashfree", "cash_free", "cashfree_pg"))

        val payuDoc = flattenDocWithNestedContainers(rawPayuDoc)
        val razorpayDoc = flattenDocWithNestedContainers(rawRazorpayDoc)
        val cashfreeDoc = flattenDocWithNestedContainers(rawCashfreeDoc)

        val defaultPayu = PayUSettings()
        val defaultRazorpay = RazorpaySettings()
        val defaultCashfree = CashfreeSettings()

        val activeGateway = resolveAuthoritativeGateway(
            gatewayDoc = gatewayDoc,
            appDoc = appDoc,
            manualDoc = manualDoc,
            manualMerged = manualMerged,
            lumoupiDoc = lumoupiDoc,
            lumoupiMerged = lumoupiMerged,
            payuDoc = payuDoc,
            razorpayDoc = razorpayDoc,
            cashfreeDoc = cashfreeDoc
        )

        val safeMin = parsedMinAmount.coerceAtLeast(1)
        val safeMax = parsedMaxAmount.coerceAtLeast(safeMin)
        val safeLumoMin = parsedLumoMin.coerceAtLeast(1)
        val safeLumoMax = parsedLumoMax.coerceAtLeast(safeLumoMin)

        val parsedPayuMin = (firstPositiveInt(payuDoc, MIN_AMOUNT_KEYS) ?: defaultPayu.minimumAmount).coerceAtLeast(1)
        val parsedPayuMax = (firstPositiveInt(payuDoc, MAX_AMOUNT_KEYS) ?: defaultPayu.maximumAmount).coerceAtLeast(parsedPayuMin)

        val parsedRzpMin = (firstPositiveInt(razorpayDoc, MIN_AMOUNT_KEYS) ?: defaultRazorpay.minimumAmount).coerceAtLeast(1)
        val parsedRzpMax = (firstPositiveInt(razorpayDoc, MAX_AMOUNT_KEYS) ?: defaultRazorpay.maximumAmount).coerceAtLeast(parsedRzpMin)

        val parsedCfMin = (firstPositiveInt(cashfreeDoc, MIN_AMOUNT_KEYS) ?: defaultCashfree.minimumAmount).coerceAtLeast(1)
        val parsedCfMax = (firstPositiveInt(cashfreeDoc, MAX_AMOUNT_KEYS) ?: defaultCashfree.maximumAmount).coerceAtLeast(parsedCfMin)

        return PaymentGatewayConfig(
            activePaymentGateway = activeGateway,
            manualUpi = ManualUpiSettings(
                enabled = activeGateway == ActivePaymentGateway.MANUAL_UPI,
                upiId = parsedUpiId,
                merchantName = parsedMerchantName,
                qrCodeUrl = parsedQrCodeUrl,
                minimumAmount = safeMin,
                maximumAmount = safeMax,
                instructions = parsedInstructions,
                supportEmail = parsedSupportEmail,
                connectionStatus = firstString(manualMerged, listOf("connectionStatus")) ?: "UNTESTED",
                lastTestedAtMs = extractLastTestedAtMs(manualMerged),
                lastError = firstString(manualMerged, listOf("lastError")) ?: ""
            ),
            lumoupi = LumoupiSettings(
                enabled = activeGateway == ActivePaymentGateway.LUMOUPI,
                mode = GatewayMode.fromWireValue(firstString(lumoupiMerged, listOf("mode"))),
                displayName = parsedLumoName,
                minimumAmount = safeLumoMin,
                maximumAmount = safeLumoMax,
                instructions = parsedLumoInstructions,
                supportEmail = parsedLumoSupport,
                createOrderUrl = parsedLumoCreateUrl,
                statusCheckUrl = parsedLumoStatusUrl,
                functionsBaseUrl = parsedLumoFunctionsBaseUrl,
                createOrderEndpoint = firstString(lumoupiMerged, listOf("createOrderEndpoint")) ?: defaultLumoupi.createOrderEndpoint,
                statusEndpoint = firstString(lumoupiMerged, listOf("statusEndpoint")) ?: defaultLumoupi.statusEndpoint,
                hasSecretKey = extractBoolean(lumoupiMerged, listOf("hasSecretKey")) == true,
                connectionStatus = firstString(lumoupiMerged, listOf("connectionStatus")) ?: "UNTESTED",
                lastTestedAtMs = extractLastTestedAtMs(lumoupiMerged),
                lastError = firstString(lumoupiMerged, listOf("lastError")) ?: ""
            ),
            payu = PayUSettings(
                enabled = activeGateway == ActivePaymentGateway.PAYU,
                mode = GatewayMode.fromWireValue(firstString(payuDoc, listOf("mode"))),
                displayName = firstString(payuDoc, listOf("displayName")) ?: defaultPayu.displayName,
                merchantKey = firstString(payuDoc, listOf("merchantKey", "key", "merchant_key")) ?: "",
                hasSecretKey = extractBoolean(payuDoc, listOf("hasSecretKey")) == true,
                minimumAmount = parsedPayuMin,
                maximumAmount = parsedPayuMax,
                instructions = firstString(payuDoc, INSTRUCTIONS_KEYS) ?: defaultPayu.instructions,
                connectionStatus = firstString(payuDoc, listOf("connectionStatus")) ?: "UNTESTED",
                lastTestedAtMs = extractLastTestedAtMs(payuDoc),
                lastError = firstString(payuDoc, listOf("lastError")) ?: ""
            ),
            razorpay = RazorpaySettings(
                enabled = activeGateway == ActivePaymentGateway.RAZORPAY,
                mode = GatewayMode.fromWireValue(firstString(razorpayDoc, listOf("mode"))),
                displayName = firstString(razorpayDoc, listOf("displayName")) ?: defaultRazorpay.displayName,
                keyId = firstString(razorpayDoc, listOf("keyId", "key_id", "merchantKey")) ?: "",
                hasSecretKey = extractBoolean(razorpayDoc, listOf("hasSecretKey")) == true,
                hasWebhookSecret = extractBoolean(razorpayDoc, listOf("hasWebhookSecret")) == true,
                minimumAmount = parsedRzpMin,
                maximumAmount = parsedRzpMax,
                instructions = firstString(razorpayDoc, INSTRUCTIONS_KEYS) ?: defaultRazorpay.instructions,
                connectionStatus = firstString(razorpayDoc, listOf("connectionStatus")) ?: "UNTESTED",
                lastTestedAtMs = extractLastTestedAtMs(razorpayDoc),
                lastError = firstString(razorpayDoc, listOf("lastError")) ?: ""
            ),
            cashfree = CashfreeSettings(
                enabled = activeGateway == ActivePaymentGateway.CASHFREE,
                mode = GatewayMode.fromWireValue(firstString(cashfreeDoc, listOf("mode"))),
                displayName = firstString(cashfreeDoc, listOf("displayName")) ?: defaultCashfree.displayName,
                appId = firstString(cashfreeDoc, listOf("appId", "app_id", "clientId", "merchantKey")) ?: "",
                hasSecretKey = extractBoolean(cashfreeDoc, listOf("hasSecretKey")) == true,
                hasWebhookSecret = extractBoolean(cashfreeDoc, listOf("hasWebhookSecret")) == true,
                minimumAmount = parsedCfMin,
                maximumAmount = parsedCfMax,
                instructions = firstString(cashfreeDoc, INSTRUCTIONS_KEYS) ?: defaultCashfree.instructions,
                connectionStatus = firstString(cashfreeDoc, listOf("connectionStatus")) ?: "UNTESTED",
                lastTestedAtMs = extractLastTestedAtMs(cashfreeDoc),
                lastError = firstString(cashfreeDoc, listOf("lastError")) ?: ""
            )
        )
    }

    private fun extractLastTestedAtMs(map: Map<String, Any?>): Long {
        val msNum = map["lastTestedAtMs"]
        if (msNum is Number && msNum.toLong() > 0L) return msNum.toLong()
        val raw = map["lastTestedAt"] ?: return 0L
        return when (raw) {
            is Timestamp -> raw.toDate().time
            is java.util.Date -> raw.time
            is Number -> raw.toLong()
            else -> 0L
        }
    }

    private fun sanitizeBackendEndpointUrl(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return ""
        val host = try {
            java.net.URL(trimmed).host.lowercase(Locale.US)
        } catch (_: Throwable) {
            return ""
        }
        if (host.isBlank() ||
            host == "localhost" ||
            host == "127.0.0.1" ||
            host == "0.0.0.0" ||
            host.endsWith(".local") ||
            host.endsWith(".internal") ||
            host.startsWith("10.") ||
            host.startsWith("192.168.") ||
            host.startsWith("169.254.")
        ) {
            return ""
        }
        return trimmed.trimEnd('/')
    }

    private fun resolveAuthoritativeGateway(
        gatewayDoc: Map<String, Any?>,
        appDoc: Map<String, Any?>,
        manualDoc: Map<String, Any?>,
        manualMerged: Map<String, Any?>,
        lumoupiDoc: Map<String, Any?> = emptyMap(),
        lumoupiMerged: Map<String, Any?> = emptyMap(),
        payuDoc: Map<String, Any?> = emptyMap(),
        razorpayDoc: Map<String, Any?> = emptyMap(),
        cashfreeDoc: Map<String, Any?> = emptyMap()
    ): ActivePaymentGateway {
        val appExplicit = extractExplicitGateway(appDoc)
        val gatewayDocExplicit = extractExplicitGateway(gatewayDoc)

        if (appExplicit == ActivePaymentGateway.NONE) {
            return ActivePaymentGateway.NONE
        }

        val docByGateway = mapOf(
            ActivePaymentGateway.MANUAL_UPI to manualMerged,
            ActivePaymentGateway.LUMOUPI to lumoupiMerged,
            ActivePaymentGateway.PAYU to payuDoc,
            ActivePaymentGateway.RAZORPAY to razorpayDoc,
            ActivePaymentGateway.CASHFREE to cashfreeDoc
        )

        if (appExplicit != null && appExplicit != ActivePaymentGateway.NONE) {
            val targetDoc = docByGateway[appExplicit].orEmpty()
            val targetFlag = extractPrimaryEnabledBoolean(targetDoc)
            if (targetFlag == false) return ActivePaymentGateway.NONE
            return appExplicit
        }

        // Fallback if appSettings.activePaymentGateway isn't explicitly set
        val priorityOrder = listOf(
            ActivePaymentGateway.PAYU,
            ActivePaymentGateway.RAZORPAY,
            ActivePaymentGateway.CASHFREE,
            ActivePaymentGateway.LUMOUPI,
            ActivePaymentGateway.MANUAL_UPI
        )
        for (gw in priorityOrder) {
            val doc = docByGateway[gw].orEmpty()
            val flag = extractPrimaryEnabledBoolean(doc) ?: extractSecondaryEnabledBoolean(doc)
            if (flag == true) return gw
        }

        val manualFlag = extractPrimaryEnabledBoolean(manualDoc) ?: extractSecondaryEnabledBoolean(manualDoc)
        val appManualFlag = extractBoolean(appDoc, listOf("manualUpiEnabled", "manual_upi_enabled", "gatewayEnabled", "gateway_enabled"))
        if (gatewayDocExplicit == ActivePaymentGateway.NONE && manualDoc.isEmpty()) {
            return ActivePaymentGateway.NONE
        }
        if (manualFlag == false || appManualFlag == false) {
            return ActivePaymentGateway.NONE
        }
        if (lumoupiDoc.isNotEmpty() && extractPrimaryEnabledBoolean(lumoupiDoc) == true) {
            return ActivePaymentGateway.LUMOUPI
        }
        return ActivePaymentGateway.MANUAL_UPI
    }

    private fun extractExplicitGateway(map: Map<String, Any?>): ActivePaymentGateway? {
        val raw = firstString(
            map,
            listOf("activePaymentGateway", "active_payment_gateway", "activeGateway", "active_gateway", "paymentGateway", "payment_gateway", "gateway")
        )
        return ActivePaymentGateway.fromWireValue(raw)
    }

    private fun extractPrimaryEnabledBoolean(map: Map<String, Any?>): Boolean? {
        val primaryKeys = listOf(
            "enabled",
            "gatewayEnabled",
            "gateway_enabled",
            "manualUpiEnabled",
            "manual_upi_enabled",
            "isEnabled",
            "is_enabled"
        )
        // If any primary key is explicitly true, prefer true; otherwise return first non-null boolean
        var firstFound: Boolean? = null
        for (key in primaryKeys) {
            val b = extractBoolean(map, listOf(key)) ?: continue
            if (b) return true
            if (firstFound == null) firstFound = b
        }
        return firstFound
    }

    private fun extractSecondaryEnabledBoolean(map: Map<String, Any?>): Boolean? {
        extractBoolean(map, listOf("active", "isActive", "is_active"))?.let { return it }
        val status = firstString(map, listOf("status", "gatewayStatus", "state"))?.lowercase(Locale.US) ?: return null
        return when (status) {
            "active", "enabled", "on", "live", "ready" -> true
            "disabled", "inactive", "off" -> false
            else -> null
        }
    }

    private fun extractBoolean(map: Map<String, Any?>, keys: List<String>): Boolean? {
        for (key in keys) {
            val raw = findValueByKey(map, key) ?: continue
            when (raw) {
                is Boolean -> return raw
                is String -> {
                    val lower = raw.trim().lowercase(Locale.US)
                    if (lower == "true" || lower == "1" || lower == "enabled" || lower == "active" || lower == "on" || lower == "yes") return true
                    if (lower == "false" || lower == "0" || lower == "disabled" || lower == "inactive" || lower == "off" || lower == "no") return false
                }
                is Number -> return raw.toInt() != 0
            }
        }
        return null
    }

    private fun firstString(map: Map<String, Any?>, keys: List<String>): String? {
        for (key in keys) {
            val raw = findValueByKey(map, key) ?: continue
            when (raw) {
                is String -> {
                    val trimmed = raw.trim()
                    if (trimmed.isNotEmpty() && !trimmed.equals("null", ignoreCase = true)) {
                        return trimmed
                    }
                }
                is Map<*, *> -> {
                    // Handle nested QR/image object such as { url: "https://...", downloadUrl: "..." }
                    val nestedUrl = listOf("url", "downloadUrl", "download_url", "src", "href", "imageUrl", "qrCodeUrl", "value")
                        .firstNotNullOfOrNull { nestedKey ->
                            (raw[nestedKey] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                        }
                    if (!nestedUrl.isNullOrBlank()) return nestedUrl
                }
            }
        }
        return null
    }

    private fun firstPositiveInt(map: Map<String, Any?>, keys: List<String>): Int? {
        for (key in keys) {
            val raw = findValueByKey(map, key) ?: continue
            val parsed = when (raw) {
                is Number -> raw.toInt()
                is String -> {
                    val cleaned = raw.trim().replace("₹", "").replace(",", "").trim()
                    cleaned.toDoubleOrNull()?.toInt()
                }
                else -> null
            }
            if (parsed != null && parsed > 0) return parsed
        }
        return null
    }

    private fun findValueByKey(map: Map<String, Any?>, targetKey: String): Any? {
        if (map.isEmpty()) return null
        map[targetKey]?.let { return it }
        val targetLower = targetKey.lowercase(Locale.US)
        for ((k, v) in map) {
            if (k.lowercase(Locale.US) == targetLower && v != null) return v
        }
        val targetNorm = normalizeKey(targetKey)
        for ((k, v) in map) {
            if (normalizeKey(k) == targetNorm && v != null) return v
        }
        return null
    }

    private fun normalizeKey(key: String): String {
        return key.trim().lowercase(Locale.US).replace("_", "").replace("-", "")
    }

    @Suppress("unused")
    private fun extractTimestampMillis(map: Map<String, Any?>): Long {
        val raw = map["updatedAt"] ?: map["updated_at"] ?: map["lastUpdated"] ?: return 0L
        return when (raw) {
            is Timestamp -> raw.toDate().time
            is java.util.Date -> raw.time
            is Number -> {
                val v = raw.toLong()
                if (v in 1L until 1_000_000_000_000L) v * 1000L else v
            }
            else -> 0L
        }
    }

    private fun firstDoc(normalizedDocs: Map<String, Map<String, Any?>>, keys: List<String>): Map<String, Any?> {
        for (k in keys) {
            val found = normalizedDocs[k.lowercase(Locale.US)] ?: normalizedDocs[normalizeKey(k)]
            if (found != null && found.isNotEmpty()) return found
        }
        return emptyMap()
    }

    private fun flattenDocWithNestedContainers(doc: Map<String, Any?>): Map<String, Any?> {
        if (doc.isEmpty()) return emptyMap()
        val nested = extractNestedMap(doc, NESTED_CONTAINER_KEYS)
        return if (nested.isEmpty()) {
            sanitizeSecretKeys(doc)
        } else {
            mergeMaps(nested, sanitizeSecretKeys(doc))
        }
    }

    private fun sanitizeSecretKeys(doc: Map<String, Any?>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        doc.forEach { (k, v) ->
            if (k.lowercase(Locale.US) !in FORBIDDEN_SECRET_KEYS && normalizeKey(k) !in FORBIDDEN_SECRET_KEYS) {
                out[k] = v
            }
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractNestedMap(source: Map<String, Any?>, keys: List<String>): Map<String, Any?> {
        if (source.isEmpty()) return emptyMap()
        val mergedNested = LinkedHashMap<String, Any?>()
        for (k in keys) {
            val v = findValueByKey(source, k)
            if (v is Map<*, *>) {
                v.forEach { (mk, mv) ->
                    val keyStr = mk?.toString() ?: return@forEach
                    if (keyStr.lowercase(Locale.US) !in FORBIDDEN_SECRET_KEYS &&
                        normalizeKey(keyStr) !in FORBIDDEN_SECRET_KEYS &&
                        mv != null
                    ) {
                        if (mv !is String || mv.isNotBlank() || mergedNested[keyStr] == null) {
                            mergedNested[keyStr] = mv
                        }
                    }
                }
            }
        }
        return mergedNested
    }

    private fun mergeMaps(vararg maps: Map<String, Any?>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        maps.forEach { m ->
            m.forEach { (k, v) ->
                if (k.lowercase(Locale.US) !in FORBIDDEN_SECRET_KEYS &&
                    normalizeKey(k) !in FORBIDDEN_SECRET_KEYS &&
                    v != null
                ) {
                    val isBlankString = v is String && v.trim().isEmpty()
                    val existingVal = findValueByKey(out, k)
                    val hasExistingNonBlank = existingVal != null && (existingVal !is String || existingVal.trim().isNotEmpty())
                    if (!isBlankString || !hasExistingNonBlank) {
                        out[k] = v
                    }
                }
            }
        }
        return out
    }
}

/**
 * Pure planner producing atomic, merge-safe payloads for Manual UPI-only configuration.
 */
object PaymentGatewayMutationPlanner {

    data class AtomicGatewayWrites(
        val activePaymentGateway: ActivePaymentGateway,
        val appSettingsPatch: Map<String, Any>,
        val manualUpiPatch: Map<String, Any>,
        val lumoupiPatch: Map<String, Any> = emptyMap(),
        val payuPatch: Map<String, Any> = emptyMap(),
        val razorpayPatch: Map<String, Any> = emptyMap(),
        val cashfreePatch: Map<String, Any> = emptyMap()
    )

    private fun gatewayDocPatch(enabled: Boolean, target: ActivePaymentGateway, timestampValue: Any): Map<String, Any> = mapOf(
        "enabled" to enabled,
        "gatewayEnabled" to enabled,
        "isActive" to enabled,
        "activePaymentGateway" to target.wireValue,
        "updatedAt" to timestampValue
    )

    fun planSwitchActiveGateway(
        target: ActivePaymentGateway,
        timestampValue: Any
    ): AtomicGatewayWrites {
        val manualEnabled = target == ActivePaymentGateway.MANUAL_UPI
        val lumoupiEnabled = target == ActivePaymentGateway.LUMOUPI
        val payuEnabled = target == ActivePaymentGateway.PAYU
        val razorpayEnabled = target == ActivePaymentGateway.RAZORPAY
        val cashfreeEnabled = target == ActivePaymentGateway.CASHFREE

        return AtomicGatewayWrites(
            activePaymentGateway = target,
            appSettingsPatch = mapOf(
                "activePaymentGateway" to target.wireValue,
                "manualUpiEnabled" to manualEnabled,
                "lumoupiEnabled" to lumoupiEnabled,
                "payuEnabled" to payuEnabled,
                "razorpayEnabled" to razorpayEnabled,
                "cashfreeEnabled" to cashfreeEnabled,
                "gatewayEnabled" to (target != ActivePaymentGateway.NONE),
                "updatedAt" to timestampValue
            ),
            manualUpiPatch = gatewayDocPatch(manualEnabled, target, timestampValue),
            lumoupiPatch = gatewayDocPatch(lumoupiEnabled, target, timestampValue),
            payuPatch = gatewayDocPatch(payuEnabled, target, timestampValue),
            razorpayPatch = gatewayDocPatch(razorpayEnabled, target, timestampValue),
            cashfreePatch = gatewayDocPatch(cashfreeEnabled, target, timestampValue)
        )
    }

    fun planSaveManualUpiConfig(
        settings: ManualUpiSettings,
        timestampValue: Any
    ): AtomicGatewayWrites {
        val nextActive = if (settings.enabled) {
            ActivePaymentGateway.MANUAL_UPI
        } else {
            ActivePaymentGateway.NONE
        }
        val base = planSwitchActiveGateway(nextActive, timestampValue)
        val safeMin = settings.minimumAmount.coerceAtLeast(1)
        val safeMax = settings.maximumAmount.coerceAtLeast(safeMin)

        val cleanUpi = settings.upiId.trim()
        val cleanMerchant = settings.merchantName.trim()
        val cleanQr = settings.qrCodeUrl.trim()
        val cleanInstructions = settings.instructions.trim()
        val cleanSupportEmail = settings.supportEmail.trim()

        val manualPayload = LinkedHashMap<String, Any>(base.manualUpiPatch).apply {
            put("upiId", cleanUpi)
            put("merchantName", cleanMerchant)
            put("accountName", cleanMerchant)
            put("upiName", cleanMerchant)
            put("qrCodeUrl", cleanQr)
            put("qrImageUrl", cleanQr)
            put("upiQrUrl", cleanQr)
            put("minimumAmount", safeMin)
            put("maximumAmount", safeMax)
            put("minDeposit", safeMin)
            put("maxDeposit", safeMax)
            put("instructions", cleanInstructions)
            put("supportEmail", cleanSupportEmail)
        }

        val appPayload = LinkedHashMap<String, Any>(base.appSettingsPatch).apply {
            put("upiId", cleanUpi)
            put("upiName", cleanMerchant)
            put("accountName", cleanMerchant)
            put("merchantName", cleanMerchant)
            put("upiQrUrl", cleanQr)
            put("qrCodeUrl", cleanQr)
            put("minDeposit", safeMin)
            put("maxDeposit", safeMax)
            put("minimumAmount", safeMin)
            put("maximumAmount", safeMax)
            if (cleanInstructions.isNotEmpty()) {
                put("paymentInstructions", cleanInstructions)
            }
            if (cleanSupportEmail.isNotEmpty()) {
                put("supportEmail", cleanSupportEmail)
            }
        }

        return base.copy(
            appSettingsPatch = appPayload,
            manualUpiPatch = manualPayload
        )
    }
}
