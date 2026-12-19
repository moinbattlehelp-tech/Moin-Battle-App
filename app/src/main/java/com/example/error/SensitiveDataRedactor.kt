package com.example.error

/**
 * Scrubs all secrets, credentials, tokens, payment identifiers, and PII before any text
 * is written to logs or crash reports.
 */
object SensitiveDataRedactor {

    private const val REDACTED = "[REDACTED]"

    private val REDACTION_PATTERNS: List<Pair<Regex, String>> = listOf(
        // Google / Firebase API keys & Stripe/payment keys
        Regex("""AIza[0-9A-Za-z_\-]{20,}""") to "[REDACTED_API_KEY]",
        Regex("""\b(?:sk|pk|rk)_(?:live|test)_[0-9A-Za-z]{12,}\b""") to "[REDACTED_SECRET_KEY]",
        // Bearer tokens & JWTs
        Regex("""(?i)Bearer\s+[A-Za-z0-9\-._~+/]+=*""") to "Bearer [REDACTED_TOKEN]",
        Regex("""\beyJ[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,}\b""") to "[REDACTED_JWT]",
        // JSON / key-value secrets: password, otp, token, secret, apiKey, authorization, cookie, pin, cvv
        Regex("""(?i)("?(?:password|passwd|pwd|otp|otpCode|pin|cvv|token|idToken|refreshToken|accessToken|fcmToken|appCheckToken|integrityToken|secret|secretKey|apiKey|api_key|privateKey|authorization|cookie|adminKey|serverKey)"?\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^\s,}&;]+)""") to "$1$REDACTED",
        // Payment identifiers: UTR / bank account / IFSC / card numbers
        Regex("""(?i)("?(?:utr|utrNumber|accountNumber|bankAccount|cardNumber|upiId|vpa)"?\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^\s,}&;]+)""") to "$1$REDACTED",
        Regex("""\b[A-Z]{4}0[A-Z0-9]{6}\b""") to "[REDACTED_IFSC]",
        Regex("""\b(?:\d[ -]*?){13,19}\b""") to "[REDACTED_CARD]",
        // Email addresses & UPI handles (user@domain / handle@okaxis)
        Regex("""\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\b""") to "[REDACTED_HANDLE]",
        // Indian 10-digit mobile numbers (standalone)
        Regex("""\b(?:\+?91[\s\-]?)?[6-9]\d{9}\b""") to "[REDACTED_PHONE]",
        // URL query params carrying sensitive keys
        Regex("""(?i)([?&](?:key|token|auth|secret|password|otp|sig|signature)=)[^&\s]+""") to "$1$REDACTED"
    )

    private val SENSITIVE_METADATA_KEYS = Regex(
        """(?i)(password|passwd|pwd|otp|pin|cvv|token|secret|key|auth|cookie|utr|upi|vpa|bank|account|ifsc|card|payment|email|phone|mobile|credential)"""
    )

    fun redact(input: String?): String {
        if (input.isNullOrBlank()) return ""
        var out: String = input
        for ((pattern, replacement) in REDACTION_PATTERNS) {
            out = pattern.replace(out, replacement)
        }
        return out
    }

    fun isSensitiveKey(key: String?): Boolean {
        if (key.isNullOrBlank()) return false
        return SENSITIVE_METADATA_KEYS.containsMatchIn(key)
    }

    fun sanitizeMetadata(metadata: Map<String, String>): Map<String, String> {
        if (metadata.isEmpty()) return emptyMap()
        val clean = LinkedHashMap<String, String>()
        for ((k, v) in metadata) {
            if (isSensitiveKey(k)) continue
            clean[k.take(64)] = redact(v).take(160)
        }
        return clean
    }
}
