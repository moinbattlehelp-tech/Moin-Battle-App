package com.example.util

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest
import java.util.UUID

/**
 * Manages Firebase Cloud Messaging (FCM) device registration tokens for MOIN BATTLE.
 *
 * - Persists pending/current tokens in SharedPreferences when no user is logged in or offline.
 * - Syncs tokens to both `users/{uid}/fcmTokens/{tokenId}` (multi-device subcollection) and
 *   `users/{uid}.fcmTokens` (array) without overwriting other devices' tokens.
 * - Replaces old token when a token refresh occurs on the same device.
 * - Deactivates/removes only the current device token on logout.
 */
object FcmTokenManager {
    const val TAG_FCM = "MOIN_FCM"
    const val TAG_TOKEN = "MOIN_FCM_TOKEN"

    private const val PREFS_NAME = "moin_battle_fcm_prefs"
    private const val KEY_CURRENT_TOKEN = "current_fcm_token"
    private const val KEY_PENDING_TOKEN = "pending_fcm_token"
    private const val KEY_REPLACED_TOKEN = "replaced_fcm_token"
    private const val KEY_LAST_SYNCED_TOKEN = "last_synced_fcm_token"
    private const val KEY_LAST_SYNCED_UID = "last_synced_uid"
    private const val KEY_ACTIVE_UID = "active_fcm_uid"
    private const val KEY_DEVICE_ID = "fcm_device_install_id"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun computeTokenId(token: String): String {
        val clean = token.trim()
        if (clean.isEmpty()) return ""
        return try {
            val digest = MessageDigest.getInstance("SHA-256").digest(clean.toByteArray(Charsets.UTF_8))
            digest.joinToString("") { "%02x".format(it) }.take(40)
        } catch (_: Throwable) {
            clean.filter { it.isLetterOrDigit() }.take(40).ifEmpty { "default_token" }
        }
    }

    fun getOrCreateDeviceId(context: Context): String {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_DEVICE_ID, null)
            if (!existing.isNullOrBlank()) {
                existing
            } else {
                val generated = "and_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
                generated
            }
        } catch (_: Throwable) {
            "android_device"
        }
    }

    @Synchronized
    fun getCachedToken(context: Context): String? {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getString(KEY_CURRENT_TOKEN, null)?.trim()?.takeIf { it.isNotEmpty() }
                ?: prefs.getString(KEY_PENDING_TOKEN, null)?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    @Synchronized
    fun getActiveUserId(context: Context): String? {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getString(KEY_ACTIVE_UID, null)?.trim()?.takeIf { it.isNotEmpty() }
                ?: prefs.getString(KEY_LAST_SYNCED_UID, null)?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    @Synchronized
    fun setActiveUserId(context: Context, userId: String?) {
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val clean = userId?.trim().orEmpty()
            if (clean.isNotEmpty()) {
                prefs.edit().putString(KEY_ACTIVE_UID, clean).apply()
            } else {
                prefs.edit().remove(KEY_ACTIVE_UID).apply()
            }
        } catch (_: Throwable) {}
    }

    @Synchronized
    fun hasPendingSync(context: Context, userId: String): Boolean {
        if (userId.isBlank()) return false
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val pending = prefs.getString(KEY_PENDING_TOKEN, null)?.trim()
            val lastUid = prefs.getString(KEY_LAST_SYNCED_UID, null)?.trim()
            val current = prefs.getString(KEY_CURRENT_TOKEN, null)?.trim()
            !pending.isNullOrEmpty() || (current != null && lastUid != userId)
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized
    fun saveTokenLocally(context: Context, newToken: String) {
        val clean = newToken.trim()
        if (clean.isEmpty()) return
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val previous = prefs.getString(KEY_CURRENT_TOKEN, null)?.trim()
            val editor = prefs.edit()
                .putString(KEY_CURRENT_TOKEN, clean)
                .putString(KEY_PENDING_TOKEN, clean)
            if (!previous.isNullOrEmpty() && previous != clean) {
                editor.putString(KEY_REPLACED_TOKEN, previous)
            }
            editor.apply()
        } catch (t: Throwable) {
            Log.e(TAG_TOKEN, "Failed to save FCM token locally: ${t.message}", t)
        }
    }

    /**
     * Invoked from [MoinBattleFirebaseMessagingService.onNewToken].
     * Saves the token locally and immediately syncs to Firestore if a user is logged in.
     */
    fun onNewTokenReceived(context: Context, token: String) {
        val clean = token.trim()
        if (clean.isEmpty()) return
        Log.i(TAG_TOKEN, "onNewTokenReceived (length=${clean.length})")
        saveTokenLocally(context.applicationContext, clean)

        val currentUser = try {
            FirebaseAuth.getInstance().currentUser
        } catch (t: Throwable) {
            Log.w(TAG_TOKEN, "FirebaseAuth not ready during onNewToken: ${t.message}")
            null
        }

        if (currentUser != null && currentUser.uid.isNotBlank()) {
            scope.launch {
                syncTokenToFirestore(context.applicationContext, currentUser.uid, clean)
            }
        } else {
            Log.i(TAG_TOKEN, "No authenticated user yet; token saved locally for post-login sync.")
        }
    }

    /**
     * Asynchronously retrieves the current FCM registration token and syncs it to Firestore
     * for [userId]. Safe to call on app startup, login, registration, and network reconnect.
     */
    fun syncCurrentDeviceTokenAsync(context: Context, userId: String) {
        val cleanUid = userId.trim()
        if (cleanUid.isEmpty()) return
        val appContext = context.applicationContext
        scope.launch {
            syncCurrentDeviceToken(appContext, cleanUid)
        }
    }

    suspend fun syncCurrentDeviceToken(context: Context, userId: String): Boolean {
        val cleanUid = userId.trim()
        if (cleanUid.isEmpty()) return false
        val appContext = context.applicationContext
        setActiveUserId(appContext, cleanUid)

        // 1. If we already have a cached/pending token, sync it first
        val cachedToken = getCachedToken(appContext)
        var syncedCached = false
        if (!cachedToken.isNullOrBlank()) {
            syncedCached = syncTokenToFirestore(appContext, cleanUid, cachedToken)
        }

        // 2. Fetch authoritative current token from FirebaseMessaging
        val liveToken = try {
            withTimeoutOrNull(8_000L) {
                FirebaseMessaging.getInstance().token.await()?.trim()
            }
        } catch (t: Throwable) {
            Log.w(TAG_TOKEN, "FirebaseMessaging.getInstance().token retrieval protected: ${t.message}")
            null
        }

        if (!liveToken.isNullOrBlank()) {
            saveTokenLocally(appContext, liveToken)
            if (liveToken != cachedToken || !syncedCached) {
                return syncTokenToFirestore(appContext, cleanUid, liveToken)
            }
        }
        return syncedCached
    }

    suspend fun syncTokenToFirestore(
        context: Context,
        userId: String,
        token: String
    ): Boolean {
        val cleanUid = userId.trim()
        val cleanToken = token.trim()
        if (cleanUid.isEmpty() || cleanToken.isEmpty()) return false

        val tokenId = computeTokenId(cleanToken)
        if (tokenId.isEmpty()) return false

        return try {
            val db = FirebaseFirestore.getInstance()
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val replacedToken = prefs.getString(KEY_REPLACED_TOKEN, null)?.trim()
            val lastSyncedToken = prefs.getString(KEY_LAST_SYNCED_TOKEN, null)?.trim()
            val lastSyncedUid = prefs.getString(KEY_LAST_SYNCED_UID, null)?.trim()
            val deviceId = getOrCreateDeviceId(context)

            val userRef = db.collection("users").document(cleanUid)
            val tokenRef = userRef.collection("fcmTokens").document(tokenId)

            val tokenData = mapOf(
                "token" to cleanToken,
                "platform" to "android",
                "updatedAt" to FieldValue.serverTimestamp(),
                "active" to true,
                "deviceId" to deviceId
            )

            // 1. Upsert in multi-device subcollection: users/{uid}/fcmTokens/{tokenId}
            withTimeoutOrNull(8_000L) {
                tokenRef.set(tokenData, SetOptions.merge()).await()
            } ?: return false

            // 2. Also maintain fcmTokens array and singular fcmToken on users/{uid} without overwriting other devices
            try {
                withTimeoutOrNull(5_000L) {
                    userRef.update(
                        mapOf(
                            "fcmToken" to cleanToken,
                            "fcmTokens" to FieldValue.arrayUnion(cleanToken),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            } catch (e: Throwable) {
                Log.d(TAG_TOKEN, "users/$cleanUid fcmToken sync skipped (profile may still be initializing): ${e.message}")
            }

            // 3. If token refreshed on this device for the same user, deactivate/remove the old token
            val oldTokensToClean = listOfNotNull(replacedToken, lastSyncedToken.takeIf { lastSyncedUid == cleanUid })
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != cleanToken }
                .distinct()

            for (oldTok in oldTokensToClean) {
                val oldId = computeTokenId(oldTok)
                if (oldId.isNotEmpty() && oldId != tokenId) {
                    try {
                        withTimeoutOrNull(4_000L) {
                            userRef.collection("fcmTokens").document(oldId).set(
                                mapOf(
                                    "token" to oldTok,
                                    "platform" to "android",
                                    "active" to false,
                                    "updatedAt" to FieldValue.serverTimestamp()
                                ),
                                SetOptions.merge()
                            ).await()
                        }
                    } catch (_: Throwable) {}
                    try {
                        withTimeoutOrNull(4_000L) {
                            userRef.update("fcmTokens", FieldValue.arrayRemove(oldTok)).await()
                        }
                    } catch (_: Throwable) {}
                }
            }

            prefs.edit()
                .putString(KEY_CURRENT_TOKEN, cleanToken)
                .putString(KEY_LAST_SYNCED_TOKEN, cleanToken)
                .putString(KEY_LAST_SYNCED_UID, cleanUid)
                .putString(KEY_ACTIVE_UID, cleanUid)
                .remove(KEY_PENDING_TOKEN)
                .remove(KEY_REPLACED_TOKEN)
                .apply()

            Log.i(TAG_TOKEN, "FCM token synced to Firestore for uid=$cleanUid (tokenId=$tokenId)")
            true
        } catch (t: Throwable) {
            Log.e(TAG_TOKEN, "Failed to sync FCM token to Firestore for uid=$cleanUid: ${t.message}", t)
            false
        }
    }

    /**
     * Deactivates/removes ONLY the current device's FCM token from `users/{userId}` on logout,
     * preserving tokens belonging to any other devices of that user.
     * Must be invoked while the user is still authenticated before `FirebaseAuth.signOut()`.
     */
    suspend fun deactivateCurrentDeviceTokenForLogout(context: Context, userId: String) {
        val cleanUid = userId.trim()
        if (cleanUid.isEmpty()) return
        val appContext = context.applicationContext

        try {
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val token = getCachedToken(appContext) ?: try {
                withTimeoutOrNull(2_500L) {
                    FirebaseMessaging.getInstance().token.await()?.trim()
                }
            } catch (_: Throwable) {
                null
            }

            if (!token.isNullOrBlank()) {
                val tokenId = computeTokenId(token)
                val db = FirebaseFirestore.getInstance()
                val userRef = db.collection("users").document(cleanUid)

                if (tokenId.isNotEmpty()) {
                    try {
                        withTimeoutOrNull(3_000L) {
                            userRef.collection("fcmTokens").document(tokenId).set(
                                mapOf(
                                    "token" to token,
                                    "platform" to "android",
                                    "active" to false,
                                    "updatedAt" to FieldValue.serverTimestamp()
                                ),
                                SetOptions.merge()
                            ).await()
                        }
                    } catch (e: Throwable) {
                        Log.w(TAG_TOKEN, "Logout subcollection token deactivation protected: ${e.message}")
                    }
                }

                try {
                    withTimeoutOrNull(3_000L) {
                        userRef.update(
                            mapOf(
                                "fcmToken" to "",
                                "fcmTokens" to FieldValue.arrayRemove(token),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    }
                } catch (e: Throwable) {
                    Log.w(TAG_TOKEN, "Logout arrayRemove token protected: ${e.message}")
                }

                // Keep token as pending so next login immediately registers it for the new UID
                prefs.edit()
                    .putString(KEY_CURRENT_TOKEN, token)
                    .putString(KEY_PENDING_TOKEN, token)
                    .remove(KEY_LAST_SYNCED_UID)
                    .remove(KEY_ACTIVE_UID)
                    .apply()
                Log.i(TAG_TOKEN, "Deactivated current device FCM token on logout for uid=$cleanUid")
            } else {
                prefs.edit()
                    .remove(KEY_LAST_SYNCED_UID)
                    .remove(KEY_ACTIVE_UID)
                    .apply()
            }
        } catch (t: Throwable) {
            Log.e(TAG_TOKEN, "deactivateCurrentDeviceTokenForLogout protected: ${t.message}", t)
        }
    }
}
