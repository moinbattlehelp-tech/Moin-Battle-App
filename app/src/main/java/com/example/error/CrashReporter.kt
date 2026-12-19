package com.example.error

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.BuildConfig
import com.example.security.SecureLocalStorage
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Locale

data class SanitizedCrashReport(
    val refId: String,
    val timestampMillis: Long,
    val isFatal: Boolean,
    val screen: String,
    val action: String,
    val audience: String,
    val exceptionType: String,
    val sanitizedMessage: String,
    val sanitizedFrames: List<String>,
    val appVersion: String,
    val androidSdk: Int
)

/**
 * Production-safe logger:
 * - Completely disables verbose/debug/info logs in release builds (!BuildConfig.DEBUG).
 * - Redacts secrets, tokens, passwords, OTPs, and payment info from ALL warning/error logs.
 */
object AppLogger {
    fun v(tag: String, message: String) {
        if (BuildConfig.DEBUG) {
            Log.v(tag, SensitiveDataRedactor.redact(message))
        }
    }

    fun d(tag: String, message: String) {
        if (BuildConfig.DEBUG) {
            Log.d(tag, SensitiveDataRedactor.redact(message))
        }
    }

    fun i(tag: String, message: String) {
        if (BuildConfig.DEBUG) {
            Log.i(tag, SensitiveDataRedactor.redact(message))
        }
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        val safeMsg = SensitiveDataRedactor.redact(message)
        if (BuildConfig.DEBUG && throwable != null) {
            Log.w(tag, "$safeMsg (${throwable.javaClass.simpleName})")
        } else {
            Log.w(tag, safeMsg)
        }
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        val safeMsg = SensitiveDataRedactor.redact(message)
        val errName = throwable?.javaClass?.simpleName
        val line = if (errName != null) "$safeMsg [$errName]" else safeMsg
        Log.e(tag, line)
    }
}

/**
 * Secure Crash Reporting system for MOIN BATTLE.
 *
 * - Records fatal crashes and non-fatal technical errors with unique reference IDs (`MB-XXXXXX`)
 *   into AES-256-GCM encrypted local storage (Android Keystore) for Admin/Developer diagnostics.
 * - NEVER records passwords, OTPs, tokens, API keys, UPI IDs, UTRs, bank details, or payment data.
 * - Keeps end-user screens completely free of technical details.
 */
object CrashReporter {
    private const val TAG = "MOIN_CRASH_REPORT"
    private const val STORAGE_KEY_REPORTS = "sanitized_crash_reports_v1"
    private const val MAX_STORED_REPORTS = 30
    private const val MAX_STACK_FRAMES = 8

    private val random = SecureRandom()
    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext ?: context
    }

    fun generateRefId(): String {
        val bytes = ByteArray(3)
        random.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02X".format(Locale.US, it) }
        return "MB-$hex"
    }

    fun buildSanitizedReport(
        throwable: Throwable?,
        isFatal: Boolean,
        screen: String = "UNKNOWN",
        action: String = "RUNTIME",
        audience: ErrorAudience = ErrorAudience.USER,
        metadata: Map<String, String> = emptyMap(),
        refId: String = generateRefId()
    ): SanitizedCrashReport {
        val cleanType = throwable?.javaClass?.simpleName?.take(80) ?: "TechnicalError"
        val rawMsg = throwable?.message.orEmpty()
        val safeMsg = SensitiveDataRedactor.redact(rawMsg).take(220)
        val cleanMeta = SensitiveDataRedactor.sanitizeMetadata(metadata)
        val frames = buildList {
            if (throwable != null) {
                throwable.stackTrace.take(MAX_STACK_FRAMES).forEach { frame ->
                    val cls = frame.className.substringAfterLast('.')
                    val method = frame.methodName
                    add(SensitiveDataRedactor.redact("$cls.$method"))
                }
            }
            if (cleanMeta.isNotEmpty()) {
                add("ctx=${cleanMeta.entries.joinToString(",") { "${it.key}=${it.value}" }.take(160)}")
            }
        }
        return SanitizedCrashReport(
            refId = refId,
            timestampMillis = System.currentTimeMillis(),
            isFatal = isFatal,
            screen = SensitiveDataRedactor.redact(screen).take(48),
            action = SensitiveDataRedactor.redact(action).take(64),
            audience = audience.name,
            exceptionType = cleanType,
            sanitizedMessage = safeMsg,
            sanitizedFrames = frames,
            appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            androidSdk = Build.VERSION.SDK_INT
        )
    }

    fun recordNonFatal(
        throwable: Throwable?,
        screen: String = "UNKNOWN",
        action: String = "OPERATION",
        audience: ErrorAudience = ErrorAudience.USER,
        metadata: Map<String, String> = emptyMap(),
        context: Context? = appContext
    ): String {
        val report = buildSanitizedReport(
            throwable = throwable,
            isFatal = false,
            screen = screen,
            action = action,
            audience = audience,
            metadata = metadata
        )
        persistReport(context, report)
        AppLogger.e(
            TAG,
            "NonFatal ref=${report.refId} screen=${report.screen} action=${report.action} type=${report.exceptionType}"
        )
        return report.refId
    }

    fun recordFatalCrash(
        context: Context?,
        threadName: String,
        throwable: Throwable
    ): String {
        val report = buildSanitizedReport(
            throwable = throwable,
            isFatal = true,
            screen = "UNCAUGHT",
            action = "THREAD_${threadName.take(24)}",
            audience = ErrorAudience.USER
        )
        persistReport(context ?: appContext, report)
        AppLogger.e(
            TAG,
            "FatalCrash ref=${report.refId} thread=${SensitiveDataRedactor.redact(threadName)} type=${report.exceptionType}"
        )
        return report.refId
    }

    fun getRecentReports(context: Context? = appContext): List<SanitizedCrashReport> {
        val ctx = context ?: return emptyList()
        return try {
            val raw = SecureLocalStorage(ctx).getString(STORAGE_KEY_REPORTS) ?: return emptyList()
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val framesArr = obj.optJSONArray("frames") ?: JSONArray()
                    val frames = List(framesArr.length()) { idx -> framesArr.optString(idx) }
                    add(
                        SanitizedCrashReport(
                            refId = obj.optString("refId"),
                            timestampMillis = obj.optLong("ts"),
                            isFatal = obj.optBoolean("fatal"),
                            screen = obj.optString("screen"),
                            action = obj.optString("action"),
                            audience = obj.optString("audience", "USER"),
                            exceptionType = obj.optString("type"),
                            sanitizedMessage = obj.optString("msg"),
                            sanitizedFrames = frames,
                            appVersion = obj.optString("ver"),
                            androidSdk = obj.optInt("sdk")
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun exportSanitizedDiagnosticsForAdmin(context: Context? = appContext): String {
        val reports = getRecentReports(context)
        val out = JSONArray()
        reports.forEach { out.put(it.toJson()) }
        return out.toString()
    }

    fun clearReports(context: Context? = appContext) {
        val ctx = context ?: return
        try {
            SecureLocalStorage(ctx).remove(STORAGE_KEY_REPORTS)
        } catch (_: Throwable) {
        }
    }

    private fun persistReport(context: Context?, report: SanitizedCrashReport) {
        val ctx = context ?: return
        try {
            val existing = getRecentReports(ctx).toMutableList()
            existing.add(0, report)
            val trimmed = existing.take(MAX_STORED_REPORTS)
            val arr = JSONArray()
            trimmed.forEach { arr.put(it.toJson()) }
            SecureLocalStorage(ctx).putString(STORAGE_KEY_REPORTS, arr.toString())
        } catch (_: Throwable) {
            // Never allow crash reporter storage errors to cause a secondary crash
        }
    }

    private fun SanitizedCrashReport.toJson(): JSONObject = JSONObject().apply {
        put("refId", refId)
        put("ts", timestampMillis)
        put("fatal", isFatal)
        put("screen", screen)
        put("action", action)
        put("audience", audience)
        put("type", exceptionType)
        put("msg", sanitizedMessage)
        put("frames", JSONArray(sanitizedFrames))
        put("ver", appVersion)
        put("sdk", androidSdk)
    }
}
