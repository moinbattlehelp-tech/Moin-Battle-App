package com.example.data.model

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import java.util.Locale

object PrivacyConstants {
    const val CURRENT_CONSENT_VERSION = "2026-12-v1"
    const val DEFAULT_GRIEVANCE_EMAIL = "moinbattlehelp@gmail.com"
    const val REQUEST_TIMEOUT_MILLIS = 15_000L

    val PROTECTED_FIELDS = setOf(
        "walletBalance",
        "mainBalance",
        "winningBalance",
        "bonusBalance",
        "transactionStatus",
        "role",
        "isAdmin",
        "admin",
        "paymentApprovalStatus",
        "tournamentResult",
        "matchResult",
        "referralRewardHistory",
        "totalDeposited",
        "totalWithdrawn",
        "totalWon",
        "isBlocked"
    )
}

enum class DataRequestType(val wireValue: String, val label: String) {
    ACCESS("ACCESS", "Copy of My Data"),
    CORRECTION("CORRECTION", "Data Correction"),
    DELETION("DELETION", "Account & Data Deletion");

    companion object {
        fun fromWire(raw: String?): DataRequestType =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: ACCESS
    }
}

enum class DataRequestStatus(val wireValue: String, val displayLabel: String) {
    PENDING("PENDING", "Pending"),
    PROCESSING("PROCESSING", "Processing"),
    COMPLETED("COMPLETED", "Completed"),
    REJECTED("REJECTED", "Rejected");

    val isActive: Boolean
        get() = this == PENDING || this == PROCESSING

    companion object {
        fun fromWire(raw: String?): DataRequestStatus =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: PENDING
    }
}

/**
 * Only non-protected profile fields permitted for user correction requests.
 * Financial, role, approval, match-result, and referral-history fields are strictly excluded.
 */
enum class CorrectableProfileField(val fieldKey: String, val displayLabel: String) {
    FF_NAME("ffName", "Free Fire Name"),
    FF_UID("ffUid", "Free Fire UID"),
    FULL_NAME("fullName", "Display / Full Name"),
    MOBILE_NUMBER("mobileNumber", "Mobile Number");

    companion object {
        val ALLOWED_FIELD_KEYS: Set<String> = entries.map { it.fieldKey }.toSet()

        fun isPermittedField(fieldKey: String): Boolean {
            val clean = fieldKey.trim()
            return clean in ALLOWED_FIELD_KEYS &&
                PrivacyConstants.PROTECTED_FIELDS.none { it.equals(clean, ignoreCase = true) }
        }
    }
}

@IgnoreExtraProperties
data class ConsentRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val privacyPolicyAccepted: Boolean = false,
    val termsAccepted: Boolean = false,
    val marketingConsent: Boolean = false,
    val notificationConsent: Boolean = true,
    val consentVersion: String = PrivacyConstants.CURRENT_CONSENT_VERSION,
    val acceptedAt: Timestamp? = null,
    val updatedAt: Timestamp? = null,
    val withdrawnAt: Timestamp? = null
)

@IgnoreExtraProperties
data class DataRequestRecord(
    @DocumentId val id: String = "",
    val requestId: String = "",
    val userId: String = "",
    val type: String = DataRequestType.ACCESS.wireValue, // ACCESS, CORRECTION, DELETION
    val status: String = DataRequestStatus.PENDING.wireValue, // PENDING, PROCESSING, COMPLETED, REJECTED
    val requestedField: String = "",
    val currentValue: String = "",
    val requestedValue: String = "",
    val reason: String = "",
    val adminNotes: String = "",
    val createdAt: Timestamp? = null,
    val completedAt: Timestamp? = null,
    val processedBy: String = ""
) {
    val parsedType: DataRequestType get() = DataRequestType.fromWire(type)
    val parsedStatus: DataRequestStatus get() = DataRequestStatus.fromWire(status)
    val isActive: Boolean get() = parsedStatus.isActive
}

@IgnoreExtraProperties
data class UserNotificationPreferences(
    @DocumentId val id: String = "",
    val userId: String = "",
    val tournamentNotifications: Boolean = true,
    val matchNotifications: Boolean = true,
    val paymentNotifications: Boolean = true,
    val securityNotifications: Boolean = true, // Always true for account security & essential service notices
    val promotionalNotifications: Boolean = false, // Optional; never pre-selected for marketing
    val updatedAt: Timestamp? = null
)

object PrivacyErrorSanitizer {
    /**
     * Converts Firestore/Auth/network exceptions into clean, user-friendly messages
     * without leaking raw Firebase codes, stack traces, or internal paths.
     */
    fun toUserMessage(error: Throwable?, fallback: String = "Unable to complete your request. Please try again."): String {
        if (error == null) return fallback
        val msg = error.message.orEmpty()
        val lower = msg.lowercase(Locale.US)
        return when {
            lower.contains("already have an active") ||
                lower.contains("please sign in") ||
                lower.contains("incorrect password") ||
                lower.contains("enter your current password") ||
                lower.contains("not allowed") ||
                lower.contains("cannot be empty") ||
                lower.contains("different from") ||
                lower.contains("offline") ||
                lower.contains("cannot be modified") -> msg
            lower.contains("permission_denied") || lower.contains("permission-denied") || lower.contains("insufficient permissions") ->
                "You do not have permission to perform this action. Please sign in again and retry."
            lower.contains("unavailable") || lower.contains("network") || lower.contains("unable to resolve host") || lower.contains("failed to connect") ->
                "Network connection is unavailable. Please check your internet and tap Retry."
            lower.contains("timeout") || lower.contains("timed out") || lower.contains("deadline_exceeded") ->
                "The request timed out. Please check your connection and tap Retry."
            lower.contains("wrong-password") || lower.contains("invalid_login_credentials") || lower.contains("invalid-credential") ->
                "Password verification failed. Please enter your current account password and try again."
            lower.contains("too-many-requests") ->
                "Too many attempts. Please wait a few minutes and try again."
            else -> fallback
        }
    }
}

object PrivacyPolicyContent {
    fun buildPrivacyPolicySections(contactEmail: String): List<Pair<String, String>> {
        val email = contactEmail.ifBlank { PrivacyConstants.DEFAULT_GRIEVANCE_EMAIL }
        return listOf(
            "1. Data We Collect" to
                "Moin Battle collects only the information needed to operate your esports account and tournaments: your Email address, Free Fire Name, Free Fire UID, Mobile Number (for account/support coordination), Referral Code, optional profile picture, tournament registrations, match results, wallet/deposit/withdrawal records, support tickets, notification preferences, consent records, and Firebase Cloud Messaging (FCM) device tokens.",
            "2. Why Data Is Collected" to
                "We process your data to create and authenticate your account, verify tournament slot participation, publish custom room details, manage deposits and withdrawals, prevent fraud and duplicate accounts, send essential security and match alerts, and respond to support or grievance requests.",
            "3. How Your Data Is Used" to
                "Account and gameplay data are used strictly for service operation, fair-play enforcement, prize payouts, and customer support. Optional promotional or marketing notifications are sent only if you explicitly opt in, and you can withdraw that optional consent at any time without affecting your account.",
            "4. Data Sharing Categories" to
                "We do not sell your personal information. Data is shared only with infrastructure and operational service categories required to run Moin Battle: Google / Firebase (Authentication, Cloud Firestore, Cloud Storage, Cloud Messaging, App Check), configured Payment Gateway providers for deposits/withdrawals, Google AdMob for optional rewarded/interstitial ads, and transactional email delivery providers for account recovery.",
            "5. Security Measures" to
                "We protect your data using HTTPS/TLS encryption in transit, Firebase Authentication, zero-trust Firestore Security Rules scoping user records to the authenticated owner, App Check integrity verification, and strict separation of server-side secrets from the Android app.",
            "6. Data Retention" to
                "Account profile data is kept while your account remains active. Financial transaction, deposit, withdrawal, fraud-prevention, and audit records may be retained as required by applicable law, tax/accounting obligations, and dispute resolution even after an account deletion request.",
            "7. Your Privacy Rights" to
                "Under applicable data protection principles (including DPDP), you have the right to review your personal data, request a copy of your data, request correction of permitted profile fields, manage or withdraw optional marketing consent, manage notification preferences, request account deletion, and contact our grievance desk.",
            "8. Consent Withdrawal" to
                "You can withdraw optional promotional/marketing consent at any time in Profile → Privacy & Data → My Consent or Notification Preferences. Withdrawing optional consent will NOT delete your Moin Battle account or prevent you from participating in tournaments.",
            "9. Access, Correction & Deletion Requests" to
                "You can submit verifiable requests directly in Profile → Privacy & Data for Data Access ('Request My Data'), Profile Correction ('Request Data Correction'), and Account Deletion ('Delete My Account'). Deletion requests require confirmation and re-authentication, and are processed through our secure server/admin workflow.",
            "10. Children's Data & Age Restriction" to
                "Moin Battle paid skill-based tournaments are intended strictly for users aged 18 years and older. We do not knowingly collect unnecessary personal information from minors, and we do not collect Date of Birth during account registration. If you believe a minor has registered, contact $email immediately for review and removal.",
            "11. Grievance & Privacy Contact" to
                "For any privacy inquiry, consent question, data request escalation, or grievance redressal, contact our Data Protection & Grievance Desk at $email."
        )
    }

    val dataSharingCategories: List<Pair<String, String>> = listOf(
        "Firebase & Google Cloud Services" to
            "Used for user authentication (Firebase Auth), database storage (Cloud Firestore), profile/receipt image hosting (Firebase Storage), push notifications (Firebase Cloud Messaging), and app integrity protection (Firebase App Check).",
        "UPI Payment Verification" to
            "Used when you add balance via Manual UPI or withdraw winnings. Only required payment reference details (such as UTR and payment screenshot) are processed for verification.",
        "Hosting & Transactional Notification Services" to
            "Firebase Cloud Functions and configured transactional email/push notification relays used to deliver essential security alerts, room updates, and support communications.",
        "Advertising Services (Google AdMob)" to
            "Used for optional ad-supported features such as Free Match ad verification. You can control promotional notifications independently inside Privacy & Data."
    )

    val dataRetentionSections: List<Pair<String, String>> = listOf(
        "Account Profile Data" to
            "Retained while your account is active so you can sign in, join tournaments, and track your stats. When an account deletion request is completed, personal profile identifiers are deleted or anonymized where legally permissible.",
        "Tournament & Match Records" to
            "Match registrations, participation logs, and leaderboard/result history are retained to maintain fair-play integrity, leaderboard accuracy, and dispute resolution.",
        "Payment & Transaction Records" to
            "Deposits, UTR references, withdrawals, and wallet ledger entries must be retained for financial reconciliation, anti-fraud compliance, tax, and regulatory audit obligations. These records cannot be deleted directly by the app.",
        "Security & Audit Records" to
            "Consent history logs, anti-cheat records, and data request audit trails are retained to verify compliance, prevent abuse, and document user consent changes.",
        "Support & Grievance Requests" to
            "Support tickets and privacy/data requests are retained for resolution tracking, quality assurance, and statutory grievance compliance."
    )
}
