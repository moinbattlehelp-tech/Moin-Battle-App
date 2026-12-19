package com.example.data.repository

import android.content.Context
import android.util.Log
import com.example.data.model.PrivacyErrorSanitizer
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest

enum class AuthErrorField {
    NONE,
    FF_NAME,
    FF_UID,
    MOBILE_NUMBER,
    EMAIL,
    PASSWORD,
    REFERRAL_CODE
}

object AuthValidation {
    private val FF_UID_REGEX = Regex("^[0-9]{10,13}$")
    private val MOBILE_NUMBER_REGEX = Regex("^[6-9][0-9]{9}$")
    private val DIGITS_ONLY_REGEX = Regex("^[0-9]+$")
    private val GMAIL_REGEX = Regex("^[a-z0-9._%+-]+@gmail\\.com$")
    private val GENERAL_EMAIL_REGEX = Regex("^[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}$")

    fun normalizeEmail(email: String): String = email.trim().lowercase()

    /**
     * Extracts a 10-digit Indian mobile number cleanly, stripping pasted or autofilled
     * country prefixes (+91 / 91) or leading 0 when more than 10 digits are supplied.
     */
    fun sanitizeMobileInput(input: String): String {
        val digits = input.filter { it.isDigit() }
        return when {
            digits.length > 10 && digits.startsWith("91") -> digits.drop(2).take(10)
            digits.length > 10 && digits.startsWith("0") -> digits.drop(1).take(10)
            else -> digits.take(10)
        }
    }

    fun hashEmailForRegistry(email: String): String {
        val clean = normalizeEmail(email)
        val digest = MessageDigest.getInstance("SHA-256").digest(clean.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun hashMobileForRegistry(mobileNumber: String): String {
        val clean = sanitizeMobileInput(mobileNumber)
        val digest = MessageDigest.getInstance("SHA-256").digest(clean.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun hashMobileFallbackForEmailRegistry(mobileNumber: String): String {
        val clean = sanitizeMobileInput(mobileNumber)
        val digest = MessageDigest.getInstance("SHA-256").digest("mobile:$clean".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun hashReferralFallbackForEmailRegistry(referralCode: String): String {
        val clean = sanitizeReferralCode(referralCode)
        val digest = MessageDigest.getInstance("SHA-256").digest("ref:$clean".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun hashFfUidForRegistry(ffUid: String): String {
        val clean = ffUid.trim().filter { it.isDigit() }.ifBlank { ffUid.trim() }
        if (clean.isBlank()) return ""
        val digest = MessageDigest.getInstance("SHA-256").digest("ffuid:$clean".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun validateFfName(ffName: String): String? {
        val trimmed = ffName.trim()
        return when {
            trimmed.isBlank() -> "FF Name is required."
            trimmed.length < 2 -> "FF Name must be at least 2 characters."
            trimmed.length > 30 -> "FF Name cannot exceed 30 characters."
            else -> null
        }
    }

    fun validateFfUid(ffUid: String): String? {
        val trimmed = ffUid.trim()
        return when {
            trimmed.isBlank() -> "FF UID is required."
            !DIGITS_ONLY_REGEX.matches(trimmed) -> "FF UID must contain numbers only (no letters or symbols)."
            !FF_UID_REGEX.matches(trimmed) -> "FF UID must be 10 to 13 numeric digits."
            else -> null
        }
    }

    fun validateMobileNumber(mobileNumber: String): String? {
        val trimmed = mobileNumber.trim()
        return when {
            trimmed.isBlank() -> "Mobile Number is required."
            !DIGITS_ONLY_REGEX.matches(trimmed) -> "Mobile Number must contain digits only."
            trimmed.length != 10 -> "Mobile Number must be exactly 10 digits."
            !MOBILE_NUMBER_REGEX.matches(trimmed) -> "Please enter a valid 10-digit mobile number."
            else -> null
        }
    }

    fun validateRegisterGmail(email: String): String? {
        val clean = normalizeEmail(email)
        return when {
            clean.isBlank() -> "Gmail address is required."
            !GENERAL_EMAIL_REGEX.matches(clean) -> "Invalid email. Please enter a valid Gmail address."
            !GMAIL_REGEX.matches(clean) -> "Invalid email. Please enter a valid @gmail.com address."
            else -> null
        }
    }

    fun validateLoginEmail(email: String): String? {
        val clean = normalizeEmail(email)
        return when {
            clean.isBlank() -> "Please enter your Gmail address."
            !GENERAL_EMAIL_REGEX.matches(clean) -> "Invalid email. Please enter a valid Gmail address."
            !GMAIL_REGEX.matches(clean) -> "Invalid email. Please enter a valid @gmail.com address."
            else -> null
        }
    }

    const val MIN_REGISTER_PASSWORD_LENGTH = 6
    const val FULL_REFERRAL_CODE_LENGTH = 8

    fun validateRegisterPassword(password: String): String? {
        return when {
            password.isBlank() -> "Password is required."
            password.length < MIN_REGISTER_PASSWORD_LENGTH -> "Password must be at least 6 characters."
            else -> null
        }
    }

    fun validateLoginPassword(password: String): String? {
        return when {
            password.isBlank() -> "Please enter your password."
            else -> null
        }
    }

    fun sanitizeReferralCode(input: String): String =
        input.trim().uppercase().filter { it.isLetterOrDigit() }.take(16)

    fun isCompleteReferralCode(code: String): Boolean =
        sanitizeReferralCode(code).length >= FULL_REFERRAL_CODE_LENGTH

    fun validateOptionalReferralCode(code: String): String? {
        val clean = code.trim().uppercase()
        if (clean.isBlank()) return null
        return when {
            clean.length < FULL_REFERRAL_CODE_LENGTH -> "Please enter a valid 8-character referral code."
            !clean.all { it.isLetterOrDigit() } -> "Referral code must contain letters and numbers only."
            else -> null
        }
    }
}

enum class AuthTabTarget {
    NONE,
    REGISTER,
    LOGIN
}

sealed class AuthActionResult {
    data class LoginSuccess(val user: FirebaseUser) : AuthActionResult()
    data class PasswordResetSent(val email: String, val message: String) : AuthActionResult()
    data class Error(
        val message: String,
        val field: AuthErrorField = AuthErrorField.NONE,
        val redirectToTab: AuthTabTarget = AuthTabTarget.NONE,
        val prefillEmail: String? = null
    ) : AuthActionResult()
}

class ReferralVerificationUnavailableException(
    message: String,
    val isPermissionDenied: Boolean = false
) : Exception(message)

class AuthManager(
    private val context: Context,
    private val injectedAuth: FirebaseAuth? = null
) {
    private val auth: FirebaseAuth by lazy {
        if (injectedAuth != null) return@lazy injectedAuth
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
        } catch (_: Throwable) {}
        Firebase.auth
    }

    val currentUser: FirebaseUser?
        get() = try {
            auth.currentUser
        } catch (_: Throwable) {
            null
        }

    /**
     * Reloads the persisted FirebaseAuth user on startup so deleted or disabled accounts
     * are signed out while valid registered sessions enter the app seamlessly.
     */
    suspend fun reloadCurrentUser(): FirebaseUser? {
        val existing = currentUser ?: return null
        return try {
            existing.reload().await()
            auth.currentUser ?: existing
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthInvalidUserException) {
            Log.w("AuthManager", "Persisted Firebase user no longer valid: ${e.message}")
            auth.signOut()
            null
        } catch (t: Throwable) {
            Log.w("AuthManager", "reloadCurrentUser fallback: ${t.message}")
            existing
        }
    }

    /**
     * Firebase Email/Password registration:
     * validates FF Name, FF UID, Mobile Number, Gmail, and Password.
     * If the Gmail is already registered, does not create a new account, returns
     * "This email is already registered. Please Log In.", and redirects to LOG IN tab.
     */
    suspend fun registerWithEmail(
        ffName: String,
        ffUid: String,
        mobileNumber: String,
        email: String,
        password: String,
        referralCode: String = "",
        isFfUidTaken: suspend (cleanFfUid: String, excludeUid: String) -> Boolean,
        isMobileNumberTaken: suspend (cleanMobile: String, excludeUid: String) -> Boolean = { _, _ -> false },
        isEmailTaken: suspend (cleanEmail: String) -> Boolean = { false },
        isReferralCodeValid: suspend (cleanCode: String) -> Boolean = { true },
        saveUserProfile: suspend (
            userId: String,
            email: String,
            ffName: String,
            ffUid: String,
            mobileNumber: String,
            referralCode: String
        ) -> Unit
    ): AuthActionResult {
        val cleanFfName = ffName.trim()
        val cleanFfUid = ffUid.trim()
        val cleanMobile = AuthValidation.sanitizeMobileInput(mobileNumber)
        val cleanEmail = AuthValidation.normalizeEmail(email)
        val cleanReferralCode = AuthValidation.sanitizeReferralCode(referralCode)

        AuthValidation.validateFfName(cleanFfName)?.let {
            return AuthActionResult.Error(it, AuthErrorField.FF_NAME)
        }
        AuthValidation.validateFfUid(cleanFfUid)?.let {
            return AuthActionResult.Error(it, AuthErrorField.FF_UID)
        }
        AuthValidation.validateMobileNumber(cleanMobile)?.let {
            return AuthActionResult.Error(it, AuthErrorField.MOBILE_NUMBER)
        }
        AuthValidation.validateRegisterGmail(cleanEmail)?.let {
            return AuthActionResult.Error(it, AuthErrorField.EMAIL)
        }
        AuthValidation.validateRegisterPassword(password)?.let {
            return AuthActionResult.Error(it, AuthErrorField.PASSWORD)
        }
        AuthValidation.validateOptionalReferralCode(cleanReferralCode)?.let {
            return AuthActionResult.Error(it, AuthErrorField.REFERRAL_CODE)
        }

        // Fast pre-auth uniqueness check so duplicate FF UID or Mobile Number is rejected immediately
        // without creating an unused Firebase Auth account.
        if (isFfUidKnownLocallyForAnotherUser(cleanFfUid)) {
            return AuthActionResult.Error(
                "This Free Fire UID ($cleanFfUid) is already registered with another account.",
                AuthErrorField.FF_UID
            )
        }

        var preAuthUidVerified = false
        val preAuthUidTaken = try {
            val taken = isFfUidTaken(cleanFfUid, "")
            preAuthUidVerified = true
            taken
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AuthManager", "Pre-auth FF UID check deferred to authenticated check: ${e.message}")
            false
        }
        if (preAuthUidTaken) {
            return AuthActionResult.Error(
                "This Free Fire UID ($cleanFfUid) is already registered with another account.",
                AuthErrorField.FF_UID
            )
        }

        if (isMobileKnownLocallyForAnotherUser(cleanMobile)) {
            return AuthActionResult.Error(
                "This mobile number ($cleanMobile) is already registered with another account.",
                AuthErrorField.MOBILE_NUMBER
            )
        }

        var preAuthMobileVerified = false
        val preAuthMobileTaken = try {
            val taken = isMobileNumberTaken(cleanMobile, "")
            preAuthMobileVerified = true
            taken
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AuthManager", "Pre-auth mobile check deferred to authenticated check: ${e.message}")
            false
        }
        if (preAuthMobileTaken) {
            return AuthActionResult.Error(
                "This mobile number ($cleanMobile) is already registered with another account.",
                AuthErrorField.MOBILE_NUMBER
            )
        }

        // Fast pre-auth email collision check avoids redundant FirebaseAuth signUp + Recaptcha errors
        val preAuthEmailTaken = try {
            isEmailTaken(cleanEmail)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AuthManager", "Pre-auth email check deferred to FirebaseAuth: ${e.message}")
            false
        }
        if (preAuthEmailTaken) {
            markEmailKnownLocally(cleanEmail)
            return AuthActionResult.Error(
                message = "This email is already registered. Please Log In.",
                field = AuthErrorField.EMAIL,
                redirectToTab = AuthTabTarget.LOGIN,
                prefillEmail = cleanEmail
            )
        }

        var createdUser: FirebaseUser? = null
        return try {
            val authResult = auth.createUserWithEmailAndPassword(cleanEmail, password).await()
            val user = authResult.user
                ?: return AuthActionResult.Error("Account creation failed. Please try again.")
            createdUser = user

            // Ensure fresh Firebase Auth ID token is minted and delivered to Firestore's CredentialsProvider
            try {
                user.getIdToken(false).await()
            } catch (_: Throwable) {}
            kotlinx.coroutines.delay(200L)

            // Enforce strictly 1 account per Free Fire UID with multi-attempt token-propagation retry
            var uidTaken = false
            var uidCheckVerified = preAuthUidVerified
            var lastUidCheckError: Exception? = null
            if (!uidCheckVerified) {
                for (attempt in 1..3) {
                    try {
                        uidTaken = isFfUidTaken(cleanFfUid, user.uid)
                        uidCheckVerified = true
                        lastUidCheckError = null
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (checkErr: Exception) {
                        lastUidCheckError = checkErr
                        Log.w("AuthManager", "Post-auth FF UID check attempt $attempt notice: ${checkErr.message}")
                        if (attempt < 3) {
                            try {
                                user.getIdToken(true).await()
                            } catch (_: Throwable) {}
                            kotlinx.coroutines.delay(250L * attempt)
                        }
                    }
                }
            }
            if (uidTaken) {
                rollbackNewAuthAccount(user)
                return AuthActionResult.Error(
                    "This Free Fire UID ($cleanFfUid) is already registered with another account.",
                    AuthErrorField.FF_UID
                )
            }
            if (!uidCheckVerified && !isPermissionDeniedError(lastUidCheckError)) {
                rollbackNewAuthAccount(user)
                return AuthActionResult.Error(
                    "Unable to verify Free Fire UID right now. Please check your internet connection and try again.",
                    AuthErrorField.FF_UID
                )
            }

            // Enforce strictly 1 account per 10-digit mobile number:
            // - Always block if duplicate mobile is detected
            // - Fail closed on genuine network/offline errors
            // - If live Firestore rules deny listing /users or reading /mobile_registry (PERMISSION_DENIED)
            //   even after Firebase Auth succeeded, proceed so saveUserProfile -> recordMobileRegistered
            //   can enforce uniqueness via mobile_registry / email_registry + local device registry.
            var mobileTaken = false
            var mobileCheckVerified = preAuthMobileVerified
            var lastMobileCheckError: Exception? = null
            if (!mobileCheckVerified) {
                for (attempt in 1..3) {
                    try {
                        mobileTaken = isMobileNumberTaken(cleanMobile, user.uid)
                        mobileCheckVerified = true
                        lastMobileCheckError = null
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (checkErr: Exception) {
                        lastMobileCheckError = checkErr
                        Log.w("AuthManager", "Post-auth mobile check attempt $attempt notice: ${checkErr.message}")
                        if (attempt < 3) {
                            try {
                                user.getIdToken(true).await()
                            } catch (_: Throwable) {}
                            kotlinx.coroutines.delay(250L * attempt)
                        }
                    }
                }
            }
            if (mobileTaken) {
                rollbackNewAuthAccount(user)
                return AuthActionResult.Error(
                    "This mobile number ($cleanMobile) is already registered with another account.",
                    AuthErrorField.MOBILE_NUMBER
                )
            }
            if (!mobileCheckVerified && !isPermissionDeniedError(lastMobileCheckError)) {
                rollbackNewAuthAccount(user)
                return AuthActionResult.Error(
                    "Unable to verify mobile number right now. Please check your internet connection and try again.",
                    AuthErrorField.MOBILE_NUMBER
                )
            }

            // If user entered a referral code, verify it exists before creating profile (with token-propagation retry)
            var referralUnavailableError: ReferralVerificationUnavailableException? = null
            val referralValid = if (cleanReferralCode.isNotBlank()) {
                try {
                    isReferralCodeValid(cleanReferralCode)
                } catch (e: CancellationException) {
                    throw e
                } catch (unavailErr: ReferralVerificationUnavailableException) {
                    Log.w("AuthManager", "Initial referral check unavailable (${unavailErr.message}), refreshing token and retrying...")
                    try {
                        user.getIdToken(true).await()
                        kotlinx.coroutines.delay(250L)
                        isReferralCodeValid(cleanReferralCode)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (retryUnavail: ReferralVerificationUnavailableException) {
                        referralUnavailableError = retryUnavail
                        false
                    } catch (_: Exception) {
                        false
                    }
                } catch (firstRefErr: Exception) {
                    Log.w("AuthManager", "Initial referral check notice (${firstRefErr.message}), refreshing token and retrying...")
                    try {
                        user.getIdToken(true).await()
                        kotlinx.coroutines.delay(250L)
                        isReferralCodeValid(cleanReferralCode)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (retryUnavail: ReferralVerificationUnavailableException) {
                        referralUnavailableError = retryUnavail
                        false
                    } catch (_: Exception) {
                        false
                    }
                }
            } else {
                true
            }
            if (referralUnavailableError != null) {
                if (referralUnavailableError!!.isPermissionDenied) {
                    // Valid referral code format, but live Firestore rules blocked cross-user lookup.
                    // Proceed with registration so saveUserProfile can record and attempt to link the code
                    // instead of falsely blocking legitimate registrations.
                    Log.w(
                        "AuthManager",
                        "Referral lookup blocked by Firestore rules for $cleanReferralCode; proceeding with registration and preserving code on profile."
                    )
                } else {
                    rollbackNewAuthAccount(user)
                    return AuthActionResult.Error(
                        "Unable to verify referral code right now. Please check your internet connection and try again.",
                        AuthErrorField.REFERRAL_CODE
                    )
                }
            } else if (!referralValid) {
                rollbackNewAuthAccount(user)
                return AuthActionResult.Error(
                    "Invalid referral code ($cleanReferralCode). Please check or leave it blank.",
                    AuthErrorField.REFERRAL_CODE
                )
            }

            // Save player profile in Firestore with token-propagation retry so a transient PERMISSION_DENIED never fails registration
            var lastSaveError: Exception? = null
            var profileSaved = false
            for (attempt in 1..3) {
                try {
                    saveUserProfile(user.uid, cleanEmail, cleanFfName, cleanFfUid, cleanMobile, cleanReferralCode)
                    profileSaved = true
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (saveErr: Exception) {
                    val saveMsg = saveErr.message.orEmpty()
                    if (saveErr is IllegalStateException &&
                        (saveMsg.contains("Free Fire UID", ignoreCase = true) ||
                            saveMsg.contains("FF UID", ignoreCase = true)) &&
                        saveMsg.contains("already registered", ignoreCase = true)
                    ) {
                        rollbackNewAuthAccount(user)
                        return AuthActionResult.Error(
                            saveMsg,
                            AuthErrorField.FF_UID
                        )
                    }
                    if (saveErr is IllegalStateException &&
                        saveMsg.contains("mobile number", ignoreCase = true) &&
                        saveMsg.contains("already registered", ignoreCase = true)
                    ) {
                        rollbackNewAuthAccount(user)
                        return AuthActionResult.Error(
                            saveMsg,
                            AuthErrorField.MOBILE_NUMBER
                        )
                    }
                    lastSaveError = saveErr
                    Log.w("AuthManager", "saveUserProfile attempt $attempt failed: ${saveErr.message}")
                    if (attempt < 3) {
                        try {
                            user.getIdToken(true).await()
                        } catch (_: Throwable) {}
                        kotlinx.coroutines.delay(350L * attempt)
                    }
                }
            }
            if (!profileSaved && lastSaveError != null) {
                throw lastSaveError
            }

            // Update Firebase Auth display name (best effort)
            try {
                val profileUpdates = UserProfileChangeRequest.Builder()
                    .setDisplayName(cleanFfName)
                    .build()
                user.updateProfile(profileUpdates).await()
            } catch (_: Throwable) {}

            // Trigger Firebase email verification flow in background (best effort)
            try {
                user.sendEmailVerification().await()
            } catch (_: Throwable) {}

            markEmailKnownLocally(cleanEmail)
            markMobileKnownLocally(cleanMobile, user.uid)
            markFfUidKnownLocally(cleanFfUid, user.uid)

            AuthActionResult.LoginSuccess(auth.currentUser ?: user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errorCode = (e as? FirebaseAuthException)?.errorCode.orEmpty()
            val isExpectedAuthValidationError =
                e is FirebaseAuthUserCollisionException ||
                    e is FirebaseAuthWeakPasswordException ||
                    e is FirebaseAuthInvalidCredentialsException ||
                    errorCode == "ERROR_EMAIL_ALREADY_IN_USE" ||
                    errorCode == "ERROR_WEAK_PASSWORD" ||
                    errorCode == "ERROR_INVALID_EMAIL"
            if (isExpectedAuthValidationError) {
                Log.w("AuthManager", "registerWithEmail validation notice ($errorCode): ${e.message}")
            } else {
                Log.e("AuthManager", "registerWithEmail error: ${e.message}", e)
            }
            createdUser?.let { rollbackNewAuthAccount(it) }
            if (e is FirebaseAuthUserCollisionException || errorCode == "ERROR_EMAIL_ALREADY_IN_USE") {
                markEmailKnownLocally(cleanEmail)
            }
            mapAuthError(e, cleanEmail)
        }
    }

    /**
     * Logs in an existing registered player with Gmail & Password:
     * - Wrong password -> "Incorrect email or password."
     * - Unregistered Gmail -> "Account not found. Please register first." and redirects to REGISTER tab.
     */
    suspend fun loginWithEmail(
        email: String,
        password: String,
        isEmailRegistered: suspend (cleanEmail: String) -> Boolean = { false }
    ): AuthActionResult {
        val cleanEmail = AuthValidation.normalizeEmail(email)
        AuthValidation.validateLoginEmail(cleanEmail)?.let {
            return AuthActionResult.Error(it, AuthErrorField.EMAIL)
        }
        AuthValidation.validateLoginPassword(password)?.let {
            return AuthActionResult.Error(it, AuthErrorField.PASSWORD)
        }

        return try {
            val result = auth.signInWithEmailAndPassword(cleanEmail, password).await()
            val user = result.user
                ?: return AuthActionResult.Error("Login failed. Please try again.")
            markEmailKnownLocally(cleanEmail)

            try {
                user.reload().await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {}

            AuthActionResult.LoginSuccess(auth.currentUser ?: user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errorCode = (e as? FirebaseAuthException)?.errorCode.orEmpty()
            if (e is FirebaseAuthInvalidCredentialsException ||
                e is FirebaseAuthInvalidUserException ||
                errorCode == "ERROR_WRONG_PASSWORD" ||
                errorCode == "ERROR_USER_NOT_FOUND" ||
                errorCode == "ERROR_INVALID_CREDENTIAL" ||
                errorCode == "ERROR_INVALID_LOGIN_CREDENTIALS"
            ) {
                Log.w("AuthManager", "loginWithEmail validation notice ($errorCode): ${e.message}")
            } else {
                Log.e("AuthManager", "loginWithEmail error: ${e.message}", e)
            }
            mapLoginError(e, cleanEmail, isEmailRegistered)
        }
    }

    /**
     * Sends a Firebase password reset email to a registered Gmail address using
     * FirebaseAuth.sendPasswordResetEmail().
     * If the email is not registered, returns "Account not found. Please register first."
     * and redirects the user to the REGISTER tab while preserving Firebase security.
     */
    suspend fun sendPasswordResetEmail(
        email: String,
        isEmailRegistered: (suspend (cleanEmail: String) -> Boolean)? = null
    ): AuthActionResult {
        val cleanEmail = AuthValidation.normalizeEmail(email)
        AuthValidation.validateLoginEmail(cleanEmail)?.let {
            return AuthActionResult.Error(it, AuthErrorField.EMAIL)
        }

        return try {
            // Best-effort registry check warms local cache if already indexed,
            // without blocking Firebase Auth accounts created before email_registry
            // or when Firebase Email Enumeration Protection is active.
            if (isEmailRegistered != null) {
                try {
                    checkEmailExistsFallback(cleanEmail, isEmailRegistered)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
            }
            auth.sendPasswordResetEmail(cleanEmail).await()
            markEmailKnownLocally(cleanEmail)
            AuthActionResult.PasswordResetSent(
                email = cleanEmail,
                message = "Password reset link has been sent to your email."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("AuthManager", "sendPasswordResetEmail error: ${e.message}", e)
            mapAuthError(e, cleanEmail)
        }
    }

    /**
     * Re-authenticates the signed-in user with their current Firebase Auth email & password
     * before sensitive actions such as submitting an account deletion request.
     */
    suspend fun reauthenticateWithPassword(password: String): Result<Unit> {
        val user = currentUser
            ?: return Result.failure(IllegalStateException("Please sign in to verify your identity."))
        val email = user.email?.trim().orEmpty()
        if (email.isBlank()) {
            return Result.failure(IllegalStateException("Account email could not be verified. Please sign in again."))
        }
        if (password.isBlank()) {
            return Result.failure(IllegalArgumentException("Please enter your current password to continue."))
        }
        return try {
            val credential = EmailAuthProvider.getCredential(email, password)
            user.reauthenticate(credential).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthInvalidCredentialsException) {
            Result.failure(IllegalStateException("Password verification failed. Please enter your current account password and try again."))
        } catch (e: FirebaseAuthException) {
            val code = e.errorCode
            val msg = when (code) {
                "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL", "ERROR_INVALID_LOGIN_CREDENTIALS" ->
                    "Password verification failed. Please enter your current account password and try again."
                "ERROR_TOO_MANY_REQUESTS" ->
                    "Too many attempts. Please wait a few minutes and try again."
                "ERROR_USER_DISABLED", "ERROR_USER_NOT_FOUND" ->
                    "This account is no longer active. Please contact Moin Battle support."
                else -> PrivacyErrorSanitizer.toUserMessage(e, "Could not verify your password. Please try again.")
            }
            Result.failure(IllegalStateException(msg))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(PrivacyErrorSanitizer.toUserMessage(e, "Could not verify your password. Please try again.")))
        }
    }

    /**
     * Clears cached personal/session identifiers stored locally in app SharedPreferences.
     */
    fun clearLocalPersonalData() {
        try {
            knownEmailPrefs?.edit()?.clear()?.apply()
        } catch (_: Throwable) {}
        try {
            knownMobilePrefs?.edit()?.clear()?.apply()
        } catch (_: Throwable) {}
        try {
            knownFfUidPrefs?.edit()?.clear()?.apply()
        } catch (_: Throwable) {}
        listOf("moin_notification_prefs", "moin_fcm_prefs", "moin_session_cache").forEach { prefName ->
            try {
                context.getSharedPreferences(prefName, Context.MODE_PRIVATE)?.edit()?.clear()?.apply()
            } catch (_: Throwable) {}
        }
        try {
            com.example.security.SecureLocalStorage(context).clearAll()
        } catch (_: Throwable) {}
    }

    fun signOut(onComplete: () -> Unit = {}) {
        try {
            auth.signOut()
        } catch (e: Exception) {
            Log.w("AuthManager", "Error signing out: ${e.message}")
        } finally {
            onComplete()
        }
    }

    private val knownEmailPrefs by lazy {
        try {
            context.getSharedPreferences(PREFS_KNOWN_EMAILS, Context.MODE_PRIVATE)
        } catch (_: Throwable) {
            null
        }
    }

    private val knownMobilePrefs by lazy {
        try {
            context.getSharedPreferences(PREFS_KNOWN_MOBILES, Context.MODE_PRIVATE)
        } catch (_: Throwable) {
            null
        }
    }

    private val knownFfUidPrefs by lazy {
        try {
            context.getSharedPreferences(PREFS_KNOWN_FF_UIDS, Context.MODE_PRIVATE)
        } catch (_: Throwable) {
            null
        }
    }

    private fun markEmailKnownLocally(cleanEmail: String) {
        try {
            val hash = AuthValidation.hashEmailForRegistry(cleanEmail)
            knownEmailPrefs?.edit()?.putBoolean(hash, true)?.apply()
        } catch (_: Throwable) {}
    }

    private fun isEmailKnownLocally(cleanEmail: String): Boolean {
        return try {
            val hash = AuthValidation.hashEmailForRegistry(cleanEmail)
            knownEmailPrefs?.getBoolean(hash, false) == true
        } catch (_: Throwable) {
            false
        }
    }

    fun markMobileKnownLocally(mobileNumber: String, userId: String) {
        try {
            val cleanMobile = AuthValidation.sanitizeMobileInput(mobileNumber)
            if (cleanMobile.length != 10 || userId.isBlank()) return
            val hash = AuthValidation.hashMobileForRegistry(cleanMobile)
            knownMobilePrefs?.edit()?.putString(hash, userId.trim())?.apply()
        } catch (_: Throwable) {}
    }

    private fun isMobileKnownLocallyForAnotherUser(cleanMobile: String, excludeUserId: String = ""): Boolean {
        return try {
            val clean = AuthValidation.sanitizeMobileInput(cleanMobile)
            if (clean.length != 10) return false
            val hash = AuthValidation.hashMobileForRegistry(clean)
            val ownerUid = knownMobilePrefs?.getString(hash, null)?.trim().orEmpty()
            ownerUid.isNotBlank() && (excludeUserId.isBlank() || ownerUid != excludeUserId)
        } catch (_: Throwable) {
            false
        }
    }

    fun markFfUidKnownLocally(ffUid: String, userId: String) {
        try {
            val cleanUid = ffUid.trim().filter { it.isDigit() }
            if (cleanUid.length !in 10..13 || userId.isBlank()) return
            val hash = AuthValidation.hashFfUidForRegistry(cleanUid)
            if (hash.isBlank()) return
            knownFfUidPrefs?.edit()?.putString(hash, userId.trim())?.apply()
        } catch (_: Throwable) {}
    }

    private fun isFfUidKnownLocallyForAnotherUser(cleanFfUid: String, excludeUserId: String = ""): Boolean {
        return try {
            val clean = cleanFfUid.trim().filter { it.isDigit() }
            if (clean.length !in 10..13) return false
            val hash = AuthValidation.hashFfUidForRegistry(clean)
            if (hash.isBlank()) return false
            val ownerUid = knownFfUidPrefs?.getString(hash, null)?.trim().orEmpty()
            ownerUid.isNotBlank() && (excludeUserId.isBlank() || ownerUid != excludeUserId)
        } catch (_: Throwable) {
            false
        }
    }

    private fun isPermissionDeniedError(err: Throwable?): Boolean {
        if (err == null) return false
        return generateSequence(err) { it.cause }.any { cause ->
            (cause as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                cause.message?.contains("PERMISSION_DENIED", ignoreCase = true) == true ||
                cause.message?.contains("Missing or insufficient permissions", ignoreCase = true) == true
        }
    }

    private suspend fun rollbackNewAuthAccount(user: FirebaseUser) {
        try {
            user.delete().await()
        } catch (t: Throwable) {
            Log.w("AuthManager", "Rollback user delete notice: ${t.message}")
        }
        try {
            auth.signOut()
        } catch (_: Throwable) {}
    }

    @Suppress("DEPRECATION")
    private suspend fun checkEmailExistsFallback(
        cleanEmail: String,
        isEmailRegistered: suspend (String) -> Boolean
    ): Boolean {
        if (isEmailKnownLocally(cleanEmail)) return true

        val inRegistry = try {
            isEmailRegistered(cleanEmail)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
        if (inRegistry) {
            markEmailKnownLocally(cleanEmail)
            return true
        }

        return try {
            val methods = auth.fetchSignInMethodsForEmail(cleanEmail).await().signInMethods
            val found = !methods.isNullOrEmpty()
            if (found) markEmailKnownLocally(cleanEmail)
            found
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun mapLoginError(
        e: Exception,
        cleanEmail: String,
        isEmailRegistered: suspend (String) -> Boolean
    ): AuthActionResult.Error {
        val errorCode = (e as? FirebaseAuthException)?.errorCode.orEmpty()
        return when {
            e is FirebaseAuthInvalidUserException || errorCode == "ERROR_USER_NOT_FOUND" ->
                AuthActionResult.Error(
                    message = "Account not found. Please register first.",
                    field = AuthErrorField.EMAIL,
                    redirectToTab = AuthTabTarget.REGISTER,
                    prefillEmail = cleanEmail
                )
            errorCode == "ERROR_INVALID_EMAIL" ->
                AuthActionResult.Error(
                    message = "Invalid email. Please enter a valid @gmail.com address.",
                    field = AuthErrorField.EMAIL
                )
            errorCode == "ERROR_WRONG_PASSWORD" ->
                AuthActionResult.Error(
                    message = "Incorrect email or password.",
                    field = AuthErrorField.PASSWORD
                )
            e is FirebaseAuthInvalidCredentialsException ||
                errorCode == "ERROR_INVALID_CREDENTIAL" ||
                errorCode == "ERROR_INVALID_LOGIN_CREDENTIALS" -> {
                val emailExists = checkEmailExistsFallback(cleanEmail, isEmailRegistered)
                resolveInvalidCredentialError(emailExists)
            }
            else -> mapAuthError(e, cleanEmail)
        }
    }

    private fun mapAuthError(e: Exception, cleanEmail: String = ""): AuthActionResult.Error {
        val errorCode = (e as? FirebaseAuthException)?.errorCode.orEmpty()
        return when {
            e is FirebaseAuthUserCollisionException || errorCode == "ERROR_EMAIL_ALREADY_IN_USE" -> {
                if (cleanEmail.isNotBlank()) {
                    markEmailKnownLocally(cleanEmail)
                }
                AuthActionResult.Error(
                    message = "This email is already registered. Please Log In.",
                    field = AuthErrorField.EMAIL,
                    redirectToTab = AuthTabTarget.LOGIN,
                    prefillEmail = cleanEmail.ifBlank { null }
                )
            }
            e is FirebaseAuthWeakPasswordException || errorCode == "ERROR_WEAK_PASSWORD" ->
                AuthActionResult.Error(
                    message = "Password is too weak. Please use at least 6 characters.",
                    field = AuthErrorField.PASSWORD
                )
            e is FirebaseAuthInvalidUserException || errorCode == "ERROR_USER_NOT_FOUND" ->
                AuthActionResult.Error(
                    message = "Account not found. Please register first.",
                    field = AuthErrorField.EMAIL,
                    redirectToTab = AuthTabTarget.REGISTER,
                    prefillEmail = cleanEmail.ifBlank { null }
                )
            errorCode == "ERROR_USER_DISABLED" ->
                AuthActionResult.Error(
                    message = "This account has been disabled. Please contact Moin Battle support.",
                    field = AuthErrorField.NONE
                )
            errorCode == "ERROR_WRONG_PASSWORD" ->
                AuthActionResult.Error(
                    message = "Incorrect email or password.",
                    field = AuthErrorField.PASSWORD
                )
            errorCode == "ERROR_INVALID_EMAIL" ->
                AuthActionResult.Error(
                    message = "Invalid email. Please enter a valid @gmail.com address.",
                    field = AuthErrorField.EMAIL
                )
            e is FirebaseAuthInvalidCredentialsException ||
                errorCode == "ERROR_INVALID_CREDENTIAL" ||
                errorCode == "ERROR_INVALID_LOGIN_CREDENTIALS" ->
                AuthActionResult.Error(
                    message = "Incorrect email or password.",
                    field = AuthErrorField.NONE
                )
            e is FirebaseTooManyRequestsException || errorCode == "ERROR_TOO_MANY_REQUESTS" ->
                AuthActionResult.Error(
                    message = "Too many attempts. Please wait a few minutes and try again.",
                    field = AuthErrorField.NONE
                )
            e is FirebaseNetworkException ->
                AuthActionResult.Error(
                    message = "Network error. Please check your internet connection and try again.",
                    field = AuthErrorField.NONE
                )
            e is FirebaseFirestoreException -> {
                when (e.code) {
                    FirebaseFirestoreException.Code.UNAVAILABLE,
                    FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                        AuthActionResult.Error(
                            message = "Network error. Please check your internet connection and try again.",
                            field = AuthErrorField.NONE
                        )
                    FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                        AuthActionResult.Error(
                            message = "Unable to save your profile right now. Please try again in a moment.",
                            field = AuthErrorField.NONE
                        )
                    else ->
                        AuthActionResult.Error(
                            message = "Could not complete registration. Please try again.",
                            field = AuthErrorField.NONE
                        )
                }
            }
            else -> {
                com.example.error.CrashReporter.recordNonFatal(
                    throwable = e,
                    screen = "AUTH",
                    action = "AUTH_ERROR",
                    audience = com.example.error.ErrorAudience.USER
                )
                AuthActionResult.Error(
                    message = com.example.error.ErrorSanitizer.sanitizeForUser(
                        throwable = e,
                        fallback = "Authentication failed. Please try again."
                    ),
                    field = AuthErrorField.NONE
                )
            }
        }
    }

    companion object {
        private const val PREFS_KNOWN_EMAILS = "moin_auth_known_emails"
        private const val PREFS_KNOWN_MOBILES = "moin_auth_known_mobiles"
        private const val PREFS_KNOWN_FF_UIDS = "moin_auth_known_ff_uids"

        internal fun resolveInvalidCredentialError(emailConfirmedRegistered: Boolean): AuthActionResult.Error {
            return if (emailConfirmedRegistered) {
                AuthActionResult.Error(
                    message = "Incorrect email or password.",
                    field = AuthErrorField.PASSWORD
                )
            } else {
                AuthActionResult.Error(
                    message = "Incorrect email or password.",
                    field = AuthErrorField.NONE
                )
            }
        }
    }
}
