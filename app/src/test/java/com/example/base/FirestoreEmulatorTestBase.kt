package com.example.base

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
abstract class FirestoreEmulatorTestBase {

    protected lateinit var appContext: Context
    protected lateinit var firestore: FirebaseFirestore
    protected lateinit var auth: FirebaseAuth
    protected lateinit var adminFirestore: FirebaseFirestore
    protected lateinit var adminAuth: FirebaseAuth
    protected lateinit var databaseId: String

    @Before
    open fun setUpFirebase() {
        appContext = ApplicationProvider.getApplicationContext()
        val resId = appContext.resources.getIdentifier("firestore_database_id", "string", appContext.packageName)
        databaseId = if (resId != 0) appContext.getString(resId) else DEFAULT_DATABASE_ID

        val pair = getOrCreateEmulatorApp(EMULATOR_APP_NAME)
        firestore = pair.first
        auth = pair.second

        val adminPair = getOrCreateEmulatorApp(ADMIN_EMULATOR_APP_NAME)
        adminFirestore = adminPair.first
        adminAuth = adminPair.second
    }

    protected fun getOrCreateEmulatorApp(appName: String): Pair<FirebaseFirestore, FirebaseAuth> {
        val existing = FirebaseApp.getApps(appContext).firstOrNull { it.name == appName }
        val app = if (existing == null) {
            val newApp = FirebaseApp.initializeApp(
                appContext,
                FirebaseOptions.Builder()
                    .setApplicationId("com.example.app")
                    .setProjectId(PROJECT_ID)
                    .setApiKey("fake-api-key-for-emulator")
                    .build(),
                appName
            )
            val newFirestore = FirebaseFirestore.getInstance(newApp, databaseId)
            newFirestore.useEmulator(EMULATOR_HOST, FIRESTORE_PORT)
            newFirestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
                .build()

            val newAuth = FirebaseAuth.getInstance(newApp)
            newAuth.useEmulator(EMULATOR_HOST, AUTH_PORT)
            newApp
        } else {
            existing
        }
        return Pair(FirebaseFirestore.getInstance(app, databaseId), FirebaseAuth.getInstance(app))
    }

    @After
    open fun tearDownFirebase() {
        auth.signOut()
    }

    protected suspend fun signInTestUser(
        email: String,
        targetAuth: FirebaseAuth = auth
    ): String = withContext(Dispatchers.IO) {
        withTimeout(AUTH_TIMEOUT_MS) {
            val result = try {
                targetAuth.signInWithEmailAndPassword(email, DEFAULT_PASSWORD).await()
            } catch (_: FirebaseAuthInvalidUserException) {
                targetAuth.createUserWithEmailAndPassword(email, DEFAULT_PASSWORD).await()
            }
            val user = checkNotNull(result.user) { "User auth failed for $email" }
            user.getIdToken(false).await()
            // Allow IdTokenListener on MainLooper to deliver updated credentials to Firestore
            kotlinx.coroutines.delay(250)
            user.uid
        }
    }

    protected fun Throwable.unwrapFirestoreException(): FirebaseFirestoreException? {
        var current: Throwable? = this
        while (current != null) {
            if (current is FirebaseFirestoreException) return current
            current = current.cause
        }
        return null
    }

    protected companion object {
        const val EMULATOR_APP_NAME = "emulator-rules-test"
        const val ADMIN_EMULATOR_APP_NAME = "emulator-admin-rules-test"
        const val DEFAULT_DATABASE_ID = "(default)"
        const val EMULATOR_HOST = "127.0.0.1"
        const val FIRESTORE_PORT = 8085
        const val AUTH_PORT = 9099
        const val PROJECT_ID = "demo-no-project"
        const val DEFAULT_PASSWORD = "password123"
        const val AUTH_TIMEOUT_MS = 5000L
    }
}
