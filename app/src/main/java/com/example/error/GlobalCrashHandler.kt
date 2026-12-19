package com.example.error

import android.content.Context
import android.content.Intent
import android.os.Process
import com.example.CrashRecoveryActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlin.system.exitProcess

/**
 * Global uncaught exception protector and CoroutineExceptionHandler factory.
 *
 * - Captures uncaught fatal exceptions on any thread, records a scrubbed crash report
 *   via [CrashReporter], and launches [CrashRecoveryActivity] (Dark Gaming Error Screen)
 *   so users never see raw crashes or stack traces.
 * - Includes a crash-loop circuit breaker (prevents infinite relaunches if a crash
 *   recurs within 4 seconds).
 */
object GlobalCrashHandler {
    private const val PREF_CRASH_GUARD = "moin_crash_loop_guard"
    private const val KEY_LAST_CRASH_MS = "last_crash_ms"
    private const val CRASH_LOOP_WINDOW_MS = 4_000L

    @Volatile
    private var installed = false
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    fun install(context: Context) {
        val appContext = context.applicationContext ?: context
        CrashReporter.init(appContext)
        if (installed) return
        installed = true
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val refId = CrashReporter.recordFatalCrash(appContext, thread.name, throwable)

                val prefs = appContext.getSharedPreferences(PREF_CRASH_GUARD, Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                val lastCrash = prefs.getLong(KEY_LAST_CRASH_MS, 0L)
                val isCrashLoop = (now - lastCrash) in 0L until CRASH_LOOP_WINDOW_MS
                prefs.edit().putLong(KEY_LAST_CRASH_MS, now).commit()

                if (!isCrashLoop) {
                    val intent = Intent(appContext, CrashRecoveryActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TASK or
                                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                        )
                        // Pass ONLY the opaque reference code — never raw exception details
                        putExtra(CrashRecoveryActivity.EXTRA_ERROR_REF_ID, refId)
                    }
                    appContext.startActivity(intent)
                    Process.killProcess(Process.myPid())
                    exitProcess(10)
                }
            } catch (_: Throwable) {
                // Fall back to default system handler if recovery launch itself fails
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    /**
     * Creates a CoroutineExceptionHandler for ViewModels so unexpected coroutine exceptions
     * never terminate the app and instead surface the Dark Gaming Error Screen safely.
     */
    fun createCoroutineExceptionHandler(
        screenProvider: () -> String,
        isAdminProvider: () -> Boolean = { false },
        onUnexpectedError: (refId: String, throwable: Throwable) -> Unit
    ): CoroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        if (throwable is CancellationException) return@CoroutineExceptionHandler
        val audience = if (isAdminProvider()) ErrorAudience.ADMIN else ErrorAudience.USER
        val refId = CrashReporter.recordNonFatal(
            throwable = throwable,
            screen = screenProvider(),
            action = "COROUTINE_UNCAUGHT",
            audience = audience
        )
        onUnexpectedError(refId, throwable)
    }
}
