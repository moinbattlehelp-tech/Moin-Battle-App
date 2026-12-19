package com.example.data.repository

import android.content.Context
import android.util.Log
import com.example.R
import com.example.data.model.*
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.util.UUID

/**
 * Dedicated DPDP Privacy & Data Control repository operating strictly on the EXISTING
 * Moin Battle Firebase project and Firestore database.
 *
 * Collections used:
 * - consents/{userId} (plus auditable consents/{userId}/history/{eventId})
 * - dataRequests/{requestId}
 * - notificationPreferences/{userId}
 */
class PrivacyRepository(
    private val context: Context,
    private val dbOverride: FirebaseFirestore? = null,
    private val authOverride: FirebaseAuth? = null
) {
    private val databaseId: String by lazy {
        val configuredId = try {
            context.getString(R.string.firestore_database_id).trim()
        } catch (_: Throwable) {
            "(default)"
        }
        if (configuredId.isBlank()) "(default)" else configuredId
    }

    private val db: FirebaseFirestore by lazy {
        dbOverride?.let { return@lazy it }
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
        } catch (_: Throwable) {}
        val app = FirebaseApp.getInstance()
        if (databaseId == "(default)") {
            FirebaseFirestore.getInstance(app)
        } else {
            FirebaseFirestore.getInstance(app, databaseId)
        }
    }

    private val auth: FirebaseAuth by lazy {
        authOverride?.let { return@lazy it }
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
        } catch (_: Throwable) {}
        Firebase.auth
    }

    private fun requireUid(): String {
        val uid = auth.currentUser?.uid?.trim()
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("Please sign in to manage your privacy and data settings.")
        }
        return uid
    }

    private fun safeTimestamp(doc: DocumentSnapshot, field: String): Timestamp? {
        return try {
            doc.getTimestamp(field)
        } catch (_: Exception) {
            null
        }
    }

    // -------------------------------------------------------------
    // 1. CONSENT MANAGEMENT (consents/{userId} + consents/{userId}/history/{eventId})
    // -------------------------------------------------------------
    fun observeConsent(userId: String): Flow<ConsentRecord?> = callbackFlow {
        val cleanUid = userId.trim()
        if (cleanUid.isBlank()) {
            trySend(null)
            close()
            return@callbackFlow
        }
        val listener = db.collection("consents").document(cleanUid)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    Log.w("PrivacyRepo", "observeConsent error: ${error.message}")
                    trySend(null)
                    return@addSnapshotListener
                }
                if (snap != null && snap.exists()) {
                    trySend(
                        ConsentRecord(
                            id = snap.id,
                            userId = snap.getString("userId") ?: snap.id,
                            privacyPolicyAccepted = snap.getBoolean("privacyPolicyAccepted") ?: false,
                            termsAccepted = snap.getBoolean("termsAccepted") ?: false,
                            marketingConsent = snap.getBoolean("marketingConsent") ?: false,
                            notificationConsent = snap.getBoolean("notificationConsent") ?: true,
                            consentVersion = snap.getString("consentVersion") ?: PrivacyConstants.CURRENT_CONSENT_VERSION,
                            acceptedAt = safeTimestamp(snap, "acceptedAt"),
                            updatedAt = safeTimestamp(snap, "updatedAt"),
                            withdrawnAt = safeTimestamp(snap, "withdrawnAt")
                        )
                    )
                } else {
                    trySend(null)
                }
            }
        awaitClose { listener.remove() }
    }

    /**
     * Records initial registration consent (explicitly never pre-selecting marketing consent)
     * and creates an immutable audit trail entry under consents/{userId}/history.
     */
    suspend fun recordRegistrationConsent(
        privacyPolicyAccepted: Boolean,
        termsAccepted: Boolean,
        marketingConsent: Boolean,
        notificationConsent: Boolean = true
    ): Result<Unit> {
        return try {
            val uid = requireUid()
            withTimeout(PrivacyConstants.REQUEST_TIMEOUT_MILLIS) {
                val consentRef = db.collection("consents").document(uid)
                val historyRef = consentRef.collection("history").document("reg_${UUID.randomUUID().toString().take(12)}")
                val notifPrefRef = db.collection("notificationPreferences").document(uid)

                val batch = db.batch()
                val consentPayload = LinkedHashMap<String, Any?>().apply {
                    put("userId", uid)
                    put("privacyPolicyAccepted", privacyPolicyAccepted)
                    put("termsAccepted", termsAccepted)
                    put("marketingConsent", marketingConsent)
                    put("notificationConsent", notificationConsent)
                    put("consentVersion", PrivacyConstants.CURRENT_CONSENT_VERSION)
                    put("acceptedAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                    put("withdrawnAt", null)
                }
                batch.set(consentRef, consentPayload, SetOptions.merge())

                batch.set(
                    historyRef,
                    mapOf(
                        "userId" to uid,
                        "action" to "INITIAL_CONSENT",
                        "privacyPolicyAccepted" to privacyPolicyAccepted,
                        "termsAccepted" to termsAccepted,
                        "marketingConsent" to marketingConsent,
                        "notificationConsent" to notificationConsent,
                        "consentVersion" to PrivacyConstants.CURRENT_CONSENT_VERSION,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )

                batch.set(
                    notifPrefRef,
                    mapOf(
                        "userId" to uid,
                        "tournamentNotifications" to notificationConsent,
                        "matchNotifications" to notificationConsent,
                        "paymentNotifications" to true,
                        "securityNotifications" to true,
                        "promotionalNotifications" to marketingConsent,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                )
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("PrivacyRepo", "recordRegistrationConsent failed: ${e.message}")
            Result.failure(IllegalStateException(PrivacyErrorSanitizer.toUserMessage(e, "Could not save consent record."), e))
        }
    }

    /**
     * Updates optional consent preferences (marketing & notification consent) atomically with an
     * auditable consent history record. Withdrawing optional marketing consent NEVER deletes the account.
     */
    suspend fun updateOptionalConsents(
        marketingConsent: Boolean,
        notificationConsent: Boolean,
        existing: ConsentRecord?
    ): Result<Unit> {
        return try {
            val uid = requireUid()
            withTimeout(PrivacyConstants.REQUEST_TIMEOUT_MILLIS) {
                val consentRef = db.collection("consents").document(uid)
                val historyRef = consentRef.collection("history").document("upd_${UUID.randomUUID().toString().take(12)}")
                val notifPrefRef = db.collection("notificationPreferences").document(uid)

                val isWithdrawingMarketing = (existing?.marketingConsent == true) && !marketingConsent
                val batch = db.batch()
                val consentPatch = LinkedHashMap<String, Any?>().apply {
                    put("userId", uid)
                    put("privacyPolicyAccepted", existing?.privacyPolicyAccepted ?: true)
                    put("termsAccepted", existing?.termsAccepted ?: true)
                    put("marketingConsent", marketingConsent)
                    put("notificationConsent", notificationConsent)
                    put("consentVersion", PrivacyConstants.CURRENT_CONSENT_VERSION)
                    if (existing?.acceptedAt == null) {
                        put("acceptedAt", FieldValue.serverTimestamp())
                    }
                    put("updatedAt", FieldValue.serverTimestamp())
                    if (isWithdrawingMarketing) {
                        put("withdrawnAt", FieldValue.serverTimestamp())
                    } else if (marketingConsent) {
                        put("withdrawnAt", null)
                    }
                }
                batch.set(consentRef, consentPatch, SetOptions.merge())

                batch.set(
                    historyRef,
                    mapOf(
                        "userId" to uid,
                        "action" to if (isWithdrawingMarketing) "MARKETING_CONSENT_WITHDRAWN" else "CONSENT_UPDATED",
                        "privacyPolicyAccepted" to (existing?.privacyPolicyAccepted ?: true),
                        "termsAccepted" to (existing?.termsAccepted ?: true),
                        "marketingConsent" to marketingConsent,
                        "notificationConsent" to notificationConsent,
                        "consentVersion" to PrivacyConstants.CURRENT_CONSENT_VERSION,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )

                batch.set(
                    notifPrefRef,
                    mapOf(
                        "userId" to uid,
                        "promotionalNotifications" to marketingConsent,
                        "securityNotifications" to true,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                )
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("PrivacyRepo", "updateOptionalConsents failed: ${e.message}")
            Result.failure(IllegalStateException(PrivacyErrorSanitizer.toUserMessage(e, "Failed to update consent preferences. Please retry."), e))
        }
    }

    // -------------------------------------------------------------
    // 2. NOTIFICATION PREFERENCES (notificationPreferences/{userId})
    // -------------------------------------------------------------
    fun observeNotificationPreferences(userId: String): Flow<UserNotificationPreferences> = callbackFlow {
        val cleanUid = userId.trim()
        if (cleanUid.isBlank()) {
            trySend(UserNotificationPreferences())
            close()
            return@callbackFlow
        }
        val listener = db.collection("notificationPreferences").document(cleanUid)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    Log.w("PrivacyRepo", "observeNotificationPreferences error: ${error.message}")
                    trySend(UserNotificationPreferences(userId = cleanUid))
                    return@addSnapshotListener
                }
                if (snap != null && snap.exists()) {
                    trySend(
                        UserNotificationPreferences(
                            id = snap.id,
                            userId = snap.getString("userId") ?: snap.id,
                            tournamentNotifications = snap.getBoolean("tournamentNotifications") ?: true,
                            matchNotifications = snap.getBoolean("matchNotifications") ?: true,
                            paymentNotifications = snap.getBoolean("paymentNotifications") ?: true,
                            // Security & account-critical notifications always remain active
                            securityNotifications = true,
                            promotionalNotifications = snap.getBoolean("promotionalNotifications") ?: false,
                            updatedAt = safeTimestamp(snap, "updatedAt")
                        )
                    )
                } else {
                    trySend(UserNotificationPreferences(userId = cleanUid))
                }
            }
        awaitClose { listener.remove() }
    }

    suspend fun saveNotificationPreferences(
        prefs: UserNotificationPreferences,
        existingConsent: ConsentRecord?
    ): Result<Unit> {
        return try {
            val uid = requireUid()
            withTimeout(PrivacyConstants.REQUEST_TIMEOUT_MILLIS) {
                val notifRef = db.collection("notificationPreferences").document(uid)
                val consentRef = db.collection("consents").document(uid)
                val historyRef = consentRef.collection("history").document("notif_${UUID.randomUUID().toString().take(12)}")
                val anyOperationalNotif = prefs.tournamentNotifications || prefs.matchNotifications || prefs.paymentNotifications || true
                val withdrawingPromo = (existingConsent?.marketingConsent == true) && !prefs.promotionalNotifications

                val batch = db.batch()
                batch.set(
                    notifRef,
                    mapOf(
                        "userId" to uid,
                        "tournamentNotifications" to prefs.tournamentNotifications,
                        "matchNotifications" to prefs.matchNotifications,
                        "paymentNotifications" to prefs.paymentNotifications,
                        "securityNotifications" to true,
                        "promotionalNotifications" to prefs.promotionalNotifications,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                )

                val consentPatch = LinkedHashMap<String, Any?>().apply {
                    put("userId", uid)
                    put("privacyPolicyAccepted", existingConsent?.privacyPolicyAccepted ?: true)
                    put("termsAccepted", existingConsent?.termsAccepted ?: true)
                    put("marketingConsent", prefs.promotionalNotifications)
                    put("notificationConsent", anyOperationalNotif)
                    put("consentVersion", PrivacyConstants.CURRENT_CONSENT_VERSION)
                    if (existingConsent?.acceptedAt == null) {
                        put("acceptedAt", FieldValue.serverTimestamp())
                    }
                    put("updatedAt", FieldValue.serverTimestamp())
                    if (withdrawingPromo) {
                        put("withdrawnAt", FieldValue.serverTimestamp())
                    } else if (prefs.promotionalNotifications) {
                        put("withdrawnAt", null)
                    }
                }
                batch.set(consentRef, consentPatch, SetOptions.merge())

                batch.set(
                    historyRef,
                    mapOf(
                        "userId" to uid,
                        "action" to if (withdrawingPromo) "PROMOTIONAL_OPT_OUT" else "NOTIFICATION_PREFS_UPDATED",
                        "marketingConsent" to prefs.promotionalNotifications,
                        "notificationConsent" to anyOperationalNotif,
                        "consentVersion" to PrivacyConstants.CURRENT_CONSENT_VERSION,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("PrivacyRepo", "saveNotificationPreferences failed: ${e.message}")
            Result.failure(IllegalStateException(PrivacyErrorSanitizer.toUserMessage(e, "Failed to update notification preferences. Please retry."), e))
        }
    }

    // -------------------------------------------------------------
    // 3. DATA REQUESTS (ACCESS, CORRECTION, DELETION) -> dataRequests/{requestId}
    // -------------------------------------------------------------
    fun observeUserDataRequests(userId: String): Flow<List<DataRequestRecord>> = callbackFlow {
        val cleanUid = userId.trim()
        if (cleanUid.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        val listener = db.collection("dataRequests")
            .whereEqualTo("userId", cleanUid)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    Log.w("PrivacyRepo", "observeUserDataRequests error: ${error.message}")
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    try {
                        DataRequestRecord(
                            id = doc.id,
                            requestId = doc.getString("requestId") ?: doc.id,
                            userId = doc.getString("userId") ?: "",
                            type = doc.getString("type") ?: DataRequestType.ACCESS.wireValue,
                            status = doc.getString("status") ?: DataRequestStatus.PENDING.wireValue,
                            requestedField = doc.getString("requestedField") ?: "",
                            currentValue = doc.getString("currentValue") ?: "",
                            requestedValue = doc.getString("requestedValue") ?: "",
                            reason = doc.getString("reason") ?: "",
                            adminNotes = doc.getString("adminNotes") ?: "",
                            createdAt = safeTimestamp(doc, "createdAt"),
                            completedAt = safeTimestamp(doc, "completedAt"),
                            processedBy = doc.getString("processedBy") ?: ""
                        )
                    } catch (_: Exception) {
                        null
                    }
                }?.sortedByDescending { it.createdAt?.seconds ?: 0L }.orEmpty()
                trySend(list)
            }
        awaitClose { listener.remove() }
    }

    private suspend fun hasActiveRequestOfType(uid: String, type: DataRequestType): Boolean {
        val snap = db.collection("dataRequests")
            .whereEqualTo("userId", uid)
            .whereEqualTo("type", type.wireValue)
            .get()
            .await()
        return snap.documents.any { doc ->
            val st = DataRequestStatus.fromWire(doc.getString("status"))
            st.isActive
        }
    }

    suspend fun submitDataAccessRequest(): Result<DataRequestRecord> {
        return try {
            val uid = requireUid()
            val created = withTimeout(PrivacyConstants.REQUEST_TIMEOUT_MILLIS) {
                if (hasActiveRequestOfType(uid, DataRequestType.ACCESS)) {
                    throw IllegalStateException("You already have an active data copy request in progress.")
                }
                val requestId = "access_${uid.take(8)}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
                val payload = mapOf(
                    "requestId" to requestId,
                    "userId" to uid,
                    "type" to DataRequestType.ACCESS.wireValue,
                    "status" to DataRequestStatus.PENDING.wireValue,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "completedAt" to null,
                    "processedBy" to ""
                )
                db.collection("dataRequests").document(requestId).set(payload).await()
                DataRequestRecord(
                    id = requestId,
                    requestId = requestId,
                    userId = uid,
                    type = DataRequestType.ACCESS.wireValue,
                    status = DataRequestStatus.PENDING.wireValue
                )
            }
            Result.success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("PrivacyRepo", "submitDataAccessRequest failed: ${e.message}")
            Result.failure(IllegalStateException(PrivacyErrorSanitizer.toUserMessage(e, "Could not submit data request. Please retry."), e))
        }
    }

    suspend fun submitDataCorrectionRequest(
        field: CorrectableProfileField,
        currentValue: String,
        requestedValue: String,
        reason: String
    ): Result<DataRequestRecord> {
        val cleanRequested = requestedValue.trim()
        val cleanCurrent = currentValue.trim()
        val cleanReason = reason.trim()
        if (!CorrectableProfileField.isPermittedField(field.fieldKey)) {
            return Result.failure(IllegalArgumentException("This field is protected and cannot be modified by users."))
        }
        if (cleanRequested.isBlank()) {
            return Result.failure(IllegalArgumentException("Requested value cannot be empty."))
        }
        if (cleanRequested == cleanCurrent) {
            return Result.failure(IllegalArgumentException("Requested value must be different from your current value."))
        }
        if (cleanRequested.length > 120) {
            return Result.failure(IllegalArgumentException("Requested value is too long."))
        }
        if (cleanReason.length > 500) {
            return Result.failure(IllegalArgumentException("Correction reason must be under 500 characters."))
        }

        return try {
            val uid = requireUid()
            val created = withTimeout(PrivacyConstants.REQUEST_TIMEOUT_MILLIS) {
                val existingSnap = db.collection("dataRequests")
                    .whereEqualTo("userId", uid)
                    .whereEqualTo("type", DataRequestType.CORRECTION.wireValue)
                    .get()
                    .await()
                val hasActiveSameField = existingSnap.documents.any { doc ->
                    DataRequestStatus.fromWire(doc.getString("status")).isActive &&
                        doc.getString("requestedField").equals(field.fieldKey, ignoreCase = true)
                }
                if (hasActiveSameField) {
                    throw IllegalStateException("You already have an active correction request for ${field.displayLabel}.")
                }

                val requestId = "corr_${uid.take(8)}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
                val payload = mapOf(
                    "requestId" to requestId,
                    "userId" to uid,
                    "type" to DataRequestType.CORRECTION.wireValue,
                    "status" to DataRequestStatus.PENDING.wireValue,
                    "requestedField" to field.fieldKey,
                    "currentValue" to cleanCurrent.take(120),
                    "requestedValue" to cleanRequested,
                    "reason" to cleanReason,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "completedAt" to null,
                    "processedBy" to ""
                )
                db.collection("dataRequests").document(requestId).set(payload).await()
                DataRequestRecord(
                    id = requestId,
                    requestId = requestId,
                    userId = uid,
                    type = DataRequestType.CORRECTION.wireValue,
                    status = DataRequestStatus.PENDING.wireValue,
                    requestedField = field.fieldKey,
                    currentValue = cleanCurrent,
                    requestedValue = cleanRequested,
                    reason = cleanReason
                )
            }
            Result.success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("PrivacyRepo", "submitDataCorrectionRequest failed: ${e.message}")
            Result.failure(IllegalStateException(PrivacyErrorSanitizer.toUserMessage(e, "Could not submit correction request. Please retry."), e))
        }
    }

    /**
     * Submits a verified server/admin-processed account deletion request.
     * Caller MUST re-authenticate the user immediately before calling this method.
     * The client NEVER deletes protected financial/audit records directly.
     */
    suspend fun submitAccountDeletionRequest(reason: String): Result<DataRequestRecord> {
        val cleanReason = reason.trim().take(500)
        return try {
            val uid = requireUid()
            val created = withTimeout(PrivacyConstants.REQUEST_TIMEOUT_MILLIS) {
                if (hasActiveRequestOfType(uid, DataRequestType.DELETION)) {
                    throw IllegalStateException("You already have an active account deletion request pending.")
                }
                val requestId = "del_${uid.take(8)}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
                val payload = mapOf(
                    "requestId" to requestId,
                    "userId" to uid,
                    "type" to DataRequestType.DELETION.wireValue,
                    "status" to DataRequestStatus.PENDING.wireValue,
                    "reason" to cleanReason,
                    "reauthenticatedAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "completedAt" to null,
                    "processedBy" to ""
                )
                db.collection("dataRequests").document(requestId).set(payload).await()
                DataRequestRecord(
                    id = requestId,
                    requestId = requestId,
                    userId = uid,
                    type = DataRequestType.DELETION.wireValue,
                    status = DataRequestStatus.PENDING.wireValue,
                    reason = cleanReason
                )
            }
            Result.success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("PrivacyRepo", "submitAccountDeletionRequest failed: ${e.message}")
            Result.failure(IllegalStateException(PrivacyErrorSanitizer.toUserMessage(e, "Could not submit account deletion request. Please retry."), e))
        }
    }

    /**
     * Checks whether the signed-in account has been marked deleted by the server/admin workflow.
     */
    suspend fun isAccountMarkedDeleted(uid: String): Boolean {
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) return false
        return try {
            val snap = withTimeout(8_000L) {
                db.collection("users").document(cleanUid).get().await()
            }
            if (!snap.exists()) return false
            val status = snap.getString("accountStatus")?.trim()?.lowercase() ?: ""
            val isDeletedFlag = snap.getBoolean("isDeleted") ?: false
            val deletedAt = safeTimestamp(snap, "deletedAt")
            status == "deleted" || isDeletedFlag || deletedAt != null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
}
