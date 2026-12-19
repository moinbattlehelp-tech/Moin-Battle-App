package com.example.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.IntegrityTokenRequest
import com.google.firebase.appcheck.FirebaseAppCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.security.MessageDigest
import java.util.Locale

data class IntegrityAttestationHeaders(
    val playIntegrityToken: String = "",
    val appCheckToken: String = "",
    val requestNonce: String = "",
    val appSignatureSha256: String = "",
    val appVersionCode: String = "",
    val packageName: String = "",
    val clientTamperFlags: String = ""
) {
    fun toHeaderMap(): Map<String, String> = buildMap {
        if (playIntegrityToken.isNotBlank()) put("X-Play-Integrity-Token", playIntegrityToken)
        if (appCheckToken.isNotBlank()) put("X-Firebase-AppCheck", appCheckToken)
        if (requestNonce.isNotBlank()) put("X-Integrity-Nonce", requestNonce)
        if (appSignatureSha256.isNotBlank()) put("X-App-Signature-Sha256", appSignatureSha256)
        if (appVersionCode.isNotBlank()) put("X-App-Version-Code", appVersionCode)
        if (packageName.isNotBlank()) put("X-App-Package-Name", packageName)
        if (clientTamperFlags.isNotBlank()) put("X-Client-Integrity-Signals", clientTamperFlags)
    }
}

data class ClientIntegritySignals(
    val packageNameMatches: Boolean,
    val isDebuggableFlagSet: Boolean,
    val isDebuggerAttached: Boolean,
    val hasHookArtifacts: Boolean,
    val signingCertSha256: String
) {
    val hasTamperRisk: Boolean
        get() = !packageNameMatches || isDebuggerAttached || hasHookArtifacts || (!BuildConfig.DEBUG && isDebuggableFlagSet)

    fun toCompactWireString(): String {
        val flags = mutableListOf<String>()
        if (!packageNameMatches) flags.add("pkg_mismatch")
        if (isDebuggableFlagSet) flags.add("debuggable")
        if (isDebuggerAttached) flags.add("debugger")
        if (hasHookArtifacts) flags.add("hook_detected")
        return flags.joinToString(",")
    }
}

/**
 * Integrates Google Play Integrity API, Firebase App Check, and local APK tamper telemetry.
 *
 * SECURITY MODEL:
 * Client-side tamper checks are strictly advisory telemetry and are NEVER trusted alone.
 * Every privileged backend request attaches a request-bound Play Integrity token + App Check
 * token so Cloud Functions independently verify APK authenticity, certificate digest, and
 * device integrity before executing wallet/match/admin operations.
 */
object AppIntegrityGuard {
    private const val TAG = "AppIntegrityGuard"
    const val EXPECTED_PACKAGE_NAME = "moin.battle.app"

    private val KNOWN_HOOK_PATHS = listOf(
        "/data/local/tmp/frida-server",
        "/data/local/tmp/re.frida.server"
    )

    /**
     * Generates a cryptographically strong Base64URL nonce bound to the user, action, and
     * per-request random entropy so Play Integrity tokens cannot be replayed across actions.
     */
    fun buildRequestBoundNonce(
        uid: String,
        action: String,
        entropyHex: String = SecureLocalStorage.generateRandomNonceHex(16)
    ): String {
        val canonical = "${uid.trim()}|${action.trim().lowercase(Locale.US)}|${entropyHex.trim()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /**
     * Extracts the SHA-256 fingerprint of the active APK signing certificate (uppercase hex).
     */
    fun getSigningCertificateSha256(context: Context): String {
        return try {
            val pm = context.packageManager
            val pkg = context.packageName
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (certBytes == null) return ""
            val sha256 = MessageDigest.getInstance("SHA-256").digest(certBytes)
            sha256.joinToString("") { "%02X".format(it) }
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to read signing certificate digest: ${t.message}")
            ""
        }
    }

    /**
     * Collects lightweight runtime tamper indicators (package check, debuggable flag,
     * debugger presence, Frida/hook binaries). Never used as a sole trust boundary.
     */
    fun inspectClientSignals(context: Context): ClientIntegritySignals {
        val pkg = context.packageName.orEmpty()
        val pkgMatches = pkg == EXPECTED_PACKAGE_NAME
        val isDebuggable = try {
            (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        } catch (_: Throwable) {
            false
        }
        val debuggerAttached = try {
            Debug.isDebuggerConnected() || Debug.waitingForDebugger()
        } catch (_: Throwable) {
            false
        }
        val hookDetected = try {
            KNOWN_HOOK_PATHS.any { path -> File(path).exists() } || detectHookClassesOnStack()
        } catch (_: Throwable) {
            false
        }
        val certSha256 = getSigningCertificateSha256(context)
        return ClientIntegritySignals(
            packageNameMatches = pkgMatches,
            isDebuggableFlagSet = isDebuggable,
            isDebuggerAttached = debuggerAttached,
            hasHookArtifacts = hookDetected,
            signingCertSha256 = certSha256
        )
    }

    private fun detectHookClassesOnStack(): Boolean {
        val suspiciousPrefixes = listOf(
            "de.robv.android.xposed",
            "com.saurik.substrate",
            "re.frida"
        )
        return try {
            Thread.currentThread().stackTrace.any { frame ->
                val cls = frame.className.lowercase(Locale.US)
                suspiciousPrefixes.any { prefix -> cls.startsWith(prefix) }
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Requests a Google Play Integrity token and Firebase App Check token for a privileged
     * Cloud Function call. Fails safely within a tight timeout so degraded devices never hang
     * the UI; the server decides whether to reject or allow based on backend policy.
     */
    suspend fun collectHeadersForAction(
        context: Context,
        uid: String,
        action: String,
        timeoutMs: Long = 3500L
    ): IntegrityAttestationHeaders {
        val appContext = context.applicationContext ?: context
        val nonce = buildRequestBoundNonce(uid = uid, action = action)
        val signals = inspectClientSignals(appContext)

        val appCheckToken = withTimeoutOrNull(timeoutMs) {
            try {
                FirebaseAppCheck.getInstance().getAppCheckToken(false).await().token.orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                ""
            }
        }.orEmpty()

        val playIntegrityToken = withTimeoutOrNull(timeoutMs) {
            try {
                val manager = IntegrityManagerFactory.create(appContext)
                val request = IntegrityTokenRequest.builder()
                    .setNonce(nonce)
                    .build()
                manager.requestIntegrityToken(request).await().token().orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.d(TAG, "Play Integrity token unavailable on this device/environment: ${t.message}")
                ""
            }
        }.orEmpty()

        return IntegrityAttestationHeaders(
            playIntegrityToken = playIntegrityToken,
            appCheckToken = appCheckToken,
            requestNonce = nonce,
            appSignatureSha256 = signals.signingCertSha256,
            appVersionCode = BuildConfig.VERSION_CODE.toString(),
            packageName = appContext.packageName.orEmpty(),
            clientTamperFlags = signals.toCompactWireString()
        )
    }
}

/**
 * Strict sanitizer for incoming Activity intents and deep-link extras.
 * Prevents untrusted third-party apps from triggering Admin routes or injecting malformed IDs.
 */
object IntentSecuritySanitizer {
    private val ALLOWED_PUBLIC_SCREENS = setOf(
        "HOME",
        "MATCHES",
        "MY_MATCHES",
        "WALLET",
        "LEADERBOARD",
        "REFER",
        "PROFILE",
        "SUPPORT_CHAT",
        "RULES"
    )
    private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,128}$")

    fun sanitizeTargetScreen(raw: String?): String {
        val clean = raw?.trim()?.uppercase(Locale.US)?.replace("-", "_") ?: return ""
        if (clean == "ADMIN" || clean.contains("ADMIN")) return ""
        return if (clean in ALLOWED_PUBLIC_SCREENS) clean else ""
    }

    fun sanitizeTargetId(raw: String?): String {
        val clean = raw?.trim().orEmpty()
        return if (clean.isNotEmpty() && SAFE_ID_REGEX.matches(clean)) clean else ""
    }

    fun sanitizeNotificationType(raw: String?): String {
        val clean = raw?.trim()?.uppercase(Locale.US).orEmpty()
        val allowed = setOf("MATCH", "WALLET", "DEPOSIT", "WITHDRAWAL", "BROADCAST", "ANNOUNCEMENT", "SYSTEM", "SUPPORT")
        return if (clean in allowed) clean else ""
    }
}
