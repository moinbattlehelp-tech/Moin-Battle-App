package com.example.error

import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.storage.StorageException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class ErrorAudience {
    USER,
    ADMIN
}

/**
 * Centralized, production-safe error sanitizer that guarantees raw source code,
 * stack traces, file paths, line numbers, Firebase exceptions, API payloads, and
 * sensitive secrets are NEVER shown to users.
 *
 * Keeps legitimate domain validation messages (e.g. insufficient balance, slot full,
 * invalid credentials, minimum withdrawal) intact while replacing any technical or
 * unexpected error with clean, user-friendly messaging.
 */
object ErrorSanitizer {

    const val GENERIC_USER_ERROR =
        "Something went wrong. Please try again in a moment."
    const val NETWORK_USER_ERROR =
        "Network connection issue. Please check your internet and try again."
    const val SERVER_USER_ERROR =
        "Our servers are temporarily busy. Please try again shortly."
    const val PERMISSION_USER_ERROR =
        "You do not have permission to perform this action."
    const val SESSION_USER_ERROR =
        "Your session has expired. Please sign in again."
    const val STORAGE_USER_ERROR =
        "Unable to process the file right now. Please try again."

    private val TECHNICAL_LEAK_INDICATORS = listOf(
        "exception",
        "throwable",
        "stacktrace",
        "stack trace",
        "caused by:",
        "at com.",
        "at java.",
        "at kotlin.",
        "at android.",
        "at androidx.",
        ".kt:",
        ".java:",
        "com.google.firebase",
        "com.example.",
        "java.lang.",
        "java.net.",
        "java.io.",
        "javax.net.",
        "kotlin.",
        "kotlinx.",
        "android.os.",
        "android.database.",
        "permission_denied",
        "missing or insufficient permissions",
        "failed_precondition",
        "deadline_exceeded",
        "resource_exhausted",
        "unauthenticated",
        "firestore.rules",
        "firestore",
        "firebase",
        "appcheck",
        "playintegrity",
        "googleapi",
        "grpc",
        "status{code=",
        "cloudfunctions.net",
        "a.run.app",
        "googleapis.com",
        "http 4",
        "http 5",
        "status code 5",
        "status code 4",
        "<!doctype",
        "<html",
        "{\"",
        "nullpointer",
        "indexoutofbounds",
        "classcast",
        "numberformatexception",
        "illegalstate",
        "illegalargument",
        "unsupportedoperation",
        "jsonexception",
        "malformedjson",
        "sockettimeout",
        "unknownhost",
        "connectexception",
        "sslhandshake",
        "econnrefused",
        "enotfound",
        "etimedout",
        "aiza",
        "bearer ",
        "eyj",
        "sk_live",
        "pk_live",
        "api key",
        "api_key",
        "secret_key",
        "sqlite",
        "parcel",
        "binder",
        "deadobject"
    )

    private val SAFE_BUSINESS_PREFIXES = listOf(
        "insufficient wallet balance",
        "this slot has already been taken",
        "you have already joined",
        "slot is full",
        "match is full",
        "registration closed",
        "joining closed",
        "incorrect email or password",
        "this email is already registered",
        "account not found",
        "password is too weak",
        "invalid email",
        "this mobile number is already registered",
        "this free fire uid is already registered",
        "minimum withdrawal",
        "maximum withdrawal",
        "valid upi id",
        "please fill all bank details",
        "enter an amount between",
        "invalid deposit amount",
        "invalid withdrawal amount",
        "please upload your payment screenshot",
        "only png, jpg/jpeg, and webp",
        "screenshot is too large",
        "unsupported or unsafe file",
        "utr must",
        "this utr has already been used",
        "duplicate utr",
        "invalid promo code",
        "promo code",
        "already redeemed",
        "usage limit reached",
        "invalid referral code",
        "you cannot apply your own referral code",
        "you have already applied a referral code",
        "account has been blocked",
        "account_blocked",
        "test accounts cannot",
        "free fire name",
        "ff name",
        "ff uid",
        "mobile number",
        "please sign in",
        "please login",
        "session expired",
        "you are currently offline",
        "network connection problem",
        "network error",
        "too many attempts",
        "too many requests",
        "please wait",
        "admin access required",
        "admin authorization required",
        "only manual upi",
        "subject cannot be empty",
        "message cannot be empty",
        "support ticket",
        "this ticket is closed",
        "ad is currently unavailable",
        "you have used all",
        "please select",
        "please enter",
        "invalid telegram",
        "announcement message cannot be empty",
        "notification title cannot be empty",
        "notification message cannot be empty",
        "reward amount must be greater than"
    )

    fun containsTechnicalOrSensitiveLeak(message: String?): Boolean {
        if (message.isNullOrBlank()) return false
        val lower = message.lowercase()
        if (message.contains('\n') && (lower.contains("\tat ") || lower.contains("caused by"))) {
            return true
        }
        if (SensitiveDataRedactor.redact(message) != message) {
            // Contains API keys, JWTs, secrets, credentials, etc.
            if (lower.contains("aiza") || lower.contains("bearer ") || lower.contains("eyj") ||
                lower.contains("sk_live") || lower.contains("pk_live") ||
                lower.contains("password=") || lower.contains("secret=") || lower.contains("token=")
            ) {
                return true
            }
        }
        return TECHNICAL_LEAK_INDICATORS.any { indicator -> lower.contains(indicator) }
    }

    fun isSafeUserFacingMessage(message: String?): Boolean {
        val clean = message?.trim().orEmpty()
        if (clean.isEmpty() || clean.length > 260) return false
        if (containsTechnicalOrSensitiveLeak(clean)) return false
        val lower = clean.lowercase()
        if (SAFE_BUSINESS_PREFIXES.any { lower.startsWith(it) || lower.contains(it) }) {
            return true
        }
        // Reject raw ALL_CAPS error codes or code-like tokens with underscores/braces
        if (Regex("""^[A-Z0-9_]{4,}$""").matches(clean)) return false
        if (clean.contains("{") || clean.contains("}") || clean.contains(";;")) return false
        return true
    }

    fun sanitizeForUser(
        throwable: Throwable?,
        fallback: String = GENERIC_USER_ERROR
    ): String {
        val safeFallback = if (isSafeUserFacingMessage(fallback)) fallback else GENERIC_USER_ERROR
        if (throwable == null) return safeFallback

        // 1. Check well-typed network & Firebase exceptions first
        when (throwable) {
            is UnknownHostException,
            is ConnectException,
            is SocketTimeoutException,
            is SSLException,
            is FirebaseNetworkException -> return NETWORK_USER_ERROR

            is FirebaseTooManyRequestsException ->
                return "Too many attempts. Please wait a few minutes and try again."

            is FirebaseAuthException -> return mapFirebaseAuthCode(throwable.errorCode)

            is FirebaseFirestoreException -> return when (throwable.code) {
                FirebaseFirestoreException.Code.UNAVAILABLE,
                FirebaseFirestoreException.Code.DEADLINE_EXCEEDED -> NETWORK_USER_ERROR
                FirebaseFirestoreException.Code.PERMISSION_DENIED -> PERMISSION_USER_ERROR
                FirebaseFirestoreException.Code.UNAUTHENTICATED -> SESSION_USER_ERROR
                FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
                    "Too many requests right now. Please wait a moment and try again."
                else -> SERVER_USER_ERROR
            }

            is StorageException -> return when (throwable.errorCode) {
                StorageException.ERROR_NOT_AUTHENTICATED,
                StorageException.ERROR_NOT_AUTHORIZED -> PERMISSION_USER_ERROR
                StorageException.ERROR_RETRY_LIMIT_EXCEEDED -> NETWORK_USER_ERROR
                else -> STORAGE_USER_ERROR
            }

            is IOException -> return NETWORK_USER_ERROR

            is FirebaseException -> return SERVER_USER_ERROR
        }

        // 2. Check cause chain for wrapped Firebase/network errors
        val cause = throwable.cause
        if (cause != null && cause !== throwable && (
                cause is FirebaseFirestoreException ||
                    cause is FirebaseNetworkException ||
                    cause is StorageException ||
                    cause is UnknownHostException ||
                    cause is SocketTimeoutException ||
                    cause is ConnectException
                )
        ) {
            // Only keep wrapper message if it's an explicitly clean business message
            val rawWrapper = throwable.message?.trim().orEmpty()
            if (isSafeUserFacingMessage(rawWrapper) && !rawWrapper.startsWith("Failed", ignoreCase = true)) {
                return rawWrapper
            }
            return sanitizeForUser(cause, safeFallback)
        }

        // 3. Evaluate raw message — allow ONLY clean business validation messages
        val rawMsg = throwable.message?.trim().orEmpty()
        if (rawMsg.isNotEmpty() && isSafeUserFacingMessage(rawMsg)) {
            return rawMsg.removePrefix("ACCOUNT_BLOCKED:").trim().ifBlank { safeFallback }
        }

        return safeFallback
    }

    /**
     * Admin error sanitizer: keeps Admin and User internal error handling separate,
     * still redacts all secrets/credentials/stack traces, and appends a short Crash Report
     * reference code so Admin/Developer can inspect full sanitized telemetry.
     */
    fun sanitizeForAdmin(
        throwable: Throwable?,
        fallback: String = "Operation could not be completed. Please try again.",
        refId: String? = null
    ): String {
        val base = when (throwable) {
            is FirebaseFirestoreException -> when (throwable.code) {
                FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    "Admin authorization check failed. Please verify admin permissions."
                FirebaseFirestoreException.Code.UNAVAILABLE,
                FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                    "Service temporarily unreachable. Please retry."
                FirebaseFirestoreException.Code.FAILED_PRECONDITION ->
                    "Required database index or precondition is pending."
                else -> fallback
            }
            is StorageException -> "File storage operation failed. Please retry."
            is UnknownHostException, is ConnectException, is SocketTimeoutException, is FirebaseNetworkException ->
                "Network connection issue while contacting backend."
            else -> sanitizeForUser(throwable, fallback)
        }
        val cleanBase = sanitizeDisplayMessage(base, audience = ErrorAudience.ADMIN, fallback = fallback)
        return if (!refId.isNullOrBlank()) "$cleanBase (Ref: $refId)" else cleanBase
    }

    /**
     * Defense-in-depth gate for ANY message about to be rendered in a Snackbar, Dialog,
     * Banner, or Error Screen. Guarantees no raw exception, stack trace, or secret leaks.
     */
    fun sanitizeDisplayMessage(
        rawMessage: String?,
        audience: ErrorAudience = ErrorAudience.USER,
        fallback: String = GENERIC_USER_ERROR
    ): String {
        val trimmed = rawMessage?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallback
        if (containsTechnicalOrSensitiveLeak(trimmed)) {
            return if (audience == ErrorAudience.ADMIN) {
                if (isSafeUserFacingMessage(fallback)) fallback else "An internal error occurred. Please retry."
            } else {
                if (isSafeUserFacingMessage(fallback)) fallback else GENERIC_USER_ERROR
            }
        }
        val redacted = SensitiveDataRedactor.redact(trimmed)
        if (redacted != trimmed && redacted.contains("[REDACTED")) {
            return fallback
        }
        return trimmed.take(260)
    }

    private fun mapFirebaseAuthCode(code: String?): String = when (code.orEmpty()) {
        "ERROR_EMAIL_ALREADY_IN_USE" -> "This email is already registered. Please Log In."
        "ERROR_WEAK_PASSWORD" -> "Password is too weak. Please use at least 6 characters."
        "ERROR_USER_NOT_FOUND" -> "Account not found. Please register first."
        "ERROR_USER_DISABLED" -> "This account has been disabled. Please contact Moin Battle support."
        "ERROR_WRONG_PASSWORD",
        "ERROR_INVALID_CREDENTIAL",
        "ERROR_INVALID_LOGIN_CREDENTIALS" -> "Incorrect email or password."
        "ERROR_INVALID_EMAIL" -> "Invalid email. Please enter a valid @gmail.com address."
        "ERROR_TOO_MANY_REQUESTS" -> "Too many attempts. Please wait a few minutes and try again."
        "ERROR_NETWORK_REQUEST_FAILED" -> NETWORK_USER_ERROR
        else -> "Authentication failed. Please try again."
    }
}
