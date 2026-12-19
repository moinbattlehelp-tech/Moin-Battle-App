package com.example

import android.app.Application
import com.example.error.AppLogger
import com.example.error.CrashReporter
import com.example.error.ErrorAudience
import com.example.error.GlobalCrashHandler
import com.google.firebase.FirebaseApp

class MoinBattleApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        // Install global crash handler and crash reporter first so startup crashes are protected
        GlobalCrashHandler.install(this)
        AppLogger.i("MOIN_STARTUP", "MoinBattleApplication.onCreate() started")

        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                val app = FirebaseApp.initializeApp(this)
                AppLogger.i("FIREBASE_INIT", "FirebaseApp initialized: ${app?.name}")
            } else {
                val app = FirebaseApp.getInstance()
                AppLogger.i("FIREBASE_INIT", "FirebaseApp ready: ${app.name}")
            }
        } catch (t: Throwable) {
            CrashReporter.recordNonFatal(
                throwable = t,
                screen = "APP_STARTUP",
                action = "FIREBASE_INIT",
                audience = ErrorAudience.USER,
                context = this
            )
        }

        try {
            val appCheck = com.google.firebase.appcheck.FirebaseAppCheck.getInstance()
            val factory = if (BuildConfig.DEBUG) {
                com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory.getInstance()
            } else {
                com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory.getInstance()
            }
            appCheck.installAppCheckProviderFactory(factory)
        } catch (t: Throwable) {
            AppLogger.w("FIREBASE_APPCHECK", "App Check provider init skipped: ${t.message}")
        }

        try {
            com.example.util.NotificationHelper.createNotificationChannel(this)
        } catch (t: Throwable) {
            CrashReporter.recordNonFatal(
                throwable = t,
                screen = "APP_STARTUP",
                action = "NOTIFICATION_CHANNEL_INIT",
                audience = ErrorAudience.USER,
                context = this
            )
        }

        AppLogger.i("MOIN_STARTUP", "MoinBattleApplication.onCreate() finished")
    }
}
