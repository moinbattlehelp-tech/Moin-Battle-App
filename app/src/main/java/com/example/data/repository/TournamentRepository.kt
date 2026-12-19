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
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import com.example.util.MatchJoinBlockReason
import com.example.util.MatchTimeHelper
import com.example.util.OperationType
import com.example.util.handleFirestoreError
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

sealed class ReferralLookupResult {
    data class Valid(val ownerName: String, val referrerId: String = "") : ReferralLookupResult()
    data object Invalid : ReferralLookupResult()
    data class Unavailable(val reason: String, val isPermissionDenied: Boolean = false) : ReferralLookupResult()
}

class TournamentRepository(
    private val context: Context,
    private val dbOverride: FirebaseFirestore? = null,
    private val authOverride: FirebaseAuth? = null
) {
    val databaseId: String by lazy {
        val configuredId = try {
            context.getString(R.string.firestore_database_id).trim()
        } catch (_: Throwable) {
            "(default)"
        }
        if (configuredId.isBlank()) "(default)" else configuredId
    }

    internal var joinTournamentHttpExecutorForTesting: (suspend (payload: JSONObject, idempotencyKey: String) -> Pair<Int, JSONObject?>)? = null

    private val db: FirebaseFirestore by lazy {
        dbOverride?.let { return@lazy it }
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
        } catch (t: Throwable) {
            Log.w("TournamentRepo", "FirebaseApp init warning: ${t.message}")
        }

        val app = FirebaseApp.getInstance()
        Log.i("FIREBASE_INIT", "Obtaining Firestore instance for databaseId: $databaseId on app: ${app.name}")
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
        Log.i("FIREBASE_INIT", "Obtaining FirebaseAuth instance")
        Firebase.auth
    }

    private val storage: com.google.firebase.storage.FirebaseStorage by lazy {
        try {
            val app = FirebaseApp.getInstance()
            com.google.firebase.storage.FirebaseStorage.getInstance(app, "gs://moinbattle.firebasestorage.app")
        } catch (t: Throwable) {
            Log.w("TournamentRepo", "Falling back to default FirebaseStorage: ${t.message}")
            com.google.firebase.storage.FirebaseStorage.getInstance()
        }
    }

    @Volatile
    private var resolvedStorageBucketCache: String? = null

    /**
     * Silently checks if a Firebase Storage bucket is provisioned on the project before invoking
     * Firebase Storage UploadTask, preventing noisy `StorageException (-13010 HttpResult: 404)`
     * errors when the bucket does not exist while transparently supporting both
     * `.firebasestorage.app` and legacy `.appspot.com` buckets.
     */
    private suspend fun resolveAvailableStorageBucket(): String? {
        val cached = resolvedStorageBucketCache
        if (cached != null) return cached.ifBlank { null }

        return withContext(kotlinx.coroutines.Dispatchers.IO) {
            val candidates = listOf(
                "moinbattle.firebasestorage.app",
                "moinbattle.appspot.com"
            )
            var anyNetworkError = false
            for (bucket in candidates) {
                var conn: java.net.HttpURLConnection? = null
                try {
                    val url = java.net.URL("https://firebasestorage.googleapis.com/v0/b/$bucket/o?maxResults=1")
                    conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 2_500
                        readTimeout = 2_500
                        useCaches = false
                    }
                    val code = conn.responseCode
                    if (code in 200..299 || code == 401 || code == 403) {
                        resolvedStorageBucketCache = bucket
                        return@withContext bucket
                    }
                } catch (_: Throwable) {
                    anyNetworkError = true
                } finally {
                    try { conn?.disconnect() } catch (_: Throwable) {}
                }
            }
            if (!anyNetworkError) {
                resolvedStorageBucketCache = ""
            }
            null
        }
    }

    private fun storageInstanceForBucket(bucket: String): com.google.firebase.storage.FirebaseStorage {
        return try {
            val app = FirebaseApp.getInstance()
            com.google.firebase.storage.FirebaseStorage.getInstance(app, "gs://$bucket")
        } catch (_: Throwable) {
            storage
        }
    }

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be authenticated before performing this action")
    }

    /**
     * Validates live connection to Firebase Firestore servers using Source.SERVER.
     * Rejects cached/offline responses to ensure true online validation.
     */
    suspend fun verifyServerConnection(): Result<Boolean> {
        return try {
            db.collection("appSettings")
                .document("global")
                .get(Source.SERVER)
                .await()
            Log.i("MOIN_STARTUP", "Firebase server connection validated via appSettings/global")
            Result.success(true)
        } catch (e: Exception) {
            val code1 = (e as? com.google.firebase.firestore.FirebaseFirestoreException)?.code
            if (code1 == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                Log.i("MOIN_STARTUP", "Firebase server responded (permission check) — connection verified")
                return Result.success(true)
            }
            try {
                db.collection("tournaments")
                    .limit(1)
                    .get(Source.SERVER)
                    .await()
                Log.i("MOIN_STARTUP", "Firebase server connection validated via tournaments query")
                Result.success(true)
            } catch (e2: Exception) {
                val code2 = (e2 as? com.google.firebase.firestore.FirebaseFirestoreException)?.code
                if (code2 == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    Log.i("MOIN_STARTUP", "Firebase server responded on fallback query — connection verified")
                    Result.success(true)
                } else {
                    Log.e("MOIN_STARTUP", "Firebase server validation failed: ${e2.message}")
                    Result.failure(e2)
                }
            }
        }
    }

    // -------------------------------------------------------------
    // USER PROFILE & WALLET
    // -------------------------------------------------------------
    private fun extractNumberField(snapshot: DocumentSnapshot, vararg keys: String): Double {
        var best: Double? = null
        for (key in keys) {
            val v = snapshot.get(key)
            val parsed = when (v) {
                is Number -> v.toDouble()
                is String -> v.toDoubleOrNull()
                is Map<*, *> -> {
                    val nested = v["balance"] ?: v["amount"] ?: v["mainBalance"] ?: v["totalBalance"]
                    when (nested) {
                        is Number -> nested.toDouble()
                        is String -> nested.toDoubleOrNull()
                        else -> null
                    }
                }
                else -> null
            }
            if (parsed != null) {
                if (parsed > 0.0) return parsed
                if (best == null) best = parsed
            }
        }
        return best ?: 0.0
    }

    private fun extractStrictRuleNumber(snapshot: DocumentSnapshot, key: String): Double {
        return (snapshot.get(key) as? Number)?.toDouble() ?: 0.0
    }

    /**
     * Reads the FIRST present numeric key without skipping an explicit 0.0 value.
     * Prevents falling through from mainBalance = 0.0 into aggregate fields like "balance".
     */
    private fun extractFirstPresentNumberField(snapshot: DocumentSnapshot, vararg keys: String): Double {
        for (key in keys) {
            if (!snapshot.contains(key)) continue
            val v = snapshot.get(key)
            val parsed = when (v) {
                is Number -> v.toDouble()
                is String -> {
                    val cleaned = v
                        .replace("₹", "")
                        .replace("Rs.", "", ignoreCase = true)
                        .replace("Rs", "", ignoreCase = true)
                        .replace("INR", "", ignoreCase = true)
                        .replace("/-", "")
                        .replace(",", "")
                        .trim()
                    cleaned.toDoubleOrNull()
                }
                else -> null
            }
            if (parsed != null && parsed.isFinite()) return parsed
        }
        return 0.0
    }

    private fun extractTrustedMatchFeeRupees(snapshot: DocumentSnapshot, fallbackInt: Int): Double {
        val feeKeys = arrayOf(
            "entryFee", "entry_fee", "fee", "price",
            "matchFee", "match_fee", "joinFee", "join_fee",
            "entryAmount", "entry_amount"
        )
        for (key in feeKeys) {
            if (!snapshot.contains(key)) continue
            val v = snapshot.get(key) ?: continue
            val parsed = when (v) {
                is Number -> v.toDouble()
                is String -> {
                    val cleaned = v
                        .replace("₹", "")
                        .replace("Rs.", "", ignoreCase = true)
                        .replace("Rs", "", ignoreCase = true)
                        .replace("INR", "", ignoreCase = true)
                        .replace("/-", "")
                        .replace(",", "")
                        .trim()
                    if (cleaned.isEmpty()) null
                    else Regex("[0-9]+(?:\\.[0-9]+)?").find(cleaned)?.value?.toDoubleOrNull()
                }
                else -> null
            }
            if (parsed != null && parsed.isFinite() && parsed >= 0.0) {
                return parsed
            }
        }
        return fallbackInt.coerceAtLeast(0).toDouble()
    }

    /**
     * Extracts (mainBalance, winningBalance, bonusBalance) strictly without double-counting
     * aggregate total fields ("balance", "walletBalance", "totalBalance") on top of component balances.
     */
    internal fun extractWalletBalanceBreakdown(snapshot: DocumentSnapshot?): Triple<Double, Double, Double> {
        if (snapshot == null || !snapshot.exists()) return Triple(0.0, 0.0, 0.0)
        val hasComponentFields = snapshot.get("mainBalance") != null ||
            snapshot.get("depositBalance") != null ||
            snapshot.get("winningBalance") != null ||
            snapshot.get("winnings") != null ||
            snapshot.get("bonusBalance") != null ||
            snapshot.get("bonus") != null

        val mainBal = extractFirstPresentNumberField(snapshot, "mainBalance", "depositBalance").coerceAtLeast(0.0)
        val winBal = extractFirstPresentNumberField(snapshot, "winningBalance", "winnings").coerceAtLeast(0.0)
        val bonusBal = extractFirstPresentNumberField(snapshot, "bonusBalance", "bonus").coerceAtLeast(0.0)

        if (!hasComponentFields && mainBal == 0.0 && winBal == 0.0 && bonusBal == 0.0) {
            val legacyAggregate = extractFirstPresentNumberField(snapshot, "balance", "walletBalance", "totalBalance")
                .coerceAtLeast(0.0)
            return Triple(legacyAggregate, 0.0, 0.0)
        }
        return Triple(mainBal, winBal, bonusBal)
    }

    private fun extractCombinedMatchPrize(
        doc: DocumentSnapshot,
        kills: Int,
        perKillRate: Double
    ): Triple<Double, Double, Double> {
        val explicitTotal = extractNumberField(
            doc,
            "totalPrize", "totalWinnings", "totalEarnings", "matchEarnings",
            "prizeWon", "prize", "prizeAmount", "prizeMoney", "cashPrize",
            "matchPrize", "amount", "winning", "winAmount", "winningAmount",
            "earnings", "reward", "rewardAmount", "paidAmount", "payout",
            "winnings", "totalWon", "rewardCredited"
        )
        val killPrize = extractNumberField(
            doc,
            "killPrize", "killReward", "killAmount", "killsPrize", "killEarnings", "kill_prize"
        )
        val booyahPrize = extractNumberField(
            doc,
            "booyahPrize", "booyahReward", "booyahAmount", "booyahBonus",
            "rankPrize", "positionPrize", "placementPrize", "winPrize", "winnerPrize",
            "booyah_prize", "rank_prize", "position_prize", "placement_prize"
        )
        val total = TournamentPrizeCalculator.resolveCombinedMatchPrize(
            explicitTotalAmount = explicitTotal,
            killPrize = killPrize,
            booyahPrize = booyahPrize,
            kills = kills,
            perKillRate = perKillRate
        )
        return Triple(total, killPrize, booyahPrize)
    }

    private fun extractStringField(snapshot: DocumentSnapshot, vararg keys: String): String {
        for (key in keys) {
            val raw = try { snapshot.get(key) } catch (_: Throwable) { null } ?: continue
            val str = when (raw) {
                is String -> raw.trim()
                is Long, is Int -> raw.toString()
                is Number -> raw.toLong().toString()
                else -> raw.toString().trim()
            }
            if (str.isNotBlank()) return str
        }
        return ""
    }

    internal fun isTestUserDocument(snapshot: DocumentSnapshot?): Boolean {
        if (snapshot == null || !snapshot.exists()) return false
        val flag = try {
            snapshot.getBoolean("isTestUser") == true || snapshot.getBoolean("testUser") == true
        } catch (_: Throwable) {
            false
        }
        if (flag) return true
        val accountType = extractStringField(snapshot, "accountType", "userType", "account_type")
            .trim()
            .uppercase(Locale.US)
        if (accountType in setOf("TEST", "TEST_USER", "DEMO", "SANDBOX")) return true
        val role = extractStringField(snapshot, "role").trim().lowercase(Locale.US)
        return role in setOf("test", "test_user", "tester", "demo")
    }

    suspend fun isAdminMember(userId: String): Boolean {
        if (userId.isBlank()) return false
        return try {
            val inAdmins = try {
                db.collection("admins").document(userId).get().await().exists()
            } catch (_: Throwable) {
                false
            }
            if (inAdmins) return true
            val inAdminUsers = try {
                db.collection("adminUsers").document(userId).get().await().exists()
            } catch (_: Throwable) {
                false
            }
            inAdminUsers
        } catch (_: Throwable) {
            false
        }
    }

    fun isBlockedUserDocument(snapshot: DocumentSnapshot?): Boolean {
        if (snapshot == null || !snapshot.exists()) return false
        val boolFlag = try { snapshot.getBoolean("isBlocked") == true } catch (_: Throwable) { false }
        if (boolFlag) return true
        val acctStatus = extractStringField(snapshot, "accountStatus", "account_status", "status")
            .trim()
            .lowercase(Locale.US)
        return acctStatus in UserProfile.BLOCKED_ACCOUNT_STATUSES
    }

    fun extractBlockedAccountInfo(snapshot: DocumentSnapshot?, fallbackEmail: String = ""): BlockedAccountState? {
        if (snapshot == null || !snapshot.exists() || !isBlockedUserDocument(snapshot)) return null
        val reason = extractStringField(snapshot, "blockReason", "blockedReason", "reason")
            .ifBlank { "Policy violation or suspicious activity detected by Admin." }
        val blockedBy = extractStringField(snapshot, "blockedBy")
        val blockedAtMillis = extractSafeTimestamp(snapshot, "blockedAt")?.toDate()?.time
        val email = extractStringField(snapshot, "email").ifBlank { fallbackEmail }
        return BlockedAccountState(
            userId = snapshot.id,
            email = email,
            reason = reason,
            blockedBy = blockedBy,
            blockedAtMillis = blockedAtMillis,
            supportEmail = "moinbattlehelp@gmail.com"
        )
    }

    suspend fun fetchFreshAccountBlockState(userId: String, fallbackEmail: String = ""): BlockedAccountState? {
        if (userId.isBlank()) return null
        return try {
            val docRef = db.collection("users").document(userId)
            val snap = try {
                docRef.get(Source.SERVER).await()
            } catch (_: Throwable) {
                docRef.get().await()
            }
            extractBlockedAccountInfo(snap, fallbackEmail)
        } catch (t: Throwable) {
            Log.w("TournamentRepo", "fetchFreshAccountBlockState notice: ${t.message}")
            null
        }
    }

    fun observeAllUsers(): Flow<List<UserProfile>> = callbackFlow {
        val listener = db.collection("users").addSnapshotListener { snapshots, error ->
            if (error != null) {
                Log.w("TournamentRepo", "observeAllUsers error: ${error.message}")
                trySend(emptyList())
                return@addSnapshotListener
            }
            val list = snapshots?.documents?.mapNotNull { doc ->
                try {
                    parseUserProfileDocument(doc)
                } catch (_: Throwable) {
                    null
                }
            }?.sortedWith(
                compareByDescending<UserProfile> { it.isAccountBlocked }
                    .thenBy { it.ffName.ifBlank { it.fullName.ifBlank { it.email } }.lowercase(Locale.US) }
            ) ?: emptyList()
            trySend(list)
        }
        awaitClose { listener.remove() }
    }

    suspend fun adminBlockUser(
        targetUserId: String,
        reason: String,
        adminUid: String,
        adminEmail: String
    ): Result<Unit> {
        val cleanUid = targetUserId.trim()
        if (cleanUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid target user ID."))
        }
        if (cleanUid == adminUid) {
            return Result.failure(IllegalStateException("Admins cannot block their own account."))
        }
        val cleanReason = reason.trim().take(500).ifBlank {
            "Violation of MOIN BATTLE Fair Play & Anti-Cheat rules."
        }
        return try {
            val authorized = isAdminMember(adminUid) ||
                adminEmail.equals("allgaming95110@gmail.com", ignoreCase = true) ||
                adminEmail.equals("moinbattlehelp@gmail.com", ignoreCase = true)
            if (!authorized) {
                return Result.failure(IllegalStateException("Admin authorization required."))
            }
            val userRef = db.collection("users").document(cleanUid)
            val snap = userRef.get(Source.SERVER).await()
            if (!snap.exists()) {
                return Result.failure(IllegalStateException("User document not found."))
            }
            val targetProfile = parseUserProfileDocument(snap)
            if (targetProfile.isAdminAccount) {
                return Result.failure(IllegalStateException("Cannot block an administrator account."))
            }
            // Merge ONLY block status fields — never create duplicate doc or touch wallet balances
            userRef.set(
                mapOf(
                    "accountStatus" to "blocked",
                    "isBlocked" to true,
                    "blockReason" to cleanReason,
                    "blockedBy" to adminEmail.ifBlank { adminUid },
                    "blockedByUid" to adminUid,
                    "blockedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminUnblockUser(
        targetUserId: String,
        adminUid: String,
        adminEmail: String
    ): Result<Unit> {
        val cleanUid = targetUserId.trim()
        if (cleanUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid target user ID."))
        }
        return try {
            val authorized = isAdminMember(adminUid) ||
                adminEmail.equals("allgaming95110@gmail.com", ignoreCase = true) ||
                adminEmail.equals("moinbattlehelp@gmail.com", ignoreCase = true)
            if (!authorized) {
                return Result.failure(IllegalStateException("Admin authorization required."))
            }
            val userRef = db.collection("users").document(cleanUid)
            val snap = userRef.get(Source.SERVER).await()
            if (!snap.exists()) {
                return Result.failure(IllegalStateException("User document not found."))
            }
            // Restore active access without modifying any wallet balances
            userRef.set(
                mapOf(
                    "accountStatus" to "active",
                    "isBlocked" to false,
                    "blockReason" to "",
                    "unblockedBy" to adminEmail.ifBlank { adminUid },
                    "unblockedByUid" to adminUid,
                    "unblockedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminSetUserAccountType(
        targetUserId: String,
        isTestUser: Boolean,
        adminUid: String,
        adminEmail: String
    ): Result<Unit> {
        val cleanUid = targetUserId.trim()
        if (cleanUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid target user ID."))
        }
        return try {
            val authorized = isAdminMember(adminUid) ||
                adminEmail.equals("allgaming95110@gmail.com", ignoreCase = true) ||
                adminEmail.equals("moinbattlehelp@gmail.com", ignoreCase = true)
            if (!authorized) {
                return Result.failure(IllegalStateException("Admin authorization required."))
            }
            val userRef = db.collection("users").document(cleanUid)
            val snap = userRef.get(Source.SERVER).await()
            if (!snap.exists()) {
                return Result.failure(IllegalStateException("User document not found."))
            }
            val targetProfile = parseUserProfileDocument(snap)
            if (isTestUser && targetProfile.isAdminAccount) {
                return Result.failure(IllegalStateException("Cannot mark an administrator account as Test User."))
            }
            val nextType = if (isTestUser) "TEST" else "REAL"
            // Non-destructive classification only: preserves user document and all historical records
            userRef.set(
                mapOf(
                    "isTestUser" to isTestUser,
                    "accountType" to nextType,
                    "classifiedBy" to adminEmail.ifBlank { adminUid },
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun parseUserProfileDocument(snapshot: DocumentSnapshot): UserProfile {
        return try {
            val baseProfile = try {
                snapshot.toObject(UserProfile::class.java)
            } catch (e: Exception) {
                Log.w("TournamentRepo", "UserProfile toObject failed, using field fallback: ${e.message}")
                null
            }
            val userId = extractStringField(snapshot, "userId", "uid").ifBlank { snapshot.id }
            val email = extractStringField(snapshot, "email").ifBlank { auth.currentUser?.email ?: "" }
            val fullName = extractStringField(snapshot, "fullName", "name")
            val ffName = extractStringField(snapshot, "ffName", "freeFireName", "ign")
            val ffUid = extractStringField(snapshot, "ffUid", "freeFireUid", "gameUid", "playerUid")
            val mobileNumber = extractStringField(snapshot, "mobileNumber", "phone", "mobile", "phoneNumber")
            val referralCode = extractStringField(snapshot, "referralCode", "referral_code", "referCode")
            val referredBy = extractStringField(snapshot, "referredBy")
            val isBlocked = isBlockedUserDocument(snapshot)
            val rawAccountStatus = extractStringField(snapshot, "accountStatus", "account_status")
                .trim()
                .lowercase(Locale.US)
                .ifBlank { if (isBlocked) "blocked" else "active" }
            val accountStatus = if (isBlocked) "blocked" else rawAccountStatus
            val blockReason = extractStringField(snapshot, "blockReason", "blockedReason", "reason")
            val blockedAt = extractSafeTimestamp(snapshot, "blockedAt")
            val blockedBy = extractStringField(snapshot, "blockedBy")
            val isAdminFlag = try { snapshot.getBoolean("isAdmin") ?: false } catch (_: Throwable) { false }
            val isTestFlag = isTestUserDocument(snapshot)
            val accountType = extractStringField(snapshot, "accountType", "userType", "account_type")
                .trim()
                .uppercase(Locale.US)
                .ifBlank { if (isTestFlag) "TEST" else "REAL" }
            val isKnownAdminEmail = email.equals("allgaming95110@gmail.com", ignoreCase = true) ||
                email.equals("moinbattlehelp@gmail.com", ignoreCase = true)
            val role = extractStringField(snapshot, "role").ifBlank {
                if (isKnownAdminEmail || isAdminFlag) "admin" else "user"
            }
            val avatarUrl = extractStringField(snapshot, "avatarUrl")
            val kycStatus = extractStringField(snapshot, "kycStatus").ifBlank { "not_submitted" }

            val rawBal = extractNumberField(snapshot, "balance", "walletBalance", "mainBalance")
            val rawWin = extractNumberField(snapshot, "winningBalance", "winnings", "won")
            val rawBonus = extractNumberField(snapshot, "bonusBalance", "bonus")
            val rawDep = extractNumberField(snapshot, "totalDeposited", "deposited")
            val rawWithdrawn = extractNumberField(snapshot, "totalWithdrawn", "withdrawn")
            val rawWon = extractNumberField(snapshot, "totalWon", "won")
            val rawKills = extractNumberField(snapshot, "totalKills", "kills", "approvedKills", "killCount").toInt().coerceAtLeast(0)
            val rawWins = extractNumberField(snapshot, "totalWins", "wins", "matchesWon", "winCount").toInt().coerceAtLeast(0)
            val rawMatches = extractNumberField(snapshot, "matchesPlayed", "totalMatches", "matches").toInt().coerceAtLeast(0)
            val lastFfChanged = extractSafeTimestamp(snapshot, "ffNameLastChangedAt")

            if (baseProfile != null) {
                baseProfile.copy(
                    id = snapshot.id,
                    userId = if (baseProfile.userId.isNotBlank()) baseProfile.userId else userId,
                    email = if (baseProfile.email.isNotBlank()) baseProfile.email else email,
                    role = if (baseProfile.role.isNotBlank()) baseProfile.role else role,
                    isBlocked = isBlocked,
                    accountStatus = accountStatus,
                    blockReason = blockReason,
                    blockedAt = blockedAt ?: baseProfile.blockedAt,
                    blockedBy = blockedBy.ifBlank { baseProfile.blockedBy },
                    isAdmin = baseProfile.isAdmin || isAdminFlag || isKnownAdminEmail,
                    isTestUser = baseProfile.isTestUser || isTestFlag,
                    accountType = if (isTestFlag) "TEST" else accountType,
                    ffName = if (baseProfile.ffName.isNotBlank()) baseProfile.ffName else ffName,
                    ffUid = if (baseProfile.ffUid.isNotBlank()) baseProfile.ffUid else ffUid,
                    mobileNumber = if (baseProfile.mobileNumber.isNotBlank()) baseProfile.mobileNumber else mobileNumber,
                    referralCode = if (baseProfile.referralCode.isNotBlank()) baseProfile.referralCode else referralCode,
                    referredBy = if (baseProfile.referredBy.isNotBlank()) baseProfile.referredBy else referredBy,
                    avatarUrl = if (baseProfile.avatarUrl.isNotBlank()) baseProfile.avatarUrl else avatarUrl,
                    ffNameLastChangedAt = baseProfile.ffNameLastChangedAt ?: lastFfChanged,
                    balance = if (baseProfile.balance > 0.0) baseProfile.balance else rawBal,
                    walletBalance = if (baseProfile.walletBalance > 0.0) baseProfile.walletBalance else rawBal,
                    winningBalance = if (baseProfile.winningBalance > 0.0) baseProfile.winningBalance else rawWin,
                    bonusBalance = if (baseProfile.bonusBalance > 0.0) baseProfile.bonusBalance else rawBonus,
                    totalDeposited = if (baseProfile.totalDeposited > 0.0) baseProfile.totalDeposited else rawDep,
                    totalWithdrawn = if (baseProfile.totalWithdrawn > 0.0) baseProfile.totalWithdrawn else rawWithdrawn,
                    totalWon = if (baseProfile.totalWon > 0.0) baseProfile.totalWon else rawWon,
                    totalKills = if (baseProfile.totalKills > 0) baseProfile.totalKills else rawKills,
                    totalWins = if (baseProfile.totalWins > 0) baseProfile.totalWins else rawWins,
                    matchesPlayed = if (baseProfile.matchesPlayed > 0) baseProfile.matchesPlayed else rawMatches
                )
            } else {
                UserProfile(
                    id = snapshot.id,
                    userId = userId,
                    email = email,
                    fullName = fullName,
                    ffName = ffName,
                    ffUid = ffUid,
                    mobileNumber = mobileNumber,
                    referralCode = referralCode,
                    referredBy = referredBy,
                    isBlocked = isBlocked,
                    accountStatus = accountStatus,
                    blockReason = blockReason,
                    blockedAt = blockedAt,
                    blockedBy = blockedBy,
                    role = role,
                    isAdmin = isAdminFlag || isKnownAdminEmail,
                    isTestUser = isTestFlag,
                    accountType = accountType,
                    avatarUrl = avatarUrl,
                    kycStatus = kycStatus,
                    balance = rawBal,
                    walletBalance = rawBal,
                    mainBalance = rawBal,
                    winningBalance = rawWin,
                    bonusBalance = rawBonus,
                    totalDeposited = rawDep,
                    totalWithdrawn = rawWithdrawn,
                    totalWon = rawWon,
                    totalKills = rawKills,
                    totalWins = rawWins,
                    matchesPlayed = rawMatches,
                    ffNameLastChangedAt = lastFfChanged,
                    createdAt = extractSafeTimestamp(snapshot, "createdAt"),
                    updatedAt = extractSafeTimestamp(snapshot, "updatedAt")
                )
            }
        } catch (t: Throwable) {
            Log.e("TournamentRepo", "Error in parseUserProfileDocument fallback: ${t.message}", t)
            val fallbackEmail = snapshot.getString("email") ?: (auth.currentUser?.email ?: "")
            val isFallbackAdmin = fallbackEmail.equals("allgaming95110@gmail.com", true) ||
                fallbackEmail.equals("moinbattlehelp@gmail.com", true)
            UserProfile(
                id = snapshot.id,
                userId = snapshot.getString("userId") ?: snapshot.id,
                email = fallbackEmail,
                role = if (isFallbackAdmin) "admin" else "user",
                isAdmin = isFallbackAdmin
            )
        }
    }

    suspend fun refreshUserProfile(userId: String): UserProfile? {
        return try {
            val snap = db.collection("users").document(userId).get().await()
            if (snap.exists()) parseUserProfileDocument(snap) else null
        } catch (e: Exception) {
            Log.w("TournamentRepo", "refreshUserProfile warning: ${e.message}")
            null
        }
    }

    suspend fun uploadAndSaveProfileAvatar(imageBytes: ByteArray): Result<String> {
        val uid = requireUserId()
        val timestamp = System.currentTimeMillis()
        val filename = "avatar_${timestamp}.jpg"

        val compressedAvatar = com.example.util.ImageUploadHelper.compressImageBytes(
            rawBytes = imageBytes,
            maxDimension = 512,
            initialQuality = 78,
            maxBytes = 120_000
        ) ?: imageBytes

        val availableBucket = resolveAvailableStorageBucket()
        val storageUrl = if (availableBucket != null) {
            try {
                withTimeoutOrNull(10_000L) {
                    val activeStorage = storageInstanceForBucket(availableBucket)
                    activeStorage.maxUploadRetryTimeMillis = 8_000L
                    val ref = activeStorage.reference.child("avatars/$uid/$filename")
                    val metadata = com.google.firebase.storage.StorageMetadata.Builder()
                        .setContentType("image/jpeg")
                        .setCustomMetadata("userId", uid)
                        .build()
                    ref.putBytes(compressedAvatar, metadata).await()
                    val downloadUrl = ref.downloadUrl.await().toString()
                    Log.i("TournamentRepo", "Profile avatar uploaded to Storage: $downloadUrl")
                    downloadUrl
                }
            } catch (e: Exception) {
                Log.w("TournamentRepo", "Storage avatar upload fallback to compressed Data URL: ${e.message}")
                null
            }
        } else {
            null
        }

        val resolvedUrlResult: Result<String> = if (!storageUrl.isNullOrBlank()) {
            Result.success(storageUrl)
        } else {
            try {
                val base64 = android.util.Base64.encodeToString(compressedAvatar, android.util.Base64.NO_WRAP)
                Result.success("data:image/jpeg;base64,$base64")
            } catch (fallbackErr: Exception) {
                Result.failure(fallbackErr)
            }
        }

        return resolvedUrlResult.fold(
            onSuccess = { avatarUrl ->
                try {
                    val userRef = db.collection("users").document(uid)
                    userRef.update(
                        mapOf(
                            "avatarUrl" to avatarUrl,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                    Result.success(avatarUrl)
                } catch (updateErr: Exception) {
                    handleFirestoreError(updateErr, OperationType.UPDATE, "users/$uid")
                    Result.failure(Exception("Could not save profile picture. Please try again.", updateErr))
                }
            },
            onFailure = { err ->
                Result.failure(Exception("Could not upload profile picture. Please try again.", err))
            }
        )
    }

    suspend fun updateFreeFireName(newFfName: String): Result<Unit> {
        val uid = requireUserId()
        val cleanName = newFfName.trim()
        if (cleanName.length < 2) {
            return Result.failure(IllegalArgumentException("Free Fire Name must be at least 2 characters."))
        }
        if (cleanName.length > 24) {
            return Result.failure(IllegalArgumentException("Free Fire Name cannot exceed 24 characters."))
        }

        val userRef = db.collection("users").document(uid)
        return try {
            val snap = userRef.get().await()
            val nowMillis = com.example.util.MatchTimeHelper.currentServerTimeMillis()
            if (snap.exists()) {
                val currentProfile = parseUserProfileDocument(snap)
                if (currentProfile.ffName.trim() == cleanName) {
                    return Result.failure(IllegalArgumentException("This is already your current Free Fire Name."))
                }
                if (!currentProfile.canChangeFfName(nowMillis)) {
                    val daysLeft = currentProfile.daysUntilFfNameChange(nowMillis)
                    return Result.failure(
                        IllegalStateException(
                            "Free Fire Name can only be changed once every 60 days. You can change it again in $daysLeft day${if (daysLeft == 1) "" else "s"}."
                        )
                    )
                }
                userRef.update(
                    mapOf(
                        "ffName" to cleanName,
                        "freeFireName" to cleanName,
                        "ffNameLastChangedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                val existingRefCode = snap.getString("referralCode").orEmpty()
                if (existingRefCode.isNotBlank()) {
                    syncReferralCodeIndex(uid, existingRefCode, cleanName)
                }
            } else {
                val email = auth.currentUser?.email ?: ""
                val role = if (email.equals("allgaming95110@gmail.com", ignoreCase = true)) "admin" else "user"
                val newRefCode = "MB" + (100000..999999).random()
                userRef.set(
                    hashMapOf(
                        "userId" to uid,
                        "email" to email,
                        "fullName" to (auth.currentUser?.displayName ?: ""),
                        "ffName" to cleanName,
                        "freeFireName" to cleanName,
                        "ffUid" to "",
                        "mobileNumber" to "",
                        "referralCode" to newRefCode,
                        "referredBy" to "",
                        "isBlocked" to false,
                        "role" to role,
                        "avatarUrl" to "",
                        "kycStatus" to "not_submitted",
                        "ffNameLastChangedAt" to FieldValue.serverTimestamp(),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                syncReferralCodeIndex(uid, newRefCode, cleanName)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$uid")
            val msg = e.message?.takeIf { it.contains("60 days", ignoreCase = true) }
                ?: "Free Fire Name can only be changed once every 60 days."
            Result.failure(Exception(msg, e))
        }
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> = callbackFlow {
        val docRef = db.collection("users").document(userId)
        val listener = docRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "Error observing user profile (code=${error.code}): ${error.message}")
                close(error)
                return@addSnapshotListener
            }
            try {
                if (snapshot != null && snapshot.exists()) {
                    val resolved = parseUserProfileDocument(snapshot)
                    trySend(resolved)
                } else {
                    trySend(UserProfile(userId = userId, email = auth.currentUser?.email ?: "", ffUid = ""))
                }
            } catch (t: Throwable) {
                Log.e("TournamentRepo", "Exception in observeUserProfile listener: ${t.message}", t)
                trySend(UserProfile(userId = userId, email = auth.currentUser?.email ?: "", ffUid = ""))
            }
        }
        awaitClose { listener.remove() }
    }

    /**
     * Dedicated real-time listener that specifically fetches the user's balance
     * from the 'users' Firestore collection document.
     */
    fun observeUserBalanceFromUsersCollection(userId: String): Flow<Double> = callbackFlow {
        val docRef = db.collection("users").document(userId)
        val listener = docRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "Error observing user balance from 'users': ${error.message}")
                return@addSnapshotListener
            }
            if (snapshot != null && snapshot.exists()) {
                val bal = extractNumberField(snapshot, "balance", "walletBalance", "mainBalance", "wallet")
                trySend(bal)
            } else {
                trySend(0.0)
            }
        }
        awaitClose { listener.remove() }
    }

    suspend fun createOrUpdateUserProfile(
        userId: String,
        email: String,
        fullName: String,
        ffName: String,
        ffUid: String,
        mobileNumber: String,
        referredBy: String = ""
    ) {
        val userRef = db.collection("users").document(userId)
        val snap = userRef.get().await()
        if (isBlockedUserDocument(snap)) {
            throw IllegalStateException("ACCOUNT_BLOCKED: Your account has been blocked by Admin.")
        }

        val referralCode = "MB" + (100000..999999).random()
        val isAdminEmail = email.equals("allgaming95110@gmail.com", ignoreCase = true) ||
            email.equals("moinbattlehelp@gmail.com", ignoreCase = true)
        val cleanFfName = ffName.trim()

        if (!snap.exists()) {
            // Never write protected privilege fields ('role', 'isAdmin', 'isTestUser', 'accountType') from client creates.
            val profile = hashMapOf<String, Any>(
                "userId" to userId,
                "uid" to userId,
                "email" to email,
                "fullName" to fullName,
                "ffName" to cleanFfName,
                "freeFireName" to cleanFfName,
                "ffUid" to ffUid,
                "freeFireUid" to ffUid,
                "mobileNumber" to mobileNumber,
                "phone" to mobileNumber,
                "referralCode" to referralCode,
                "referralCodeUpper" to referralCode.uppercase(Locale.US),
                "referredBy" to referredBy,
                "avatarUrl" to "",
                "kycStatus" to "not_submitted",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (cleanFfName.isNotBlank()) {
                profile["ffNameLastChangedAt"] = FieldValue.serverTimestamp()
            }
            userRef.set(profile, SetOptions.merge()).await()
            syncReferralCodeIndex(userId, referralCode, cleanFfName.ifBlank { fullName.ifBlank { "Player" } })

            // Bootstrap wallet with ₹5 Sign-up Bonus
            val walletRef = db.collection("wallets").document(userId)
            val walletSnap = walletRef.get().await()
            if (!walletSnap.exists()) {
                val initialWallet = hashMapOf(
                    "userId" to userId,
                    "mainBalance" to 0.0,
                    "bonusBalance" to 5.0, // ₹5 Sign-up Bonus
                    "winningBalance" to 0.0,
                    "totalDeposited" to 0.0,
                    "totalWithdrawn" to 0.0,
                    "totalWon" to 0.0,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                walletRef.set(initialWallet).await()

                // Record Sign-up Bonus Transaction
                val txRef = db.collection("transactions").document()
                val txData = hashMapOf(
                    "userId" to userId,
                    "type" to "REFERRAL_BONUS",
                    "amount" to 5.0,
                    "balanceType" to "BONUS",
                    "title" to "Sign-up Bonus",
                    "description" to "₹5 Sign-up Bonus credited to wallet",
                    "status" to "SUCCESS",
                    "createdAt" to FieldValue.serverTimestamp()
                )
                txRef.set(txData).await()
            }

            if (isAdminEmail) {
                // Ensure admins collection has record
                val adminDoc = db.collection("admins").document(userId)
                adminDoc.set(mapOf("email" to email, "createdAt" to FieldValue.serverTimestamp())).await()
            }
        } else {
            val currentProfile = parseUserProfileDocument(snap)
            val nowMillis = com.example.util.MatchTimeHelper.currentServerTimeMillis()
            val isChangingFfName = cleanFfName.isNotBlank() && cleanFfName != currentProfile.ffName.trim()
            if (isChangingFfName && !currentProfile.canChangeFfName(nowMillis)) {
                val daysLeft = currentProfile.daysUntilFfNameChange(nowMillis)
                throw IllegalStateException(
                    "Free Fire Name can only be changed once every 60 days. You can change it again in $daysLeft day${if (daysLeft == 1) "" else "s"}."
                )
            }
            val cleanFfUid = ffUid.trim()
            val cleanMobile = AuthValidation.sanitizeMobileInput(mobileNumber)
            if (cleanFfUid.isNotBlank() && cleanFfUid != currentProfile.ffUid.trim()) {
                val uidTaken = try {
                    isFfUidAlreadyRegistered(cleanFfUid, excludeUserId = userId)
                } catch (e: CancellationException) {
                    throw e
                } catch (err: Exception) {
                    if (isFirestorePermissionDenied(err)) {
                        Log.w("TournamentRepo", "Profile FF UID uniqueness PERMISSION_DENIED notice: ${err.message}")
                        false
                    } else {
                        Log.w("TournamentRepo", "Profile FF UID uniqueness check failed: ${err.message}")
                        throw IllegalStateException(
                            "Unable to verify Free Fire UID right now. Please check your internet connection and try again."
                        )
                    }
                }
                if (uidTaken) {
                    throw IllegalStateException(
                        "This Free Fire UID ($cleanFfUid) is already registered with another account."
                    )
                }
                recordFfUidRegistered(cleanFfUid, userId, throwOnConflict = true)
            }
            if (cleanMobile.isNotBlank() && cleanMobile != AuthValidation.sanitizeMobileInput(currentProfile.mobileNumber)) {
                val mobileTaken = try {
                    isMobileNumberAlreadyRegistered(cleanMobile, excludeUserId = userId)
                } catch (e: CancellationException) {
                    throw e
                } catch (err: Exception) {
                    if (isFirestorePermissionDenied(err)) {
                        Log.w("TournamentRepo", "Profile mobile uniqueness PERMISSION_DENIED notice: ${err.message}")
                        false
                    } else {
                        Log.w("TournamentRepo", "Profile mobile uniqueness check failed: ${err.message}")
                        throw IllegalStateException(
                            "Unable to verify mobile number right now. Please check your internet connection and try again."
                        )
                    }
                }
                if (mobileTaken) {
                    throw IllegalStateException(
                        "This mobile number ($cleanMobile) is already registered with another account."
                    )
                }
                recordMobileRegistered(cleanMobile, userId, throwOnConflict = true)
            }
            val updates = mutableMapOf<String, Any>(
                "fullName" to fullName,
                "ffName" to cleanFfName,
                "freeFireName" to cleanFfName,
                "ffUid" to cleanFfUid,
                "freeFireUid" to cleanFfUid,
                "mobileNumber" to cleanMobile,
                "phone" to cleanMobile,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (isChangingFfName) {
                updates["ffNameLastChangedAt"] = FieldValue.serverTimestamp()
            }
            userRef.update(updates).await()
        }
    }

    private suspend fun isUserFieldValueTaken(
        candidates: List<Pair<String, Any>>,
        excludeUserId: String,
        logTag: String
    ): Boolean = coroutineScope {
        if (candidates.isEmpty()) return@coroutineScope false

        val results = candidates.map { (field, value) ->
            async {
                try {
                    val query = db.collection("users")
                        .whereEqualTo(field, value)
                        .limit(2)
                    val snap = try {
                        query.get(Source.SERVER).await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (serverErr: Exception) {
                        val fsErr = serverErr as? FirebaseFirestoreException
                        if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                            throw serverErr
                        }
                        query.get().await()
                    }
                    val taken = snap.documents.any { doc ->
                        doc.id != excludeUserId && doc.getBoolean("isDeleted") != true
                    }
                    Result.success(taken)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("TournamentRepo", "$logTag ($field=$value) notice: ${e.message}")
                    Result.failure(e)
                }
            }
        }.map { it.await() }

        if (results.any { it.getOrNull() == true }) {
            return@coroutineScope true
        }
        val anySucceeded = results.any { it.isSuccess }
        if (!anySucceeded) {
            val firstError = results.firstNotNullOfOrNull { it.exceptionOrNull() }
            if (firstError is Exception) throw firstError
        }
        false
    }

    suspend fun isFfUidAlreadyRegistered(ffUid: String, excludeUserId: String = ""): Boolean {
        val rawTrimmed = ffUid.trim()
        val digitsOnly = rawTrimmed.filter { it.isDigit() }
        val cleanUid = digitsOnly.ifBlank { rawTrimmed }
        if (cleanUid.isBlank()) return false

        val hash = AuthValidation.hashFfUidForRegistry(cleanUid)

        // 1. Privacy-safe O(1) lookup via /ffuid_registry/{sha256("ffuid:$cleanUid")} (avoids listing /users PII)
        var registryCheckSucceeded = false
        var registryError: Exception? = null
        if (hash.length == 64) {
            try {
                val docRef = db.collection("ffuid_registry").document(hash)
                val regSnap = try {
                    docRef.get(Source.SERVER).await()
                } catch (e: CancellationException) {
                    throw e
                } catch (serverErr: Exception) {
                    if (isFirestorePermissionDenied(serverErr)) throw serverErr
                    docRef.get().await()
                }
                registryCheckSucceeded = true
                if (regSnap.exists()) {
                    val ownerUid = regSnap.getString("userId")?.trim().orEmpty()
                    if (ownerUid.isBlank() || excludeUserId.isBlank() || ownerUid != excludeUserId) {
                        return true
                    }
                    return false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                registryError = e
                Log.w("TournamentRepo", "ffuid_registry lookup notice: ${e.message}")
            }
        }

        // 2. Secondary O(1) cloud check on email_registry/{sha256("ffuid:$cleanUid")}
        var fallbackRegistrySucceeded = false
        if (hash.length == 64) {
            try {
                val fallbackRef = db.collection("email_registry").document(hash)
                val fallbackSnap = try {
                    fallbackRef.get(Source.SERVER).await()
                } catch (e: CancellationException) {
                    throw e
                } catch (serverErr: Exception) {
                    if (isFirestorePermissionDenied(serverErr)) throw serverErr
                    fallbackRef.get().await()
                }
                fallbackRegistrySucceeded = true
                if (fallbackSnap.exists() && fallbackSnap.getBoolean("registered") == true) {
                    return true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (registryError == null) registryError = e
                Log.w("TournamentRepo", "email_registry ffuid fallback lookup notice: ${e.message}")
            }
        }

        // 3. Fallback query (succeeds for Admin callers or legacy rules; catches legacy accounts before ffuid_registry)
        val candidates = buildList<Pair<String, Any>> {
            add("ffUid" to cleanUid)
            add("freeFireUid" to cleanUid)
            add("gameUid" to cleanUid)
            add("playerUid" to cleanUid)
            if (rawTrimmed.isNotBlank() && rawTrimmed != cleanUid) {
                add("ffUid" to rawTrimmed)
                add("freeFireUid" to rawTrimmed)
            }
            cleanUid.toLongOrNull()?.let { numericUid ->
                add("ffUid" to numericUid)
                add("freeFireUid" to numericUid)
            }
        }.distinct()

        return try {
            isUserFieldValueTaken(
                candidates = candidates,
                excludeUserId = excludeUserId,
                logTag = "isFfUidAlreadyRegistered"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (usersErr: Exception) {
            if (!registryCheckSucceeded && !fallbackRegistrySucceeded) {
                throw registryError ?: usersErr
            }
            if (isFirestorePermissionDenied(usersErr)) false else throw usersErr
        }
    }

    private fun isFirestorePermissionDenied(err: Throwable?): Boolean {
        if (err == null) return false
        return generateSequence(err) { it.cause }.any { cause ->
            (cause as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                cause.message?.contains("PERMISSION_DENIED", ignoreCase = true) == true ||
                cause.message?.contains("Missing or insufficient permissions", ignoreCase = true) == true
        }
    }

    suspend fun isMobileNumberAlreadyRegistered(mobileNumber: String, excludeUserId: String = ""): Boolean {
        val rawTrimmed = mobileNumber.trim()
        val cleanMobile = AuthValidation.sanitizeMobileInput(rawTrimmed)
        if (cleanMobile.isBlank()) return false

        // 1. Instant O(1) check on privacy-safe mobile_registry/{sha256(cleanMobile)}
        var registryCheckSucceeded = false
        var registryError: Exception? = null
        try {
            val hash = AuthValidation.hashMobileForRegistry(cleanMobile)
            val docRef = db.collection("mobile_registry").document(hash)
            val snap = try {
                docRef.get(Source.SERVER).await()
            } catch (e: CancellationException) {
                throw e
            } catch (serverErr: Exception) {
                val fsErr = serverErr as? FirebaseFirestoreException
                if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    throw serverErr
                }
                docRef.get().await()
            }
            registryCheckSucceeded = true
            if (snap.exists() && snap.getBoolean("registered") == true) {
                val ownerUid = snap.getString("userId")?.trim().orEmpty()
                if (ownerUid.isBlank() || ownerUid != excludeUserId) {
                    return true
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            registryError = e
            Log.w("TournamentRepo", "mobile_registry lookup notice: ${e.message}")
        }

        // 2. Secondary O(1) cloud check on email_registry/{sha256("mobile:$cleanMobile")}
        //    Works even when live Firestore rules already permit email_registry before mobile_registry is published.
        var fallbackRegistrySucceeded = false
        try {
            val fallbackHash = AuthValidation.hashMobileFallbackForEmailRegistry(cleanMobile)
            val fallbackRef = db.collection("email_registry").document(fallbackHash)
            val fallbackSnap = try {
                fallbackRef.get(Source.SERVER).await()
            } catch (e: CancellationException) {
                throw e
            } catch (serverErr: Exception) {
                val fsErr = serverErr as? FirebaseFirestoreException
                if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    throw serverErr
                }
                fallbackRef.get().await()
            }
            fallbackRegistrySucceeded = true
            if (fallbackSnap.exists() && fallbackSnap.getBoolean("registered") == true) {
                return true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (registryError == null) registryError = e
            Log.w("TournamentRepo", "email_registry mobile fallback lookup notice: ${e.message}")
        }

        // 3. Check /users collection across all mobile fields & formats (catches legacy accounts created before mobile_registry)
        val stringVariants = buildList {
            add(cleanMobile)
            add("+91$cleanMobile")
            add("91$cleanMobile")
            add("0$cleanMobile")
            if (rawTrimmed.isNotBlank()) add(rawTrimmed)
        }.distinct()

        val candidates = buildList<Pair<String, Any>> {
            val fields = listOf("mobileNumber", "phone", "mobile", "phoneNumber")
            for (field in fields) {
                for (variant in stringVariants) {
                    add(field to variant)
                }
            }
            cleanMobile.toLongOrNull()?.let { numericMobile ->
                add("mobileNumber" to numericMobile)
                add("phone" to numericMobile)
            }
        }.distinct()

        return try {
            isUserFieldValueTaken(
                candidates = candidates,
                excludeUserId = excludeUserId,
                logTag = "isMobileNumberAlreadyRegistered"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (usersErr: Exception) {
            if (!registryCheckSucceeded && !fallbackRegistrySucceeded) {
                throw registryError ?: usersErr
            }
            // Pre-auth OR when mobile_registry itself could not be read:
            // rethrow so AuthManager doesn't silently skip checking legacy /users accounts.
            if (excludeUserId.isBlank() || !registryCheckSucceeded) {
                throw usersErr
            }
            false
        }
    }

    suspend fun createRegisteredUserProfile(
        userId: String,
        email: String,
        ffName: String,
        ffUid: String,
        mobileNumber: String = "",
        appliedReferralCode: String = ""
    ) {
        val cleanFfName = ffName.trim()
        val cleanFfUid = ffUid.trim()
        val cleanMobile = AuthValidation.sanitizeMobileInput(mobileNumber).ifBlank { mobileNumber.trim() }
        val cleanEmail = email.trim().lowercase()
        val cleanAppliedRefCode = AuthValidation.sanitizeReferralCode(appliedReferralCode)
        val userRef = db.collection("users").document(userId)

        // Atomically reserve the mobile number in mobile_registry before writing the profile
        // so concurrent registrations with the same mobile number are strictly prevented.
        if (cleanMobile.length == 10) {
            recordMobileRegistered(cleanMobile, userId, throwOnConflict = true)
        }

        val snap = try {
            userRef.get().await()
        } catch (e: CancellationException) {
            throw e
        } catch (firstGetErr: Exception) {
            Log.w("TournamentRepo", "createRegisteredUserProfile initial get notice (${firstGetErr.message}), refreshing token...")
            try {
                auth.currentUser?.getIdToken(true)?.await()
            } catch (_: Throwable) {}
            kotlinx.coroutines.delay(250L)
            try {
                userRef.get().await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

        val referralCode = "MB" + (100000..999999).random()

        if (snap == null || !snap.exists()) {
            // Atomically reserve the Free Fire UID in ffuid_registry before writing the profile
            // so strictly 1 Free Fire UID maps to 1 account even under concurrent registrations.
            if (cleanFfUid.isNotBlank()) {
                recordFfUidRegistered(cleanFfUid, userId, throwOnConflict = true)
            }
            // Never write server-controlled fields ('role', 'isAdmin', 'isTestUser', 'accountType', 'isBlocked') on client registration.
            // Use SetOptions.merge() when snap == null so a pre-existing OTP/partial doc never loses protected server fields.
            val profile = hashMapOf<String, Any>(
                "userId" to userId,
                "uid" to userId,
                "email" to cleanEmail,
                "fullName" to cleanFfName,
                "ffName" to cleanFfName,
                "freeFireName" to cleanFfName,
                "ffUid" to cleanFfUid,
                "freeFireUid" to cleanFfUid,
                "mobileNumber" to cleanMobile,
                "phone" to cleanMobile,
                "referralCode" to referralCode,
                "referralCodeUpper" to referralCode.uppercase(Locale.US),
                "referredBy" to "",
                "avatarUrl" to "",
                "kycStatus" to "not_submitted",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
                "ffNameLastChangedAt" to FieldValue.serverTimestamp()
            )
            try {
                if (snap == null) {
                    userRef.set(profile, SetOptions.merge()).await()
                } else {
                    userRef.set(profile).await()
                }
            } catch (firstWriteErr: Exception) {
                Log.w("TournamentRepo", "createRegisteredUserProfile set retry after token refresh: ${firstWriteErr.message}")
                try {
                    auth.currentUser?.getIdToken(true)?.await()
                } catch (_: Throwable) {}
                val minimalProfile = hashMapOf<String, Any>(
                    "userId" to userId,
                    "uid" to userId,
                    "email" to cleanEmail,
                    "fullName" to cleanFfName,
                    "ffName" to cleanFfName,
                    "freeFireName" to cleanFfName,
                    "ffUid" to cleanFfUid,
                    "freeFireUid" to cleanFfUid,
                    "mobileNumber" to cleanMobile,
                    "phone" to cleanMobile,
                    "referralCode" to referralCode,
                    "referralCodeUpper" to referralCode.uppercase(Locale.US),
                    "referredBy" to "",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                try {
                    userRef.set(minimalProfile, SetOptions.merge()).await()
                } catch (secondWriteErr: Exception) {
                    // Try backend Cloud Function fallback if external Firestore rules reject client create/merge
                    val backendSaved = tryCompleteRegistrationProfileViaBackend(
                        ffName = cleanFfName,
                        ffUid = cleanFfUid,
                        mobileNumber = cleanMobile,
                        referralCode = cleanAppliedRefCode
                    )
                    if (!backendSaved) {
                        throw secondWriteErr
                    }
                }
            }
            syncReferralCodeIndex(userId, referralCode, cleanFfName.ifBlank { "Player" })
        } else {
            val existingFfName = extractStringField(snap, "ffName", "freeFireName")
            val existingFfUid = extractStringField(snap, "ffUid", "freeFireUid")
            val existingMobile = extractStringField(snap, "mobileNumber", "phone")
            val existingRefCode = extractStringField(snap, "referralCode", "referral_code", "referCode")
            val patch = mutableMapOf<String, Any>()
            if (existingFfName.isBlank() && cleanFfName.isNotBlank()) {
                patch["ffName"] = cleanFfName
                patch["freeFireName"] = cleanFfName
                patch["fullName"] = cleanFfName
                patch["ffNameLastChangedAt"] = FieldValue.serverTimestamp()
            }
            if (existingFfUid.isBlank() && cleanFfUid.isNotBlank()) {
                recordFfUidRegistered(cleanFfUid, userId, throwOnConflict = true)
                patch["ffUid"] = cleanFfUid
                patch["freeFireUid"] = cleanFfUid
            }
            if (existingMobile.isBlank() && cleanMobile.isNotBlank()) {
                patch["mobileNumber"] = cleanMobile
                patch["phone"] = cleanMobile
            }
            if (existingRefCode.isBlank()) {
                patch["referralCode"] = referralCode
                patch["referralCodeUpper"] = referralCode.uppercase(Locale.US)
            } else if (snap.getString("referralCodeUpper").isNullOrBlank()) {
                patch["referralCodeUpper"] = existingRefCode.trim().uppercase(Locale.US)
            }
            if (patch.isNotEmpty()) {
                patch["updatedAt"] = FieldValue.serverTimestamp()
                userRef.set(patch, SetOptions.merge()).await()
            }
        }

        try {
            val walletRef = db.collection("wallets").document(userId)
            val walletSnap = walletRef.get().await()
            if (!walletSnap.exists()) {
                val initialWallet = hashMapOf(
                    "userId" to userId,
                    "mainBalance" to 0.0,
                    "bonusBalance" to 5.0,
                    "winningBalance" to 0.0,
                    "totalDeposited" to 0.0,
                    "totalWithdrawn" to 0.0,
                    "totalWon" to 0.0,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                walletRef.set(initialWallet).await()

                try {
                    val txRef = db.collection("transactions").document("welcome_$userId")
                    val txData = hashMapOf(
                        "userId" to userId,
                        "type" to "REFERRAL_BONUS",
                        "amount" to 5.0,
                        "balanceType" to "BONUS",
                        "title" to "Sign-up Bonus",
                        "description" to "₹5 Sign-up Bonus credited to wallet",
                        "status" to "SUCCESS",
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                    txRef.set(txData).await()
                } catch (txErr: Throwable) {
                    Log.w("TournamentRepo", "Welcome bonus tx seed notice: ${txErr.message}")
                }
            }
        } catch (walletErr: Throwable) {
            Log.w("TournamentRepo", "Wallet bootstrap notice (will retry on init): ${walletErr.message}")
        }

        if (cleanAppliedRefCode.isNotBlank()) {
            try {
                val applyRes = applyReferralCode(userId, cleanAppliedRefCode)
                if (applyRes.isFailure) {
                    val applyErr = applyRes.exceptionOrNull()
                    Log.w("TournamentRepo", "Registration referral apply notice: ${applyErr?.message}")
                    // Preserve valid-format referral code on user's own profile if cross-user rules blocked instant linking
                    if (isFirestorePermissionDenied(applyErr) ||
                        applyErr?.message?.contains("No player found", ignoreCase = true) == true
                    ) {
                        try {
                            userRef.set(
                                mapOf(
                                    "referredBy" to cleanAppliedRefCode,
                                    "updatedAt" to FieldValue.serverTimestamp()
                                ),
                                SetOptions.merge()
                            ).await()
                        } catch (_: Throwable) {}
                    }
                }
            } catch (refErr: Throwable) {
                Log.w("TournamentRepo", "Registration referral apply notice: ${refErr.message}")
            }
        }

        val isAdminEmail = cleanEmail.equals("allgaming95110@gmail.com", ignoreCase = true) ||
            cleanEmail.equals("moinbattlehelp@gmail.com", ignoreCase = true)
        if (isAdminEmail) {
            try {
                db.collection("admins").document(userId)
                    .set(mapOf("email" to cleanEmail, "role" to "admin", "createdAt" to FieldValue.serverTimestamp()))
                    .await()
            } catch (t: Throwable) {
                Log.w("TournamentRepo", "Admin doc seed notice: ${t.message}")
            }
        }

        recordEmailRegistered(cleanEmail)
        val persistedRefCode = snap?.let { extractStringField(it, "referralCode") }?.takeIf { it.isNotBlank() } ?: referralCode
        val persistedOwnerName = cleanFfName.ifBlank {
            snap?.let { extractStringField(it, "fullName", "name") }?.takeIf { it.isNotBlank() } ?: "Player"
        }
        syncReferralCodeIndex(userId, persistedRefCode, persistedOwnerName)
    }

    suspend fun recordMobileRegistered(
        mobileNumber: String,
        userId: String,
        throwOnConflict: Boolean = false
    ) {
        val cleanMobile = AuthValidation.sanitizeMobileInput(mobileNumber)
        if (cleanMobile.length != 10 || userId.isBlank()) return
        val hash = AuthValidation.hashMobileForRegistry(cleanMobile)
        val docRef = db.collection("mobile_registry").document(hash)
        var confirmedOwnedByCurrentUser = false
        try {
            val snap = try {
                docRef.get(Source.SERVER).await()
            } catch (e: CancellationException) {
                throw e
            } catch (serverErr: Exception) {
                val fsErr = serverErr as? FirebaseFirestoreException
                if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    throw serverErr
                }
                docRef.get().await()
            }
            if (snap.exists()) {
                val existingOwner = snap.getString("userId")?.trim().orEmpty()
                if (existingOwner.isNotBlank() && existingOwner != userId) {
                    if (throwOnConflict) {
                        throw IllegalStateException(
                            "This mobile number ($cleanMobile) is already registered with another account."
                        )
                    }
                    return
                }
                if (existingOwner == userId) {
                    confirmedOwnedByCurrentUser = true
                }
            } else {
                docRef.set(
                    mapOf(
                        "registered" to true,
                        "userId" to userId,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                confirmedOwnedByCurrentUser = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            if (throwOnConflict) throw e
            Log.w("TournamentRepo", "recordMobileRegistered conflict notice: ${e.message}")
            return
        } catch (t: Throwable) {
            val fsErr = t as? FirebaseFirestoreException
            if (throwOnConflict &&
                (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    fsErr?.code == FirebaseFirestoreException.Code.ALREADY_EXISTS)
            ) {
                try {
                    val verifySnap = docRef.get(Source.SERVER).await()
                    val existingOwner = verifySnap.getString("userId")?.trim().orEmpty()
                    if (verifySnap.exists() && (existingOwner.isBlank() || existingOwner != userId)) {
                        throw IllegalStateException(
                            "This mobile number ($cleanMobile) is already registered with another account."
                        )
                    }
                } catch (conflictErr: IllegalStateException) {
                    throw conflictErr
                } catch (_: Throwable) {}
            }
            Log.w("TournamentRepo", "recordMobileRegistered notice: ${t.message}")
        }

        // Secondary cloud lock in email_registry/{sha256("mobile:$cleanMobile")} so 1-account-per-mobile
        // is enforced cross-device even before mobile_registry rules are published in Firebase Console.
        try {
            val fallbackHash = AuthValidation.hashMobileFallbackForEmailRegistry(cleanMobile)
            val fallbackRef = db.collection("email_registry").document(fallbackHash)
            val fallbackSnap = try {
                fallbackRef.get(Source.SERVER).await()
            } catch (e: CancellationException) {
                throw e
            } catch (serverErr: Exception) {
                val fsErr = serverErr as? FirebaseFirestoreException
                if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    throw serverErr
                }
                fallbackRef.get().await()
            }
            if (fallbackSnap.exists() && fallbackSnap.getBoolean("registered") == true) {
                if (throwOnConflict && !confirmedOwnedByCurrentUser) {
                    throw IllegalStateException(
                        "This mobile number ($cleanMobile) is already registered with another account."
                    )
                }
            } else {
                fallbackRef.set(
                    mapOf(
                        "registered" to true,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            if (throwOnConflict) throw e
            Log.w("TournamentRepo", "recordMobileRegistered fallback conflict notice: ${e.message}")
        } catch (t: Throwable) {
            val fsErr = t as? FirebaseFirestoreException
            if (throwOnConflict && !confirmedOwnedByCurrentUser &&
                (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    fsErr?.code == FirebaseFirestoreException.Code.ALREADY_EXISTS)
            ) {
                try {
                    val verifyFallbackSnap = db.collection("email_registry")
                        .document(AuthValidation.hashMobileFallbackForEmailRegistry(cleanMobile))
                        .get(Source.SERVER)
                        .await()
                    if (verifyFallbackSnap.exists() && verifyFallbackSnap.getBoolean("registered") == true) {
                        throw IllegalStateException(
                            "This mobile number ($cleanMobile) is already registered with another account."
                        )
                    }
                } catch (conflictErr: IllegalStateException) {
                    throw conflictErr
                } catch (_: Throwable) {}
            }
            Log.w("TournamentRepo", "recordMobileRegistered email_registry fallback notice: ${t.message}")
        }
    }

    suspend fun recordFfUidRegistered(
        ffUid: String,
        userId: String,
        throwOnConflict: Boolean = false
    ) {
        val cleanFfUid = ffUid.trim().filter { it.isDigit() }
        if (cleanFfUid.length !in 10..13 || userId.isBlank()) return
        val hash = AuthValidation.hashFfUidForRegistry(cleanFfUid)
        if (hash.length != 64) return
        val docRef = db.collection("ffuid_registry").document(hash)
        var confirmedOwnedByCurrentUser = false
        try {
            val snap = try {
                docRef.get(Source.SERVER).await()
            } catch (e: CancellationException) {
                throw e
            } catch (serverErr: Exception) {
                val fsErr = serverErr as? FirebaseFirestoreException
                if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    throw serverErr
                }
                docRef.get().await()
            }
            if (snap.exists()) {
                val existingOwner = snap.getString("userId")?.trim().orEmpty()
                if (existingOwner.isBlank() || existingOwner != userId) {
                    if (throwOnConflict) {
                        throw IllegalStateException(
                            "This Free Fire UID ($cleanFfUid) is already registered with another account."
                        )
                    }
                    return
                }
                confirmedOwnedByCurrentUser = true
            } else {
                docRef.set(
                    mapOf(
                        "registered" to true,
                        "userId" to userId,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                confirmedOwnedByCurrentUser = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            if (throwOnConflict) throw e
            Log.w("TournamentRepo", "recordFfUidRegistered conflict notice: ${e.message}")
            return
        } catch (t: Throwable) {
            val fsErr = t as? FirebaseFirestoreException
            if (throwOnConflict &&
                (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    fsErr?.code == FirebaseFirestoreException.Code.ALREADY_EXISTS)
            ) {
                try {
                    val verifySnap = docRef.get(Source.SERVER).await()
                    val existingOwner = verifySnap.getString("userId")?.trim().orEmpty()
                    if (verifySnap.exists() && (existingOwner.isBlank() || existingOwner != userId)) {
                        throw IllegalStateException(
                            "This Free Fire UID ($cleanFfUid) is already registered with another account."
                        )
                    }
                } catch (conflictErr: IllegalStateException) {
                    throw conflictErr
                } catch (_: Throwable) {}
            }
            Log.w("TournamentRepo", "recordFfUidRegistered notice: ${t.message}")
        }

        // Secondary cloud lock in email_registry/{sha256("ffuid:$cleanFfUid")} so 1-account-per-FF-UID
        // stays enforced cross-device even if ffuid_registry was unavailable temporarily.
        try {
            val fallbackRef = db.collection("email_registry").document(hash)
            val fallbackSnap = try {
                fallbackRef.get(Source.SERVER).await()
            } catch (e: CancellationException) {
                throw e
            } catch (serverErr: Exception) {
                val fsErr = serverErr as? FirebaseFirestoreException
                if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    throw serverErr
                }
                fallbackRef.get().await()
            }
            if (fallbackSnap.exists() && fallbackSnap.getBoolean("registered") == true) {
                if (throwOnConflict && !confirmedOwnedByCurrentUser) {
                    throw IllegalStateException(
                        "This Free Fire UID ($cleanFfUid) is already registered with another account."
                    )
                }
            } else {
                fallbackRef.set(
                    mapOf(
                        "registered" to true,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            if (throwOnConflict) throw e
            Log.w("TournamentRepo", "recordFfUidRegistered fallback conflict notice: ${e.message}")
        } catch (t: Throwable) {
            val fsErr = t as? FirebaseFirestoreException
            if (throwOnConflict && !confirmedOwnedByCurrentUser &&
                (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    fsErr?.code == FirebaseFirestoreException.Code.ALREADY_EXISTS)
            ) {
                try {
                    val verifyFallbackSnap = db.collection("email_registry")
                        .document(hash)
                        .get(Source.SERVER)
                        .await()
                    if (verifyFallbackSnap.exists() && verifyFallbackSnap.getBoolean("registered") == true) {
                        throw IllegalStateException(
                            "This Free Fire UID ($cleanFfUid) is already registered with another account."
                        )
                    }
                } catch (conflictErr: IllegalStateException) {
                    throw conflictErr
                } catch (_: Throwable) {}
            }
            Log.w("TournamentRepo", "recordFfUidRegistered email_registry fallback notice: ${t.message}")
        }
    }

    suspend fun recordEmailRegistered(email: String) {
        val cleanEmail = AuthValidation.normalizeEmail(email)
        if (cleanEmail.isBlank()) return
        try {
            val hash = AuthValidation.hashEmailForRegistry(cleanEmail)
            val docRef = db.collection("email_registry").document(hash)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                docRef.set(
                    mapOf(
                        "registered" to true,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        } catch (t: Throwable) {
            Log.w("TournamentRepo", "recordEmailRegistered notice: ${t.message}")
        }
    }

    suspend fun isEmailRegisteredInRegistry(email: String): Boolean {
        val cleanEmail = AuthValidation.normalizeEmail(email)
        if (cleanEmail.isBlank()) return false
        return try {
            val hash = AuthValidation.hashEmailForRegistry(cleanEmail)
            val snap = db.collection("email_registry").document(hash).get().await()
            if (snap.exists() && (snap.getBoolean("registered") == true)) {
                return true
            }
            val userQuery = db.collection("users")
                .whereEqualTo("email", cleanEmail)
                .limit(1)
                .get()
                .await()
            !userQuery.isEmpty
        } catch (t: Throwable) {
            Log.w("TournamentRepo", "isEmailRegisteredInRegistry notice: ${t.message}")
            false
        }
    }

    suspend fun markEmailVerifiedIfNeeded(userId: String) {
        try {
            val userRef = db.collection("users").document(userId)
            val snap = userRef.get().await()
            if (snap.exists()) {
                val status = snap.getString("accountStatus").orEmpty()
                val verified = snap.getBoolean("emailVerified") ?: false
                if (status != "active" || !verified) {
                    userRef.update(
                        mapOf(
                            "accountStatus" to "active",
                            "emailVerified" to true,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
                val savedEmail = snap.getString("email").orEmpty()
                if (savedEmail.isNotBlank()) {
                    recordEmailRegistered(savedEmail)
                }
            }
        } catch (t: Throwable) {
            Log.w("TournamentRepo", "markEmailVerifiedIfNeeded notice: ${t.message}")
        }
    }

    fun parseWalletDocument(snapshot: DocumentSnapshot): Wallet {
        return try {
            val baseWallet = try {
                snapshot.toObject(Wallet::class.java)
            } catch (e: Exception) {
                Log.w("TournamentRepo", "Wallet toObject failed, building from raw fields: ${e.message}")
                null
            }
            val userId = snapshot.getString("userId") ?: snapshot.id
            // Strictly extract component balances without double-counting aggregate "balance"/"walletBalance"
            val (mainBal, winBal, bonusBal) = extractWalletBalanceBreakdown(snapshot)
            val depTot = extractNumberField(snapshot, "totalDeposited", "deposited")
            val withTot = extractNumberField(snapshot, "totalWithdrawn", "withdrawn")
            val wonTot = extractNumberField(snapshot, "totalWon", "won")

            if (baseWallet != null) {
                baseWallet.copy(
                    userId = if (baseWallet.userId.isNotBlank()) baseWallet.userId else userId,
                    mainBalance = mainBal,
                    bonusBalance = bonusBal,
                    winningBalance = winBal,
                    totalDeposited = if (baseWallet.totalDeposited > 0.0) baseWallet.totalDeposited else depTot,
                    totalWithdrawn = if (baseWallet.totalWithdrawn > 0.0) baseWallet.totalWithdrawn else withTot,
                    totalWon = if (baseWallet.totalWon > 0.0) baseWallet.totalWon else wonTot
                )
            } else {
                Wallet(
                    id = snapshot.id,
                    userId = userId,
                    mainBalance = mainBal,
                    bonusBalance = bonusBal,
                    winningBalance = winBal,
                    totalDeposited = depTot,
                    totalWithdrawn = withTot,
                    totalWon = wonTot,
                    updatedAt = extractSafeTimestamp(snapshot, "updatedAt")
                )
            }
        } catch (t: Throwable) {
            Log.e("TournamentRepo", "Error in parseWalletDocument fallback: ${t.message}", t)
            Wallet(
                id = snapshot.id,
                userId = snapshot.getString("userId") ?: snapshot.id
            )
        }
    }

    fun observeWallet(userId: String): Flow<Wallet?> = callbackFlow {
        val docRef = db.collection("wallets").document(userId)
        val listener = docRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "Error observing wallet (code=${error.code}): ${error.message}")
                // Close with error so ViewModel retries with refreshed auth token without wiping displayed balance to ₹0
                close(error)
                return@addSnapshotListener
            }
            try {
                if (snapshot != null && snapshot.exists()) {
                    val wallet = parseWalletDocument(snapshot)
                    trySend(wallet)
                } else {
                    trySend(Wallet(userId = userId))
                }
            } catch (t: Throwable) {
                Log.e("TournamentRepo", "Exception in observeWallet listener: ${t.message}", t)
            }
        }
        awaitClose { listener.remove() }
    }

    suspend fun ensureUserInitialized(userId: String, email: String, displayName: String = "") {
        try {
            val userRef = db.collection("users").document(userId)
            val userSnap = userRef.get().await()
            val isAdminEmail = email.equals("allgaming95110@gmail.com", ignoreCase = true) ||
                email.equals("moinbattlehelp@gmail.com", ignoreCase = true)

            if (!userSnap.exists()) {
                val referralCode = "MB" + (100000..999999).random()
                val profile = hashMapOf<String, Any>(
                    "userId" to userId,
                    "uid" to userId,
                    "email" to email,
                    "fullName" to displayName.ifBlank { if (isAdminEmail) "Moin Admin" else "Player" },
                    "ffName" to "",
                    "ffUid" to "",
                    "mobileNumber" to "",
                    "referralCode" to referralCode,
                    "referredBy" to "",
                    "avatarUrl" to "",
                    "kycStatus" to "not_submitted",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                userRef.set(profile).await()
                syncReferralCodeIndex(
                    userId = userId,
                    referralCode = referralCode,
                    ownerName = displayName.ifBlank { if (isAdminEmail) "Moin Admin" else "Player" }
                )
            } else {
                val existingRefCode = userSnap.getString("referralCode")?.trim().orEmpty()
                val existingName = userSnap.getString("ffName")?.takeIf { it.isNotBlank() }
                    ?: userSnap.getString("freeFireName")?.takeIf { it.isNotBlank() }
                    ?: userSnap.getString("fullName")?.takeIf { it.isNotBlank() }
                    ?: displayName.ifBlank { "Player" }
                if (existingRefCode.isNotBlank()) {
                    syncReferralCodeIndex(userId, existingRefCode, existingName)
                } else {
                    val generatedRefCode = "MB" + (100000..999999).random()
                    try {
                        userRef.update(
                            mapOf(
                                "referralCode" to generatedRefCode,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    } catch (_: Throwable) {}
                    syncReferralCodeIndex(userId, generatedRefCode, existingName)
                }
            }

            val walletRef = db.collection("wallets").document(userId)
            val walletSnap = walletRef.get().await()
            if (!walletSnap.exists()) {
                val initialWallet = hashMapOf(
                    "userId" to userId,
                    "mainBalance" to 0.0,
                    "bonusBalance" to 5.0,
                    "winningBalance" to 0.0,
                    "totalDeposited" to 0.0,
                    "totalWithdrawn" to 0.0,
                    "totalWon" to 0.0,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                walletRef.set(initialWallet).await()
            }

            if (isAdminEmail) {
                try {
                    val adminDoc = db.collection("admins").document(userId)
                    adminDoc.set(mapOf("email" to email, "role" to "admin", "updatedAt" to FieldValue.serverTimestamp())).await()
                } catch (e: Throwable) {
                    Log.w("TournamentRepo", "Admins record notice: ${e.message}")
                }
            }
        } catch (t: Throwable) {
            Log.w("TournamentRepo", "ensureUserInitialized notice: ${t.message}")
        }
    }

    // Helper for timestamps formatted as Timestamp, Number (epoch millis/seconds), Date or String
    private fun extractSafeTimestamp(
        doc: DocumentSnapshot,
        key: String,
        isDeadlineField: Boolean = false
    ): Timestamp? {
        return try {
            if (!doc.contains(key)) return null
            val value = doc.get(key) ?: return null
            MatchTimeHelper.parseAnyTimestamp(value, isDeadlineDateOnly = isDeadlineField)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Synchronizes the client's monotonic clock anchor with Firestore server time
     * so registration deadline validation never trusts a potentially wrong device clock.
     */
    suspend fun syncServerTimeMillis(
        uid: String? = auth.currentUser?.uid,
        forceRefresh: Boolean = false
    ): Long {
        if (!forceRefresh && MatchTimeHelper.isServerTimeRecentlySynced()) {
            return MatchTimeHelper.currentServerTimeMillis()
        }
        val activeUid = uid?.takeIf { it.isNotBlank() } ?: return MatchTimeHelper.currentServerTimeMillis()
        return try {
            val syncedMillis = withTimeoutOrNull(2500L) {
                val metaRef = db.collection("users")
                    .document(activeUid)
                    .collection("meta")
                    .document("clockSync")
                metaRef.set(
                    mapOf(
                        "serverTime" to FieldValue.serverTimestamp(),
                        "userId" to activeUid
                    )
                ).await()
                val snap = metaRef.get(Source.SERVER).await()
                snap.getTimestamp("serverTime")?.toDate()?.time
            }
            if (syncedMillis != null && syncedMillis > 0L) {
                MatchTimeHelper.updateServerTime(syncedMillis)
                Log.d("SERVER_CLOCK", "Synced server time IST=${MatchTimeHelper.formatIstDateTime(syncedMillis)} offsetMs=${MatchTimeHelper.getServerOffsetMillis()}")
                syncedMillis
            } else {
                MatchTimeHelper.currentServerTimeMillis()
            }
        } catch (t: Throwable) {
            Log.d("SERVER_CLOCK", "Clock sync skipped (${t.message}); using fallback clock")
            MatchTimeHelper.currentServerTimeMillis()
        }
    }

    // -------------------------------------------------------------
    // TOURNAMENTS (SYNCHRONIZED WITH ADMIN WEB & LEGACY SCHEMAS)
    // -------------------------------------------------------------
    fun normalizeMatchData(doc: DocumentSnapshot): Tournament {
        val rawId = doc.id
        val rawTitle = doc.getString("title")
            ?: doc.getString("name")
            ?: doc.getString("matchName")
            ?: doc.getString("match_name")
            ?: doc.getString("tournamentName")
            ?: doc.getString("tournament_name")
            ?: "Match #$rawId"

        val rawGameMode = doc.getString("gameMode")
            ?: doc.getString("game_mode")
            ?: doc.getString("gamemode")
            ?: doc.getString("matchMode")
            ?: doc.getString("match_mode")
            ?: doc.getString("mode")
            ?: ""

        val rawMatchType = doc.getString("matchType")
            ?: doc.getString("match_type")
            ?: doc.getString("matchtype")
            ?: ""

        val rawFormat = doc.getString("format")
            ?: doc.getString("matchFormat")
            ?: doc.getString("match_format")
            ?: doc.getString("teamFormat")
            ?: doc.getString("team_format")
            ?: doc.getString("teamSize")
            ?: ""

        val rawCategory = doc.getString("category")
            ?: doc.getString("type")
            ?: ""

        val map = doc.getString("map")
            ?: doc.getString("mapName")
            ?: doc.getString("map_name")
            ?: "Bermuda"

        val combined = "${rawCategory.lowercase(Locale.US)} ${rawMatchType.lowercase(Locale.US)} ${rawGameMode.lowercase(Locale.US)} ${rawFormat.lowercase(Locale.US)}"
        val isClashSquad = combined.contains("clash") ||
            combined.contains("cs ") ||
            combined.endsWith("cs") ||
            rawCategory.trim().lowercase(Locale.US).startsWith("cs")
        val isLoneWolf = combined.contains("lone") || combined.contains("wolf")
        val isBR = combined.contains("br") || combined.contains("battle") || combined.contains("full map")

        val resolvedCategory = when {
            isClashSquad -> {
                when {
                    combined.contains("1vs1") || combined.contains("1v1") || rawFormat == "1" || rawMatchType == "1" -> "Clash Squad 1vs1"
                    combined.contains("2vs2") || combined.contains("2v2") || rawFormat == "2" || rawMatchType == "2" -> "Clash Squad 2vs2"
                    combined.contains("4vs4") || combined.contains("4v4") || rawFormat == "4" || rawMatchType == "4" || combined.contains("squad") -> "Clash Squad 4vs4"
                    else -> "Clash Squad 2vs2"
                }
            }
            isLoneWolf -> {
                when {
                    combined.contains("2vs2") || combined.contains("2v2") || rawFormat == "2" || rawMatchType == "2" -> "Lone Wolf 2vs2"
                    else -> "Lone Wolf 1vs1"
                }
            }
            isBR -> {
                when {
                    combined.contains("solo") || combined.contains("1vs1") || combined.contains("1v1") -> "BR Full Map Solo"
                    combined.contains("duo") || combined.contains("2vs2") || combined.contains("2v2") -> "BR Full Map Duos"
                    else -> "BR Full Map Squads"
                }
            }
            rawCategory.equals("Solo", ignoreCase = true) || rawFormat.equals("Solo", ignoreCase = true) -> "BR Full Map Solo"
            rawCategory.equals("Duo", ignoreCase = true) || rawCategory.equals("Duos", ignoreCase = true) || rawFormat.equals("Duo", ignoreCase = true) -> "BR Full Map Duos"
            rawCategory.equals("Squad", ignoreCase = true) || rawCategory.equals("Squads", ignoreCase = true) || rawFormat.equals("Squad", ignoreCase = true) -> "BR Full Map Squads"
            rawCategory.equals("Clash Squad 1vs1", ignoreCase = true) || rawCategory.equals("CS 1vs1", ignoreCase = true) -> "Clash Squad 1vs1"
            rawCategory.equals("Clash Squad 2vs2", ignoreCase = true) || rawCategory.equals("CS 2vs2", ignoreCase = true) -> "Clash Squad 2vs2"
            rawCategory.equals("Clash Squad 4vs4", ignoreCase = true) || rawCategory.equals("CS 4vs4", ignoreCase = true) -> "Clash Squad 4vs4"
            rawCategory.equals("Lone Wolf 1vs1", ignoreCase = true) -> "Lone Wolf 1vs1"
            rawCategory.equals("Lone Wolf 2vs2", ignoreCase = true) -> "Lone Wolf 2vs2"
            rawCategory.equals("BR Full Map Solo", ignoreCase = true) -> "BR Full Map Solo"
            rawCategory.equals("BR Full Map Duos", ignoreCase = true) -> "BR Full Map Duos"
            rawCategory.equals("BR Full Map Squads", ignoreCase = true) -> "BR Full Map Squads"
            rawCategory.isNotBlank() -> rawCategory
            rawMatchType.isNotBlank() -> rawMatchType
            else -> "BR Full Map Squads"
        }

        val posterUrl = doc.getString("posterUrl")
            ?: doc.getString("imageUrl")
            ?: doc.getString("banner")
            ?: ""

        fun parseOptionalBooleanField(vararg keys: String): Boolean? {
            for (key in keys) {
                if (doc.contains(key)) {
                    val v = doc.get(key) ?: continue
                    when (v) {
                        is Boolean -> return v
                        is Number -> return v.toInt() != 0
                        is String -> {
                            val s = v.trim().lowercase(Locale.US)
                            if (s.isEmpty()) continue
                            if (s in listOf("true", "1", "yes", "open", "enabled", "active", "published")) return true
                            if (s in listOf("false", "0", "no", "closed", "disabled", "inactive", "unpublished")) return false
                        }
                    }
                }
            }
            return null
        }

        fun parseBooleanField(vararg keys: String, default: Boolean): Boolean {
            return parseOptionalBooleanField(*keys) ?: default
        }

        fun parseNumber(vararg keys: String, default: Int = 0): Int {
            for (key in keys) {
                if (doc.contains(key)) {
                    val value = doc.get(key)
                    when (value) {
                        is Number -> return value.toInt()
                        is String -> {
                            val cleaned = value
                                .replace("₹", "")
                                .replace("Rs.", "", ignoreCase = true)
                                .replace("Rs", "", ignoreCase = true)
                                .replace("INR", "", ignoreCase = true)
                                .replace("/-", "")
                                .replace(",", "")
                                .trim()
                            val numericMatch = Regex("[0-9]+(?:\\.[0-9]+)?").find(cleaned)?.value
                            val parsed = numericMatch?.toDoubleOrNull()?.toInt()
                            if (parsed != null) return parsed
                        }
                    }
                }
            }
            return default
        }

        fun parsePositiveNumber(vararg keys: String, default: Int = 48): Int {
            for (key in keys) {
                if (doc.contains(key)) {
                    val value = doc.get(key)
                    when (value) {
                        is Number -> {
                            val num = value.toInt()
                            if (num >= 1) return num
                        }
                        is String -> {
                            val cleaned = value
                                .replace("₹", "")
                                .replace("Rs.", "", ignoreCase = true)
                                .replace("Rs", "", ignoreCase = true)
                                .replace("INR", "", ignoreCase = true)
                                .replace("/-", "")
                                .replace(",", "")
                                .trim()
                            val numericMatch = Regex("[0-9]+(?:\\.[0-9]+)?").find(cleaned)?.value
                            val parsed = numericMatch?.toDoubleOrNull()?.toInt()
                            if (parsed != null && parsed >= 1) return parsed
                        }
                    }
                }
            }
            return default
        }

        fun firstNonBlankAny(vararg keys: String): Any? {
            for (key in keys) {
                if (!doc.contains(key)) continue
                val value = doc.get(key) ?: continue
                if (value is String) {
                    val trimmed = value.trim()
                    if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true) || trimmed.equals("undefined", ignoreCase = true)) {
                        continue
                    }
                }
                return value
            }
            return null
        }

        fun firstNonBlankString(vararg keys: String): String? {
            for (key in keys) {
                if (!doc.contains(key)) continue
                val s = doc.getString(key)?.trim() ?: continue
                if (s.isNotEmpty() && !s.equals("null", ignoreCase = true) && !s.equals("undefined", ignoreCase = true)) {
                    return s
                }
            }
            return null
        }

        fun parseFirstTimestamp(keys: List<String>, isDeadlineField: Boolean = false): Timestamp? {
            for (key in keys) {
                val ts = extractSafeTimestamp(doc, key, isDeadlineField = isDeadlineField)
                if (ts != null) return ts
            }
            return null
        }

        val matchStartTs = parseFirstTimestamp(
            listOf(
                "matchStartTime",
                "match_start_time",
                "startAt",
                "start_at",
                "startTime",
                "start_time",
                "startDateTime",
                "start_date_time",
                "matchDateTime",
                "match_date_time",
                "matchTimestamp",
                "scheduledTimestamp",
                "scheduledAt",
                "scheduled_at",
                "scheduledDateTime",
                "scheduled_date_time",
                "scheduledTime",
                "startTimestamp",
                "start_timestamp",
                "dateTime"
            )
        )

        val registrationDeadlineTs = parseFirstTimestamp(
            listOf(
                "registrationDeadline",
                "registration_deadline",
                "regDeadline",
                "reg_deadline",
                "registrationCloseAt",
                "registration_close_at",
                "regCloseAt",
                "closeAt",
                "close_at",
                "deadline",
                "registrationEnd",
                "registrationEndTime",
                "closeTime",
                "closingTime",
                "lastDate"
            ),
            isDeadlineField = true
        )

        // Date extraction in Asia/Kolkata (IST) — skips empty strings before falling back
        val matchDate = run {
            val rawDate = firstNonBlankAny(
                "matchDate",
                "match_date",
                "date",
                "scheduleDate",
                "schedule_date",
                "startDate",
                "start_date",
                "startAt",
                "start_at",
                "scheduledAt",
                "scheduled_at",
                "matchStartTime",
                "match_start_time",
                "matchDateTime",
                "match_date_time",
                "startTime",
                "start_time",
                "dateTime"
            )
            when (rawDate) {
                is Timestamp -> MatchTimeHelper.formatIstDate(rawDate.toDate().time)
                is Number -> {
                    val ms = MatchTimeHelper.parseAnyTimestampMillis(rawDate)
                    if (ms != null) MatchTimeHelper.formatIstDate(ms) else "Today"
                }
                is java.util.Date -> MatchTimeHelper.formatIstDate(rawDate.time)
                is String -> {
                    val s = rawDate.trim()
                    if (s.contains("T") || s.endsWith("Z") || s.contains(":")) {
                        val ms = MatchTimeHelper.parseAnyTimestampMillis(s)
                        if (ms != null) MatchTimeHelper.formatIstDate(ms) else s
                    } else {
                        s.ifBlank { "Today" }
                    }
                }
                else -> if (matchStartTs != null) MatchTimeHelper.formatIstDate(matchStartTs.toDate().time) else "Today"
            }
        }

        // Time extraction in Asia/Kolkata (IST) — skips empty strings before falling back
        val matchTime = run {
            val rawTime = firstNonBlankAny(
                "matchTime",
                "match_time",
                "time",
                "scheduleTime",
                "schedule_time",
                "startAt",
                "start_at",
                "scheduledAt",
                "scheduled_at",
                "matchStartTime",
                "match_start_time",
                "matchDateTime",
                "match_date_time",
                "startTime",
                "start_time",
                "dateTime"
            )
            when (rawTime) {
                is Timestamp -> MatchTimeHelper.formatIstTime(rawTime.toDate().time)
                is Number -> {
                    val ms = MatchTimeHelper.parseAnyTimestampMillis(rawTime)
                    if (ms != null) MatchTimeHelper.formatIstTime(ms) else "TBA"
                }
                is java.util.Date -> MatchTimeHelper.formatIstTime(rawTime.time)
                is String -> {
                    val s = rawTime.trim()
                    if (s.contains("T") || s.endsWith("Z") || s.matches(Regex("^\\d{1,4}[-/.]\\d{1,2}[-/.]\\d{1,4}[,\\s]+.*\\d{1,2}[:.]\\d{2}.*"))) {
                        val ms = MatchTimeHelper.parseAnyTimestampMillis(s)
                        if (ms != null) MatchTimeHelper.formatIstTime(ms) else s
                    } else {
                        s.ifBlank { "TBA" }
                    }
                }
                else -> if (matchStartTs != null) MatchTimeHelper.formatIstTime(matchStartTs.toDate().time) else "TBA"
            }
        }

        val entryFee = parseNumber(
            "entryFee", "entry_fee", "fee", "price", "matchFee", "match_fee", "joinFee", "join_fee",
            "entryAmount", "entry_amount",
            default = 0
        )
        val prizePool = parseNumber(
            "prizePool", "prize_pool", "matchPrize", "match_prize",
            "prize", "pool", "totalPrize", "totalPrizePool", "winningPrize", "winning_prize",
            default = 0
        )
        val explicitPerKillReward = parseNumber(
            "perKillReward", "per_kill_reward", "perKill", "per_kill",
            "killReward", "kill_reward", "killPrize", "kill_prize",
            "perKillPrize", "per_kill_prize", "rewardPerKill", "reward_per_kill",
            "perKillRate", "per_kill_rate", "killRate", "kill_rate",
            "killPrice", "perKillPrice",
            default = 0
        )
        val booyahKeys = listOf(
            "booyahPrize", "booyah_prize", "booyahReward", "booyah_reward",
            "booyah", "booyahAmount", "booyah_amount",
            "winnerPrize", "winner_prize", "firstPrize", "first_prize", "rank1Prize"
        )
        val hasExplicitBooyah = booyahKeys.any { key -> doc.get(key) != null }
        val explicitBooyahPrize = parseNumber(
            "booyahPrize", "booyah_prize", "booyahReward", "booyah_reward",
            "booyah", "booyahAmount", "booyah_amount",
            "winnerPrize", "winner_prize", "firstPrize", "first_prize", "rank1Prize",
            default = 0
        ).coerceAtLeast(0)
        val totalSlots = parsePositiveNumber("totalSlots", "total_slots", "slots", "maxSlots", "max_slots", "capacity", "maxPlayers", "max_players", default = 48)
        val perKillReward = if (explicitPerKillReward > 0) {
            explicitPerKillReward
        } else {
            TournamentPrizeCalculator.calculateAutoPerKill(prizePool, totalSlots)
        }
        val booyahPrize = if (hasExplicitBooyah) {
            explicitBooyahPrize
        } else {
            prizePool.coerceAtLeast(0)
        }
        val explicitBooyahEnabled = listOf(
            "booyahEnabled", "booyah_enabled", "showBooyah", "show_booyah",
            "isBooyahEnabled", "booyahActive"
        ).firstNotNullOfOrNull { key ->
            when (val raw = doc.get(key)) {
                is Boolean -> raw
                is Number -> raw.toInt() != 0
                is String -> when (raw.trim().lowercase(Locale.US)) {
                    "true", "1", "yes", "enabled", "on" -> true
                    "false", "0", "no", "disabled", "off" -> false
                    else -> null
                }
                else -> null
            }
        }
        val explicitBooyahDisabled = listOf("booyahDisabled", "booyah_disabled").firstNotNullOfOrNull { key ->
            doc.get(key) as? Boolean
        }
        val booyahEnabled = when {
            explicitBooyahEnabled != null -> explicitBooyahEnabled
            explicitBooyahDisabled != null -> !explicitBooyahDisabled
            else -> true
        }
        val cutoffMinutes = parseNumber(
            "registrationCutoffMinutes",
            "registration_cutoff_minutes",
            "cutoffMinutes",
            "cutoff_minutes",
            "regCutoffMinutes",
            "closeBeforeMinutes",
            default = 0
        ).coerceAtLeast(0)

        fun parseMapNumber(map: Map<*, *>, vararg keys: String): Double {
            for (k in keys) {
                val v = map[k] ?: continue
                when (v) {
                    is Number -> return v.toDouble()
                    is String -> {
                        val cleaned = v.trim().replace("₹", "").replace("Rs.", "", ignoreCase = true)
                            .replace("Rs", "", ignoreCase = true).replace(",", "").trim()
                        cleaned.toDoubleOrNull()?.let { return it }
                    }
                }
            }
            return 0.0
        }

        fun parseMapBool(map: Map<*, *>, vararg keys: String): Boolean {
            for (k in keys) {
                val v = map[k] ?: continue
                when (v) {
                    is Boolean -> return v
                    is Number -> return v.toInt() != 0
                    is String -> {
                        val s = v.trim().lowercase(Locale.US)
                        if (s in listOf("true", "1", "yes", "paid", "completed", "approved", "winner", "success", "credited")) return true
                        if (s in listOf("false", "0", "no", "unpaid", "rejected")) return false
                    }
                }
            }
            return false
        }

        val docUpdatedTs = extractSafeTimestamp(doc, "paidAt")
            ?: extractSafeTimestamp(doc, "resultDeclaredAt")
            ?: extractSafeTimestamp(doc, "completedAt")
            ?: extractSafeTimestamp(doc, "updatedAt")
            ?: extractSafeTimestamp(doc, "createdAt")

        val embeddedResultsByKey = LinkedHashMap<String, VerifiedWinning>()
        fun upsertEmbeddedResult(
            uid: String,
            ffName: String,
            ffUid: String,
            avatarUrl: String,
            prize: Double,
            kills: Int,
            isPaidOrWinner: Boolean,
            entryTs: Timestamp?,
            killPrize: Double = 0.0,
            booyahPrize: Double = 0.0,
            rank: Int = 0
        ) {
            if (prize <= 0.0 && kills <= 0 && !isPaidOrWinner) return
            val resolvedUid = uid.trim().ifBlank { ffUid.trim() }.ifBlank { ffName.trim() }
            if (resolvedUid.isBlank()) return
            val key = "${rawId}_${resolvedUid.lowercase(Locale.US)}"
            val existing = embeddedResultsByKey[key]
            val finalKillPrize = maxOf(killPrize, existing?.killPrize ?: 0.0)
            val finalBooyahPrize = maxOf(booyahPrize, existing?.booyahPrize ?: 0.0)
            val finalPrize = maxOf(prize, existing?.amount ?: 0.0)
            val finalKills = TournamentPrizeCalculator.resolveEffectiveKills(
                explicitKills = maxOf(kills, existing?.kills ?: 0),
                totalAmount = finalPrize,
                killPrize = finalKillPrize,
                booyahPrize = finalBooyahPrize,
                perKillRate = perKillReward.toDouble()
            )
            val finalRank = when {
                rank > 0 -> rank
                (existing?.rank ?: 0) > 0 -> existing?.rank ?: 0
                else -> 0
            }
            embeddedResultsByKey[key] = VerifiedWinning(
                id = "embedded_${rawId}_$resolvedUid",
                userId = uid.trim().ifBlank { existing?.userId.orEmpty() },
                ffName = ffName.trim().ifBlank { existing?.ffName.orEmpty() },
                ffUid = ffUid.trim().ifBlank { existing?.ffUid.orEmpty() },
                avatarUrl = avatarUrl.trim().ifBlank { existing?.avatarUrl.orEmpty() },
                tournamentId = rawId,
                tournamentTitle = rawTitle,
                amount = finalPrize,
                kills = finalKills,
                perKillRate = perKillReward.toDouble(),
                status = "approved",
                createdAt = entryTs ?: existing?.createdAt ?: docUpdatedTs,
                killPrize = finalKillPrize,
                booyahPrize = finalBooyahPrize,
                isBooyah = finalBooyahPrize > 0.0 || existing?.isBooyah == true,
                rank = finalRank
            )
        }

        val occupiedSlotsMap = mutableMapOf<String, MatchSlotOccupant>()
        val rawOccupied = doc.get("occupiedSlots") ?: doc.get("slotsMap") ?: doc.get("slotOccupants")
        if (rawOccupied is Map<*, *>) {
            for ((key, value) in rawOccupied) {
                val slotStr = key?.toString()?.trim() ?: continue
                val valueMap = value as? Map<*, *> ?: continue
                val keySlotNum = slotStr.toIntOrNull()
                    ?: slotStr.filter { it.isDigit() }.toIntOrNull()
                val fieldSlotNum = (valueMap["slotNumber"] ?: valueMap["selectedSlot"] ?: valueMap["slot"])
                    ?.toString()?.trim()?.toIntOrNull()
                val slotNum = (keySlotNum?.takeIf { it > 0 } ?: fieldSlotNum?.takeIf { it > 0 }) ?: continue
                val normalizedSlotKey = slotNum.toString()
                val uid = (valueMap["userId"] ?: valueMap["uid"] ?: valueMap["playerId"])?.toString()?.trim() ?: ""
                val ingameName = (valueMap["ingameName"]
                    ?: valueMap["ffName"]
                    ?: valueMap["freeFireName"]
                    ?: valueMap["userName"]
                    ?: valueMap["playerName"]
                    ?: valueMap["name"])?.toString()?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: "Player $slotNum"
                val ffUid = (valueMap["ffUid"] ?: valueMap["freeFireUid"] ?: valueMap["gameUid"] ?: valueMap["playerUid"])?.toString()?.trim() ?: ""
                val tm = valueMap["teamMembers"]?.toString() ?: ""
                val joinedAt = MatchTimeHelper.parseAnyTimestamp(valueMap["joinedAt"])
                val rawSlotKills = parseMapNumber(
                    valueMap,
                    "kills", "kill", "approvedKills", "totalKills", "killCount", "matchKills", "playerKills",
                    "numKills", "killsCount", "elims", "eliminations", "frags",
                    "kill_count", "approved_kills", "total_kills"
                ).toInt()
                val slotExplicitPrize = parseMapNumber(
                    valueMap,
                    "totalPrize", "totalWinnings", "totalEarnings", "matchEarnings",
                    "prize", "prizeWon", "prizeAmount", "prizeMoney", "cashPrize",
                    "matchPrize", "amount", "winning", "winAmount", "winningAmount", "earnings",
                    "reward", "rewardAmount", "paidAmount", "payout", "winnings", "totalWon", "rewardCredited"
                )
                val slotKillPrize = parseMapNumber(
                    valueMap,
                    "killPrize", "killReward", "killAmount", "killsPrize", "killEarnings", "kill_prize"
                )
                val slotBooyahPrize = parseMapNumber(
                    valueMap,
                    "booyahPrize", "booyahReward", "booyahAmount", "booyahBonus",
                    "rankPrize", "positionPrize", "placementPrize", "winPrize", "winnerPrize",
                    "booyah_prize", "rank_prize", "position_prize", "placement_prize"
                )
                val slotPrize = TournamentPrizeCalculator.resolveCombinedMatchPrize(
                    explicitTotalAmount = slotExplicitPrize,
                    killPrize = slotKillPrize,
                    booyahPrize = slotBooyahPrize,
                    kills = rawSlotKills,
                    perKillRate = perKillReward.toDouble()
                )
                val slotKills = TournamentPrizeCalculator.resolveEffectiveKills(
                    explicitKills = rawSlotKills,
                    totalAmount = slotPrize,
                    killPrize = slotKillPrize,
                    booyahPrize = slotBooyahPrize,
                    perKillRate = perKillReward.toDouble()
                )
                val slotRank = parseMapNumber(
                    valueMap,
                    "rank", "position", "placement", "matchRank", "place", "number", "rankNumber"
                ).toInt().coerceAtLeast(0)
                val slotPaid = parseMapBool(
                    valueMap,
                    "isPaid", "paid", "rewardPaid", "prizePaid", "status", "paymentStatus", "resultStatus", "payoutStatus"
                ) || slotPrize > 0.0
                val slotTs = MatchTimeHelper.parseAnyTimestamp(
                    valueMap["paidAt"] ?: valueMap["updatedAt"] ?: valueMap["completedAt"] ?: valueMap["verifiedAt"]
                ) ?: docUpdatedTs
                occupiedSlotsMap[normalizedSlotKey] = MatchSlotOccupant(
                    slotNumber = slotNum,
                    userId = uid,
                    ingameName = ingameName,
                    ffUid = ffUid,
                    teamMembers = tm,
                    kills = slotKills,
                    prizeWon = slotPrize,
                    isPaid = slotPaid,
                    joinedAt = joinedAt
                )
                upsertEmbeddedResult(
                    uid = uid,
                    ffName = ingameName,
                    ffUid = ffUid,
                    avatarUrl = (valueMap["avatarUrl"] ?: valueMap["avatar"])?.toString().orEmpty(),
                    prize = slotPrize,
                    kills = slotKills,
                    isPaidOrWinner = slotPaid,
                    entryTs = slotTs,
                    killPrize = slotKillPrize,
                    booyahPrize = slotBooyahPrize,
                    rank = slotRank
                )
            }
        }

        val participantsList = (doc.get("participants") as? List<*>) ?: emptyList<Any>()
        val resultContainerKeys = listOf(
            "results", "matchResults", "match_results", "winners", "payouts",
            "standings", "leaderboard", "rankings", "participants", "players", "joinedPlayers"
        )
        for (cKey in resultContainerKeys) {
            if (!doc.contains(cKey)) continue
            val rawContainer = doc.get(cKey) ?: continue
            val mapEntries: List<Map<*, *>> = when (rawContainer) {
                is List<*> -> rawContainer.mapNotNull { it as? Map<*, *> }
                is Map<*, *> -> rawContainer.entries.mapNotNull { (k, v) ->
                    when (v) {
                        is Map<*, *> -> {
                            if (v["userId"] == null && v["uid"] == null && k is String && k.isNotBlank()) {
                                val copy = HashMap<Any?, Any?>(v)
                                copy["userId"] = k
                                copy
                            } else {
                                v
                            }
                        }
                        is Number -> mapOf("userId" to (k?.toString().orEmpty()), "amount" to v.toDouble(), "isPaid" to true)
                        else -> null
                    }
                }
                else -> emptyList()
            }
            for (entry in mapEntries) {
                val uid = (entry["userId"] ?: entry["uid"] ?: entry["playerId"] ?: entry["winnerId"] ?: entry["id"])?.toString()?.trim().orEmpty()
                val ffName = (entry["ffName"] ?: entry["freeFireName"] ?: entry["ingameName"] ?: entry["userName"] ?: entry["playerName"] ?: entry["name"] ?: entry["fullName"])?.toString()?.trim().orEmpty()
                val ffUid = (entry["ffUid"] ?: entry["freeFireUid"] ?: entry["gameUid"] ?: entry["playerUid"])?.toString()?.trim().orEmpty()
                val avatarUrl = (entry["avatarUrl"] ?: entry["avatar"] ?: entry["photoUrl"])?.toString()?.trim().orEmpty()
                val rawKills = parseMapNumber(
                    entry,
                    "kills", "kill", "approvedKills", "totalKills", "killCount", "matchKills", "playerKills",
                    "numKills", "killsCount", "elims", "eliminations", "frags",
                    "kill_count", "approved_kills", "total_kills"
                ).toInt()
                val explicitPrize = parseMapNumber(
                    entry,
                    "totalPrize", "totalWinnings", "totalEarnings", "matchEarnings",
                    "prize", "prizeWon", "prizeAmount", "prizeMoney", "cashPrize",
                    "matchPrize", "amount", "winning", "winAmount", "winningAmount", "earnings",
                    "reward", "rewardAmount", "paidAmount", "payout", "winnings", "totalWon", "rewardCredited"
                )
                val entryKillPrize = parseMapNumber(
                    entry,
                    "killPrize", "killReward", "killAmount", "killsPrize", "killEarnings", "kill_prize"
                )
                val entryBooyahPrize = parseMapNumber(
                    entry,
                    "booyahPrize", "booyahReward", "booyahAmount", "booyahBonus",
                    "rankPrize", "positionPrize", "placementPrize", "winPrize", "winnerPrize",
                    "booyah_prize", "rank_prize", "position_prize", "placement_prize"
                )
                val prize = TournamentPrizeCalculator.resolveCombinedMatchPrize(
                    explicitTotalAmount = explicitPrize,
                    killPrize = entryKillPrize,
                    booyahPrize = entryBooyahPrize,
                    kills = rawKills,
                    perKillRate = perKillReward.toDouble()
                )
                val kills = TournamentPrizeCalculator.resolveEffectiveKills(
                    explicitKills = rawKills,
                    totalAmount = prize,
                    killPrize = entryKillPrize,
                    booyahPrize = entryBooyahPrize,
                    perKillRate = perKillReward.toDouble()
                )
                val entryRank = parseMapNumber(
                    entry,
                    "rank", "position", "placement", "matchRank", "place", "number", "rankNumber"
                ).toInt().coerceAtLeast(0)
                val isPaid = parseMapBool(
                    entry,
                    "isPaid", "paid", "rewardPaid", "prizePaid", "status", "paymentStatus", "resultStatus", "payoutStatus"
                ) || prize > 0.0 || cKey in listOf("results", "matchResults", "match_results", "winners", "payouts", "standings", "leaderboard", "rankings")
                val entryTs = MatchTimeHelper.parseAnyTimestamp(
                    entry["paidAt"] ?: entry["verifiedAt"] ?: entry["completedAt"] ?: entry["updatedAt"] ?: entry["createdAt"] ?: entry["timestamp"]
                ) ?: docUpdatedTs
                upsertEmbeddedResult(
                    uid = uid,
                    ffName = ffName,
                    ffUid = ffUid,
                    avatarUrl = avatarUrl,
                    prize = prize,
                    kills = kills,
                    isPaidOrWinner = isPaid,
                    entryTs = entryTs,
                    killPrize = entryKillPrize,
                    booyahPrize = entryBooyahPrize,
                    rank = entryRank
                )
            }
        }
        val explicitJoinedSlots = maxOf(
            parseNumber("joinedSlots", default = 0),
            parseNumber("joined_slots", default = 0),
            parseNumber("joined", default = 0),
            parseNumber("joinedCount", default = 0),
            parseNumber("joined_count", default = 0),
            parseNumber("currentPlayers", default = 0),
            parseNumber("current_players", default = 0),
            parseNumber("registeredCount", default = 0),
            parseNumber("registered_count", default = 0)
        )
        val joinedSlots = maxOf(explicitJoinedSlots, occupiedSlotsMap.size, participantsList.size)

        val roomId = (firstNonBlankString("roomId", "room_id", "roomID") ?: "").trim()
        val roomPassword = (firstNonBlankString("roomPassword", "room_password", "password") ?: "").trim()
        val roomIdLower = roomId.lowercase(Locale.US)
        val hasRealRoomId = roomId.isNotBlank() &&
            roomIdLower !in setOf("tba", "-", "n/a", "na", "none", "null", "pending", "not released", "coming soon", "not set", "wait", "not available", "0") &&
            !roomIdLower.contains("coming soon") &&
            !roomIdLower.contains("15 min") &&
            !roomIdLower.contains("not released")
        val rawRoomReleased = parseBooleanField("roomReleased", "room_released", "isRoomReleased", "is_room_released", default = hasRealRoomId)

        val rawTourStatus = (firstNonBlankString("tournamentStatus", "tournament_status") ?: "").trim()
        val rawStatus = (
            firstNonBlankString("status", "matchStatus", "match_status", "tournamentStatus", "tournament_status", "state")
                ?: "upcoming"
            ).lowercase(Locale.US).trim()

        val status = when (rawStatus) {
            "live", "ongoing", "started", "running", "in_progress" -> "live"
            "active" -> if (rawRoomReleased && hasRealRoomId) "live" else "upcoming"
            "completed", "finished", "ended", "done", "paid" -> "completed"
            "cancelled", "canceled" -> "cancelled"
            else -> "upcoming"
        }
        val roomReleased = rawRoomReleased || (status == "live" && hasRealRoomId)

        val isPublished = parseBooleanField("isPublished", "is_published", "published", default = true)
        val hiddenFlag = parseBooleanField("hidden", "isHidden", "is_hidden", default = false)
        val visibleFlag = parseBooleanField("visible", "isVisible", "is_visible", default = true)
        val visible = !hiddenFlag && visibleFlag
        val activeFlag = parseBooleanField("active", "isActive", "is_active", default = true)

        val rawRegStatusStr = (firstNonBlankString("registrationStatus", "registration_status") ?: "").trim()
        val explicitClosed = parseOptionalBooleanField(
            "registrationClosed", "registration_closed", "isRegistrationClosed", "is_registration_closed", "regClosed"
        )
        val explicitRegOpen = parseOptionalBooleanField(
            "isRegistrationOpen", "is_registration_open", "registrationOpen", "registration_open", "regOpen"
        )
        val regStatusLower = rawRegStatusStr.lowercase(Locale.US)
        val regOpen = when {
            rawStatus == "closed" -> false
            explicitClosed != null -> !explicitClosed
            regStatusLower.isNotBlank() -> regStatusLower !in listOf("closed", "disabled", "false", "0", "ended", "close")
            explicitRegOpen != null -> explicitRegOpen
            else -> true
        }

        val rules = doc.getString("rules")
            ?: "Emulators not allowed. Hackers will be permanently banned. Room credentials released 15 mins before match start."

        val normalizedModeCheck = "$resolvedCategory $rawMatchType $rawGameMode $rawFormat".lowercase(Locale.US)
        val isCsOrLoneWolf = normalizedModeCheck.contains("clash") ||
            normalizedModeCheck.contains("cs ") ||
            normalizedModeCheck.endsWith("cs") ||
            resolvedCategory.trim().lowercase(Locale.US).startsWith("cs") ||
            normalizedModeCheck.contains("lone") ||
            normalizedModeCheck.contains("wolf")
        val finalPerKillReward = if (isCsOrLoneWolf) 0 else perKillReward

        return Tournament(
            id = rawId,
            title = rawTitle,
            category = resolvedCategory,
            map = map,
            posterUrl = posterUrl,
            matchDate = matchDate.ifBlank { "Today" },
            matchTime = matchTime.ifBlank { "TBA" },
            entryFee = entryFee,
            prizePool = prizePool,
            perKillReward = finalPerKillReward,
            booyahPrize = booyahPrize,
            booyahPrizeExplicit = hasExplicitBooyah,
            booyahEnabled = booyahEnabled,
            totalSlots = if (totalSlots <= 0) 48 else totalSlots,
            joinedSlots = joinedSlots,
            status = status,
            roomId = roomId,
            roomPassword = roomPassword,
            roomReleased = roomReleased,
            rules = rules,
            createdAt = extractSafeTimestamp(doc, "createdAt"),
            updatedAt = extractSafeTimestamp(doc, "updatedAt"),
            scheduledTimestamp = matchStartTs,
            gameMode = rawGameMode,
            matchType = rawMatchType,
            format = rawFormat,
            occupiedSlots = occupiedSlotsMap,
            isPublished = isPublished,
            visible = visible,
            active = activeFlag,
            registrationOpen = regOpen,
            registrationDeadline = registrationDeadlineTs,
            registrationDeadlineExplicit = registrationDeadlineTs != null,
            registrationCutoffMinutes = cutoffMinutes,
            matchStartTime = matchStartTs,
            rawStatus = rawStatus,
            tournamentStatus = rawTourStatus,
            registrationStatus = rawRegStatusStr,
            isRegistrationOpen = explicitRegOpen,
            embeddedResults = embeddedResultsByKey.values.toList()
        )
    }

    private fun parseTournamentDocument(doc: DocumentSnapshot): Tournament = normalizeMatchData(doc)

    fun observeTournaments(): Flow<List<Tournament>> = callbackFlow {
        val tournamentsById = LinkedHashMap<String, Tournament>()
        val matchesById = LinkedHashMap<String, Tournament>()
        val activeRegsByTournamentId = HashMap<String, MutableList<Registration>>()
        var hasLoadedPrimary = false

        fun emitMerged() {
            if (!hasLoadedPrimary) return
            val merged = LinkedHashMap<String, Tournament>()
            merged.putAll(matchesById)
            merged.putAll(tournamentsById) // Primary 'tournaments' collection wins on id collision
            val synced = merged.values.map { t ->
                val regs = activeRegsByTournamentId[t.id].orEmpty()
                mergeTournamentWithActiveRegistrations(t, regs)
            }
            trySend(synced)
        }

        val primaryListener = db.collection("tournaments").addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "Error observing tournaments from Firestore: ${error.message}")
                close(error)
                return@addSnapshotListener
            }
            if (snapshot != null) {
                tournamentsById.clear()
                for (doc in snapshot.documents) {
                    try {
                        val t = parseTournamentDocument(doc)
                        tournamentsById[t.id] = t
                    } catch (e: Exception) {
                        Log.e("TournamentRepo", "Error parsing tournament document ${doc.id}: ${e.message}")
                    }
                }
                hasLoadedPrimary = true
                emitMerged()
            } else {
                hasLoadedPrimary = true
                emitMerged()
            }
        }

        val matchesListener = db.collection("matches").addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.d("TournamentRepo", "Optional 'matches' listener notice: ${error.message}")
                return@addSnapshotListener
            }
            if (snapshot != null) {
                matchesById.clear()
                for (doc in snapshot.documents) {
                    try {
                        val t = parseTournamentDocument(doc)
                        matchesById[t.id] = t
                    } catch (e: Exception) {
                        Log.e("TournamentRepo", "Error parsing match document ${doc.id}: ${e.message}")
                    }
                }
                emitMerged()
            }
        }

        val registrationsListener = db.collection("registrations").addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.d("TournamentRepo", "Optional 'registrations' count listener notice: ${error.message}")
                return@addSnapshotListener
            }
            if (snapshot != null) {
                activeRegsByTournamentId.clear()
                for (doc in snapshot.documents) {
                    try {
                        val reg = parseRegistrationDocument(doc) ?: continue
                        val statusLower = reg.status.trim().lowercase(Locale.US)
                        if (statusLower in setOf("cancelled", "canceled", "rejected", "refunded")) continue
                        val tId = reg.tournamentId.ifBlank { reg.matchId }.trim()
                        if (tId.isNotBlank()) {
                            activeRegsByTournamentId.getOrPut(tId) { mutableListOf() }.add(reg)
                        }
                        val mId = reg.matchId.trim()
                        if (mId.isNotBlank() && mId != tId) {
                            activeRegsByTournamentId.getOrPut(mId) { mutableListOf() }.add(reg)
                        }
                    } catch (e: Exception) {
                        Log.d("TournamentRepo", "Error parsing registration ${doc.id} for count sync: ${e.message}")
                    }
                }
                emitMerged()
            }
        }

        awaitClose {
            primaryListener.remove()
            matchesListener.remove()
            registrationsListener.remove()
        }
    }

    suspend fun joinTournament(
        tournament: Tournament,
        userProfile: UserProfile,
        selectedSlot: Int,
        teamMembers: String = "",
        idempotencyKey: String = ""
    ): Result<MatchJoinSuccessDetails> {
        val currentUser = auth.currentUser
        if (currentUser == null) {
            Log.e("JOIN_MATCH", "AUTH_REQUIRED: currentUser is null for tournamentId=${tournament.id}")
            return Result.failure(
                JoinMatchException(
                    JoinMatchErrorCode.AUTH_REQUIRED,
                    "Please login again."
                )
            )
        }

        val uid = currentUser.uid
        if (tournament.id.isBlank()) {
            Log.e("JOIN_MATCH", "INVALID_TOURNAMENT: blank tournamentId uid=$uid")
            return Result.failure(
                JoinMatchException(
                    JoinMatchErrorCode.INVALID_TOURNAMENT,
                    "Match is no longer available."
                )
            )
        }
        if (selectedSlot < 1) {
            return Result.failure(
                JoinMatchException(
                    JoinMatchErrorCode.SLOT_TAKEN,
                    "Please select a valid match slot."
                )
            )
        }

        // 1. Verify active Firebase Auth ID token before calling backend
        try {
            currentUser.getIdToken(false).await()
        } catch (_: Exception) {
            try {
                currentUser.getIdToken(true).await()
            } catch (refreshErr: Exception) {
                Log.e("JOIN_MATCH", "uid=$uid token refresh failed: ${refreshErr.message}", refreshErr)
                return Result.failure(
                    JoinMatchException(
                        JoinMatchErrorCode.AUTH_REQUIRED,
                        "Please login again.",
                        refreshErr
                    )
                )
            }
        }

        // 2. Mandatory server-fresh pre-flight read directly from Firebase (UX fast-path;
        //    real financial enforcement is strictly performed inside the server Cloud Function)
        try {
            val freshWalletSnap = try {
                db.collection("wallets").document(uid).get(Source.SERVER).await()
            } catch (_: Exception) {
                db.collection("wallets").document(uid).get().await()
            }
            val freshMatchSnap = try {
                val primary = db.collection("tournaments").document(tournament.id).get(Source.SERVER).await()
                if (primary.exists()) primary else db.collection("matches").document(tournament.id).get(Source.SERVER).await()
            } catch (_: Exception) {
                val primary = db.collection("tournaments").document(tournament.id).get().await()
                if (primary.exists()) primary else db.collection("matches").document(tournament.id).get().await()
            }

            if (freshMatchSnap.exists()) {
                val liveMatch = normalizeMatchData(freshMatchSnap)
                val trustedEntryFeeRupees = extractTrustedMatchFeeRupees(freshMatchSnap, liveMatch.entryFee).coerceAtLeast(0.0)
                val trustedEntryFeePaise = MoneyUtils.doubleToPaise(trustedEntryFeeRupees).coerceAtLeast(0L)
                if (trustedEntryFeePaise > 0L) {
                    val (mainBal, winBal, bonusBal) = if (freshWalletSnap.exists()) {
                        extractWalletBalanceBreakdown(freshWalletSnap)
                    } else {
                        Triple(0.0, 0.0, 0.0)
                    }
                    val totalPaise = MoneyUtils.doubleToPaise(mainBal) +
                        MoneyUtils.doubleToPaise(winBal) +
                        MoneyUtils.doubleToPaise(bonusBal)
                    if (totalPaise < trustedEntryFeePaise) {
                        val totalAvailable = MoneyUtils.paiseToRupeesDouble(totalPaise)
                        Log.w(
                            "JOIN_MATCH",
                            "PREFLIGHT_REJECTED_INSUFFICIENT_BALANCE uid=$uid tournamentId=${tournament.id} entryFee=$trustedEntryFeeRupees available=$totalAvailable"
                        )
                        return Result.failure(
                            JoinMatchException(
                                JoinMatchErrorCode.INSUFFICIENT_BALANCE,
                                INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE
                            )
                        )
                    }
                }
            }
        } catch (preflightErr: Exception) {
            if (preflightErr is CancellationException) throw preflightErr
            // Continue to authoritative server Cloud Function if pre-flight read failed transiently
            Log.d("JOIN_MATCH", "Pre-flight read skipped, delegating to backend: ${preflightErr.message}")
        }

        // 3. Authoritative Server-Side Cloud Function Execution first; fall back to strict
        //    Firestore-rules-verified atomic transaction ONLY if Cloud Function is undeployed/unreachable
        //    (NEVER bypass authoritative business/balance/slot/block rejections).
        val stableIdempotencyKey = idempotencyKey.trim().ifBlank {
            "join_${tournament.id}_${uid}_${selectedSlot}_${java.util.UUID.randomUUID()}"
        }

        val backendError: JoinMatchException? = try {
            val details = callJoinTournamentBackend(
                tournament = tournament,
                userProfile = userProfile,
                selectedSlot = selectedSlot,
                teamMembers = teamMembers,
                idempotencyKey = stableIdempotencyKey
            )
            Log.i(
                "JOIN_MATCH",
                "SERVER_SUCCESS uidPrefix=${uid.take(8)} tournamentId=${tournament.id} entryFee=${details.entryFee} slot=${details.slotNumber} remainingBalance=${details.remainingBalance}"
            )
            return Result.success(details)
        } catch (e: JoinMatchException) {
            if (!shouldAttemptFirestoreJoinFallback(e, joinTournamentHttpExecutorForTesting != null)) {
                Log.w(
                    "JOIN_MATCH",
                    "SERVER_REJECTED code=${e.code} uidPrefix=${uid.take(8)} tournamentId=${tournament.id}"
                )
                return Result.failure(e)
            }
            Log.w(
                "JOIN_MATCH",
                "SERVER_UNAVAILABLE_FALLBACK code=${e.code} uidPrefix=${uid.take(8)} tournamentId=${tournament.id}"
            )
            e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("JOIN_MATCH", "SERVER_EXCEPTION_FALLBACK uidPrefix=${uid.take(8)} tournamentId=${tournament.id} type=${e.javaClass.simpleName}")
            JoinMatchException(
                JoinMatchErrorCode.SERVER_ERROR,
                "Match joining service is temporarily unavailable. Please try again shortly.",
                e
            )
        }

        return try {
            val details = joinTournamentViaFirestoreTransaction(
                uid = uid,
                userEmail = currentUser.email.orEmpty(),
                tournament = tournament,
                userProfile = userProfile,
                selectedSlot = selectedSlot,
                teamMembers = teamMembers,
                idempotencyKey = stableIdempotencyKey
            )
            Log.i(
                "JOIN_MATCH",
                "FIRESTORE_TX_SUCCESS uidPrefix=${uid.take(8)} tournamentId=${tournament.id} entryFee=${details.entryFee} slot=${details.slotNumber} remainingBalance=${details.remainingBalance}"
            )
            Result.success(details)
        } catch (e: JoinMatchException) {
            Log.w(
                "JOIN_MATCH",
                "FIRESTORE_TX_REJECTED code=${e.code} uidPrefix=${uid.take(8)} tournamentId=${tournament.id}"
            )
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            Log.e(
                "JOIN_MATCH",
                "FIRESTORE_TX_ERROR firestoreCode=${e.code} backendCode=${backendError?.code} uidPrefix=${uid.take(8)} tournamentId=${tournament.id} msg=${e.message?.take(200)}"
            )
            com.example.error.CrashReporter.recordNonFatal(
                throwable = e,
                screen = "MATCH_JOIN",
                action = "FIRESTORE_TX_${e.code.name}_BACKEND_${backendError?.code?.name ?: "NONE"}",
                audience = com.example.error.ErrorAudience.USER
            )
            Result.failure(mapMatchJoinFallbackFailure(e.code, backendError, e))
        } catch (e: Exception) {
            Log.e(
                "JOIN_MATCH",
                "FIRESTORE_TX_FAILED type=${e.javaClass.simpleName} backendCode=${backendError?.code} uidPrefix=${uid.take(8)} tournamentId=${tournament.id}"
            )
            Result.failure(
                backendError ?: JoinMatchException(
                    JoinMatchErrorCode.SERVER_ERROR,
                    "Unable to join match right now. Please try again.",
                    e
                )
            )
        }
    }

    internal fun shouldAttemptFirestoreJoinFallback(
        backendError: JoinMatchException,
        hasTestHttpExecutor: Boolean
    ): Boolean {
        if (hasTestHttpExecutor) return false
        return when (backendError.code) {
            JoinMatchErrorCode.NETWORK_ERROR,
            JoinMatchErrorCode.SERVER_ERROR -> true
            JoinMatchErrorCode.PERMISSION_DENIED -> {
                val m = backendError.message.lowercase(Locale.US)
                m.contains("integrity") && !m.contains("blocked") && !m.contains("suspended") && !m.contains("deleted")
            }
            else -> false
        }
    }

    internal fun mapMatchJoinFallbackFailure(
        firestoreCode: FirebaseFirestoreException.Code?,
        backendError: JoinMatchException?,
        cause: Throwable? = null
    ): JoinMatchException {
        return when (firestoreCode) {
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED -> JoinMatchException(
                JoinMatchErrorCode.NETWORK_ERROR,
                "Network connection problem. Please check your internet and try again.",
                cause
            )
            FirebaseFirestoreException.Code.ABORTED -> JoinMatchException(
                JoinMatchErrorCode.SLOT_TAKEN,
                "Another player just took this slot. Please select another slot and try again.",
                cause
            )
            FirebaseFirestoreException.Code.UNAUTHENTICATED -> JoinMatchException(
                JoinMatchErrorCode.AUTH_REQUIRED,
                "Please login again.",
                cause
            )
            FirebaseFirestoreException.Code.PERMISSION_DENIED -> {
                // Preserve the genuine backend failure reason (e.g., Cloud Function 404/5xx/network/integrity)
                // instead of hiding it behind a generic app-restriction message.
                backendError ?: JoinMatchException(
                    JoinMatchErrorCode.SERVER_ERROR,
                    "Match joining service is temporarily unavailable. Please try again shortly.",
                    cause
                )
            }
            else -> backendError ?: JoinMatchException(
                JoinMatchErrorCode.SERVER_ERROR,
                "Unable to join match right now. Please try again.",
                cause
            )
        }
    }

    /**
     * Strict atomic Firestore transaction for Match Joining (mirrors executeSecureMatchJoin).
     * Paired with cross-document Firestore security rules that enforce:
     * - wallets/{uid} balance >= trusted match entryFee (paise-accurate, zero negative/inflation/bucket-shift)
     * - single atomic deduction + unoccupied slot lock + deterministic registration + immutable MATCH_ENTRY ledger
     */
    private suspend fun joinTournamentViaFirestoreTransaction(
        uid: String,
        userEmail: String,
        tournament: Tournament,
        userProfile: UserProfile,
        selectedSlot: Int,
        teamMembers: String,
        idempotencyKey: String
    ): MatchJoinSuccessDetails {
        val cleanTournamentId = tournament.id.trim()
        val cleanTeamMembers = teamMembers.trim().take(240)
        val userRef = db.collection("users").document(uid)
        val walletRef = db.collection("wallets").document(uid)
        val primaryTourRef = db.collection("tournaments").document(cleanTournamentId)
        val legacyMatchRef = db.collection("matches").document(cleanTournamentId)
        val regId = "${cleanTournamentId}_${uid}"
        val regRef = db.collection("registrations").document(regId)
        val txId = "match_entry_$regId"
        val txRef = db.collection("transactions").document(txId)

        return db.runTransaction { tx ->
            // PHASE 1: ALL READS BEFORE ANY WRITES
            val uSnap = tx.get(userRef)
            val wSnap = tx.get(walletRef)
            val primarySnap = tx.get(primaryTourRef)
            val legacySnap = if (!primarySnap.exists()) tx.get(legacyMatchRef) else null
            val rSnap = tx.get(regRef)
            val existingTxSnap = tx.get(txRef)

            // Step 1: Blocked / suspended check
            if (isBlockedUserDocument(uSnap)) {
                throw JoinMatchException(
                    JoinMatchErrorCode.PERMISSION_DENIED,
                    "Your account is currently blocked or suspended. Please contact support."
                )
            }

            // Step 2: Trusted live match document
            val matchRef = when {
                primarySnap.exists() -> primaryTourRef
                legacySnap != null && legacySnap.exists() -> legacyMatchRef
                else -> throw JoinMatchException(
                    JoinMatchErrorCode.INVALID_TOURNAMENT,
                    "Match is no longer available."
                )
            }
            val matchSnap = if (primarySnap.exists()) primarySnap else legacySnap!!
            val liveMatch = normalizeMatchData(matchSnap)
            val trustedEntryFeeRupees = extractTrustedMatchFeeRupees(matchSnap, liveMatch.entryFee).coerceAtLeast(0.0)
            val entryFeePaise = MoneyUtils.doubleToPaise(trustedEntryFeeRupees).coerceAtLeast(0L)
            val trustedEntryFee = (entryFeePaise / 100L).toInt().coerceAtLeast(0)
            val ruleEntryFeeValue: Number = if (entryFeePaise % 100L == 0L) {
                trustedEntryFee
            } else {
                MoneyUtils.paiseToRupeesDouble(entryFeePaise)
            }
            val totalSlots = liveMatch.totalSlots.coerceAtLeast(1)

            // Step 3: Existing participants & occupied slots
            val existingParticipants = (matchSnap.get("participants") as? List<*>)
                ?.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
                ?: emptyList()
            val rawOccupiedMap = matchSnap.get("occupiedSlots") as? Map<*, *>
            val existingOccupiedKeys = HashSet<String>()
            var existingUserSlot: Int? = null
            rawOccupiedMap?.forEach { (k, v) ->
                val keyStr = k?.toString()?.trim().orEmpty()
                if (keyStr.isNotEmpty() && v != null) {
                    existingOccupiedKeys.add(keyStr)
                    val vMap = v as? Map<*, *>
                    val occUid = (vMap?.get("userId") ?: vMap?.get("uid"))?.toString()?.trim().orEmpty()
                    if (occUid == uid && existingUserSlot == null) {
                        existingUserSlot = keyStr.toIntOrNull()
                    }
                }
            }

            // Step 4: Duplicate join guard
            if (rSnap.exists() || existingTxSnap.exists() || existingParticipants.contains(uid) || existingUserSlot != null) {
                val prevSlot = (rSnap.getLong("selectedSlot") ?: rSnap.getLong("slotNumber"))?.toInt()
                    ?: existingUserSlot
                    ?: 0
                val slotSuffix = if (prevSlot > 0) " (Slot $prevSlot)" else ""
                throw JoinMatchException(
                    JoinMatchErrorCode.ALREADY_JOINED,
                    "You have already joined this match$slotSuffix."
                )
            }

            // Step 5: Match availability & deadline check
            val joinability = MatchTimeHelper.canJoinMatch(
                match = liveMatch,
                user = userProfile,
                currentServerTimeMillis = MatchTimeHelper.currentServerTimeMillis(),
                currentUserId = uid,
                walletBalance = Double.MAX_VALUE,
                logDecision = false
            ).toJoinabilityResult()
            if (!joinability.joinable) {
                val errCode = when (joinability.blockReason) {
                    MatchJoinBlockReason.MATCH_FULL -> JoinMatchErrorCode.MATCH_FULL
                    MatchJoinBlockReason.DEADLINE_PASSED -> JoinMatchErrorCode.DEADLINE_PASSED
                    MatchJoinBlockReason.REGISTRATION_CLOSED -> JoinMatchErrorCode.REGISTRATION_CLOSED
                    MatchJoinBlockReason.ALREADY_JOINED -> JoinMatchErrorCode.ALREADY_JOINED
                    else -> JoinMatchErrorCode.MATCH_NOT_OPEN
                }
                throw JoinMatchException(errCode, joinability.userMessage)
            }
            if (matchSnap.get("roomReleased") == true ||
                matchSnap.get("registrationOpen") == false ||
                matchSnap.get("isRegistrationOpen") == false
            ) {
                throw JoinMatchException(
                    JoinMatchErrorCode.REGISTRATION_CLOSED,
                    "Match registration has closed."
                )
            }

            // Step 6: Slot bounds, capacity & lock check
            val slotKey = selectedSlot.toString()
            if (selectedSlot < 1 || selectedSlot > totalSlots) {
                throw JoinMatchException(
                    JoinMatchErrorCode.SLOT_TAKEN,
                    "Invalid slot #$selectedSlot. Please select a slot between 1 and $totalSlots."
                )
            }
            if (existingOccupiedKeys.contains(slotKey) || liveMatch.isSlotOccupied(selectedSlot)) {
                throw JoinMatchException(
                    JoinMatchErrorCode.SLOT_TAKEN,
                    "Selected slot is already occupied. Please choose another available slot."
                )
            }
            val docJoined = extractNumberField(matchSnap, "joinedSlots", "joinedCount", "joined")
                .toInt()
                .coerceAtLeast(0)
            val baseJoined = maxOf(docJoined, existingOccupiedKeys.size, existingParticipants.size)
            if (baseJoined >= totalSlots) {
                throw JoinMatchException(JoinMatchErrorCode.MATCH_FULL, "Match is full.")
            }

            // Step 7: Authoritative wallets/{uid} balance check in integer paise (NEVER trust client/userProfile)
            val (mainBal, winBal, bonusBal) = if (wSnap.exists()) {
                extractWalletBalanceBreakdown(wSnap)
            } else {
                Triple(0.0, 0.0, 0.0)
            }
            val mainPaise = MoneyUtils.doubleToPaise(mainBal).coerceAtLeast(0L)
            val bonusPaise = MoneyUtils.doubleToPaise(bonusBal).coerceAtLeast(0L)
            val winPaise = MoneyUtils.doubleToPaise(winBal).coerceAtLeast(0L)
            val totalPaise = mainPaise + bonusPaise + winPaise

            if (entryFeePaise > 0L && (!wSnap.exists() || totalPaise < entryFeePaise)) {
                throw JoinMatchException(
                    JoinMatchErrorCode.INSUFFICIENT_BALANCE,
                    INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE
                )
            }

            var remainingToDeduct = entryFeePaise
            val deductedBonusPaise = minOf(bonusPaise, remainingToDeduct)
            remainingToDeduct -= deductedBonusPaise
            val deductedMainPaise = minOf(mainPaise, remainingToDeduct)
            remainingToDeduct -= deductedMainPaise
            val deductedWinPaise = minOf(winPaise, remainingToDeduct)
            remainingToDeduct -= deductedWinPaise
            if (remainingToDeduct > 0L) {
                throw JoinMatchException(
                    JoinMatchErrorCode.INSUFFICIENT_BALANCE,
                    INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE
                )
            }

            val newBonusPaise = bonusPaise - deductedBonusPaise
            val newMainPaise = mainPaise - deductedMainPaise
            val newWinPaise = winPaise - deductedWinPaise
            val newTotalPaise = newBonusPaise + newMainPaise + newWinPaise

            val newMain = MoneyUtils.paiseToRupeesDouble(newMainPaise)
            val newBonus = MoneyUtils.paiseToRupeesDouble(newBonusPaise)
            val newWin = MoneyUtils.paiseToRupeesDouble(newWinPaise)
            val newTotal = MoneyUtils.paiseToRupeesDouble(newTotalPaise)
            val previousTotal = MoneyUtils.paiseToRupeesDouble(totalPaise)

            val usedBuckets = listOfNotNull(
                if (deductedBonusPaise > 0L) "BONUS" else null,
                if (deductedMainPaise > 0L) "MAIN" else null,
                if (deductedWinPaise > 0L) "WINNING" else null
            )
            val balanceType = when {
                usedBuckets.isEmpty() -> "FREE"
                usedBuckets.size == 1 -> usedBuckets.first()
                else -> "MIXED"
            }

            val resolvedIngameName = userProfile.ffName.trim()
                .ifBlank { extractStringField(uSnap, "ffName", "freeFireName", "fullName") }
                .ifBlank { "Player $selectedSlot" }
                .take(60)
            val resolvedUserName = extractStringField(uSnap, "fullName", "name")
                .ifBlank { resolvedIngameName }
            val resolvedFfUid = userProfile.ffUid.trim()
                .ifBlank { extractStringField(uSnap, "ffUid", "freeFireUid") }
            val resolvedEmail = extractStringField(uSnap, "email")
                .ifBlank { userEmail }
            val matchTitle = liveMatch.displayTitle.ifBlank { "Match #$cleanTournamentId" }

            // PHASE 2: ALL ATOMIC WRITES IN THE SAME TRANSACTION
            // 1. Deduct exact entry fee from wallets/{uid}
            if (entryFeePaise > 0L) {
                val walletPatch = hashMapOf<String, Any>(
                    "mainBalance" to newMain,
                    "bonusBalance" to newBonus,
                    "winningBalance" to newWin,
                    "lastJoinedMatchId" to cleanTournamentId,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (wSnap.contains("balance")) walletPatch["balance"] = newTotal
                if (wSnap.contains("totalBalance")) walletPatch["totalBalance"] = newTotal
                if (wSnap.contains("walletBalance")) walletPatch["walletBalance"] = newTotal
                tx.update(walletRef, walletPatch)
            }

            // 2. Reserve slot & increment joined count on match document
            val slotEntry = hashMapOf<String, Any>(
                "slotNumber" to selectedSlot,
                "userId" to uid,
                "uid" to uid,
                "ingameName" to resolvedIngameName,
                "ffName" to resolvedIngameName,
                "ffUid" to resolvedFfUid,
                "teamMembers" to cleanTeamMembers,
                "paymentStatus" to "SUCCESS",
                "entryFeePaid" to ruleEntryFeeValue,
                "joinedAt" to FieldValue.serverTimestamp()
            )
            val rawParticipantsField = matchSnap.get("participants")
            val nextJoinedSlots = baseJoined + 1
            val matchPatch = hashMapOf<String, Any>(
                "joinedSlots" to nextJoinedSlots,
                "joinedCount" to nextJoinedSlots,
                "joined" to nextJoinedSlots,
                "currentPlayers" to nextJoinedSlots,
                "registeredCount" to nextJoinedSlots,
                "participants" to if (rawParticipantsField is List<*>) {
                    FieldValue.arrayUnion(uid)
                } else {
                    listOf(uid)
                },
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (rawOccupiedMap != null) {
                matchPatch["occupiedSlots.$slotKey"] = slotEntry
            } else {
                matchPatch["occupiedSlots"] = hashMapOf<String, Any>(slotKey to slotEntry)
            }
            tx.update(matchRef, matchPatch)

            // 3. Create deterministic booking record in registrations/{tournamentId}_{uid}
            val regRecord = hashMapOf<String, Any>(
                "id" to regId,
                "registrationId" to regId,
                "tournamentId" to cleanTournamentId,
                "matchId" to cleanTournamentId,
                "matchTitle" to matchTitle,
                "userId" to uid,
                "uid" to uid,
                "userName" to resolvedUserName,
                "userEmail" to resolvedEmail,
                "ffName" to resolvedIngameName,
                "ingameName" to resolvedIngameName,
                "ffUid" to resolvedFfUid,
                "freeFireUid" to resolvedFfUid,
                "selectedSlot" to selectedSlot,
                "slotNumber" to selectedSlot,
                "category" to liveMatch.category,
                "teamMembers" to cleanTeamMembers,
                "entryFee" to ruleEntryFeeValue,
                "entryFeePaid" to ruleEntryFeeValue,
                "paymentStatus" to "SUCCESS",
                "status" to "CONFIRMED",
                "transactionId" to if (entryFeePaise > 0L) txId else "",
                "idempotencyKey" to idempotencyKey.ifBlank { regId },
                "joinedAt" to FieldValue.serverTimestamp(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            tx.set(regRef, regRecord)

            // 4. Create deterministic immutable ledger entry in transactions/match_entry_{tournamentId}_{uid}
            if (entryFeePaise > 0L) {
                val txRecord = hashMapOf<String, Any>(
                    "id" to txId,
                    "transactionId" to txId,
                    "referenceId" to regId,
                    "orderId" to regId,
                    "idempotencyKey" to idempotencyKey.ifBlank { txId },
                    "requestId" to idempotencyKey.ifBlank { txId },
                    "uid" to uid,
                    "userId" to uid,
                    "tournamentId" to cleanTournamentId,
                    "matchId" to cleanTournamentId,
                    "type" to "MATCH_ENTRY",
                    "transactionType" to "MATCH_ENTRY",
                    "direction" to "DEBIT",
                    "amount" to ruleEntryFeeValue,
                    "amountPaise" to entryFeePaise,
                    "balanceType" to balanceType,
                    "walletType" to balanceType,
                    "deductedFrom" to hashMapOf(
                        "bonus" to MoneyUtils.paiseToRupeesDouble(deductedBonusPaise),
                        "main" to MoneyUtils.paiseToRupeesDouble(deductedMainPaise),
                        "winning" to MoneyUtils.paiseToRupeesDouble(deductedWinPaise)
                    ),
                    "previousBalance" to previousTotal,
                    "updatedBalance" to newTotal,
                    "title" to "Match Entry Fee",
                    "description" to "Joined $matchTitle (Slot $selectedSlot)",
                    "status" to "SUCCESS",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "processedAt" to FieldValue.serverTimestamp()
                )
                tx.set(txRef, txRecord)
            }

            MatchJoinSuccessDetails(
                tournamentId = cleanTournamentId,
                matchTitle = matchTitle,
                matchType = liveMatch.canonicalMatchType,
                map = liveMatch.map,
                matchDate = liveMatch.matchDate,
                matchTime = liveMatch.matchTime,
                slotNumber = selectedSlot,
                ingameName = resolvedIngameName,
                entryFee = trustedEntryFee,
                remainingBalance = newTotal
            )
        }.await()
    }

    // -------------------------------------------------------------
    // REGISTRATIONS (MY MATCHES & PAID MATCH RESULTS)
    // -------------------------------------------------------------
    internal fun parseRegistrationDocument(doc: DocumentSnapshot): Registration? {
        return try {
            val tournamentId = (doc.getString("tournamentId") ?: doc.getString("matchId") ?: "").trim()
            val matchId = (doc.getString("matchId") ?: doc.getString("tournamentId") ?: "").trim()
            val userId = (doc.getString("userId") ?: doc.getString("uid") ?: doc.getString("playerId") ?: "").trim()
            if (userId == "8CYOebeMHvZuWfJuPLTwoPP8swg1" || userId == "NOpgt7WXX5WDh9gHqYjKcsgUaee2") {
                return null
            }
            val userName = (doc.getString("userName") ?: doc.getString("name") ?: doc.getString("fullName") ?: "").trim()
            val ffName = (doc.getString("ffName")
                ?: doc.getString("ingameName")
                ?: doc.getString("freeFireName")
                ?: doc.getString("playerName")
                ?: "").trim()
            val ingameName = (doc.getString("ingameName") ?: ffName).trim()
            val ffUid = (doc.getString("ffUid")
                ?: doc.getString("freeFireUid")
                ?: doc.getString("gameUid")
                ?: doc.getString("playerUid")
                ?: "").trim()
            val freeFireUid = (doc.getString("freeFireUid") ?: ffUid).trim()
            val rawKills = extractNumberField(
                doc,
                "kills", "kill", "approvedKills", "totalKills", "killCount", "matchKills", "playerKills",
                "numKills", "killsCount", "elims", "eliminations", "frags",
                "kill_count", "approved_kills", "total_kills"
            ).toInt()
            val regPerKillRate = extractNumberField(
                doc,
                "rewardPerKill", "perKillRate", "perKillReward", "perKill", "killRate", "perKillPrize", "per_kill_reward", "per_kill"
            )
            val (prizeWon, killPrize, booyahPrize) = extractCombinedMatchPrize(doc, rawKills, regPerKillRate)
            val kills = TournamentPrizeCalculator.resolveEffectiveKills(
                explicitKills = rawKills,
                totalAmount = prizeWon,
                killPrize = killPrize,
                booyahPrize = booyahPrize,
                perKillRate = regPerKillRate
            )
            val rawStatus = (doc.getString("status") ?: doc.getString("resultStatus") ?: "CONFIRMED").trim()
            val rawPayStatus = (doc.getString("paymentStatus") ?: doc.getString("payoutStatus") ?: "SUCCESS").trim()
            val explicitPaid = (doc.getBoolean("isPaid") == true) ||
                (doc.getBoolean("paid") == true) ||
                (doc.getBoolean("rewardPaid") == true) ||
                (doc.getBoolean("prizePaid") == true) ||
                rawStatus.lowercase(Locale.US) in setOf("paid", "winner", "completed", "approved", "credited") ||
                rawPayStatus.lowercase(Locale.US) in setOf("paid", "completed", "credited")
            val isPaid = explicitPaid || prizeWon > 0.0
            val joinedAt = extractSafeTimestamp(doc, "joinedAt")
                ?: extractSafeTimestamp(doc, "createdAt")
            val updatedAt = extractSafeTimestamp(doc, "paidAt")
                ?: extractSafeTimestamp(doc, "verifiedAt")
                ?: extractSafeTimestamp(doc, "completedAt")
                ?: extractSafeTimestamp(doc, "updatedAt")
                ?: joinedAt

            Registration(
                id = doc.id,
                tournamentId = tournamentId,
                matchId = matchId,
                userId = userId,
                userName = userName,
                ffName = ffName,
                ingameName = ingameName,
                ffUid = ffUid,
                freeFireUid = freeFireUid,
                selectedSlot = doc.getLong("selectedSlot")?.toInt() ?: 0,
                category = (doc.get("category") as? String) ?: "Solo",
                teamMembers = (doc.get("teamMembers") as? String) ?: "",
                entryFee = doc.getLong("entryFee")?.toInt() ?: (doc.getLong("entryFeePaid")?.toInt() ?: 0),
                entryFeePaid = doc.getLong("entryFeePaid")?.toInt() ?: 0,
                paymentStatus = rawPayStatus,
                status = rawStatus,
                kills = kills,
                prizeWon = prizeWon,
                isPaid = isPaid,
                joinedAt = joinedAt,
                updatedAt = updatedAt
            )
        } catch (e: Exception) {
            Log.e("TournamentRepo", "Error parsing registration doc ${doc.id}", e)
            null
        }
    }

    internal fun parseVerifiedWinningDocument(doc: DocumentSnapshot, sourcePriority: Int = 2): VerifiedWinning? {
        return try {
            val uid = (doc.getString("userId")
                ?: doc.getString("uid")
                ?: doc.getString("playerId")
                ?: doc.getString("winnerId")
                ?: "").trim()
            val ffName = (doc.getString("ffName")
                ?: doc.getString("freeFireName")
                ?: doc.getString("ingameName")
                ?: doc.getString("userName")
                ?: doc.getString("playerName")
                ?: doc.getString("name")
                ?: doc.getString("fullName")
                ?: "").trim()
            val ffUid = (doc.getString("ffUid")
                ?: doc.getString("freeFireUid")
                ?: doc.getString("gameUid")
                ?: doc.getString("playerUid")
                ?: "").trim()
            val avatarUrl = (doc.getString("avatarUrl")
                ?: doc.getString("avatar")
                ?: doc.getString("photoUrl")
                ?: "").trim()
            val tournamentId = (doc.getString("tournamentId")
                ?: doc.getString("matchId")
                ?: "").trim()
            val tournamentTitle = (doc.getString("tournamentTitle")
                ?: doc.getString("matchTitle")
                ?: doc.getString("title")
                ?: "").trim()
            val explicitMatchTitle = (doc.getString("tournamentTitle")
                ?: doc.getString("matchTitle")
                ?: "").trim()
            val rawTypeHints = listOfNotNull(
                doc.getString("type"),
                doc.getString("source"),
                doc.getString("category"),
                doc.getString("rewardType"),
                doc.getString("creditType"),
                doc.getString("txType")
            ).joinToString(" ").trim()
            if (isNonMatchCreditText(rawTypeHints)) {
                return null
            }
            if (tournamentId.isBlank() && explicitMatchTitle.isBlank() && isNonMatchCreditText(tournamentTitle)) {
                return null
            }

            val rawKills = extractNumberField(
                doc,
                "kills", "kill", "approvedKills", "totalKills", "killCount", "matchKills", "playerKills",
                "numKills", "killsCount", "elims", "eliminations", "frags",
                "kill_count", "approved_kills", "total_kills"
            ).toInt()
            val perKillRate = extractNumberField(
                doc,
                "rewardPerKill", "perKillRate", "perKillReward", "perKill", "killRate",
                "perKillPrize", "per_kill_reward", "per_kill"
            )
            val (amount, killPrize, booyahPrize) = extractCombinedMatchPrize(doc, rawKills, perKillRate)
            val kills = TournamentPrizeCalculator.resolveEffectiveKills(
                explicitKills = rawKills,
                totalAmount = amount,
                killPrize = killPrize,
                booyahPrize = booyahPrize,
                perKillRate = perKillRate
            )
            // Only real match prize records (linked to a tournament/match or carrying match kills) belong in match winnings
            if (tournamentId.isBlank() && tournamentTitle.isBlank() && kills <= 0) {
                return null
            }
            val parsedRank = extractNumberField(
                doc,
                "rank", "position", "placement", "matchRank", "place", "number", "rankNumber"
            ).toInt().coerceAtLeast(0)
            val isBooyah = (try { doc.getBoolean("isBooyah") == true || doc.getBoolean("booyah") == true } catch (_: Throwable) { false }) ||
                booyahPrize > 0.0
            val rawStatus = (doc.getString("status")
                ?: doc.getString("paymentStatus")
                ?: doc.getString("resultStatus")
                ?: "approved").trim()
            val updatedAt = extractSafeTimestamp(doc, "paidAt")
                ?: extractSafeTimestamp(doc, "verifiedAt")
                ?: extractSafeTimestamp(doc, "completedAt")
                ?: extractSafeTimestamp(doc, "updatedAt")
            val createdAt = extractSafeTimestamp(doc, "createdAt")
                ?: extractSafeTimestamp(doc, "paidAt")
                ?: extractSafeTimestamp(doc, "verifiedAt")
                ?: extractSafeTimestamp(doc, "completedAt")
                ?: extractSafeTimestamp(doc, "timestamp")
                ?: updatedAt
                ?: extractSafeTimestamp(doc, "date")
                ?: extractSafeTimestamp(doc, "time")

            VerifiedWinning(
                id = doc.id,
                userId = uid,
                ffName = ffName,
                ffUid = ffUid,
                avatarUrl = avatarUrl,
                tournamentId = tournamentId,
                tournamentTitle = tournamentTitle,
                amount = amount,
                kills = kills,
                status = rawStatus,
                createdAt = createdAt,
                perKillRate = perKillRate,
                updatedAt = updatedAt ?: createdAt,
                sourcePriority = sourcePriority,
                killPrize = killPrize,
                booyahPrize = booyahPrize,
                isBooyah = isBooyah,
                rank = parsedRank
            )
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseAdminLeaderboardDocument(doc: DocumentSnapshot): Pair<String, LeaderboardPlayer>? {
        return try {
            val uid = (doc.getString("userId")
                ?: doc.getString("uid")
                ?: doc.id.removePrefix("lb_daily_").removePrefix("lb_weekly_").removePrefix("lb_monthly_").removePrefix("lb_")).trim()
            if (uid.isBlank()) return null
            val periodRaw = (doc.getString("period")
                ?: when {
                    doc.id.startsWith("lb_daily_") -> "daily"
                    doc.id.startsWith("lb_weekly_") -> "weekly"
                    doc.id.startsWith("lb_monthly_") -> "monthly"
                    else -> "all"
                }).trim().lowercase(Locale.US)
            val name = (doc.getString("playerName")
                ?: doc.getString("ffName")
                ?: doc.getString("freeFireName")
                ?: doc.getString("userName")
                ?: doc.getString("name")
                ?: "").trim()
            val ffUid = (doc.getString("freeFireUid")
                ?: doc.getString("ffUid")
                ?: doc.getString("gameUid")
                ?: "").trim()
            val avatar = (doc.getString("avatarUrl") ?: doc.getString("avatar") ?: "").trim()
            val totalEarnings = extractNumberField(doc, "totalEarnings", "totalWon", "earnings", "prizeWon", "winnings")
            val totalKills = extractNumberField(doc, "totalKills", "kills", "approvedKills").toInt()
            val totalWins = extractNumberField(doc, "totalWins", "wins", "matchesWon").toInt()
            val totalMatches = extractNumberField(doc, "totalMatches", "matchesPlayed", "matches").toInt()
            val rank = extractNumberField(doc, "rank").toInt().coerceAtLeast(1)
            if (totalEarnings <= 0.0 && totalKills <= 0) return null
            periodRaw to LeaderboardPlayer(
                userId = uid,
                ffName = name.ifBlank { "Pro Player" },
                ffUid = ffUid,
                avatarUrl = avatar,
                totalWins = totalWins,
                totalKills = totalKills,
                matchesPlayed = totalMatches.coerceAtLeast(if (totalEarnings > 0.0 || totalKills > 0) 1 else 0),
                totalEarnings = totalEarnings,
                rank = rank,
                totalPoints = 0
            )
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseLeaderboardUserDocument(uDoc: DocumentSnapshot): UserProfile {
        val uid = (uDoc.getString("userId") ?: uDoc.getString("uid") ?: uDoc.id).trim()
        val isTest = isTestUserDocument(uDoc)
        return UserProfile(
            id = uDoc.id,
            userId = uid,
            email = uDoc.getString("email") ?: "",
            fullName = (uDoc.getString("fullName") ?: uDoc.getString("name") ?: uDoc.getString("userName") ?: "").trim(),
            ffName = (uDoc.getString("ffName")
                ?: uDoc.getString("freeFireName")
                ?: uDoc.getString("ingameName")
                ?: uDoc.getString("playerName")
                ?: "").trim(),
            ffUid = (uDoc.getString("ffUid")
                ?: uDoc.getString("freeFireUid")
                ?: uDoc.getString("gameUid")
                ?: "").trim(),
            avatarUrl = (uDoc.getString("avatarUrl") ?: uDoc.getString("avatar") ?: uDoc.getString("photoUrl") ?: "").trim(),
            isTestUser = isTest,
            accountType = if (isTest) "TEST" else "REAL",
            winningBalance = extractNumberField(uDoc, "winningBalance", "winnings", "won"),
            totalWon = extractNumberField(uDoc, "totalWon", "totalEarnings", "winningBalance", "winnings", "prizeWon", "won"),
            totalKills = extractNumberField(uDoc, "totalKills", "kills", "approvedKills", "killCount").toInt(),
            totalWins = extractNumberField(uDoc, "totalWins", "wins", "matchesWon", "winCount").toInt(),
            matchesPlayed = extractNumberField(uDoc, "matchesPlayed", "totalMatches", "matches").toInt(),
            updatedAt = extractSafeTimestamp(uDoc, "updatedAt") ?: extractSafeTimestamp(uDoc, "createdAt")
        )
    }

    fun observeUserRegistrations(userId: String): Flow<List<Registration>> = callbackFlow {
        val query = db.collection("registrations").whereEqualTo("userId", userId)
        val listener = query.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "Error observing registrations: ${error.message}")
                trySend(emptyList())
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val list = snapshot.documents.mapNotNull { parseRegistrationDocument(it) }
                trySend(list)
            } else {
                trySend(emptyList())
            }
        }
        awaitClose { listener.remove() }
    }

    fun observeTournamentRegistrations(tournamentId: String): Flow<List<Registration>> = callbackFlow {
        val query = db.collection("registrations").whereEqualTo("tournamentId", tournamentId)
        val listener = query.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "Error observing tournament registrations for $tournamentId: ${error.message}")
                trySend(emptyList())
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val list = snapshot.documents.mapNotNull { parseRegistrationDocument(it) }
                trySend(list)
            } else {
                trySend(emptyList())
            }
        }
        awaitClose { listener.remove() }
    }

    suspend fun getTournamentRegistrations(tournamentId: String): List<Registration> {
        return try {
            val snap = db.collection("registrations")
                .whereEqualTo("tournamentId", tournamentId)
                .get()
                .await()
            snap.documents.mapNotNull { parseRegistrationDocument(it) }
        } catch (e: Exception) {
            Log.e("TournamentRepo", "Failed to get registrations for $tournamentId", e)
            emptyList()
        }
    }

    // -------------------------------------------------------------
    // REAL-TIME FIREBASE LEADERBOARD (DAILY / WEEKLY / MONTHLY • TOP 99)
    // Strictly computed from verified match prizes only (never admin manual balance or stale all-time snapshots)
    // -------------------------------------------------------------
    fun observeLeaderboard(filter: String = "Weekly"): Flow<List<LeaderboardPlayer>> = callbackFlow {
        var latestAuthoritativeMatchResults: List<VerifiedWinning> = emptyList()
        var latestSnakeMatchResults: List<VerifiedWinning> = emptyList()
        var latestAdminResults: List<VerifiedWinning> = emptyList()
        var latestWinnings: List<VerifiedWinning> = emptyList()
        var latestPaidRegistrations: List<VerifiedWinning> = emptyList()
        var latestTournamentResults: List<VerifiedWinning> = emptyList()
        var latestMatchResults: List<VerifiedWinning> = emptyList()
        var latestTournamentPerKillRates: Map<String, Double> = emptyMap()
        var latestMatchPerKillRates: Map<String, Double> = emptyMap()
        var latestUsersById: Map<String, UserProfile> = emptyMap()
        var hasAnyPrimaryLoaded = false

        fun emitLeaderboard() {
            if (!hasAnyPrimaryLoaded) return
            val perKillRates = LinkedHashMap<String, Double>().apply {
                putAll(latestMatchPerKillRates)
                putAll(latestTournamentPerKillRates)
            }
            val combinedWinnings = mergeAllWinningSources(
                verifiedWinnings = latestWinnings,
                paidRegistrations = latestPaidRegistrations,
                tournamentResults = latestTournamentResults + latestMatchResults,
                matchResults = latestAuthoritativeMatchResults + latestSnakeMatchResults + latestAdminResults,
                tournamentPerKillRates = perKillRates
            )
            val players = buildLeaderboardPlayers(
                filter = filter,
                winnings = combinedWinnings,
                usersById = latestUsersById,
                nowMillis = MatchTimeHelper.currentServerTimeMillis(),
                maxCount = 99,
                tournamentPerKillRates = perKillRates,
                adminLeaderboardEntries = emptyList()
            )
            trySend(players)
        }

        val matchResultsListener = db.collection("matchResults")
            .addSnapshotListener { snapshot, error ->
                if (error == null && snapshot != null) {
                    latestAuthoritativeMatchResults = snapshot.documents.mapNotNull { parseVerifiedWinningDocument(it, sourcePriority = 3) }
                    hasAnyPrimaryLoaded = true
                    emitLeaderboard()
                }
            }

        val snakeMatchResultsListener = db.collection("match_results")
            .addSnapshotListener { snapshot, error ->
                if (error == null && snapshot != null) {
                    latestSnakeMatchResults = snapshot.documents.mapNotNull { parseVerifiedWinningDocument(it, sourcePriority = 3) }
                    hasAnyPrimaryLoaded = true
                    emitLeaderboard()
                }
            }

        val resultsListener = db.collection("results")
            .addSnapshotListener { snapshot, error ->
                if (error == null && snapshot != null) {
                    latestAdminResults = snapshot.documents.mapNotNull { parseVerifiedWinningDocument(it, sourcePriority = 3) }
                    hasAnyPrimaryLoaded = true
                    emitLeaderboard()
                }
            }

        val winningsListener = db.collection("verifiedWinnings")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "Error observing verified winnings: ${error.message}")
                    hasAnyPrimaryLoaded = true
                    emitLeaderboard()
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    latestWinnings = snapshot.documents.mapNotNull { parseVerifiedWinningDocument(it, sourcePriority = 2) }
                }
                hasAnyPrimaryLoaded = true
                emitLeaderboard()
            }

        val registrationsListener = db.collection("registrations")
            .addSnapshotListener { regSnap, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "Error observing registrations for leaderboard: ${error.message}")
                    return@addSnapshotListener
                }
                if (regSnap != null) {
                    latestPaidRegistrations = regSnap.documents.mapNotNull { doc ->
                        val reg = parseRegistrationDocument(doc) ?: return@mapNotNull null
                        val statusLower = reg.status.trim().lowercase(Locale.US)
                        val isExplicitlyRejected = statusLower in setOf("rejected", "declined", "cancelled", "canceled", "invalid")
                        if (reg.prizeWon > 0.0 || reg.kills > 0 || reg.isPaid || isExplicitlyRejected) {
                            VerifiedWinning(
                                id = "reg_${reg.id}",
                                userId = reg.userId,
                                ffName = reg.ffName.ifBlank { reg.ingameName }.ifBlank { reg.userName },
                                ffUid = reg.ffUid.ifBlank { reg.freeFireUid },
                                tournamentId = reg.tournamentId.ifBlank { reg.matchId },
                                amount = reg.prizeWon,
                                kills = reg.kills,
                                status = if (isExplicitlyRejected) statusLower else "approved",
                                createdAt = reg.updatedAt ?: reg.joinedAt,
                                updatedAt = reg.updatedAt ?: reg.joinedAt,
                                sourcePriority = 1
                            )
                        } else null
                    }
                    hasAnyPrimaryLoaded = true
                    emitLeaderboard()
                }
            }

        val tournamentsListener = db.collection("tournaments")
            .addSnapshotListener { tSnap, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "Error observing tournaments for leaderboard results: ${error.message}")
                    return@addSnapshotListener
                }
                if (tSnap != null) {
                    val rates = HashMap<String, Double>()
                    latestTournamentResults = tSnap.documents.flatMap { doc ->
                        try {
                            val parsed = parseTournamentDocument(doc)
                            val effectiveRate = parsed.effectivePerKillReward.toDouble()
                            if (effectiveRate > 0.0) {
                                rates[parsed.id] = effectiveRate
                            }
                            parsed.embeddedResults.map {
                                it.copy(
                                    perKillRate = if (it.perKillRate > 0.0) it.perKillRate else effectiveRate,
                                    sourcePriority = 0
                                )
                            }
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    latestTournamentPerKillRates = rates
                    hasAnyPrimaryLoaded = true
                    emitLeaderboard()
                }
            }

        val matchesListener = db.collection("matches")
            .addSnapshotListener { mSnap, error ->
                if (error != null) {
                    return@addSnapshotListener
                }
                if (mSnap != null) {
                    val rates = HashMap<String, Double>()
                    latestMatchResults = mSnap.documents.flatMap { doc ->
                        try {
                            val parsed = parseTournamentDocument(doc)
                            val effectiveRate = parsed.effectivePerKillReward.toDouble()
                            if (effectiveRate > 0.0) {
                                rates[parsed.id] = effectiveRate
                            }
                            parsed.embeddedResults.map {
                                it.copy(
                                    perKillRate = if (it.perKillRate > 0.0) it.perKillRate else effectiveRate,
                                    sourcePriority = 0
                                )
                            }
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    latestMatchPerKillRates = rates
                    emitLeaderboard()
                }
            }

        val usersListener = db.collection("users")
            .addSnapshotListener { uSnap, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "Error observing users leaderboard: ${error.message}")
                    hasAnyPrimaryLoaded = true
                    emitLeaderboard()
                    return@addSnapshotListener
                }
                if (uSnap != null) {
                    val map = LinkedHashMap<String, UserProfile>(uSnap.size())
                    for (uDoc in uSnap.documents) {
                        val profile = parseLeaderboardUserDocument(uDoc)
                        map[uDoc.id] = profile
                        if (profile.userId.isNotBlank()) map[profile.userId] = profile
                    }
                    latestUsersById = map
                }
                hasAnyPrimaryLoaded = true
                emitLeaderboard()
            }

        awaitClose {
            matchResultsListener.remove()
            snakeMatchResultsListener.remove()
            resultsListener.remove()
            winningsListener.remove()
            registrationsListener.remove()
            tournamentsListener.remove()
            matchesListener.remove()
            usersListener.remove()
        }
    }

    fun observeTournamentParticipantScores(tournamentId: String): Flow<List<TournamentParticipantScore>> = callbackFlow {
        var regs = listOf<Registration>()
        var winnings = listOf<VerifiedWinning>()
        var authoritativeMatchResults = listOf<VerifiedWinning>()
        var embeddedTournamentResults = listOf<VerifiedWinning>()
        var tournamentPerKillRate = 0.0

        fun computeAndSend() {
            val rateMap = if (tournamentPerKillRate > 0.0) {
                mapOf(tournamentId to tournamentPerKillRate)
            } else {
                emptyMap()
            }
            val allWinnings = mergeAllWinningSources(
                verifiedWinnings = winnings,
                paidRegistrations = regs.mapNotNull { reg ->
                    if (reg.prizeWon > 0.0 || reg.kills > 0 || reg.isPaid) {
                        VerifiedWinning(
                            id = "reg_${reg.id}",
                            userId = reg.userId,
                            ffName = reg.ffName.ifBlank { reg.ingameName }.ifBlank { reg.userName },
                            ffUid = reg.ffUid.ifBlank { reg.freeFireUid },
                            tournamentId = tournamentId,
                            amount = reg.prizeWon,
                            kills = reg.kills,
                            perKillRate = tournamentPerKillRate,
                            status = "approved",
                            createdAt = reg.updatedAt ?: reg.joinedAt,
                            updatedAt = reg.updatedAt ?: reg.joinedAt,
                            sourcePriority = 1
                        )
                    } else null
                },
                tournamentResults = embeddedTournamentResults,
                matchResults = authoritativeMatchResults,
                tournamentPerKillRates = rateMap
            )
            val winningMap = allWinnings.associateBy {
                it.userId.ifBlank { it.ffUid }.ifBlank { it.ffName }
            }
            val list = mutableListOf<TournamentParticipantScore>()
            val seenKeys = mutableSetOf<String>()

            for (reg in regs) {
                val lookupKey = reg.userId.ifBlank { reg.ffUid }.ifBlank { reg.ffName }
                val win = winningMap[reg.userId]
                    ?: winningMap[reg.ffUid]
                    ?: winningMap[lookupKey]
                val ffName = if (win?.ffName?.isNotBlank() == true) win.ffName else reg.ffName.ifBlank { reg.ingameName }.ifBlank { reg.userName }
                val ffUid = if (win?.ffUid?.isNotBlank() == true) win.ffUid else reg.ffUid.ifBlank { reg.freeFireUid }
                val kills = maxOf(win?.kills ?: 0, reg.kills)
                val rawPrize = maxOf(win?.amount ?: 0.0, reg.prizeWon)
                val prize = if (rawPrize > 0.0) {
                    rawPrize
                } else {
                    TournamentPrizeCalculator.calculateKillPrizeDouble(kills, tournamentPerKillRate)
                }

                list.add(
                    TournamentParticipantScore(
                        userId = reg.userId,
                        ffName = ffName.ifBlank { "Player" },
                        ffUid = ffUid,
                        kills = kills,
                        prizeWon = prize,
                        teamMembers = reg.teamMembers,
                        verifiedAt = win?.createdAt ?: reg.updatedAt
                    )
                )
                if (reg.userId.isNotBlank()) seenKeys.add(reg.userId)
                if (ffUid.isNotBlank()) seenKeys.add(ffUid)
                if (lookupKey.isNotBlank()) seenKeys.add(lookupKey)
            }

            for (win in allWinnings) {
                val key = win.userId.ifBlank { win.ffUid }.ifBlank { win.ffName }
                val alreadySeen = (win.userId.isNotBlank() && seenKeys.contains(win.userId)) ||
                    (win.ffUid.isNotBlank() && seenKeys.contains(win.ffUid)) ||
                    (key.isNotBlank() && seenKeys.contains(key))
                if (!alreadySeen) {
                    list.add(
                        TournamentParticipantScore(
                            userId = win.userId,
                            ffName = win.ffName.ifBlank { "Player" },
                            ffUid = win.ffUid,
                            kills = win.kills,
                            prizeWon = win.amount,
                            verifiedAt = win.createdAt
                        )
                    )
                    if (win.userId.isNotBlank()) seenKeys.add(win.userId)
                    if (win.ffUid.isNotBlank()) seenKeys.add(win.ffUid)
                    if (key.isNotBlank()) seenKeys.add(key)
                }
            }

            // Preliminary placement based on prize money & kills
            val sortedByOutcome = list.sortedWith(
                compareByDescending<TournamentParticipantScore> { it.prizeWon }
                    .thenByDescending { it.kills }
                    .thenBy { it.ffName }
            )

            // Rank participants purely by prize won & kills (no points)
            val rankedList = sortedByOutcome.mapIndexed { index, item ->
                val placementRank = index + 1
                val hasOutcome = item.prizeWon > 0 || item.kills > 0 || allWinnings.isNotEmpty()
                item.copy(
                    rank = placementRank,
                    placementPoints = 0,
                    killPoints = 0,
                    totalPoints = 0,
                    isBooyah = placementRank == 1 && hasOutcome
                )
            }

            trySend(rankedList)
        }

        val regSub = db.collection("registrations")
            .whereEqualTo("tournamentId", tournamentId)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    Log.w("TournamentRepo", "Error observing registrations for tournament $tournamentId: ${err.message}")
                    return@addSnapshotListener
                }
                if (snap != null) {
                    regs = snap.documents.mapNotNull { parseRegistrationDocument(it) }
                    computeAndSend()
                }
            }

        val winSub = db.collection("verifiedWinnings")
            .whereEqualTo("tournamentId", tournamentId)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    Log.w("TournamentRepo", "Error observing verified winnings for tournament $tournamentId: ${err.message}")
                    return@addSnapshotListener
                }
                if (snap != null) {
                    winnings = snap.documents.mapNotNull { parseVerifiedWinningDocument(it) }
                    computeAndSend()
                }
            }

        val matchResultsSub = db.collection("matchResults")
            .whereEqualTo("tournamentId", tournamentId)
            .addSnapshotListener { snap, err ->
                if (err != null) return@addSnapshotListener
                if (snap != null) {
                    authoritativeMatchResults = snap.documents.mapNotNull { parseVerifiedWinningDocument(it, sourcePriority = 3) }
                    computeAndSend()
                }
            }

        val tourSub = db.collection("tournaments").document(tournamentId)
            .addSnapshotListener { doc, err ->
                if (err != null) return@addSnapshotListener
                if (doc != null && doc.exists()) {
                    val parsed = try {
                        parseTournamentDocument(doc)
                    } catch (_: Exception) {
                        null
                    }
                    embeddedTournamentResults = parsed?.embeddedResults ?: emptyList()
                    tournamentPerKillRate = (parsed?.effectivePerKillReward ?: 0).toDouble()
                    computeAndSend()
                }
            }

        awaitClose {
            regSub.remove()
            winSub.remove()
            matchResultsSub.remove()
            tourSub.remove()
        }
    }

    // -------------------------------------------------------------
    // PULL-TO-REFRESH ONE-SHOT FETCHERS
    // -------------------------------------------------------------
    suspend fun refreshTournaments(): List<Tournament> {
        val merged = LinkedHashMap<String, Tournament>()
        try {
            val mSnap = db.collection("matches").get().await()
            for (doc in mSnap.documents) {
                parseTournamentDocument(doc).let { merged[it.id] = it }
            }
        } catch (_: Exception) {}
        val snap = db.collection("tournaments").get().await()
        for (doc in snap.documents) {
            parseTournamentDocument(doc).let { merged[it.id] = it }
        }
        val activeRegsByTournamentId = HashMap<String, MutableList<Registration>>()
        try {
            val regSnap = db.collection("registrations").get().await()
            for (doc in regSnap.documents) {
                val reg = parseRegistrationDocument(doc) ?: continue
                val statusLower = reg.status.trim().lowercase(Locale.US)
                if (statusLower in setOf("cancelled", "canceled", "rejected", "refunded")) continue
                val tId = reg.tournamentId.ifBlank { reg.matchId }.trim()
                if (tId.isNotBlank()) {
                    activeRegsByTournamentId.getOrPut(tId) { mutableListOf() }.add(reg)
                }
                val mId = reg.matchId.trim()
                if (mId.isNotBlank() && mId != tId) {
                    activeRegsByTournamentId.getOrPut(mId) { mutableListOf() }.add(reg)
                }
            }
        } catch (_: Exception) {}
        return merged.values.map { t ->
            mergeTournamentWithActiveRegistrations(t, activeRegsByTournamentId[t.id].orEmpty())
        }
    }

    suspend fun refreshLeaderboard(filter: String = "Weekly"): List<LeaderboardPlayer> {
        val authoritativeResults = mutableListOf<VerifiedWinning>()
        for (col in listOf("matchResults", "match_results", "results")) {
            try {
                val snap = db.collection(col).get().await()
                authoritativeResults.addAll(snap.documents.mapNotNull { parseVerifiedWinningDocument(it, sourcePriority = 3) })
            } catch (_: Exception) {}
        }

        val winnings = try {
            val snapshot = db.collection("verifiedWinnings").get().await()
            snapshot.documents.mapNotNull { parseVerifiedWinningDocument(it, sourcePriority = 2) }
        } catch (_: Exception) {
            emptyList()
        }

        val paidRegistrations = try {
            val regSnap = db.collection("registrations").get().await()
            regSnap.documents.mapNotNull { doc ->
                val reg = parseRegistrationDocument(doc) ?: return@mapNotNull null
                val statusLower = reg.status.trim().lowercase(Locale.US)
                val isExplicitlyRejected = statusLower in setOf("rejected", "declined", "cancelled", "canceled", "invalid")
                if (reg.prizeWon > 0.0 || reg.kills > 0 || reg.isPaid || isExplicitlyRejected) {
                    VerifiedWinning(
                        id = "reg_${reg.id}",
                        userId = reg.userId,
                        ffName = reg.ffName.ifBlank { reg.ingameName }.ifBlank { reg.userName },
                        ffUid = reg.ffUid.ifBlank { reg.freeFireUid },
                        tournamentId = reg.tournamentId.ifBlank { reg.matchId },
                        amount = reg.prizeWon,
                        kills = reg.kills,
                        status = if (isExplicitlyRejected) statusLower else "approved",
                        createdAt = reg.updatedAt ?: reg.joinedAt,
                        updatedAt = reg.updatedAt ?: reg.joinedAt,
                        sourcePriority = 1
                    )
                } else null
            }
        } catch (_: Exception) {
            emptyList()
        }

        val perKillRates = HashMap<String, Double>()
        val tournamentResults = mutableListOf<VerifiedWinning>()
        for (col in listOf("matches", "tournaments")) {
            try {
                val tSnap = db.collection(col).get().await()
                for (doc in tSnap.documents) {
                    try {
                        val parsed = parseTournamentDocument(doc)
                        val effectiveRate = parsed.effectivePerKillReward.toDouble()
                        if (effectiveRate > 0.0) {
                            perKillRates[parsed.id] = effectiveRate
                        }
                        tournamentResults.addAll(
                            parsed.embeddedResults.map {
                                it.copy(
                                    perKillRate = if (it.perKillRate > 0.0) it.perKillRate else effectiveRate,
                                    sourcePriority = 0
                                )
                            }
                        )
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }

        val usersById = try {
            val uSnap = db.collection("users").get().await()
            val map = LinkedHashMap<String, UserProfile>(uSnap.size())
            for (uDoc in uSnap.documents) {
                val profile = parseLeaderboardUserDocument(uDoc)
                map[uDoc.id] = profile
                if (profile.userId.isNotBlank()) map[profile.userId] = profile
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }

        val combinedWinnings = mergeAllWinningSources(
            verifiedWinnings = winnings,
            paidRegistrations = paidRegistrations,
            tournamentResults = tournamentResults,
            matchResults = authoritativeResults,
            tournamentPerKillRates = perKillRates
        )

        return buildLeaderboardPlayers(
            filter = filter,
            winnings = combinedWinnings,
            usersById = usersById,
            nowMillis = MatchTimeHelper.currentServerTimeMillis(),
            maxCount = 99,
            tournamentPerKillRates = perKillRates,
            adminLeaderboardEntries = emptyList()
        )
    }

    suspend fun refreshWallet(userId: String): Wallet? {
        val snap = db.collection("wallets").document(userId).get().await()
        return if (snap.exists()) parseWalletDocument(snap) else null
    }

    suspend fun refreshRegistrations(userId: String): List<Registration> {
        val snap = db.collection("registrations").whereEqualTo("userId", userId).get().await()
        return snap.documents.mapNotNull { parseRegistrationDocument(it) }
    }

    suspend fun refreshTransactions(userId: String): List<WalletTransaction> {
        val txMap = LinkedHashMap<String, WalletTransaction>()
        try {
            val snap = db.collection("transactions").whereEqualTo("userId", userId).get().await()
            for (doc in snap.documents) {
                parseTransactionDocument(doc, userId)?.let { txMap[it.id] = it }
            }
        } catch (e: Exception) {
            Log.e("TournamentRepo", "Error refreshing transactions (userId=$userId) from 'transactions': ${e.message}", e)
        }

        try {
            val uidSnap = db.collection("transactions").whereEqualTo("uid", userId).get().await()
            for (doc in uidSnap.documents) {
                parseTransactionDocument(doc, userId)?.let { txMap.putIfAbsent(it.id, it) }
            }
        } catch (e: Exception) {
            Log.w("TournamentRepo", "Secondary uid query on 'transactions' skipped: ${e.message}")
        }

        val withdrawals = try {
            val wSnap = db.collection("withdrawals").whereEqualTo("userId", userId).get().await()
            wSnap.documents.mapNotNull { parseWithdrawalDocument(it) }
        } catch (e: Exception) {
            Log.e("TournamentRepo", "Error refreshing withdrawals (userId=$userId) for transaction history reconciliation: ${e.message}", e)
            emptyList()
        }

        val deposits = try {
            val depMap = LinkedHashMap<String, Deposit>()
            val dSnap = db.collection("deposits").whereEqualTo("userId", userId).get().await()
            for (doc in dSnap.documents) {
                parseDepositDocument(doc)?.let { depMap[it.id] = it }
            }
            try {
                val uidDepSnap = db.collection("deposits").whereEqualTo("uid", userId).get().await()
                for (doc in uidDepSnap.documents) {
                    parseDepositDocument(doc)?.let { depMap.putIfAbsent(it.id, it) }
                }
            } catch (_: Exception) {}
            deduplicateDepositRecords(depMap.values.toList())
        } catch (e: Exception) {
            Log.e("TournamentRepo", "Error refreshing deposits (userId=$userId) for transaction history reconciliation: ${e.message}", e)
            emptyList()
        }

        return reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = txMap.values.toList(),
            withdrawals = withdrawals,
            deposits = deposits
        )
    }

    // -------------------------------------------------------------
    // PAYMENT SETTINGS (MANUAL UPI ONLY) & USER DEPOSITS
    // -------------------------------------------------------------
    suspend fun resolveQrCodeDownloadUrl(rawQrUrlOrPath: String): String {
        val trimmed = rawQrUrlOrPath.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("data:image/", ignoreCase = true)
        ) {
            return trimmed
        }
        return try {
            val storageRef = if (trimmed.startsWith("gs://", ignoreCase = true)) {
                try {
                    storage.getReferenceFromUrl(trimmed)
                } catch (_: Exception) {
                    com.google.firebase.storage.FirebaseStorage.getInstance().getReferenceFromUrl(trimmed)
                }
            } else {
                storage.reference.child(trimmed.trimStart('/'))
            }
            val resolvedUrl = storageRef.downloadUrl.await().toString().trim()
            Log.i("MOIN_PAYMENT_CFG", "Resolved Firebase Storage QR path to HTTPS download URL (hasQr=${resolvedUrl.isNotBlank()})")
            resolvedUrl.ifBlank { trimmed }
        } catch (e: Exception) {
            Log.w("MOIN_PAYMENT_CFG", "Failed to resolve Storage QR reference (length=${trimmed.length}): ${e.message}")
            trimmed
        }
    }

    suspend fun refreshPaymentGatewayConfig(forceServer: Boolean = true): Result<PaymentGatewayConfig> {
        val source = if (forceServer) Source.SERVER else Source.DEFAULT
        val projectId = try { FirebaseApp.getInstance().options.projectId.orEmpty() } catch (_: Throwable) { "moinbattle" }
        return try {
            val manualRef = db.collection("paymentSettings").document("manualUpi")
            val lumoupiRef = db.collection("paymentSettings").document("lumoupi")
            val appRef = db.collection("appSettings").document("global")

            var manualError: Throwable? = null
            val manualSnap = try {
                manualRef.get(source).await()
            } catch (e: Exception) {
                manualError = e
                try {
                    manualRef.get(Source.DEFAULT).await()
                } catch (e2: Exception) {
                    manualError = e2
                    null
                }
            }

            val lumoupiSnap = try {
                lumoupiRef.get(source).await()
            } catch (_: Exception) {
                try {
                    lumoupiRef.get(Source.DEFAULT).await()
                } catch (_: Exception) {
                    null
                }
            }

            val appSnap = try {
                appRef.get(source).await()
            } catch (_: Exception) {
                try {
                    appRef.get(Source.DEFAULT).await()
                } catch (_: Exception) {
                    null
                }
            }

            val docsMap = LinkedHashMap<String, Map<String, Any?>>()
            try {
                val colSnap = try {
                    db.collection("paymentSettings").get(source).await()
                } catch (_: Exception) {
                    db.collection("paymentSettings").get(Source.DEFAULT).await()
                }
                colSnap.documents.forEach { doc ->
                    doc.data?.let { docsMap[doc.id] = it }
                }
            } catch (_: Exception) {
                // Fallback to direct docs if collection list fails
            }

            if (manualSnap != null && manualSnap.exists()) {
                manualSnap.data?.let { docsMap["manualUpi"] = it }
            }
            if (lumoupiSnap != null && lumoupiSnap.exists()) {
                lumoupiSnap.data?.let { docsMap["lumoupi"] = it }
            }

            val appData = if (appSnap != null && appSnap.exists()) appSnap.data else null
            val baseResolved = PaymentGatewayResolver.resolve(
                paymentSettingsDocs = docsMap,
                appSettingsData = appData
            )

            val resolvedQr = resolveQrCodeDownloadUrl(baseResolved.manualUpi.qrCodeUrl)
            val resolvedError = if (!baseResolved.isOnlineGatewayActive && !baseResolved.manualUpi.isConfigured && manualError != null) {
                "Unable to load payment settings. Please tap Retry."
            } else {
                null
            }

            val finalConfig = baseResolved.copy(
                manualUpi = baseResolved.manualUpi.copy(qrCodeUrl = resolvedQr),
                isLoading = false,
                isLoaded = true,
                errorMessage = resolvedError
            )

            Log.i(
                "MOIN_PAYMENT_CFG",
                "refreshPaymentGatewayConfig projectId=$projectId dbId=$databaseId " +
                    "manualUpiExists=${manualSnap?.exists() == true} lumoupiExists=${lumoupiSnap?.exists() == true} " +
                    "appGlobalExists=${appSnap?.exists() == true} activeGateway=${finalConfig.activePaymentGateway.wireValue}"
            )
            Result.success(finalConfig)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("MOIN_PAYMENT_CFG", "refreshPaymentGatewayConfig error on projectId=$projectId dbId=$databaseId: ${e.message}")
            Result.failure(e)
        }
    }

    fun observePaymentGatewayConfig(): Flow<PaymentGatewayConfig> = callbackFlow {
        val collectionDocsMap = java.util.concurrent.ConcurrentHashMap<String, Map<String, Any?>>()
        var directManualUpiData: Map<String, Any?>? = null
        var directLumoupiData: Map<String, Any?>? = null
        var latestAppSettings: Map<String, Any?>? = null
        var manualDocReady = false
        var lumoupiDocReady = false
        var collectionReady = false
        var appReady = false
        var lastManualDocError: Throwable? = null
        val resolvedQrCache = java.util.concurrent.ConcurrentHashMap<String, String>()
        val projectId = try { FirebaseApp.getInstance().options.projectId.orEmpty() } catch (_: Throwable) { "moinbattle" }

        fun buildCombinedDocs(): Map<String, Map<String, Any?>> {
            val combined = LinkedHashMap<String, Map<String, Any?>>()
            combined.putAll(collectionDocsMap)
            directManualUpiData?.let { combined["manualUpi"] = it }
            directLumoupiData?.let { combined["lumoupi"] = it }
            return combined
        }

        fun emitResolved() {
            // Wait until paymentSettings/manualUpi, lumoupi, or collection has delivered its initial response
            if (!manualDocReady && !lumoupiDocReady && !collectionReady) return
            try {
                val combinedDocs = buildCombinedDocs()
                val baseResolved = PaymentGatewayResolver.resolve(
                    paymentSettingsDocs = combinedDocs,
                    appSettingsData = latestAppSettings
                )
                val rawQr = baseResolved.manualUpi.qrCodeUrl.trim()
                val cachedQr = if (rawQr.isNotEmpty()) resolvedQrCache[rawQr] else null
                val effectiveQr = cachedQr ?: rawQr

                val isStillWaitingForAppFallback = !baseResolved.isOnlineGatewayActive && !baseResolved.manualUpi.isConfigured && !appReady
                val loadErr = if (!baseResolved.isOnlineGatewayActive && !baseResolved.manualUpi.isConfigured && !isStillWaitingForAppFallback && lastManualDocError != null) {
                    "Unable to load payment settings. Please tap Retry."
                } else {
                    null
                }

                val configToEmit = baseResolved.copy(
                    manualUpi = baseResolved.manualUpi.copy(qrCodeUrl = effectiveQr),
                    isLoading = isStillWaitingForAppFallback,
                    isLoaded = !isStillWaitingForAppFallback,
                    errorMessage = loadErr
                )

                Log.i(
                    "MOIN_PAYMENT_CFG",
                    "observePaymentGatewayConfig projectId=$projectId dbId=$databaseId " +
                        "manualDocExists=${directManualUpiData != null} lumoupiDocExists=${directLumoupiData != null} " +
                        "appGlobalExists=${latestAppSettings != null} activeGateway=${configToEmit.activePaymentGateway.wireValue}"
                )
                trySend(configToEmit)

                // If rawQr is a gs:// URI or relative Firebase Storage path, resolve its HTTPS download URL asynchronously
                if (rawQr.isNotEmpty() &&
                    cachedQr == null &&
                    !rawQr.startsWith("https://", ignoreCase = true) &&
                    !rawQr.startsWith("http://", ignoreCase = true) &&
                    !rawQr.startsWith("data:image/", ignoreCase = true)
                ) {
                    launch {
                        val httpsQr = resolveQrCodeDownloadUrl(rawQr)
                        if (httpsQr.isNotBlank() && httpsQr != rawQr) {
                            resolvedQrCache[rawQr] = httpsQr
                            emitResolved()
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w("MOIN_PAYMENT_CFG", "observePaymentGatewayConfig resolve error: ${t.message}")
            }
        }

        // 1. Direct real-time listener on authoritative document: paymentSettings/manualUpi
        val manualDocListener = db.collection("paymentSettings").document("manualUpi")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("MOIN_PAYMENT_CFG", "paymentSettings/manualUpi listener error (dbId=$databaseId): ${error.message}")
                    lastManualDocError = error
                    manualDocReady = true
                    emitResolved()
                    return@addSnapshotListener
                }
                lastManualDocError = null
                directManualUpiData = if (snapshot != null && snapshot.exists()) snapshot.data else null
                manualDocReady = true
                emitResolved()
            }

        // 1b. Direct real-time listener on paymentSettings/lumoupi
        val lumoupiDocListener = db.collection("paymentSettings").document("lumoupi")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("MOIN_PAYMENT_CFG", "paymentSettings/lumoupi listener note: ${error.message}")
                    lumoupiDocReady = true
                    emitResolved()
                    return@addSnapshotListener
                }
                directLumoupiData = if (snapshot != null && snapshot.exists()) snapshot.data else null
                lumoupiDocReady = true
                emitResolved()
            }

        // 2. Supplemental collection listener for any sibling paymentSettings docs
        val paymentCollectionListener = db.collection("paymentSettings")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("MOIN_PAYMENT_CFG", "paymentSettings collection listener note: ${error.message}")
                    collectionReady = true
                    emitResolved()
                    return@addSnapshotListener
                }
                collectionDocsMap.clear()
                snapshot?.documents?.forEach { doc ->
                    doc.data?.let { collectionDocsMap[doc.id] = it }
                }
                if (directManualUpiData == null) {
                    collectionDocsMap["manualUpi"]?.let { directManualUpiData = it }
                }
                if (directLumoupiData == null) {
                    collectionDocsMap["lumoupi"]?.let { directLumoupiData = it }
                }
                collectionReady = true
                emitResolved()
            }

        // 3. Real-time listener on appSettings/global
        val appListener = db.collection("appSettings").document("global")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("MOIN_PAYMENT_CFG", "appSettings/global listener error (dbId=$databaseId): ${error.message}")
                    appReady = true
                    emitResolved()
                    return@addSnapshotListener
                }
                latestAppSettings = if (snapshot != null && snapshot.exists()) snapshot.data else null
                appReady = true
                emitResolved()
            }

        awaitClose {
            manualDocListener.remove()
            lumoupiDocListener.remove()
            paymentCollectionListener.remove()
            appListener.remove()
        }
    }

    /**
     * Atomically switches active payment gateway across `appSettings/global` and all
     * `paymentSettings` docs via Cloud Functions (`asia-south1`), preserving all existing
     * pending deposits and their original gateway.
     */
    suspend fun adminSetActivePaymentGateway(target: ActivePaymentGateway): Result<PaymentGatewayConfig> {
        return try {
            val payload = JSONObject().apply {
                put("action", "switch_active_gateway")
                put("gateway", target.wireValue)
            }
            val (status, json) = postToCloudFunction(
                functionName = "adminManagePaymentGateway",
                body = payload,
                includeAuth = true,
                timeoutMs = 15000,
                forceRefreshToken = false
            )
            if (status in 200..299 && json?.optBoolean("success") == true) {
                return refreshPaymentGatewayConfig(forceServer = true)
            }
            if (status in 400..499 && json != null) {
                return Result.failure(Exception(json.optString("message").ifBlank { "Unable to switch payment gateway." }))
            }

            // Fallback to atomic Firestore switch only for non-secret toggles if CF isn't deployed yet
            val appRef = db.collection("appSettings").document("global")
            val manualRef = db.collection("paymentSettings").document("manualUpi")
            val lumoupiRef = db.collection("paymentSettings").document("lumoupi")
            val payuRef = db.collection("paymentSettings").document("payu")
            val razorpayRef = db.collection("paymentSettings").document("razorpay")
            val cashfreeRef = db.collection("paymentSettings").document("cashfree")

            val resolved = db.runTransaction { tx ->
                val appSnap = tx.get(appRef)
                val manualSnap = tx.get(manualRef)
                val lumoupiSnap = tx.get(lumoupiRef)
                val payuSnap = tx.get(payuRef)
                val razorpaySnap = tx.get(razorpayRef)
                val cashfreeSnap = tx.get(cashfreeRef)

                val plan = PaymentGatewayMutationPlanner.planSwitchActiveGateway(
                    target = target,
                    timestampValue = FieldValue.serverTimestamp()
                )

                tx.set(appRef, plan.appSettingsPatch, SetOptions.merge())
                tx.set(manualRef, plan.manualUpiPatch, SetOptions.merge())
                tx.set(lumoupiRef, plan.lumoupiPatch, SetOptions.merge())
                tx.set(payuRef, plan.payuPatch, SetOptions.merge())
                tx.set(razorpayRef, plan.razorpayPatch, SetOptions.merge())
                tx.set(cashfreeRef, plan.cashfreePatch, SetOptions.merge())

                val mergedApp = LinkedHashMap<String, Any?>().apply {
                    appSnap.data?.let { putAll(it) }
                    putAll(plan.appSettingsPatch)
                }
                fun mergeDoc(snap: DocumentSnapshot, patch: Map<String, Any>): Map<String, Any?> =
                    LinkedHashMap<String, Any?>().apply {
                        snap.data?.let { putAll(it) }
                        putAll(patch)
                    }
                PaymentGatewayResolver.resolve(
                    paymentSettingsDocs = mapOf(
                        "manualUpi" to mergeDoc(manualSnap, plan.manualUpiPatch),
                        "lumoupi" to mergeDoc(lumoupiSnap, plan.lumoupiPatch),
                        "payu" to mergeDoc(payuSnap, plan.payuPatch),
                        "razorpay" to mergeDoc(razorpaySnap, plan.razorpayPatch),
                        "cashfree" to mergeDoc(cashfreeSnap, plan.cashfreePatch)
                    ),
                    appSettingsData = mergedApp
                )
            }.await()

            Result.success(resolved)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminSaveGatewayConfig(
        gateway: ActivePaymentGateway,
        mode: GatewayMode,
        enabled: Boolean,
        minimumAmount: Int,
        maximumAmount: Int,
        publicKeyOrId: String,
        secretKey: String,
        webhookSecret: String = "",
        instructions: String = "",
        createOrderEndpoint: String = "",
        statusEndpoint: String = ""
    ): Result<String> {
        return try {
            val safeMin = minimumAmount.coerceAtLeast(1)
            val safeMax = maximumAmount.coerceAtLeast(safeMin)
            val payload = JSONObject().apply {
                put("action", "save_config")
                put("gateway", gateway.wireValue)
                put("mode", mode.wireValue)
                put("enabled", enabled)
                put("minimumAmount", safeMin)
                put("maximumAmount", safeMax)
                put("instructions", instructions.trim())
                when (gateway) {
                    ActivePaymentGateway.PAYU -> {
                        put("merchantKey", publicKeyOrId.trim())
                        if (secretKey.isNotBlank()) put("merchantSalt", secretKey.trim())
                    }
                    ActivePaymentGateway.RAZORPAY -> {
                        put("keyId", publicKeyOrId.trim())
                        if (secretKey.isNotBlank()) put("keySecret", secretKey.trim())
                        if (webhookSecret.isNotBlank()) put("webhookSecret", webhookSecret.trim())
                    }
                    ActivePaymentGateway.CASHFREE -> {
                        put("appId", publicKeyOrId.trim())
                        if (secretKey.isNotBlank()) put("secretKey", secretKey.trim())
                        if (webhookSecret.isNotBlank()) put("webhookSecret", webhookSecret.trim())
                    }
                    ActivePaymentGateway.LUMOUPI -> {
                        if (createOrderEndpoint.isNotBlank()) put("createOrderEndpoint", createOrderEndpoint.trim())
                        if (statusEndpoint.isNotBlank()) put("statusEndpoint", statusEndpoint.trim())
                        if (secretKey.isNotBlank()) put("apiToken", secretKey.trim())
                    }
                    else -> {}
                }
            }
            val (status, json) = postToCloudFunction(
                functionName = "adminManagePaymentGateway",
                body = payload,
                includeAuth = true,
                timeoutMs = 15000,
                forceRefreshToken = false
            )
            if (status in 200..299 && json?.optBoolean("success") == true) {
                refreshPaymentGatewayConfig(forceServer = true)
                Result.success(json.optString("message").ifBlank { "${gateway.displayName} configuration saved." })
            } else {
                val msg = json?.optString("message").orEmpty()
                    .ifBlank { "Unable to save ${gateway.displayName} configuration. Ensure backend Cloud Functions are deployed." }
                Result.failure(Exception(msg))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminTestGatewayConnection(
        gateway: ActivePaymentGateway,
        mode: GatewayMode,
        publicKeyOrId: String,
        secretKey: String,
        createOrderEndpoint: String = ""
    ): Result<GatewayConnectionTestResult> {
        return try {
            val payload = JSONObject().apply {
                put("action", "test_connection")
                put("gateway", gateway.wireValue)
                put("mode", mode.wireValue)
                when (gateway) {
                    ActivePaymentGateway.PAYU -> {
                        if (publicKeyOrId.isNotBlank()) put("merchantKey", publicKeyOrId.trim())
                        if (secretKey.isNotBlank()) put("merchantSalt", secretKey.trim())
                    }
                    ActivePaymentGateway.RAZORPAY -> {
                        if (publicKeyOrId.isNotBlank()) put("keyId", publicKeyOrId.trim())
                        if (secretKey.isNotBlank()) put("keySecret", secretKey.trim())
                    }
                    ActivePaymentGateway.CASHFREE -> {
                        if (publicKeyOrId.isNotBlank()) put("appId", publicKeyOrId.trim())
                        if (secretKey.isNotBlank()) put("secretKey", secretKey.trim())
                    }
                    ActivePaymentGateway.LUMOUPI -> {
                        if (createOrderEndpoint.isNotBlank()) put("createOrderEndpoint", createOrderEndpoint.trim())
                        if (secretKey.isNotBlank()) put("apiToken", secretKey.trim())
                    }
                    else -> {}
                }
            }
            val (status, json) = postToCloudFunction(
                functionName = "adminManagePaymentGateway",
                body = payload,
                includeAuth = true,
                timeoutMs = 20000,
                forceRefreshToken = false
            )
            if (status in 200..299 && json?.optBoolean("success") == true) {
                refreshPaymentGatewayConfig(forceServer = true)
                Result.success(
                    GatewayConnectionTestResult(
                        gateway = gateway,
                        connected = json.optBoolean("connected", false),
                        status = json.optString("status", "FAILED"),
                        message = json.optString("message", "Connection test completed."),
                        lastTestedAtMs = json.optLong("lastTestedAtMs", System.currentTimeMillis())
                    )
                )
            } else {
                val msg = json?.optString("message").orEmpty()
                    .ifBlank { "Connection test failed. Ensure Cloud Function adminManagePaymentGateway is deployed." }
                Result.failure(Exception(msg))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveManualUpiSettings(settings: ManualUpiSettings): Result<Unit> {
        return try {
            val appRef = db.collection("appSettings").document("global")
            val manualRef = db.collection("paymentSettings").document("manualUpi")

            db.runTransaction { tx ->
                val appSnap = tx.get(appRef)
                tx.get(manualRef)

                val plan = PaymentGatewayMutationPlanner.planSaveManualUpiConfig(
                    settings = settings,
                    timestampValue = FieldValue.serverTimestamp()
                )

                val currentActive = ActivePaymentGateway.fromWireValue(appSnap.getString("activePaymentGateway"))
                if (!settings.enabled && currentActive != null && currentActive != ActivePaymentGateway.MANUAL_UPI && currentActive != ActivePaymentGateway.NONE) {
                    val safeAppFields = LinkedHashMap(plan.appSettingsPatch).apply {
                        remove("activePaymentGateway")
                        remove("manualUpiEnabled")
                        remove("lumoupiEnabled")
                        remove("payuEnabled")
                        remove("razorpayEnabled")
                        remove("cashfreeEnabled")
                        remove("gatewayEnabled")
                    }
                    val safeManualFields = LinkedHashMap(plan.manualUpiPatch).apply {
                        remove("enabled")
                        remove("gatewayEnabled")
                        remove("isActive")
                        put("activePaymentGateway", currentActive.wireValue)
                    }
                    tx.set(appRef, safeAppFields, SetOptions.merge())
                    tx.set(manualRef, safeManualFields, SetOptions.merge())
                } else {
                    tx.set(appRef, plan.appSettingsPatch, SetOptions.merge())
                    tx.set(manualRef, plan.manualUpiPatch, SetOptions.merge())
                }
                null
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Initiates an automated online payment order (PayU, Razorpay, Cashfree, or Lumoupi)
     * strictly through Firebase Cloud Functions (`asia-south1`).
     * SECURITY: Zero gateway secrets exist on the Android client; the server creates
     * the order via official gateway APIs and returns a signed HTTPS checkout URL.
     */
    suspend fun createLumoupiDepositOrder(
        amount: Int,
        clientRequestId: String,
        @Suppress("UNUSED_PARAMETER") lumoupiSettings: LumoupiSettings? = null
    ): Result<LumoupiOrderResponse> {
        return try {
            val payload = JSONObject().apply {
                put("amount", amount)
                if (clientRequestId.isNotBlank()) put("clientRequestId", clientRequestId.trim())
            }
            val (status, json) = postToCloudFunction(
                functionName = "createPaymentOrder",
                body = payload,
                includeAuth = true,
                timeoutMs = 20000,
                forceRefreshToken = false
            )
            if (status in 200..299 && json?.optBoolean("success") == true) {
                val paymentUrl = json.optString("paymentUrl", "").trim()
                val orderId = json.optString("orderId", "").trim()
                val gw = json.optString("gateway", "online").trim()
                val gwName = json.optString("gatewayName", "")
                    .ifBlank { ActivePaymentGateway.fromWireValue(gw)?.displayName ?: "Online Gateway" }
                if (paymentUrl.isBlank() || orderId.isBlank()) {
                    return Result.failure(Exception("Invalid payment order response from server."))
                }
                Result.success(
                    LumoupiOrderResponse(
                        orderId = orderId,
                        depositId = json.optString("depositId", orderId),
                        transactionId = json.optString("transactionId", "deposit_$orderId"),
                        amount = json.optDouble("amount", amount.toDouble()),
                        status = json.optString("status", "PENDING"),
                        paymentUrl = paymentUrl,
                        gateway = gw,
                        gatewayName = gwName
                    )
                )
            } else {
                val safeCode = json?.optString("code").orEmpty().take(48)
                Log.w("MOIN_PAY", "createPaymentOrder failed status=$status code=$safeCode hasJson=${json != null}")
                val msg = json?.optString("message").orEmpty()
                    .ifBlank { "Payment service is temporarily unavailable. Please try again." }
                Result.failure(Exception(msg))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Verifies payment status strictly server-side via `verifyPaymentStatus` Cloud Function.
     * Wallet balance is credited ONLY by the backend after cryptographic & API verification.
     */
    suspend fun checkLumoupiPaymentStatus(
        orderId: String,
        @Suppress("UNUSED_PARAMETER") lumoupiSettings: LumoupiSettings? = null
    ): Result<LumoupiStatusResponse> {
        return try {
            val payload = JSONObject().apply {
                put("orderId", orderId.trim())
            }
            val (status, json) = postToCloudFunction(
                functionName = "verifyPaymentStatus",
                body = payload,
                includeAuth = true,
                timeoutMs = 20000,
                forceRefreshToken = false
            )
            if (status in 200..299 && json?.optBoolean("success") == true) {
                Result.success(
                    LumoupiStatusResponse(
                        orderId = json.optString("orderId", orderId),
                        depositId = json.optString("depositId", orderId),
                        transactionId = json.optString("transactionId", "deposit_$orderId"),
                        amount = json.optDouble("amount", 0.0),
                        status = json.optString("status", "PENDING"),
                        balanceCredited = json.optBoolean("balanceCredited", false),
                        utr = json.optString("utr", ""),
                        message = json.optString("message", ""),
                        gateway = json.optString("gateway", "")
                    )
                )
            } else {
                val safeCode = json?.optString("code").orEmpty().take(48)
                Log.w("MOIN_PAY", "verifyPaymentStatus failed status=$status code=$safeCode hasJson=${json != null}")
                val msg = json?.optString("message").orEmpty()
                    .ifBlank { "Unable to verify payment status right now. Please try again." }
                Result.failure(Exception(msg))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun parseDepositDocument(doc: DocumentSnapshot): Deposit? {
        return try {
            val rawUtr = (doc.getString("utr")
                ?: doc.getString("utrNumber")
                ?: doc.getString("utr_number")
                ?: doc.getString("transactionReference")
                ?: doc.getString("referenceId")
                ?: doc.getString("orderId")
                ?: "").trim()
            val rawRemark = (doc.getString("adminRemark")
                ?: doc.getString("rejectionReason")
                ?: doc.getString("reason")
                ?: doc.getString("rejectReason")
                ?: doc.getString("adminNote")
                ?: "").trim()
            val resolvedUserId = (doc.getString("userId")
                ?: doc.getString("uid")
                ?: doc.getString("user_id")
                ?: "").trim()
            val rawAmount = extractNumberField(doc, "amount", "value", "total")
            val createdAt = extractSafeTimestamp(doc, "createdAt")
                ?: extractSafeTimestamp(doc, "timestamp")
                ?: extractSafeTimestamp(doc, "date")
                ?: extractSafeTimestamp(doc, "created_at")
            val updatedAt = extractSafeTimestamp(doc, "updatedAt")
                ?: extractSafeTimestamp(doc, "rejectedAt")
                ?: extractSafeTimestamp(doc, "approvedAt")
                ?: extractSafeTimestamp(doc, "processedAt")
                ?: extractSafeTimestamp(doc, "reviewedAt")
                ?: createdAt
            val processedAt = extractSafeTimestamp(doc, "processedAt")
                ?: extractSafeTimestamp(doc, "rejectedAt")
                ?: extractSafeTimestamp(doc, "approvedAt")
                ?: extractSafeTimestamp(doc, "reviewedAt")
                ?: updatedAt
            val rawStatus = (doc.getString("status") ?: "PENDING").trim()
            val statusLower = rawStatus.lowercase(Locale.US)
            val normalizedDepStatus = when {
                doc.getBoolean("balanceCredited") == true ||
                    statusLower in setOf("approved", "accept", "accepted", "success", "successful", "completed", "verified", "paid", "credited") -> "APPROVED"
                statusLower in setOf("rejected", "reject", "declined", "failed", "cancelled", "canceled") -> "REJECTED"
                else -> "PENDING"
            }
            Deposit(
                id = doc.id,
                depositId = (doc.getString("depositId") ?: doc.id).trim(),
                userId = resolvedUserId,
                userEmail = (doc.getString("userEmail") ?: doc.getString("email") ?: "").trim(),
                userName = (doc.getString("userName") ?: doc.getString("name") ?: "").trim(),
                freeFireName = (doc.getString("freeFireName") ?: doc.getString("ffName") ?: "").trim(),
                freeFireUid = (doc.getString("freeFireUid") ?: doc.getString("ffUid") ?: "").trim(),
                amount = rawAmount,
                amountPaise = doc.getLong("amountPaise") ?: MoneyUtils.doubleToPaise(rawAmount),
                utr = rawUtr,
                utrNumber = (doc.getString("utrNumber") ?: rawUtr).trim(),
                normalizedUtr = (doc.getString("normalizedUtr") ?: DepositConfig.normalizeUtr(rawUtr)).trim(),
                paymentMethod = (doc.getString("paymentMethod") ?: "UPI").trim(),
                screenshotUrl = (doc.getString("screenshotUrl") ?: "").trim(),
                note = (doc.getString("note") ?: "").trim(),
                status = normalizedDepStatus,
                balanceCredited = doc.getBoolean("balanceCredited") ?: (normalizedDepStatus == "APPROVED"),
                requestId = (doc.getString("requestId") ?: doc.getString("clientRequestId") ?: "").trim(),
                transactionId = (doc.getString("transactionId") ?: doc.getString("txId") ?: "").trim(),
                rejectionReason = rawRemark,
                adminRemark = rawRemark,
                isTestUser = isTestUserDocument(doc),
                accountType = extractStringField(doc, "accountType", "userType").ifBlank { if (isTestUserDocument(doc)) "TEST" else "REAL" },
                createdAt = createdAt,
                updatedAt = updatedAt,
                processedAt = processedAt,
                approvedAt = extractSafeTimestamp(doc, "approvedAt"),
                approvedBy = (doc.getString("approvedBy") ?: "").trim(),
                reviewedAt = extractSafeTimestamp(doc, "reviewedAt"),
                reviewedBy = (doc.getString("reviewedBy") ?: "").trim(),
                gateway = (doc.getString("gateway") ?: "").trim(),
                orderId = (doc.getString("orderId") ?: doc.getString("order_id") ?: "").trim(),
                paymentUrl = (doc.getString("paymentUrl") ?: doc.getString("payment_url") ?: "").trim()
            )
        } catch (_: Exception) {
            null
        }
    }

    fun observeUserDeposits(userId: String): Flow<List<Deposit>> = callbackFlow {
        val depByUserId = LinkedHashMap<String, Deposit>()
        val depByUid = LinkedHashMap<String, Deposit>()

        fun emitDeduplicated() {
            val merged = LinkedHashMap<String, Deposit>()
            merged.putAll(depByUserId)
            for ((k, v) in depByUid) {
                merged.putIfAbsent(k, v)
            }
            val list = deduplicateDepositRecords(merged.values.toList())
                .sortedByDescending { it.createdAt?.seconds ?: 0L }
            trySend(list)
        }

        val query = db.collection("deposits").whereEqualTo("userId", userId)
        val listener = query.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "observeUserDeposits error (code=${error.code}): ${error.message}")
                close(error)
                return@addSnapshotListener
            }
            if (snapshot != null) {
                depByUserId.clear()
                for (doc in snapshot.documents) {
                    parseDepositDocument(doc)?.let { depByUserId[it.id] = it }
                }
                emitDeduplicated()
            } else {
                trySend(emptyList())
            }
        }

        val uidQuery = db.collection("deposits").whereEqualTo("uid", userId)
        val uidListener = uidQuery.addSnapshotListener { snapshot, error ->
            if (error != null) return@addSnapshotListener
            if (snapshot != null) {
                depByUid.clear()
                for (doc in snapshot.documents) {
                    parseDepositDocument(doc)?.let { depByUid[it.id] = it }
                }
                emitDeduplicated()
            }
        }

        awaitClose {
            listener.remove()
            uidListener.remove()
        }
    }

    // -------------------------------------------------------------
    // DEPOSIT & WITHDRAWAL
    // -------------------------------------------------------------
    suspend fun submitDepositRequest(
        amount: Int,
        utr: String,
        paymentMethod: String = "MANUAL_UPI",
        screenshotUrl: String = "",
        note: String = "",
        userProfile: UserProfile,
        clientRequestId: String = "",
        minAmount: Int = 50,
        maxAmount: Int = 50000
    ): Result<Unit> {
        val currentUser = auth.currentUser
            ?: return Result.failure(Exception("Please sign in to submit a deposit request."))
        val uid = currentUser.uid
        try {
            currentUser.getIdToken(false).await()
        } catch (_: Exception) {
            try {
                currentUser.getIdToken(true).await()
            } catch (_: Exception) {
                return Result.failure(Exception("Please sign in again to submit your deposit."))
            }
        }
        if (userProfile.isAccountBlocked) {
            return Result.failure(Exception("ACCOUNT_BLOCKED: Your account has been blocked by Admin."))
        }
        if (userProfile.isTestAccount) {
            return Result.failure(Exception("Test accounts cannot submit real deposit requests."))
        }
        val cleanUtr = utr.trim()
        val normalizedUtr = DepositConfig.normalizeUtr(cleanUtr)
        val safeMin = minAmount.coerceAtLeast(1)
        val safeMax = maxAmount.coerceAtLeast(safeMin)
        if (amount < safeMin || amount > safeMax) {
            return Result.failure(Exception("Enter an amount between ₹$safeMin and ₹$safeMax."))
        }
        DepositConfig.validateUtr(cleanUtr)?.let { validationMsg ->
            return Result.failure(Exception(validationMsg))
        }
        if (screenshotUrl.isBlank()) {
            return Result.failure(Exception("Please upload your payment screenshot before submitting."))
        }

        val amountPaise = MoneyUtils.rupeesToPaise(amount.toLong())
            ?: return Result.failure(Exception("Invalid deposit amount."))
        val cleanReqId = clientRequestId.trim().replace(Regex("[^A-Za-z0-9_-]"), "").take(48)

        // SECURITY FIRST: Submit Manual UPI deposit through authoritative asia-south1 Cloud Function
        // (enforces Play Integrity, App Check, server-side UTR uniqueness, and immutable ledger writes)
        val backendFirstResult = trySubmitDepositViaBackend(
            amount = amount,
            utr = cleanUtr,
            screenshotUrl = screenshotUrl,
            clientRequestId = cleanReqId
        )
        if (backendFirstResult != null) {
            return backendFirstResult
        }

        val depositDocId = if (cleanReqId.isNotBlank()) "${uid}_${cleanReqId}" else db.collection("deposits").document().id
        val txDocId = "deposit_${depositDocId}"

        val normalizedUtrDocId = DepositConfig.safeUtrDocId(normalizedUtr)

        val txDocRef = db.collection("transactions").document(txDocId)
        val pendingTxPayload = hashMapOf<String, Any>(
            "id" to txDocId,
            "transactionId" to txDocId,
            "uid" to uid,
            "userId" to uid,
            "type" to "DEPOSIT",
            "gateway" to "manual_upi",
            "paymentMethod" to "MANUAL_UPI",
            "amount" to amount,
            "amountPaise" to amountPaise,
            "balanceType" to "MAIN",
            "title" to "Manual UPI",
            "description" to "Manual UPI • UTR: $cleanUtr • Payment verification pending.",
            "status" to "PENDING",
            "depositId" to depositDocId,
            "requestId" to cleanReqId,
            "orderId" to cleanUtr,
            "rejectionReason" to "",
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )

        suspend fun executeDepositTransaction(
            includeUsedUtrs: Boolean = true,
            includeTransactionDoc: Boolean = true,
            minimalDepositFields: Boolean = false
        ) {
            val depositRef = db.collection("deposits").document(depositDocId)
            val userRef = db.collection("users").document(uid)
            val rawUtrDocId = cleanUtr.replace("/", "_").replace(".", "_")
            val utrDocRef = db.collection("used_utrs").document(normalizedUtrDocId)
            val legacyRawUtrRef = if (rawUtrDocId.isNotBlank() && rawUtrDocId != normalizedUtrDocId) {
                db.collection("used_utrs").document(rawUtrDocId)
            } else null

            // Pre-check if an orphaned used_utrs record from a prior failed non-transactional attempt by this same user exists
            val allowOrphanedSameUserUtrOverwrite = if (includeUsedUtrs) {
                try {
                    val preUtr = utrDocRef.get().await()
                    if (preUtr.exists() && preUtr.getString("userId") == uid) {
                        val linkedDepId = preUtr.getString("depositId")?.trim().orEmpty()
                        linkedDepId.isBlank() || linkedDepId == depositDocId ||
                            !db.collection("deposits").document(linkedDepId).get().await().exists()
                    } else {
                        false
                    }
                } catch (_: Exception) {
                    false
                }
            } else {
                // When used_utrs is restricted by an external rules deployment, still prevent duplicate UTRs across user's own deposits
                try {
                    val userDeps = db.collection("deposits").whereEqualTo("userId", uid).get().await()
                    val dupExists = userDeps.documents.any { doc ->
                        doc.id != depositDocId &&
                            DepositConfig.normalizeUtr(doc.getString("utr") ?: doc.getString("utrNumber") ?: "") == normalizedUtr &&
                            !(doc.getString("status") ?: "").equals("rejected", ignoreCase = true)
                    }
                    if (dupExists) {
                        throw IllegalStateException("This UTR / Transaction ID has already been submitted. Please check your transaction history.")
                    }
                } catch (dupErr: IllegalStateException) {
                    throw dupErr
                } catch (_: Exception) {}
                false
            }

            db.runTransaction { tx ->
                // PHASE 1: ALL READS FIRST (Trusted User Type + Idempotency + Duplicate UTR)
                val userSnap = tx.get(userRef)
                val existingDepSnap = tx.get(depositRef)
                val existingTxSnap = if (includeTransactionDoc) tx.get(txDocRef) else null
                val utrSnap = if (includeUsedUtrs) tx.get(utrDocRef) else null
                val legacyUtrSnap = if (includeUsedUtrs && legacyRawUtrRef != null) tx.get(legacyRawUtrRef) else null

                if (isBlockedUserDocument(userSnap)) {
                    throw IllegalStateException("ACCOUNT_BLOCKED: Your account has been blocked by Admin.")
                }
                if (isTestUserDocument(userSnap)) {
                    throw IllegalStateException("Test accounts cannot submit real deposit requests.")
                }

                // Idempotent retry: same clientRequestId + same user already committed -> succeed without duplicate
                val depAlreadyOwned = existingDepSnap.exists() &&
                    (existingDepSnap.getString("userId") == uid || existingDepSnap.getString("uid") == uid)
                val txAlreadyOwned = !includeTransactionDoc || (existingTxSnap != null && existingTxSnap.exists() &&
                    (existingTxSnap.getString("userId") == uid || existingTxSnap.getString("uid") == uid))
                if (depAlreadyOwned && txAlreadyOwned) {
                    return@runTransaction
                }

                if (includeUsedUtrs && utrSnap != null) {
                    val isSameUserOrphanRetry = utrSnap.exists() && utrSnap.getString("userId") == uid &&
                        (allowOrphanedSameUserUtrOverwrite || utrSnap.getString("depositId") == depositRef.id)
                    if ((utrSnap.exists() && !isSameUserOrphanRetry) ||
                        (legacyUtrSnap != null && legacyUtrSnap.exists() && legacyUtrSnap.getString("userId") != uid)
                    ) {
                        throw IllegalStateException("This UTR / Transaction ID has already been submitted. Please check your transaction history.")
                    }
                }

                // PHASE 2: ALL WRITES AFTER READS (Client NEVER credits wallet or sets admin approval fields)
                if (includeUsedUtrs) {
                    tx.set(utrDocRef, mapOf(
                        "utr" to normalizedUtr,
                        "rawUtr" to cleanUtr,
                        "utrNumber" to cleanUtr,
                        "normalizedUtr" to normalizedUtr,
                        "userId" to uid,
                        "depositId" to depositRef.id,
                        "requestId" to cleanReqId,
                        "amount" to amount,
                        "amountPaise" to amountPaise,
                        "createdAt" to FieldValue.serverTimestamp()
                    ))
                }

                // Note: Use lowercase "pending" and omit admin/server-managed fields ('transactionId', 'rejectionReason', 'adminRemark')
                // so deposits comply with both legacy and updated Firestore security rules.
                val data = if (minimalDepositFields) {
                    hashMapOf<String, Any>(
                        "depositId" to depositRef.id,
                        "userId" to uid,
                        "userEmail" to userProfile.email,
                        "userName" to userProfile.fullName.ifBlank { userProfile.email },
                        "freeFireName" to userProfile.ffName,
                        "freeFireUid" to userProfile.ffUid,
                        "amount" to amount,
                        "utr" to cleanUtr,
                        "paymentMethod" to "MANUAL_UPI",
                        "screenshotUrl" to screenshotUrl,
                        "status" to "pending",
                        "balanceCredited" to false,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                } else {
                    hashMapOf<String, Any>(
                        "id" to depositRef.id,
                        "depositId" to depositRef.id,
                        "gateway" to "manual_upi",
                        "paymentMethod" to "MANUAL_UPI",
                        "requestId" to cleanReqId,
                        "clientRequestId" to cleanReqId,
                        "uid" to uid,
                        "userId" to uid,
                        "userEmail" to userProfile.email,
                        "userName" to userProfile.fullName.ifBlank { userProfile.email },
                        "freeFireName" to userProfile.ffName,
                        "freeFireUid" to userProfile.ffUid,
                        "amount" to amount,
                        "amountPaise" to amountPaise,
                        "utr" to cleanUtr,
                        "utrNumber" to cleanUtr,
                        "normalizedUtr" to normalizedUtr,
                        "screenshotUrl" to screenshotUrl,
                        "note" to note.trim(),
                        "status" to "pending",
                        "balanceCredited" to false,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                }
                tx.set(depositRef, data)

                if (includeTransactionDoc && existingTxSnap != null && !existingTxSnap.exists()) {
                    tx.set(txDocRef, pendingTxPayload)
                }
            }.await()
        }

        try {
            try {
                executeDepositTransaction(
                    includeUsedUtrs = true,
                    includeTransactionDoc = true,
                    minimalDepositFields = false
                )
            } catch (firstErr: Exception) {
                val firstFsErr = generateSequence(firstErr as Throwable?) { it.cause }
                    .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                    .firstOrNull()
                if (firstFsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    firstFsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED
                ) {
                    // Refresh Firebase ID token once and retry without used_utrs if external rules deny used_utrs
                    currentUser.getIdToken(true).await()
                    try {
                        executeDepositTransaction(
                            includeUsedUtrs = false,
                            includeTransactionDoc = true,
                            minimalDepositFields = false
                        )
                    } catch (secondErr: Exception) {
                        val secondFsErr = generateSequence(secondErr as Throwable?) { it.cause }
                            .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                            .firstOrNull()
                        if (secondFsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                            // Try backend asia-south1 submitDepositRequest Cloud Function if deployed
                            val backendDepositResult = trySubmitDepositViaBackend(
                                amount = amount,
                                utr = cleanUtr,
                                screenshotUrl = screenshotUrl,
                                clientRequestId = cleanReqId
                            )
                            if (backendDepositResult != null) {
                                backendDepositResult.getOrThrow()
                            } else {
                                // Retry without writing transactions doc inside the deposit transaction
                                try {
                                    executeDepositTransaction(
                                        includeUsedUtrs = false,
                                        includeTransactionDoc = false,
                                        minimalDepositFields = false
                                    )
                                } catch (thirdErr: Exception) {
                                    val thirdFsErr = generateSequence(thirdErr as Throwable?) { it.cause }
                                        .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                                        .firstOrNull()
                                    if (thirdFsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                                        // Final Firestore fallback with strict core deposit fields only
                                        executeDepositTransaction(
                                            includeUsedUtrs = false,
                                            includeTransactionDoc = false,
                                            minimalDepositFields = true
                                        )
                                    } else {
                                        throw thirdErr
                                    }
                                }
                                // Best-effort non-fatal pending transaction doc write
                                try {
                                    txDocRef.set(pendingTxPayload).await()
                                } catch (_: Exception) {}
                            }
                        } else {
                            throw secondErr
                        }
                    }
                } else {
                    throw firstErr
                }
            }

            return Result.success(Unit)
        } catch (e: Exception) {
            val throwableChain = generateSequence(e as Throwable?) { it.cause }.toList()
            val firestoreException = throwableChain
                .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                .firstOrNull()
            Log.e(
                "MOIN_DEPOSIT",
                "submitDepositRequest failed depositId=$depositDocId amount=$amount code=${firestoreException?.code} msg=${e.message}",
                e
            )
            val friendlyMsg = when {
                e.message?.contains("Test account", ignoreCase = true) == true ->
                    "Test accounts cannot submit real deposit requests."
                e.message?.contains("already been submitted", ignoreCase = true) == true ||
                e.message?.contains("already submitted", ignoreCase = true) == true ->
                    "This UTR / Transaction ID has already been submitted. Please check your deposit history."
                firestoreException?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAVAILABLE ||
                firestoreException?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                    "Internet connection required. Please try again."
                firestoreException?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                    "Session expired. Please sign in again and retry."
                firestoreException?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    "Permission denied while submitting deposit. Please sign out and sign in again."
                firestoreException?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.INVALID_ARGUMENT ->
                    "Screenshot or deposit details are invalid. Please pick a smaller payment screenshot and try again."
                else -> "Unable to submit deposit. Please try again."
            }
            return Result.failure(Exception(friendlyMsg))
        }
    }

    suspend fun uploadDepositScreenshot(
        imageBytes: ByteArray,
        utr: String,
        mimeType: String? = null
    ): Result<String> {
        val validation = ManualUpiScreenshotValidator.validate(imageBytes, mimeType)
        if (!validation.isValid) {
            return Result.failure(IllegalArgumentException(validation.errorMessage ?: "Only PNG, JPG/JPEG, and WEBP screenshots are allowed."))
        }
        val uid = requireUserId()
        val timestamp = System.currentTimeMillis()
        val cleanUtr = utr.filter { it.isLetterOrDigit() }.ifBlank { "receipt" }

        // Compress real screenshots into crisp <=180 KB JPEG so Storage upload is fast
        // AND the resilient Base64 Data URL fallback never exceeds Firestore's 1 MiB document limit.
        val compressedJpeg = com.example.util.ImageUploadHelper.compressImageBytes(
            rawBytes = imageBytes,
            maxDimension = 1080,
            initialQuality = 78,
            maxBytes = 180_000
        )
        val uploadBytes = compressedJpeg ?: imageBytes
        val uploadMimeType = if (compressedJpeg != null) "image/jpeg" else validation.normalizedMimeType
        val uploadExt = if (compressedJpeg != null) "jpg" else validation.fileExtension
        val filename = "${timestamp}_${cleanUtr}.${uploadExt}"

        val availableBucket = resolveAvailableStorageBucket()
        val storageUrl = if (availableBucket != null) {
            try {
                withTimeoutOrNull(10_000L) {
                    val activeStorage = storageInstanceForBucket(availableBucket)
                    activeStorage.maxUploadRetryTimeMillis = 8_000L
                    val ref = activeStorage.reference.child("deposit_screenshots/$uid/$filename")
                    val metadata = com.google.firebase.storage.StorageMetadata.Builder()
                        .setContentType(uploadMimeType)
                        .setCustomMetadata("userId", uid)
                        .setCustomMetadata("utr", utr)
                        .build()

                    ref.putBytes(uploadBytes, metadata).await()
                    ref.downloadUrl.await().toString()
                }
            } catch (e: Exception) {
                Log.w("MOIN_DEPOSIT", "Storage upload failed, switching to compressed inline fallback: ${e.message}")
                null
            }
        } else {
            null
        }

        if (!storageUrl.isNullOrBlank()) {
            return Result.success(storageUrl)
        }

        // Resilient fallback: store compact Base64 Data URL safely under Firestore's 1 MiB limit
        val fallbackBytes = if (uploadBytes.size <= 450_000) {
            uploadBytes
        } else {
            com.example.util.ImageUploadHelper.compressImageBytes(
                rawBytes = imageBytes,
                maxDimension = 720,
                initialQuality = 60,
                maxBytes = 150_000
            ) ?: return Result.failure(
                IllegalArgumentException("Screenshot file is too large to upload. Please select a smaller screenshot.")
            )
        }
        val fallbackMime = if (fallbackBytes !== imageBytes) "image/jpeg" else uploadMimeType
        return try {
            val base64 = android.util.Base64.encodeToString(fallbackBytes, android.util.Base64.NO_WRAP)
            val dataUrl = "data:$fallbackMime;base64,$base64"
            Result.success(dataUrl)
        } catch (e: Exception) {
            Log.e("MOIN_DEPOSIT", "Inline screenshot fallback encoding failed: ${e.message}")
            Result.failure(Exception("Unable to upload payment screenshot. Please try again."))
        }
    }

    suspend fun submitWithdrawalRequest(
        amount: Int,
        upiId: String,
        accountHolderName: String,
        bankAccount: String = "",
        ifscCode: String = "",
        clientRequestId: String = "",
        maxWithdrawal: Int = WithdrawalConfig.MAX_WITHDRAWAL_RUPEES
    ): Result<Unit> {
        val currentUser = auth.currentUser
            ?: return Result.failure(Exception("Please sign in to submit a withdrawal request."))
        val uid = currentUser.uid
        try {
            currentUser.getIdToken(false).await()
        } catch (_: Exception) {
            try {
                currentUser.getIdToken(true).await()
            } catch (refreshErr: Exception) {
                return Result.failure(Exception("Session expired. Please sign in again.", refreshErr))
            }
        }
        val effectiveMax = WithdrawalConfig.effectiveMaxWithdrawalRupees(maxWithdrawal)
        if (amount < WithdrawalConfig.MIN_WITHDRAWAL_RUPEES) {
            return Result.failure(Exception("Minimum withdrawal is ₹${WithdrawalConfig.MIN_WITHDRAWAL_RUPEES}"))
        }
        if (amount > effectiveMax) {
            return Result.failure(Exception("Maximum withdrawal per request is ₹$effectiveMax"))
        }
        val amountPaise = MoneyUtils.rupeesToPaise(amount.toLong())
            ?: return Result.failure(Exception("Invalid withdrawal amount"))
        if (amountPaise <= 0L) {
            return Result.failure(Exception("Invalid withdrawal amount"))
        }
        val amountDouble = MoneyUtils.paiseToRupeesDouble(amountPaise)

        val isBankPayout = bankAccount.isNotBlank() && ifscCode.isNotBlank()
        if (!isBankPayout && upiId.isBlank()) {
            return Result.failure(Exception("Valid UPI ID is required"))
        }
        if (isBankPayout && (bankAccount.isBlank() || ifscCode.isBlank() || accountHolderName.isBlank())) {
            return Result.failure(Exception("Please fill all bank details: Name, Account Number, and IFSC"))
        }

        val cleanReqId = clientRequestId.trim().replace(Regex("[^A-Za-z0-9_-]"), "").take(48)

        // SECURITY FIRST: Execute withdrawal atomically via authoritative asia-south1 Cloud Function
        // (enforces Play Integrity, server-side winningBalance validation, idempotency, and immutable ledger)
        val backendWithdrawResult = trySubmitWithdrawalViaBackend(
            amount = amount,
            upiId = upiId.trim(),
            accountHolderName = accountHolderName.trim(),
            bankAccount = bankAccount.trim(),
            ifscCode = ifscCode.trim(),
            clientRequestId = cleanReqId
        )
        if (backendWithdrawResult != null) {
            return backendWithdrawResult
        }

        val withdrawalDocId = if (cleanReqId.isNotBlank()) "${uid}_${cleanReqId}" else db.collection("withdrawals").document().id
        val txDocId = "withdrawal_${withdrawalDocId}"

        suspend fun executeWithdrawalTransaction() {
            val walletRef = db.collection("wallets").document(uid)
            val userRef = db.collection("users").document(uid)
            val withdrawalDocRef = db.collection("withdrawals").document(withdrawalDocId)
            val txDocRef = db.collection("transactions").document(txDocId)

            db.runTransaction { tx ->
                // PHASE 1: ALL READS FIRST
                val existingWithdrawalSnap = tx.get(withdrawalDocRef)
                val existingTxSnap = tx.get(txDocRef)
                val walletSnap = tx.get(walletRef)
                val userSnap = tx.get(userRef)

                if (isBlockedUserDocument(userSnap)) {
                    throw IllegalStateException("ACCOUNT_BLOCKED: Your account has been blocked by Admin.")
                }
                if (isTestUserDocument(userSnap)) {
                    throw IllegalStateException("Test accounts cannot submit real withdrawal requests.")
                }

                // Idempotency guard: if this exact withdrawal or its transaction already exists for this user, return without duplicate deduction
                if ((existingWithdrawalSnap.exists() && existingWithdrawalSnap.getString("userId") == uid) ||
                    (existingTxSnap.exists() && existingTxSnap.getString("userId") == uid)
                ) {
                    return@runTransaction
                }

                val wRuleMain = if (walletSnap.exists()) extractStrictRuleNumber(walletSnap, "mainBalance") else 0.0
                val wRuleBonus = if (walletSnap.exists()) extractStrictRuleNumber(walletSnap, "bonusBalance") else 0.0
                val wRuleWin = if (walletSnap.exists()) extractStrictRuleNumber(walletSnap, "winningBalance") else 0.0
                val wRuleWinnings = if (walletSnap.exists()) extractStrictRuleNumber(walletSnap, "winnings") else 0.0
                val wRuleDepBal = if (walletSnap.exists()) extractStrictRuleNumber(walletSnap, "depositBalance") else 0.0
                val wRuleWalletBal = if (walletSnap.exists()) extractStrictRuleNumber(walletSnap, "walletBalance") else 0.0
                val wRuleBal = if (walletSnap.exists()) extractStrictRuleNumber(walletSnap, "balance") else 0.0
                val wRuleExisting = wRuleMain + wRuleBonus + wRuleWin + wRuleWinnings + wRuleDepBal + wRuleWalletBal + wRuleBal

                val uRuleMain = if (userSnap.exists()) extractStrictRuleNumber(userSnap, "mainBalance") else 0.0
                val uRuleBonus = if (userSnap.exists()) extractStrictRuleNumber(userSnap, "bonusBalance") else 0.0
                val uRuleWin = if (userSnap.exists()) extractStrictRuleNumber(userSnap, "winningBalance") else 0.0
                val uRuleWinnings = if (userSnap.exists()) extractStrictRuleNumber(userSnap, "winnings") else 0.0
                val uRuleDepBal = if (userSnap.exists()) extractStrictRuleNumber(userSnap, "depositBalance") else 0.0
                val uRuleWalletBal = if (userSnap.exists()) extractStrictRuleNumber(userSnap, "walletBalance") else 0.0
                val uRuleBal = if (userSnap.exists()) extractStrictRuleNumber(userSnap, "balance") else 0.0
                val uRuleExisting = uRuleMain + uRuleBonus + uRuleWin + uRuleWinnings + uRuleDepBal + uRuleWalletBal + uRuleBal

                val wWinning = if (walletSnap.exists()) {
                    extractNumberField(walletSnap, "winningBalance", "winnings", "won")
                } else 0.0
                val uWinning = if (userSnap.exists()) {
                    extractNumberField(userSnap, "winningBalance", "winnings", "won")
                } else 0.0

                val winningPaise = MoneyUtils.doubleToPaise(maxOf(wWinning, uWinning))
                if (winningPaise < amountPaise) {
                    throw IllegalStateException("Insufficient Winning Balance! Available: ₹${(winningPaise / 100L).toInt()}")
                }

                val newWinningPaise = (winningPaise - amountPaise).coerceAtLeast(0L)
                val newWinning = MoneyUtils.paiseToRupeesDouble(newWinningPaise)
                val mainBal = if (walletSnap.exists()) extractNumberField(walletSnap, "mainBalance", "balance", "depositBalance") else uRuleMain
                val bonusBal = if (walletSnap.exists()) extractNumberField(walletSnap, "bonusBalance", "bonus") else uRuleBonus
                val totalBal = MoneyUtils.paiseToRupeesDouble(
                    MoneyUtils.doubleToPaise(mainBal) + MoneyUtils.doubleToPaise(bonusBal) + newWinningPaise
                )

                // PHASE 2: RULE-SAFE WALLET & USER UPDATES (strictly after all reads)
                if (walletSnap.exists()) {
                    val walletUpdates = mutableMapOf<String, Any>(
                        "userId" to uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if ((wRuleMain + wRuleBonus + newWinning + wRuleBal) <= wRuleExisting) {
                        walletUpdates["winningBalance"] = newWinning
                    } else {
                        val wAvailableWin = wRuleWin + wRuleWinnings
                        val wDeductFromWin = minOf(wAvailableWin, amountDouble)
                        walletUpdates["winningBalance"] = MoneyUtils.paiseToRupeesDouble(
                            (MoneyUtils.doubleToPaise(wAvailableWin) - MoneyUtils.doubleToPaise(wDeductFromWin)).coerceAtLeast(0L)
                        )
                        val remainingToDeduct = (amountDouble - wDeductFromWin).coerceAtLeast(0.0)
                        if (remainingToDeduct > 0.0 && walletSnap.contains("balance") && wRuleBal > 0.0) {
                            walletUpdates["balance"] = (wRuleBal - remainingToDeduct).coerceAtLeast(0.0)
                        }
                    }
                    if (walletSnap.contains("walletBalance")) {
                        walletUpdates["walletBalance"] = totalBal
                    }
                    tx.update(walletRef, walletUpdates)
                } else {
                    tx.set(walletRef, mapOf(
                        "id" to uid,
                        "userId" to uid,
                        "mainBalance" to mainBal,
                        "bonusBalance" to bonusBal,
                        "winningBalance" to newWinning,
                        "totalDeposited" to 0.0,
                        "totalWithdrawn" to 0.0,
                        "totalWon" to 0.0,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                }

                if (userSnap.exists() && uRuleExisting > 0.0) {
                    val userUpdates = mutableMapOf<String, Any>(
                        "userId" to uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    val hasUserComponents = userSnap.contains("mainBalance") ||
                        userSnap.contains("winningBalance") ||
                        userSnap.contains("bonusBalance")
                    if (!hasUserComponents) {
                        val reducedBal = (uRuleBal - amountDouble).coerceAtLeast(0.0)
                        userUpdates["balance"] = reducedBal
                        userUpdates["walletBalance"] = reducedBal
                    } else {
                        val projectedBalField = if (userSnap.contains("balance")) minOf(totalBal, uRuleBal) else 0.0
                        if ((uRuleMain + uRuleBonus + newWinning + projectedBalField) <= uRuleExisting) {
                            userUpdates["winningBalance"] = newWinning
                            userUpdates["walletBalance"] = totalBal
                            if (userSnap.contains("balance")) {
                                userUpdates["balance"] = projectedBalField
                            }
                        } else {
                            val uAvailWin = uRuleWin + uRuleWinnings
                            val targetWin = (uAvailWin - amountDouble).coerceAtLeast(0.0)
                            val rem = (amountDouble - uAvailWin).coerceAtLeast(0.0)
                            val targetBal = (uRuleBal - rem).coerceAtLeast(0.0)
                            userUpdates["winningBalance"] = targetWin
                            if (userSnap.contains("balance")) {
                                userUpdates["balance"] = targetBal
                            }
                            userUpdates["walletBalance"] = minOf(totalBal, uRuleMain + uRuleBonus + targetWin + targetBal)
                        }
                    }
                    tx.update(userRef, userUpdates)
                }

                val payoutMethod = if (isBankPayout) "BANK" else "UPI"
                val resolvedName = accountHolderName.trim().ifBlank {
                    (if (userSnap.exists()) userSnap.getString("fullName") else null)?.ifBlank { "Player" } ?: "Player"
                }
                val immutableReferenceId = "WD-${withdrawalDocRef.id.takeLast(8).uppercase(Locale.US)}"

                val wData = hashMapOf(
                    "id" to withdrawalDocRef.id,
                    "requestId" to cleanReqId,
                    "clientRequestId" to cleanReqId,
                    "referenceId" to immutableReferenceId,
                    "uid" to uid,
                    "userId" to uid,
                    "userName" to resolvedName,
                    "amount" to amountDouble,
                    "amountPaise" to amountPaise,
                    "payoutMethod" to payoutMethod,
                    "upiId" to upiId.trim(),
                    "accountHolderName" to resolvedName,
                    "bankAccount" to bankAccount.trim(),
                    "ifscCode" to ifscCode.trim(),
                    "status" to WithdrawalStatus.PENDING,
                    "refundProcessed" to false,
                    "rejectionReason" to "",
                    "paymentReference" to "",
                    "transactionId" to txDocRef.id,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                tx.set(withdrawalDocRef, wData)

                if (!existingTxSnap.exists()) {
                    val txTitle = if (isBankPayout) "Withdrawal to Bank" else "Withdrawal to UPI"
                    val txDesc = if (isBankPayout) "A/C: ${bankAccount.trim()} (IFSC: ${ifscCode.trim()})" else "UPI: ${upiId.trim()}"
                    val resolvedIdempotencyKey = cleanReqId.ifBlank { txDocRef.id }
                    val txData = hashMapOf(
                        "id" to txDocRef.id,
                        "transactionId" to txDocRef.id,
                        "referenceId" to immutableReferenceId,
                        "orderId" to immutableReferenceId,
                        "idempotencyKey" to resolvedIdempotencyKey,
                        "requestId" to cleanReqId,
                        "uid" to uid,
                        "userId" to uid,
                        "type" to "WITHDRAWAL",
                        "transactionType" to "WITHDRAWAL",
                        "amount" to amountDouble,
                        "amountPaise" to amountPaise,
                        "balanceType" to "WINNING",
                        "walletType" to "WINNING",
                        "direction" to "DEBIT",
                        "updatedBalance" to totalBal,
                        "payoutMethod" to payoutMethod,
                        "upiId" to upiId.trim(),
                        "accountHolderName" to resolvedName,
                        "bankAccount" to bankAccount.trim(),
                        "ifscCode" to ifscCode.trim(),
                        "title" to txTitle,
                        "description" to txDesc,
                        "status" to WithdrawalStatus.PENDING,
                        "withdrawalId" to withdrawalDocRef.id,
                        "rejectionReason" to "",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "processedAt" to FieldValue.serverTimestamp()
                    )
                    tx.set(txDocRef, txData)
                }
            }.await()
        }

        try {
            try {
                executeWithdrawalTransaction()
            } catch (firstErr: Exception) {
                val firstFsErr = generateSequence(firstErr as Throwable?) { it.cause }
                    .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                    .firstOrNull()
                if (firstFsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    firstFsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED
                ) {
                    currentUser.getIdToken(true).await()
                    executeWithdrawalTransaction()
                } else {
                    throw firstErr
                }
            }

            return Result.success(Unit)
        } catch (e: Exception) {
            handleFirestoreError(
                exception = e,
                operationType = OperationType.WRITE,
                path = "withdrawals/$withdrawalDocId | wallets/$uid | transactions/$txDocId",
                authInstance = auth
            )
            val fsErr = generateSequence(e as Throwable?) { it.cause }
                .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                .firstOrNull()
            val mappedError = when {
                e is IllegalStateException && !e.message.isNullOrBlank() -> e
                fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                    Exception("Session expired. Please sign in again and retry.", e)
                fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    Exception("Unable to verify withdrawal permissions right now. Please try again.", e)
                fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAVAILABLE ||
                fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                    Exception("Network error while submitting withdrawal. Please check your internet and try again.", e)
                else -> e
            }
            return Result.failure(mappedError)
        }
    }

    internal fun parseWithdrawalDocument(doc: DocumentSnapshot): Withdrawal? {
        return try {
            val bankAcc = (doc.getString("bankAccount") ?: doc.getString("accountNumber") ?: "").trim()
            val ifsc = (doc.getString("ifscCode") ?: doc.getString("ifsc") ?: "").trim()
            val upi = (doc.getString("upiId") ?: doc.getString("upi") ?: doc.getString("vpa") ?: "").trim()
            val createdAt = extractSafeTimestamp(doc, "createdAt")
                ?: extractSafeTimestamp(doc, "timestamp")
                ?: extractSafeTimestamp(doc, "date")
                ?: extractSafeTimestamp(doc, "requestedAt")
            val updatedAt = extractSafeTimestamp(doc, "updatedAt")
                ?: extractSafeTimestamp(doc, "rejectedAt")
                ?: extractSafeTimestamp(doc, "approvedAt")
                ?: extractSafeTimestamp(doc, "processedAt")
                ?: createdAt
            val amt = kotlin.math.abs(extractNumberField(doc, "amount", "withdrawalAmount", "value"))

            Withdrawal(
                id = doc.id,
                userId = (doc.getString("userId") ?: doc.getString("uid") ?: "").trim(),
                userName = (doc.getString("userName") ?: doc.getString("name") ?: "").trim(),
                amount = amt,
                amountPaise = doc.getLong("amountPaise") ?: MoneyUtils.doubleToPaise(amt),
                upiId = upi,
                payoutMethod = (doc.getString("payoutMethod") ?: if (bankAcc.isNotBlank()) "BANK" else "UPI").trim(),
                accountHolderName = (doc.getString("accountHolderName") ?: "").trim(),
                bankAccount = bankAcc,
                ifscCode = ifsc,
                status = WithdrawalStatus.normalize(doc.getString("status")),
                rejectionReason = (doc.getString("rejectionReason")
                    ?: doc.getString("reason")
                    ?: doc.getString("rejectReason")
                    ?: doc.getString("rejection_reason")
                    ?: doc.getString("adminReason")
                    ?: doc.getString("adminNote")
                    ?: "").trim(),
                paymentReference = (doc.getString("paymentReference")
                    ?: doc.getString("utr")
                    ?: doc.getString("reference")
                    ?: doc.getString("refNo")
                    ?: "").trim(),
                referenceId = (doc.getString("referenceId") ?: "").trim(),
                transactionId = (doc.getString("transactionId") ?: doc.getString("txId") ?: "").trim(),
                requestId = (doc.getString("requestId") ?: doc.getString("clientRequestId") ?: "").trim(),
                refundProcessed = doc.getBoolean("refundProcessed") ?: false,
                createdAt = createdAt,
                updatedAt = updatedAt
            )
        } catch (e: Exception) {
            Log.e("TournamentRepo", "Error parsing withdrawal doc ${doc.id}: ${e.message}", e)
            null
        }
    }

    internal fun parseTransactionDocument(doc: DocumentSnapshot, fallbackUserId: String = ""): WalletTransaction? {
        return try {
            val userId = (doc.getString("userId")
                ?: doc.getString("uid")
                ?: doc.getString("user_id")
                ?: fallbackUserId).trim()
            val rawType = (doc.getString("type")
                ?: doc.getString("transactionType")
                ?: doc.getString("txType")
                ?: "").trim()
            val rawCategory = (doc.getString("category")
                ?: doc.getString("subType")
                ?: doc.getString("txCategory")
                ?: "").trim()
            val rawTitle = (doc.getString("title")
                ?: doc.getString("name")
                ?: doc.getString("label")
                ?: "").trim()
            val rawDesc = (doc.getString("description")
                ?: doc.getString("note")
                ?: doc.getString("remarks")
                ?: doc.getString("details")
                ?: doc.getString("message")
                ?: doc.getString("subtitle")
                ?: "").trim()
            val rawStatus = (doc.getString("status") ?: "SUCCESS").trim()
            val rawReason = (doc.getString("rejectionReason")
                ?: doc.getString("reason")
                ?: doc.getString("rejectReason")
                ?: doc.getString("rejection_reason")
                ?: doc.getString("adminReason")
                ?: doc.getString("adminNote")
                ?: "").trim()
            val rawWithdrawalId = (doc.getString("withdrawalId")
                ?: doc.getString("relatedWithdrawalId")
                ?: doc.getString("withdrawal_id")
                ?: doc.getString("related_withdrawal_id")
                ?: "").trim()
            val rawReferenceId = (doc.getString("referenceId")
                ?: doc.getString("refId")
                ?: doc.getString("reference_id")
                ?: "").trim()
            val rawOrderId = (doc.getString("orderId")
                ?: doc.getString("utr")
                ?: doc.getString("paymentReference")
                ?: doc.getString("reference")
                ?: rawReferenceId).trim()
            val rawBalanceType = (doc.getString("balanceType")
                ?: doc.getString("wallet")
                ?: doc.getString("walletType")
                ?: "MAIN").trim()
            val rawAmount = extractNumberField(doc, "amount", "refundAmount", "value", "total", "price")
            val rawAmountPaise = (doc.get("amountPaise") as? Number)?.toLong()
                ?: (doc.get("amount_paise") as? Number)?.toLong()
                ?: MoneyUtils.doubleToPaise(rawAmount)
            val rawRequestId = (doc.getString("requestId")
                ?: doc.getString("clientRequestId")
                ?: doc.getString("request_id")
                ?: doc.getString("idempotencyKey")
                ?: doc.getString("idempotency_key")
                ?: "").trim()
            val rawDepositId = (doc.getString("depositId")
                ?: doc.getString("deposit_id")
                ?: "").trim()
            val rawTournamentId = (doc.getString("tournamentId")
                ?: doc.getString("matchId")
                ?: "").trim()
            val rawGateway = (doc.getString("gateway") ?: "").trim()
            val rawPaymentMethod = (doc.getString("paymentMethod") ?: "").trim()
            val updatedBal = extractNumberField(doc, "updatedBalance", "balanceAfter", "newBalance")
            val createdAt = extractSafeTimestamp(doc, "createdAt")
                ?: extractSafeTimestamp(doc, "timestamp")
                ?: extractSafeTimestamp(doc, "date")
                ?: extractSafeTimestamp(doc, "created_at")
                ?: extractSafeTimestamp(doc, "updatedAt")
                ?: extractSafeTimestamp(doc, "time")
            val processedAt = extractSafeTimestamp(doc, "processedAt")
                ?: extractSafeTimestamp(doc, "approvedAt")
                ?: extractSafeTimestamp(doc, "rejectedAt")
                ?: extractSafeTimestamp(doc, "updatedAt")
                ?: createdAt

            normalizeTransactionFields(
                id = doc.id,
                userId = userId,
                rawType = rawType,
                rawCategory = rawCategory,
                rawTitle = rawTitle,
                rawDescription = rawDesc,
                rawStatus = rawStatus,
                rawAmount = rawAmount,
                rawAmountPaise = rawAmountPaise,
                rawBalanceType = rawBalanceType,
                rawOrderId = rawOrderId,
                updatedBalance = updatedBal,
                rawRejectionReason = rawReason,
                rawWithdrawalId = rawWithdrawalId,
                rawDepositId = rawDepositId,
                rawRequestId = rawRequestId,
                createdAt = createdAt,
                processedAt = processedAt,
                rawReferenceId = rawReferenceId,
                rawTournamentId = rawTournamentId,
                rawGateway = rawGateway,
                rawPaymentMethod = rawPaymentMethod
            )
        } catch (e: Exception) {
            Log.e("TournamentRepo", "Error parsing transaction doc ${doc.id}: ${e.message}", e)
            null
        }
    }

    fun observeUserWithdrawals(userId: String): Flow<List<Withdrawal>> = callbackFlow {
        val query = db.collection("withdrawals")
            .whereEqualTo("userId", userId)
        val listener = query.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.e("TournamentRepo", "Firestore error observing collection 'withdrawals' for userId=$userId (code=${error.code}): ${error.message}", error)
                close(error)
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val list = snapshot.documents.mapNotNull { parseWithdrawalDocument(it) }
                trySend(list)
            } else {
                trySend(emptyList())
            }
        }
        awaitClose { listener.remove() }
    }

    fun observeTransactions(userId: String): Flow<List<WalletTransaction>> = callbackFlow {
        val txByUserIdMap = LinkedHashMap<String, WalletTransaction>()
        val txByUidMap = LinkedHashMap<String, WalletTransaction>()
        var currentWithdrawals: List<Withdrawal> = emptyList()
        var currentDeposits: List<Deposit> = emptyList()
        var hasLoadedPrimaryTx = false
        var hasLoadedWithdrawals = false
        var hasLoadedDeposits = false

        fun emitReconciled() {
            if (!hasLoadedPrimaryTx && !hasLoadedWithdrawals && !hasLoadedDeposits) return
            val mergedMap = LinkedHashMap<String, WalletTransaction>()
            mergedMap.putAll(txByUserIdMap)
            for ((k, v) in txByUidMap) {
                mergedMap.putIfAbsent(k, v)
            }
            val reconciled = reconcileTransactionsWithWithdrawals(
                userId = userId,
                rawTransactions = mergedMap.values.toList(),
                withdrawals = currentWithdrawals,
                deposits = currentDeposits
            )
            trySend(reconciled)
        }

        val primaryQuery = db.collection("transactions").whereEqualTo("userId", userId)
        val primaryListener = primaryQuery.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.e("TournamentRepo", "Firestore error observing collection 'transactions' (userId=$userId, code=${error.code}): ${error.message}", error)
                close(error)
                return@addSnapshotListener
            }
            if (snapshot != null) {
                txByUserIdMap.clear()
                for (doc in snapshot.documents) {
                    parseTransactionDocument(doc, userId)?.let { txByUserIdMap[it.id] = it }
                }
            }
            hasLoadedPrimaryTx = true
            emitReconciled()
        }

        val uidQuery = db.collection("transactions").whereEqualTo("uid", userId)
        val uidListener = uidQuery.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "Secondary listener on 'transactions' (uid=$userId) notice: ${error.message}")
                return@addSnapshotListener
            }
            if (snapshot != null) {
                txByUidMap.clear()
                for (doc in snapshot.documents) {
                    parseTransactionDocument(doc, userId)?.let { txByUidMap[it.id] = it }
                }
                emitReconciled()
            }
        }

        val withdrawalsQuery = db.collection("withdrawals").whereEqualTo("userId", userId)
        val withdrawalsListener = withdrawalsQuery.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.e("TournamentRepo", "Firestore error observing collection 'withdrawals' (userId=$userId, code=${error.code}) in observeTransactions: ${error.message}", error)
                close(error)
                return@addSnapshotListener
            }
            if (snapshot != null) {
                currentWithdrawals = snapshot.documents.mapNotNull { parseWithdrawalDocument(it) }
            }
            hasLoadedWithdrawals = true
            emitReconciled()
        }

        val depByUserIdMap = LinkedHashMap<String, Deposit>()
        val depByUidMap = LinkedHashMap<String, Deposit>()
        fun rebuildCurrentDeposits() {
            val mergedDeps = LinkedHashMap<String, Deposit>()
            mergedDeps.putAll(depByUserIdMap)
            for ((k, v) in depByUidMap) {
                mergedDeps.putIfAbsent(k, v)
            }
            currentDeposits = deduplicateDepositRecords(mergedDeps.values.toList())
        }

        val depositsQuery = db.collection("deposits").whereEqualTo("userId", userId)
        val depositsListener = depositsQuery.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "Deposits listener notice in observeTransactions (userId=$userId, code=${error.code}): ${error.message}")
                close(error)
                return@addSnapshotListener
            }
            if (snapshot != null) {
                depByUserIdMap.clear()
                for (doc in snapshot.documents) {
                    parseDepositDocument(doc)?.let { depByUserIdMap[it.id] = it }
                }
                rebuildCurrentDeposits()
            }
            hasLoadedDeposits = true
            emitReconciled()
        }

        val depositsUidQuery = db.collection("deposits").whereEqualTo("uid", userId)
        val depositsUidListener = depositsUidQuery.addSnapshotListener { snapshot, error ->
            if (error != null) return@addSnapshotListener
            if (snapshot != null) {
                depByUidMap.clear()
                for (doc in snapshot.documents) {
                    parseDepositDocument(doc)?.let { depByUidMap[it.id] = it }
                }
                rebuildCurrentDeposits()
                emitReconciled()
            }
        }

        awaitClose {
            primaryListener.remove()
            uidListener.remove()
            withdrawalsListener.remove()
            depositsListener.remove()
            depositsUidListener.remove()
        }
    }

    // -------------------------------------------------------------
    // KYC & RESULT / KILL PROOF
    // -------------------------------------------------------------
    suspend fun submitKyc(
        fullName: String,
        dob: String,
        idType: String,
        idNumber: String
    ): Result<Unit> {
        val uid = requireUserId()
        try {
            val kycRef = db.collection("kyc").document(uid)
            val data = hashMapOf(
                "userId" to uid,
                "fullName" to fullName.trim(),
                "dob" to dob.trim(),
                "idProofType" to idType,
                "idNumber" to idNumber.trim(),
                "idProofImage" to "",
                "selfieImage" to "",
                "status" to "pending",
                "rejectionReason" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            kycRef.set(data).await()

            // Update user status
            db.collection("users").document(uid).update(
                mapOf(
                    "kycStatus" to "pending",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    suspend fun submitKillProof(
        tournamentId: String,
        tournamentTitle: String,
        ffUid: String,
        ffName: String,
        claimedKills: Int,
        screenshotUrl: String
    ): Result<Unit> {
        val uid = requireUserId()
        try {
            val uSnap = db.collection("users").document(uid).get().await()
            if (isBlockedUserDocument(uSnap)) {
                return Result.failure(IllegalStateException("ACCOUNT_BLOCKED: Your account has been blocked by Admin."))
            }
            val docRef = db.collection("killProofs").document()
            val data = hashMapOf(
                "tournamentId" to tournamentId,
                "tournamentTitle" to tournamentTitle,
                "userId" to uid,
                "ffUid" to ffUid,
                "ffName" to ffName,
                "claimedKills" to claimedKills,
                "screenshotUrl" to screenshotUrl,
                "status" to "pending",
                "approvedKills" to 0,
                "rewardCredited" to 0,
                "rejectionReason" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(data).await()
            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    // -------------------------------------------------------------
    // APP SETTINGS, ANNOUNCEMENTS & NOTIFICATIONS
    // -------------------------------------------------------------
    fun observeAppSettings(): Flow<AppSettings> = callbackFlow {
        val docRef = db.collection("appSettings").document("global")
        val listener = docRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "observeAppSettings error: ${error.message}")
                trySend(AppSettings())
                return@addSnapshotListener
            }
            if (snapshot != null && snapshot.exists()) {
                val defaults = AppSettings()
                val announcementText = listOf("announcement", "inAppAnnouncement", "announcementMessage", "announcementText", "notice", "bannerText")
                    .firstNotNullOfOrNull { key -> snapshot.getString(key)?.trim()?.takeIf { it.isNotBlank() } }
                    ?: defaults.announcement
                val settings = AppSettings(
                    id = snapshot.id,
                    appName = snapshot.getString("appName")?.takeIf { it.isNotBlank() } ?: defaults.appName,
                    announcement = announcementText,
                    primaryColorHex = snapshot.getString("primaryColorHex")?.takeIf { it.isNotBlank() } ?: defaults.primaryColorHex,
                    secondaryColorHex = snapshot.getString("secondaryColorHex")?.takeIf { it.isNotBlank() } ?: defaults.secondaryColorHex,
                    referralBonus = extractNumberField(snapshot, "referralBonus").toInt().let { if (it > 0) it else defaults.referralBonus },
                    minWithdrawal = extractNumberField(snapshot, "minWithdrawal").toInt().let { if (it > 0) it else defaults.minWithdrawal },
                    maxWithdrawal = extractNumberField(snapshot, "maxWithdrawal").toInt().let { if (it > 0) it else defaults.maxWithdrawal },
                    upiId = snapshot.getString("upiId")?.takeIf { it.isNotBlank() } ?: defaults.upiId,
                    qrCodeUrl = snapshot.getString("qrCodeUrl") ?: defaults.qrCodeUrl,
                    supportEmail = snapshot.getString("supportEmail")?.takeIf { it.isNotBlank() } ?: defaults.supportEmail,
                    supportWhatsapp = snapshot.getString("supportWhatsapp")?.takeIf { it.isNotBlank() } ?: defaults.supportWhatsapp,
                    antiCheatPolicy = snapshot.getString("antiCheatPolicy")?.takeIf { it.isNotBlank() } ?: defaults.antiCheatPolicy,
                    termsPolicy = snapshot.getString("termsPolicy")?.takeIf { it.isNotBlank() } ?: defaults.termsPolicy,
                    telegramChannelName = snapshot.getString("telegramChannelName")?.takeIf { it.isNotBlank() } ?: defaults.telegramChannelName,
                    telegramChannelLink = snapshot.getString("telegramChannelLink")?.takeIf { it.isNotBlank() } ?: defaults.telegramChannelLink,
                    telegramAnnouncement = snapshot.getString("telegramAnnouncement")?.takeIf { it.isNotBlank() } ?: defaults.telegramAnnouncement,
                    telegramPromotionEnabled = snapshot.getBoolean("telegramPromotionEnabled") ?: defaults.telegramPromotionEnabled,
                    updatedAt = extractSafeTimestamp(snapshot, "updatedAt")
                )
                trySend(settings)
            } else {
                trySend(AppSettings())
            }
        }
        awaitClose { listener.remove() }
    }

    fun observeAnnouncements(): Flow<List<InAppAnnouncement>> = callbackFlow {
        val listener = db.collection("announcements")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "observeAnnouncements error: ${error.message}")
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    val list = snapshot.documents.mapNotNull { doc ->
                        try {
                            val msg = listOf("message", "announcement", "text", "body", "content")
                                .firstNotNullOfOrNull { key -> doc.getString(key)?.trim()?.takeIf { it.isNotBlank() } }
                                ?: return@mapNotNull null
                            val active = doc.getBoolean("active") ?: doc.getBoolean("enabled") ?: true
                            if (!active) return@mapNotNull null
                            InAppAnnouncement(
                                id = doc.id,
                                title = doc.getString("title")?.takeIf { it.isNotBlank() } ?: "Announcement",
                                message = msg,
                                active = active,
                                priority = extractNumberField(doc, "priority").toInt(),
                                createdAt = extractSafeTimestamp(doc, "createdAt"),
                                updatedAt = extractSafeTimestamp(doc, "updatedAt")
                            )
                        } catch (_: Throwable) {
                            null
                        }
                    }.sortedWith(
                        compareByDescending<InAppAnnouncement> { it.priority }
                            .thenByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                    )
                    trySend(list)
                } else {
                    trySend(emptyList())
                }
            }
        awaitClose { listener.remove() }
    }

    fun observeNotifications(userId: String): Flow<List<InAppNotification>> = callbackFlow {
        if (userId.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }

        val personalMap = LinkedHashMap<String, InAppNotification>()
        val broadcastLowerMap = LinkedHashMap<String, InAppNotification>()
        val broadcastUpperMap = LinkedHashMap<String, InAppNotification>()
        val broadcastFlagMap = LinkedHashMap<String, InAppNotification>()
        val readBroadcastIds = mutableSetOf<String>()
        var readMetaLoaded = false

        fun parseNotifDoc(doc: DocumentSnapshot): InAppNotification? {
            return try {
                val nUid = doc.getString("userId") ?: ""
                val isBcast = doc.getBoolean("isBroadcast") ?: nUid.equals("all", ignoreCase = true)
                val isReadField = (doc.getBoolean("read") == true) ||
                    (doc.getBoolean("isRead") == true) ||
                    (doc.getBoolean("seen") == true) ||
                    (doc.getBoolean("isSeen") == true)
                InAppNotification(
                    id = doc.id,
                    userId = nUid,
                    title = doc.getString("title") ?: "",
                    message = doc.getString("message") ?: doc.getString("body") ?: "",
                    type = doc.getString("type") ?: if (isBcast) "BROADCAST" else "SYSTEM",
                    targetScreen = doc.getString("targetScreen") ?: "",
                    targetId = doc.getString("targetId") ?: "",
                    read = isReadField,
                    isBroadcast = isBcast,
                    createdAt = extractSafeTimestamp(doc, "createdAt")
                )
            } catch (_: Throwable) {
                null
            }
        }

        fun emitMerged() {
            if (!readMetaLoaded) return
            val combined = LinkedHashMap<String, InAppNotification>()
            combined.putAll(personalMap)
            for ((k, v) in broadcastLowerMap) combined.putIfAbsent(k, v)
            for ((k, v) in broadcastUpperMap) combined.putIfAbsent(k, v)
            for ((k, v) in broadcastFlagMap) combined.putIfAbsent(k, v)
            val resolved = combined.values.map { notif ->
                NotificationReadPolicy.resolveReadState(notif, readBroadcastIds)
            }
            val sorted = resolved.sortedWith(
                compareByDescending<InAppNotification> { it.createdAt?.seconds ?: 0L }
                    .thenByDescending { it.createdAt?.nanoseconds ?: 0 }
            )
            trySend(sorted)
        }

        val readMetaListener = db.collection("users")
            .document(userId)
            .collection("meta")
            .document(NotificationReadPolicy.USER_READ_NOTIFICATIONS_META_DOC)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "observeNotifications readMeta error: ${error.message}")
                    readMetaLoaded = true
                    emitMerged()
                    return@addSnapshotListener
                }
                readBroadcastIds.clear()
                val rawIds = snapshot?.get(NotificationReadPolicy.FIELD_READ_IDS) as? List<*>
                rawIds?.forEach { entry ->
                    val id = entry as? String
                    if (!id.isNullOrBlank()) {
                        readBroadcastIds.add(id)
                    }
                }
                readMetaLoaded = true
                emitMerged()
            }

        val personalListener = db.collection("notifications")
            .whereEqualTo("userId", userId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "observeNotifications personal error: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    personalMap.clear()
                    snapshot.documents.mapNotNull(::parseNotifDoc).forEach { personalMap[it.id] = it }
                    emitMerged()
                }
            }

        val broadcastLowerListener = db.collection("notifications")
            .whereEqualTo("userId", "all")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "observeNotifications broadcast(all) error: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    broadcastLowerMap.clear()
                    snapshot.documents.mapNotNull(::parseNotifDoc).forEach { broadcastLowerMap[it.id] = it }
                    emitMerged()
                }
            }

        val broadcastUpperListener = db.collection("notifications")
            .whereEqualTo("userId", "ALL")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "observeNotifications broadcast(ALL) error: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    broadcastUpperMap.clear()
                    snapshot.documents.mapNotNull(::parseNotifDoc).forEach { broadcastUpperMap[it.id] = it }
                    emitMerged()
                }
            }

        val broadcastFlagListener = db.collection("notifications")
            .whereEqualTo("isBroadcast", true)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "observeNotifications isBroadcast error: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    broadcastFlagMap.clear()
                    snapshot.documents.mapNotNull(::parseNotifDoc).forEach { broadcastFlagMap[it.id] = it }
                    emitMerged()
                }
            }

        awaitClose {
            readMetaListener.remove()
            personalListener.remove()
            broadcastLowerListener.remove()
            broadcastUpperListener.remove()
            broadcastFlagListener.remove()
        }
    }

    /**
     * Persists read status in Firestore strictly for the displayed unread notifications
     * belonging to [userId] (personal notifications set `read: true`; shared broadcasts
     * record per-user read IDs under `users/{userId}/meta/read_notifications`).
     *
     * Returns only the notification IDs whose Firestore persistence succeeded so failed
     * updates are never falsely marked read in UI state.
     */
    suspend fun markNotificationsAsRead(
        userId: String,
        displayedNotifications: List<InAppNotification>
    ): Result<Set<String>> {
        if (userId.isBlank()) {
            return Result.failure(IllegalStateException("Cannot mark notifications read without signed-in user."))
        }

        val targets = NotificationReadPolicy.partitionNotificationsToMarkRead(userId, displayedNotifications)
        if (targets.isEmpty()) {
            return Result.success(emptySet())
        }

        val persistedIds = LinkedHashSet<String>()
        var lastError: Throwable? = null

        // 1. Persist personal notifications using the existing `read: true` field on /notifications/{id}
        for (chunk in targets.personalIds.chunked(400)) {
            if (chunk.size == 1) {
                val notifId = chunk.first()
                try {
                    db.collection("notifications")
                        .document(notifId)
                        .update("read", true)
                        .await()
                    persistedIds.add(notifId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                        Log.w("TournamentRepo", "Notification $notifId already removed before mark-read")
                    } else {
                        lastError = e
                        Log.w("TournamentRepo", "Failed to mark personal notification $notifId read: ${e.message}")
                    }
                } catch (e: Exception) {
                    lastError = e
                    Log.w("TournamentRepo", "Failed to mark personal notification $notifId read: ${e.message}")
                }
            } else {
                try {
                    val batch = db.batch()
                    for (notifId in chunk) {
                        batch.update(db.collection("notifications").document(notifId), "read", true)
                    }
                    batch.commit().await()
                    persistedIds.addAll(chunk)
                } catch (e: CancellationException) {
                    throw e
                } catch (batchErr: Exception) {
                    Log.w("TournamentRepo", "Batch mark-read failed (${batchErr.message}); retrying individually")
                    for (notifId in chunk) {
                        try {
                            db.collection("notifications")
                                .document(notifId)
                                .update("read", true)
                                .await()
                            persistedIds.add(notifId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: FirebaseFirestoreException) {
                            if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                                Log.w("TournamentRepo", "Notification $notifId already removed before mark-read")
                            } else {
                                lastError = e
                                Log.w("TournamentRepo", "Failed to mark personal notification $notifId read: ${e.message}")
                            }
                        } catch (e: Exception) {
                            lastError = e
                            Log.w("TournamentRepo", "Failed to mark personal notification $notifId read: ${e.message}")
                        }
                    }
                }
            }
        }

        // 2. Persist shared broadcast read IDs per-user in /users/{userId}/meta/read_notifications
        if (targets.broadcastIds.isNotEmpty()) {
            try {
                db.collection("users")
                    .document(userId)
                    .collection("meta")
                    .document(NotificationReadPolicy.USER_READ_NOTIFICATIONS_META_DOC)
                    .set(
                        mapOf(
                            NotificationReadPolicy.FIELD_READ_IDS to FieldValue.arrayUnion(*targets.broadcastIds.toTypedArray()),
                            "updatedAt" to FieldValue.serverTimestamp()
                        ),
                        SetOptions.merge()
                    )
                    .await()
                persistedIds.addAll(targets.broadcastIds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                Log.w("TournamentRepo", "Failed to persist broadcast read IDs for $userId: ${e.message}")
            }
        }

        return if (persistedIds.isEmpty() && lastError != null) {
            Result.failure(lastError)
        } else {
            Result.success(persistedIds)
        }
    }

    suspend fun markNotificationsAsRead(userId: String) {
        if (userId.isBlank()) return
        try {
            val snapshot = db.collection("notifications")
                .whereEqualTo("userId", userId)
                .get()
                .await()
            val unreadPersonal = snapshot.documents.mapNotNull { doc ->
                val isRead = (doc.getBoolean("read") == true) ||
                    (doc.getBoolean("isRead") == true) ||
                    (doc.getBoolean("seen") == true) ||
                    (doc.getBoolean("isSeen") == true)
                if (isRead) null else InAppNotification(
                    id = doc.id,
                    userId = doc.getString("userId") ?: userId,
                    read = false,
                    isBroadcast = doc.getBoolean("isBroadcast") ?: false
                )
            }
            markNotificationsAsRead(userId, unreadPersonal)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("TournamentRepo", "Failed to mark notifications read: ${e.message}")
        }
    }

    // -------------------------------------------------------------
    // ADMIN ACTIONS
    // -------------------------------------------------------------
    fun observeAllDeposits(): Flow<List<Deposit>> = callbackFlow {
        val listener = db.collection("deposits").addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "observeAllDeposits error: ${error.message}")
                trySend(emptyList())
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val parsed = snapshot.documents.mapNotNull { parseDepositDocument(it) }
                val deduplicated = deduplicateDepositRecords(parsed)
                    .sortedByDescending { it.createdAt?.seconds ?: 0L }
                trySend(deduplicated)
            } else {
                trySend(emptyList())
            }
        }
        awaitClose { listener.remove() }
    }

    fun observeAllWithdrawals(): Flow<List<Withdrawal>> = callbackFlow {
        val listener = db.collection("withdrawals").addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "observeAllWithdrawals error: ${error.message}")
                trySend(emptyList())
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val list = snapshot.documents.mapNotNull { doc ->
                    try {
                        Withdrawal(
                            id = doc.id,
                            userId = doc.getString("userId") ?: "",
                            userName = doc.getString("userName") ?: "",
                            amount = extractNumberField(doc, "amount"),
                            upiId = doc.getString("upiId") ?: "",
                            payoutMethod = doc.getString("payoutMethod") ?: if ((doc.getString("bankAccount") ?: "").isNotBlank()) "BANK" else "UPI",
                            accountHolderName = doc.getString("accountHolderName") ?: "",
                            bankAccount = doc.getString("bankAccount") ?: "",
                            ifscCode = doc.getString("ifscCode") ?: "",
                            status = doc.getString("status") ?: "pending",
                            rejectionReason = doc.getString("rejectionReason") ?: "",
                            paymentReference = doc.getString("paymentReference") ?: "",
                            transactionId = doc.getString("transactionId") ?: "",
                            isTestUser = isTestUserDocument(doc),
                            accountType = extractStringField(doc, "accountType", "userType").ifBlank { if (isTestUserDocument(doc)) "TEST" else "REAL" },
                            createdAt = extractSafeTimestamp(doc, "createdAt"),
                            updatedAt = extractSafeTimestamp(doc, "updatedAt")
                        )
                    } catch (e: Exception) {
                        Log.w("TournamentRepo", "Failed to parse withdrawal ${doc.id}: ${e.message}")
                        null
                    }
                }
                trySend(list)
            } else {
                trySend(emptyList())
            }
        }
        awaitClose { listener.remove() }
    }

    fun observeAllKillProofs(): Flow<List<KillProof>> = callbackFlow {
        val listener = db.collection("killProofs").addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "observeAllKillProofs error: ${error.message}")
                trySend(emptyList())
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val list = snapshot.documents.mapNotNull { doc ->
                    try {
                        KillProof(
                            id = doc.id,
                            tournamentId = doc.getString("tournamentId") ?: "",
                            tournamentTitle = doc.getString("tournamentTitle") ?: "",
                            userId = doc.getString("userId") ?: "",
                            ffUid = doc.getString("ffUid") ?: "",
                            ffName = doc.getString("ffName") ?: "",
                            claimedKills = extractNumberField(doc, "claimedKills").toInt(),
                            screenshotUrl = doc.getString("screenshotUrl") ?: "",
                            status = doc.getString("status") ?: "pending",
                            approvedKills = extractNumberField(doc, "approvedKills").toInt(),
                            rewardCredited = extractNumberField(doc, "rewardCredited").toInt(),
                            rejectionReason = doc.getString("rejectionReason") ?: "",
                            createdAt = extractSafeTimestamp(doc, "createdAt"),
                            updatedAt = extractSafeTimestamp(doc, "updatedAt")
                        )
                    } catch (e: Exception) {
                        Log.w("TournamentRepo", "Failed to parse killProof ${doc.id}: ${e.message}")
                        null
                    }
                }
                trySend(list)
            } else {
                trySend(emptyList())
            }
        }
        awaitClose { listener.remove() }
    }

    fun observeAllKyc(): Flow<List<KycRecord>> = callbackFlow {
        val listener = db.collection("kyc").addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "observeAllKyc error: ${error.message}")
                trySend(emptyList())
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val list = snapshot.documents.mapNotNull { doc ->
                    try {
                        KycRecord(
                            id = doc.id,
                            userId = doc.getString("userId") ?: "",
                            fullName = doc.getString("fullName") ?: "",
                            dob = doc.getString("dob") ?: "",
                            idProofType = doc.getString("idProofType") ?: "AADHAAR",
                            idNumber = doc.getString("idNumber") ?: "",
                            idProofImage = doc.getString("idProofImage") ?: "",
                            selfieImage = doc.getString("selfieImage") ?: "",
                            status = doc.getString("status") ?: "pending",
                            rejectionReason = doc.getString("rejectionReason") ?: "",
                            createdAt = extractSafeTimestamp(doc, "createdAt"),
                            updatedAt = extractSafeTimestamp(doc, "updatedAt")
                        )
                    } catch (e: Exception) {
                        Log.w("TournamentRepo", "Failed to parse kyc ${doc.id}: ${e.message}")
                        null
                    }
                }
                trySend(list)
            } else {
                trySend(emptyList())
            }
        }
        awaitClose { listener.remove() }
    }

    private suspend fun resolveExistingDepositTxId(deposit: Deposit): String {
        val deterministicId = "deposit_${deposit.id}"
        if (deposit.transactionId.isNotBlank()) {
            try {
                val explicitSnap = db.collection("transactions").document(deposit.transactionId).get().await()
                if (explicitSnap.exists()) return deposit.transactionId
            } catch (_: Exception) {}
        }
        try {
            val detSnap = db.collection("transactions").document(deterministicId).get().await()
            if (detSnap.exists()) return deterministicId
        } catch (_: Exception) {}
        try {
            val byDepId = db.collection("transactions")
                .whereEqualTo("userId", deposit.userId)
                .whereEqualTo("depositId", deposit.id)
                .get()
                .await()
            if (byDepId.documents.isNotEmpty()) {
                return byDepId.documents.first().id
            }
        } catch (_: Exception) {}
        try {
            val userTxs = db.collection("transactions")
                .whereEqualTo("userId", deposit.userId)
                .get()
                .await()
            val normUtr = deposit.normalizedUtr.ifBlank { DepositConfig.normalizeUtr(deposit.effectiveUtr) }
            val matched = userTxs.documents.firstOrNull { doc ->
                val rawType = (doc.getString("type") ?: doc.getString("transactionType") ?: "").trim().uppercase(Locale.US)
                val isDepositLike = rawType == "DEPOSIT" || rawType == "ADD_CASH" || rawType == "MANUAL_UPI" || rawType == "UPI_DEPOSIT"
                if (!isDepositLike) return@firstOrNull false
                val docReqId = (doc.getString("requestId") ?: doc.getString("clientRequestId") ?: "").trim()
                val docOrderId = (doc.getString("orderId") ?: doc.getString("utr") ?: doc.getString("referenceId") ?: "").trim()
                val docDesc = (doc.getString("description") ?: "").trim()
                val docStatus = (doc.getString("status") ?: "").trim().uppercase(Locale.US)
                val docAmount = extractNumberField(doc, "amount", "value")
                (deposit.requestId.isNotBlank() && docReqId == deposit.requestId) ||
                    (normUtr.isNotBlank() && (
                        DepositConfig.normalizeUtr(docOrderId) == normUtr ||
                            DepositConfig.normalizeUtr(docDesc).contains(normUtr)
                        )) ||
                    (docStatus == "PENDING" && kotlin.math.abs(docAmount - deposit.amount) < 0.01)
            }
            if (matched != null) return matched.id
        } catch (_: Exception) {}
        return deposit.transactionId.ifBlank { deterministicId }
    }

    suspend fun adminApproveDeposit(deposit: Deposit): Result<Unit> {
        try {
            val depRef = db.collection("deposits").document(deposit.id)
            val walletRef = db.collection("wallets").document(deposit.userId)
            val userRef = db.collection("users").document(deposit.userId)
            val creditGuardRef = db.collection("wallet_credits").document("${deposit.id}_wallet_credit")

            // Locate the SINGLE existing transaction doc BEFORE transaction so approval updates status in-place
            val candidateTxId = resolveExistingDepositTxId(deposit)
            val txRef = db.collection("transactions").document(candidateTxId)
            var updatedTxInTx = false

            db.runTransaction { tx ->
                // PHASE 1: ALL READS FIRST (Strict Firestore rule)
                val depSnap = tx.get(depRef)
                if (!depSnap.exists()) {
                    throw IllegalStateException("Deposit record not found")
                }
                val currentStatus = depSnap.getString("status")?.lowercase(Locale.US) ?: "pending"
                val isCredited = depSnap.getBoolean("balanceCredited") ?: false
                if (currentStatus == "approved" || currentStatus == "success" || isCredited) {
                    throw IllegalStateException("Deposit has already been approved and credited.")
                }
                if (currentStatus == "rejected" || currentStatus == "failed") {
                    throw IllegalStateException("Deposit has already been rejected.")
                }

                val creditGuardSnap = tx.get(creditGuardRef)
                if (creditGuardSnap.exists()) {
                    throw IllegalStateException("Deposit has already been approved and credited.")
                }

                val walletSnap = tx.get(walletRef)
                val userSnap = tx.get(userRef)
                val existingTxSnap = tx.get(txRef)

                if (isTestUserDocument(userSnap) || isTestUserDocument(depSnap)) {
                    throw IllegalStateException("Test user deposits cannot be approved or credited to real wallets.")
                }

                // PHASE 2: CALCULATE BALANCES IN INTEGER PAISE (using authoritative server doc amount)
                val serverDepPaise = (depSnap.getLong("amountPaise") ?: 0L).takeIf { it > 0L }
                    ?: MoneyUtils.doubleToPaise(extractNumberField(depSnap, "amount"))
                val depositPaise = if (serverDepPaise > 0L) serverDepPaise else MoneyUtils.doubleToPaise(deposit.amount)
                if (depositPaise <= 0L) {
                    throw IllegalStateException("Invalid deposit amount.")
                }
                val depositAmount = MoneyUtils.paiseToRupeesDouble(depositPaise)
                val currentMainPaise = MoneyUtils.doubleToPaise(
                    extractNumberField(walletSnap, "mainBalance", "balance", "walletBalance")
                )
                val totalDepPaise = MoneyUtils.doubleToPaise(
                    extractNumberField(walletSnap, "totalDeposited", "deposited")
                )
                val bonusPaise = MoneyUtils.doubleToPaise(
                    if (walletSnap.exists()) extractNumberField(walletSnap, "bonusBalance", "bonus") else 0.0
                )
                val winPaise = MoneyUtils.doubleToPaise(
                    if (walletSnap.exists()) extractNumberField(walletSnap, "winningBalance", "winnings", "won") else 0.0
                )
                val newMain = MoneyUtils.paiseToRupeesDouble(currentMainPaise + depositPaise)
                val newTotalDep = MoneyUtils.paiseToRupeesDouble(totalDepPaise + depositPaise)
                val updatedTotalBalance = MoneyUtils.paiseToRupeesDouble(currentMainPaise + depositPaise + bonusPaise + winPaise)

                // PHASE 3: ALL WRITES AFTER READS
                tx.update(depRef, mapOf(
                    "status" to "APPROVED",
                    "balanceCredited" to true,
                    "transactionId" to txRef.id,
                    "adminRemark" to "Approved by Admin",
                    "processedAt" to FieldValue.serverTimestamp(),
                    "approvedAt" to FieldValue.serverTimestamp(),
                    "approvedBy" to (auth.currentUser?.email ?: "Admin"),
                    "reviewedAt" to FieldValue.serverTimestamp(),
                    "reviewedBy" to (auth.currentUser?.email ?: "Admin"),
                    "updatedAt" to FieldValue.serverTimestamp()
                ))

                tx.set(creditGuardRef, mapOf(
                    "depositId" to deposit.id,
                    "userId" to deposit.userId,
                    "amount" to depositAmount,
                    "amountPaise" to depositPaise,
                    "approvedBy" to (auth.currentUser?.email ?: "Admin"),
                    "createdAt" to FieldValue.serverTimestamp()
                ))

                if (walletSnap.exists()) {
                    tx.update(walletRef, mapOf(
                        "mainBalance" to newMain,
                        "totalDeposited" to newTotalDep,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                } else {
                    tx.set(walletRef, mapOf(
                        "id" to deposit.userId,
                        "userId" to deposit.userId,
                        "mainBalance" to newMain,
                        "bonusBalance" to 0.0,
                        "winningBalance" to 0.0,
                        "totalDeposited" to newTotalDep,
                        "totalWithdrawn" to 0.0,
                        "totalWon" to 0.0,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                }

                if (userSnap.exists()) {
                    val userBalPaise = MoneyUtils.doubleToPaise(
                        extractNumberField(userSnap, "balance", "walletBalance", "mainBalance")
                    )
                    val newUserBal = MoneyUtils.paiseToRupeesDouble(userBalPaise + depositPaise)
                    val newUserMain = MoneyUtils.paiseToRupeesDouble(
                        MoneyUtils.doubleToPaise(extractNumberField(userSnap, "mainBalance")) + depositPaise
                    )
                    val newUserDep = MoneyUtils.paiseToRupeesDouble(
                        MoneyUtils.doubleToPaise(extractNumberField(userSnap, "totalDeposited")) + depositPaise
                    )
                    tx.update(userRef, mapOf(
                        "balance" to newUserBal,
                        "walletBalance" to newUserBal,
                        "mainBalance" to newUserMain,
                        "totalDeposited" to newUserDep,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                }

                // Update the SINGLE existing transaction record PENDING -> SUCCESS (never create a 2nd transaction!)
                if (existingTxSnap.exists()) {
                    tx.update(txRef, mapOf(
                        "status" to "SUCCESS",
                        "description" to "Approved by Admin (UTR: ${deposit.effectiveUtr})",
                        "depositId" to deposit.id,
                        "updatedBalance" to updatedTotalBalance,
                        "processedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                    updatedTxInTx = true
                } else {
                    tx.set(txRef, hashMapOf(
                        "id" to txRef.id,
                        "transactionId" to txRef.id,
                        "userId" to deposit.userId,
                        "type" to "DEPOSIT",
                        "transactionType" to "DEPOSIT",
                        "direction" to "CREDIT",
                        "amount" to depositAmount,
                        "amountPaise" to depositPaise,
                        "balanceType" to "MAIN",
                        "walletType" to "MAIN",
                        "title" to "Manual UPI",
                        "description" to "Approved by Admin (UTR: ${deposit.effectiveUtr})",
                        "status" to "SUCCESS",
                        "depositId" to deposit.id,
                        "requestId" to deposit.requestId,
                        "idempotencyKey" to deposit.requestId.ifBlank { txRef.id },
                        "orderId" to deposit.effectiveUtr,
                        "referenceId" to deposit.effectiveUtr,
                        "updatedBalance" to updatedTotalBalance,
                        "createdAt" to (deposit.createdAt ?: FieldValue.serverTimestamp()),
                        "processedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                    updatedTxInTx = true
                }
            }.await()

            // Fallback ONLY if tx update did not happen inside the transaction
            if (!updatedTxInTx) {
                try {
                    val pendingDepTx = db.collection("transactions")
                        .whereEqualTo("userId", deposit.userId)
                        .whereEqualTo("type", "DEPOSIT")
                        .whereEqualTo("status", "PENDING")
                        .get()
                        .await()
                    for (doc in pendingDepTx.documents) {
                        val docDepId = doc.getString("depositId") ?: ""
                        if (docDepId == deposit.id || doc.getString("description")?.contains(deposit.effectiveUtr) == true) {
                            db.collection("transactions").document(doc.id).update(
                                mapOf(
                                    "status" to "SUCCESS",
                                    "description" to "Approved by Admin (UTR: ${deposit.effectiveUtr})",
                                    "depositId" to deposit.id,
                                    "processedAt" to FieldValue.serverTimestamp(),
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            ).await()
                            break
                        }
                    }
                } catch (e: Exception) {
                    Log.w("TournamentRepo", "Failed to update legacy pending deposit transaction: ${e.message}")
                }
            }

            // 4. Send deterministic In-App Notification to User
            try {
                val notifId = "${deposit.userId}_dep_${deposit.id}_APPROVED"
                db.collection("notifications").document(notifId).set(mapOf(
                    "userId" to deposit.userId,
                    "title" to "Deposit Successful",
                    "message" to "₹${deposit.amount.toInt()} has been added to your Main Balance.",
                    "type" to "WALLET",
                    "targetScreen" to "wallet",
                    "read" to false,
                    "createdAt" to FieldValue.serverTimestamp()
                )).await()
            } catch (e: Exception) {
                Log.w("TournamentRepo", "Failed to send deposit approval notification: ${e.message}")
            }

            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    suspend fun adminRejectDeposit(deposit: Deposit, reason: String): Result<Unit> {
        val cleanReason = reason.trim().ifBlank { "Payment could not be verified." }
        try {
            val depRef = db.collection("deposits").document(deposit.id)
            val creditGuardRef = db.collection("wallet_credits").document("${deposit.id}_wallet_credit")
            // Locate the SINGLE existing transaction doc BEFORE transaction so rejection updates status in-place
            val candidateTxId = resolveExistingDepositTxId(deposit)
            val txRef = db.collection("transactions").document(candidateTxId)

            var updatedTxInTx = false
            db.runTransaction { tx ->
                val depSnap = tx.get(depRef)
                if (!depSnap.exists()) throw IllegalStateException("Deposit record not found")
                val creditGuardSnap = tx.get(creditGuardRef)
                val existingTxSnap = tx.get(txRef)

                val currentStatus = depSnap.getString("status")?.lowercase(Locale.US) ?: "pending"
                if (currentStatus == "approved" || currentStatus == "success" ||
                    depSnap.getBoolean("balanceCredited") == true || creditGuardSnap.exists()
                ) {
                    throw IllegalStateException("Cannot reject already approved deposit")
                }
                if (currentStatus == "rejected" || currentStatus == "failed") {
                    throw IllegalStateException("Deposit has already been rejected.")
                }

                tx.update(
                    depRef,
                    mapOf(
                        "status" to "REJECTED",
                        "rejectionReason" to cleanReason,
                        "adminRemark" to cleanReason,
                        "transactionId" to txRef.id,
                        "rejectedAt" to FieldValue.serverTimestamp(),
                        "processedAt" to FieldValue.serverTimestamp(),
                        "reviewedAt" to FieldValue.serverTimestamp(),
                        "reviewedBy" to (auth.currentUser?.email ?: "Admin"),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )

                // Update ONLY the SAME single existing transaction document PENDING -> REJECTED (never create a 2nd doc!)
                if (existingTxSnap.exists()) {
                    tx.update(
                        txRef,
                        mapOf(
                            "status" to "REJECTED",
                            "depositId" to deposit.id,
                            "rejectionReason" to cleanReason,
                            "description" to "Rejected: $cleanReason (UTR: ${deposit.effectiveUtr})",
                            "processedAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    updatedTxInTx = true
                }
            }.await()

            if (!updatedTxInTx) {
                try {
                    val pendingDepTx = db.collection("transactions")
                        .whereEqualTo("userId", deposit.userId)
                        .whereEqualTo("type", "DEPOSIT")
                        .whereEqualTo("status", "PENDING")
                        .get()
                        .await()
                    for (doc in pendingDepTx.documents) {
                        val docAmount = doc.getDouble("amount") ?: 0.0
                        val docDepId = doc.getString("depositId") ?: ""
                        if (docDepId == deposit.id || (docDepId.isBlank() && kotlin.math.abs(docAmount - deposit.amount) < 0.01)) {
                            db.collection("transactions").document(doc.id).update(
                                mapOf(
                                    "status" to "REJECTED",
                                    "depositId" to deposit.id,
                                    "rejectionReason" to cleanReason,
                                    "description" to "Rejected: $cleanReason (UTR: ${deposit.effectiveUtr})",
                                    "processedAt" to FieldValue.serverTimestamp(),
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            ).await()
                            break
                        }
                    }
                } catch (e: Exception) {
                    Log.w("TournamentRepo", "Note updating rejected deposit transaction: ${e.message}")
                }
            }

            // Send deterministic notification
            try {
                val notifId = "${deposit.userId}_dep_${deposit.id}_REJECTED"
                db.collection("notifications").document(notifId).set(mapOf(
                    "userId" to deposit.userId,
                    "title" to "Deposit Rejected",
                    "message" to "Reason: $cleanReason",
                    "type" to "WALLET",
                    "targetScreen" to "wallet",
                    "read" to false,
                    "createdAt" to FieldValue.serverTimestamp()
                )).await()
            } catch (e: Exception) {
                Log.w("TournamentRepo", "Failed to send deposit rejection notification: ${e.message}")
            }

            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    private suspend fun resolveExistingWithdrawalTxId(withdrawal: Withdrawal): String {
        val deterministicId = "withdrawal_${withdrawal.id}"
        if (withdrawal.transactionId.isNotBlank()) {
            try {
                val explicitSnap = db.collection("transactions").document(withdrawal.transactionId).get().await()
                if (explicitSnap.exists()) return withdrawal.transactionId
            } catch (_: Exception) {}
        }
        try {
            val detSnap = db.collection("transactions").document(deterministicId).get().await()
            if (detSnap.exists()) return deterministicId
        } catch (_: Exception) {}
        try {
            val byWithdrawalId = db.collection("transactions")
                .whereEqualTo("userId", withdrawal.userId)
                .whereEqualTo("withdrawalId", withdrawal.id)
                .get()
                .await()
            val matched = byWithdrawalId.documents.firstOrNull {
                val t = (it.getString("type") ?: "").uppercase(Locale.US)
                t == "WITHDRAWAL" || t == "DEBIT" || t == "PAYOUT" || t == "WITHDRAW"
            }
            if (matched != null) return matched.id
        } catch (_: Exception) {}
        try {
            val userTxs = db.collection("transactions")
                .whereEqualTo("userId", withdrawal.userId)
                .get()
                .await()
            val matched = userTxs.documents.firstOrNull { doc ->
                val t = (doc.getString("type") ?: doc.getString("transactionType") ?: "").trim().uppercase(Locale.US)
                val isWithdrawLike = t == "WITHDRAWAL" || t == "DEBIT" || t == "PAYOUT" || t == "WITHDRAW"
                if (!isWithdrawLike) return@firstOrNull false
                val docReqId = (doc.getString("requestId") ?: doc.getString("clientRequestId") ?: "").trim()
                val docStatus = WithdrawalStatus.normalize(doc.getString("status"))
                val docAmount = extractNumberField(doc, "amount", "value")
                (withdrawal.requestId.isNotBlank() && docReqId == withdrawal.requestId) ||
                    ((docStatus == WithdrawalStatus.PENDING || docStatus == WithdrawalStatus.PROCESSING) &&
                        kotlin.math.abs(docAmount - withdrawal.amount) < 0.01)
            }
            if (matched != null) return matched.id
        } catch (_: Exception) {}
        return withdrawal.transactionId.ifBlank { deterministicId }
    }

    private suspend fun fallbackUpdateWithdrawalTransactionStatusOnly(
        withdrawal: Withdrawal,
        targetStatus: String,
        rejectionReason: String = "",
        paymentReference: String = ""
    ) {
        try {
            val userTxSnap = db.collection("transactions")
                .whereEqualTo("userId", withdrawal.userId)
                .whereEqualTo("type", "WITHDRAWAL")
                .get()
                .await()
            val matchedDoc = userTxSnap.documents.firstOrNull { doc ->
                val docWithdrawalId = (doc.getString("withdrawalId") ?: "").trim()
                val docStatus = WithdrawalStatus.normalize(doc.getString("status"))
                val docAmount = doc.getDouble("amount") ?: 0.0
                docWithdrawalId == withdrawal.id ||
                    doc.id == "withdrawal_${withdrawal.id}" ||
                    (docWithdrawalId.isBlank() &&
                        (docStatus == WithdrawalStatus.PENDING || docStatus == WithdrawalStatus.PROCESSING) &&
                        kotlin.math.abs(docAmount - withdrawal.amount) < 0.01)
            }
            if (matchedDoc != null) {
                val updates = mutableMapOf<String, Any>(
                    "status" to targetStatus,
                    "withdrawalId" to withdrawal.id,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (rejectionReason.isNotBlank()) {
                    updates["rejectionReason"] = rejectionReason
                }
                if (paymentReference.isNotBlank()) {
                    updates["paymentReference"] = paymentReference
                }
                db.collection("transactions").document(matchedDoc.id)
                    .update(updates)
                    .await()
            }
        } catch (e: Exception) {
            Log.w("TournamentRepo", "Fallback withdrawal status update note: ${e.message}")
        }
    }

    suspend fun adminMarkWithdrawalProcessing(withdrawal: Withdrawal): Result<Unit> {
        try {
            val wRef = db.collection("withdrawals").document(withdrawal.id)
            val resolvedTxId = resolveExistingWithdrawalTxId(withdrawal)
            val txRef = db.collection("transactions").document(resolvedTxId)
            var updatedTxInTx = false

            db.runTransaction { tx ->
                // PHASE 1: ALL READS FIRST
                val wSnap = tx.get(wRef)
                val origTxSnap = tx.get(txRef)

                if (!wSnap.exists()) {
                    throw IllegalStateException("Withdrawal document not found.")
                }
                val currentStatus = WithdrawalStatus.normalize(wSnap.getString("status"))
                if (currentStatus == WithdrawalStatus.PROCESSING) {
                    throw IllegalStateException("Withdrawal is already PROCESSING.")
                }
                if (WithdrawalStatus.isTerminal(currentStatus)) {
                    throw IllegalStateException("Withdrawal has already been finalized ($currentStatus).")
                }

                // PHASE 2: ALL WRITES AFTER READS
                tx.update(wRef, mapOf(
                    "status" to WithdrawalStatus.PROCESSING,
                    "updatedAt" to FieldValue.serverTimestamp()
                ))

                // Update ONLY the status field on the single existing transaction document
                if (origTxSnap.exists()) {
                    tx.update(txRef, mapOf(
                        "status" to WithdrawalStatus.PROCESSING,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                    updatedTxInTx = true
                }
            }.await()

            if (!updatedTxInTx) {
                fallbackUpdateWithdrawalTransactionStatusOnly(withdrawal, WithdrawalStatus.PROCESSING)
            }

            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    suspend fun adminApproveWithdrawal(withdrawal: Withdrawal, reference: String): Result<Unit> {
        val cleanReference = reference.trim()
        try {
            val wRef = db.collection("withdrawals").document(withdrawal.id)
            val actionGuardRef = db.collection("wallet_credits").document("${withdrawal.id}_withdrawal_action")
            val walletRef = db.collection("wallets").document(withdrawal.userId)
            val userRef = db.collection("users").document(withdrawal.userId)
            val resolvedTxId = resolveExistingWithdrawalTxId(withdrawal)
            val txRef = db.collection("transactions").document(resolvedTxId)
            var updatedTxInTx = false

            db.runTransaction { tx ->
                // PHASE 1: ALL READS FIRST
                val wSnap = tx.get(wRef)
                val actionGuardSnap = tx.get(actionGuardRef)
                val walletSnap = tx.get(walletRef)
                val userSnap = tx.get(userRef)
                val origTxSnap = tx.get(txRef)

                if (!wSnap.exists()) {
                    throw IllegalStateException("Withdrawal document not found.")
                }
                if (isTestUserDocument(userSnap) || isTestUserDocument(wSnap)) {
                    throw IllegalStateException("Test user withdrawals cannot be approved for real payout.")
                }
                val currentStatus = WithdrawalStatus.normalize(wSnap.getString("status"))
                val alreadyApproved = wSnap.getBoolean("approvalProcessed") == true
                val alreadyRefunded = wSnap.getBoolean("refundProcessed") == true
                if (WithdrawalStatus.isTerminal(currentStatus) || alreadyApproved || alreadyRefunded || actionGuardSnap.exists()) {
                    throw IllegalStateException("Withdrawal has already been processed ($currentStatus)")
                }

                val serverWdPaise = (wSnap.getLong("amountPaise") ?: 0L).takeIf { it > 0L }
                    ?: MoneyUtils.doubleToPaise(extractNumberField(wSnap, "amount"))
                val wdPaise = if (serverWdPaise > 0L) serverWdPaise else MoneyUtils.doubleToPaise(withdrawal.amount)
                val wdAmount = MoneyUtils.paiseToRupeesDouble(wdPaise)

                // PHASE 2: ALL WRITES AFTER READS
                val wUpdates = mutableMapOf<String, Any>(
                    "status" to WithdrawalStatus.SUCCESS,
                    "approvalProcessed" to true,
                    "transactionId" to txRef.id,
                    "approvedAt" to FieldValue.serverTimestamp(),
                    "processedAt" to FieldValue.serverTimestamp(),
                    "approvedBy" to (auth.currentUser?.email ?: "Admin"),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (cleanReference.isNotBlank()) {
                    wUpdates["paymentReference"] = cleanReference
                }
                tx.update(wRef, wUpdates)

                // Atomic idempotency marker prevents any repeat approval/rejection race
                tx.set(actionGuardRef, mapOf(
                    "action" to "APPROVED",
                    "withdrawalId" to withdrawal.id,
                    "userId" to withdrawal.userId,
                    "amount" to wdAmount,
                    "amountPaise" to wdPaise,
                    "paymentReference" to cleanReference,
                    "processedBy" to (auth.currentUser?.email ?: "Admin"),
                    "createdAt" to FieldValue.serverTimestamp()
                ))

                val totalWithdrawnPaise = MoneyUtils.doubleToPaise(
                    extractNumberField(walletSnap, "totalWithdrawn", "withdrawn")
                )
                if (walletSnap.exists()) {
                    // Balance was already deducted ONCE when the withdrawal request was created
                    tx.update(walletRef, mapOf(
                        "totalWithdrawn" to MoneyUtils.paiseToRupeesDouble(totalWithdrawnPaise + wdPaise),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                }

                // Update ONLY the SAME single existing transaction document (never create a second transaction!)
                if (origTxSnap.exists()) {
                    val txUpdates = mutableMapOf<String, Any>(
                        "status" to WithdrawalStatus.SUCCESS,
                        "withdrawalId" to withdrawal.id,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (cleanReference.isNotBlank()) {
                        txUpdates["paymentReference"] = cleanReference
                    }
                    tx.update(txRef, txUpdates)
                    updatedTxInTx = true
                }
            }.await()

            if (!updatedTxInTx) {
                fallbackUpdateWithdrawalTransactionStatusOnly(
                    withdrawal = withdrawal,
                    targetStatus = WithdrawalStatus.SUCCESS,
                    paymentReference = cleanReference
                )
            }

            // Send real-time notification to user with deterministic event ID
            try {
                val notifDocId = "${withdrawal.userId}_${withdrawal.id}_SUCCESS"
                val refSuffix = if (cleanReference.isNotBlank()) " (Ref: $cleanReference)" else ""
                val notifData = hashMapOf(
                    "userId" to withdrawal.userId,
                    "title" to "Withdrawal Successful!",
                    "message" to "Your withdrawal of ₹${String.format(Locale.US, "%.2f", withdrawal.amount)} has been approved and paid!$refSuffix.",
                    "type" to "WALLET",
                    "targetScreen" to "wallet",
                    "eventId" to notifDocId,
                    "read" to false,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                db.collection("notifications").document(notifDocId).set(notifData).await()
            } catch (e: Exception) {
                Log.w("TournamentRepo", "Failed to add withdrawal success notification: ${e.message}")
            }

            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    suspend fun adminRejectWithdrawal(withdrawal: Withdrawal, reason: String): Result<Unit> {
        val cleanReason = reason.trim().ifBlank { "Administrative Rejection" }
        try {
            val wRef = db.collection("withdrawals").document(withdrawal.id)
            val actionGuardRef = db.collection("wallet_credits").document("${withdrawal.id}_withdrawal_action")
            val walletRef = db.collection("wallets").document(withdrawal.userId)
            val userRef = db.collection("users").document(withdrawal.userId)
            val resolvedOrigTxId = resolveExistingWithdrawalTxId(withdrawal)
            val origTxRef = db.collection("transactions").document(resolvedOrigTxId)
            var updatedOrigTxInTx = false

            db.runTransaction { tx ->
                // PHASE 1: ALL READS FIRST
                val wSnap = tx.get(wRef)
                val actionGuardSnap = tx.get(actionGuardRef)
                val walletSnap = tx.get(walletRef)
                val userSnap = tx.get(userRef)
                val origSnap = tx.get(origTxRef)

                if (!wSnap.exists()) {
                    throw IllegalStateException("Withdrawal record not found")
                }
                val currentStatus = WithdrawalStatus.normalize(wSnap.getString("status"))
                val refundAlreadyProcessed = wSnap.getBoolean("refundProcessed") == true
                val approvalAlreadyProcessed = wSnap.getBoolean("approvalProcessed") == true
                if (refundAlreadyProcessed || approvalAlreadyProcessed || actionGuardSnap.exists() || WithdrawalStatus.isTerminal(currentStatus)) {
                    throw IllegalStateException("Withdrawal has already been processed ($currentStatus)")
                }

                val mainPaise = MoneyUtils.doubleToPaise(
                    if (walletSnap.exists()) extractNumberField(walletSnap, "mainBalance", "balance") else 0.0
                )
                val bonusPaise = MoneyUtils.doubleToPaise(
                    if (walletSnap.exists()) extractNumberField(walletSnap, "bonusBalance", "bonus") else 0.0
                )
                val winningPaise = MoneyUtils.doubleToPaise(
                    if (walletSnap.exists()) extractNumberField(walletSnap, "winningBalance", "winnings", "won") else 0.0
                )
                val serverWdPaise = (wSnap.getLong("amountPaise") ?: 0L).takeIf { it > 0L }
                    ?: MoneyUtils.doubleToPaise(extractNumberField(wSnap, "amount"))
                val refundPaise = if (serverWdPaise > 0L) serverWdPaise else MoneyUtils.doubleToPaise(withdrawal.amount)
                if (refundPaise <= 0L) {
                    throw IllegalStateException("Invalid withdrawal refund amount.")
                }
                val refundAmount = MoneyUtils.paiseToRupeesDouble(refundPaise)
                val newWinning = MoneyUtils.paiseToRupeesDouble(winningPaise + refundPaise)
                val syncedTotal = MoneyUtils.paiseToRupeesDouble(mainPaise + bonusPaise + winningPaise + refundPaise)

                // PHASE 2: ALL WRITES AFTER READS
                tx.update(wRef, mapOf(
                    "status" to WithdrawalStatus.REJECTED,
                    "refundProcessed" to true,
                    "rejectionReason" to cleanReason,
                    "transactionId" to origTxRef.id,
                    "rejectedAt" to FieldValue.serverTimestamp(),
                    "processedAt" to FieldValue.serverTimestamp(),
                    "reviewedBy" to (auth.currentUser?.email ?: "Admin"),
                    "updatedAt" to FieldValue.serverTimestamp()
                ))

                // Atomic idempotency marker guarantees wallet refund happens strictly ONCE
                tx.set(actionGuardRef, mapOf(
                    "action" to "REJECTED",
                    "withdrawalId" to withdrawal.id,
                    "userId" to withdrawal.userId,
                    "amount" to refundAmount,
                    "amountPaise" to refundPaise,
                    "rejectionReason" to cleanReason,
                    "processedBy" to (auth.currentUser?.email ?: "Admin"),
                    "createdAt" to FieldValue.serverTimestamp()
                ))

                if (walletSnap.exists()) {
                    val walletUpdates = mutableMapOf<String, Any>(
                        "winningBalance" to newWinning,
                        "totalBalance" to syncedTotal,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (walletSnap.contains("walletBalance")) {
                        walletUpdates["walletBalance"] = syncedTotal
                    }
                    tx.update(walletRef, walletUpdates)
                } else {
                    tx.set(walletRef, mapOf(
                        "id" to withdrawal.userId,
                        "userId" to withdrawal.userId,
                        "mainBalance" to 0.0,
                        "bonusBalance" to 0.0,
                        "winningBalance" to newWinning,
                        "totalBalance" to newWinning,
                        "totalDeposited" to 0.0,
                        "totalWithdrawn" to 0.0,
                        "totalWon" to 0.0,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                }
                if (userSnap.exists()) {
                    tx.update(userRef, mapOf(
                        "winningBalance" to newWinning,
                        "balance" to syncedTotal,
                        "walletBalance" to syncedTotal,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                }

                // Update the SAME single existing withdrawal transaction document to REJECTED + save rejectionReason.
                // NEVER create a separate "Withdrawal Refund" transaction document!
                if (origSnap.exists()) {
                    tx.update(origTxRef, mapOf(
                        "status" to WithdrawalStatus.REJECTED,
                        "rejectionReason" to cleanReason,
                        "withdrawalId" to withdrawal.id,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                    updatedOrigTxInTx = true
                }
            }.await()

            if (!updatedOrigTxInTx) {
                fallbackUpdateWithdrawalTransactionStatusOnly(
                    withdrawal = withdrawal,
                    targetStatus = WithdrawalStatus.REJECTED,
                    rejectionReason = cleanReason
                )
            }

            // Send real-time notification with reason to user using deterministic ID
            try {
                val notifDocId = "${withdrawal.userId}_${withdrawal.id}_REJECTED"
                val notifData = hashMapOf(
                    "userId" to withdrawal.userId,
                    "title" to "Withdrawal Rejected & Refunded",
                    "message" to "Your withdrawal of ₹${String.format(Locale.US, "%.2f", withdrawal.amount)} was rejected. Reason: $cleanReason. ₹${String.format(Locale.US, "%.2f", withdrawal.amount)} has been refunded to your Winning Balance.",
                    "type" to "WALLET",
                    "targetScreen" to "wallet",
                    "eventId" to notifDocId,
                    "read" to false,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                db.collection("notifications").document(notifDocId).set(notifData).await()
            } catch (e: Exception) {
                Log.w("TournamentRepo", "Failed to add withdrawal rejection notification: ${e.message}")
            }

            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    suspend fun adminApproveKillProof(proof: KillProof, approvedKills: Int, rewardAmount: Int): Result<Unit> {
        try {
            val safeKills = approvedKills.coerceAtLeast(0)
            val safeReward = rewardAmount.coerceAtLeast(0).toDouble()
            val proofRef = db.collection("killProofs").document(proof.id)
            val walletRef = db.collection("wallets").document(proof.userId)
            val userRef = db.collection("users").document(proof.userId)
            val deterministicId = if (proof.tournamentId.isNotBlank() && proof.userId.isNotBlank()) {
                "${proof.tournamentId}_${proof.userId}"
            } else {
                proof.id
            }
            val matchResultRef = db.collection("matchResults").document(deterministicId)
            val winRef = db.collection("verifiedWinnings").document(deterministicId)
            val txRef = db.collection("transactions").document("match_win_${deterministicId}")
            val regRef = if (proof.tournamentId.isNotBlank() && proof.userId.isNotBlank()) {
                db.collection("registrations").document("${proof.tournamentId}_${proof.userId}")
            } else {
                null
            }
            val tournamentRef = if (proof.tournamentId.isNotBlank()) {
                db.collection("tournaments").document(proof.tournamentId)
            } else {
                null
            }

            db.runTransaction { tx ->
                // PHASE 1: ALL READS FIRST
                val walletSnap = tx.get(walletRef)
                val userSnap = tx.get(userRef)
                val matchResultSnap = tx.get(matchResultRef)
                val winSnap = tx.get(winRef)
                val regSnap = regRef?.let { tx.get(it) }
                val tourSnap = tournamentRef?.let { tx.get(it) }

                val tournamentPerKill = if (tourSnap != null && tourSnap.exists()) {
                    val explicitRate = extractNumberField(
                        tourSnap,
                        "perKillReward", "per_kill_reward", "perKill", "per_kill",
                        "killReward", "kill_reward", "killPrize", "kill_prize",
                        "perKillPrize", "per_kill_prize", "rewardPerKill", "perKillRate",
                        "killRate", "killPrice", "perKillPrice"
                    )
                    if (explicitRate > 0.0) {
                        explicitRate
                    } else {
                        val tourPrizePool = extractNumberField(
                            tourSnap,
                            "prizePool", "prize_pool", "matchPrize", "match_prize",
                            "prize", "pool", "totalPrize", "totalPrizePool", "winningPrize", "winning_prize"
                        ).toInt()
                        val tourSlots = extractNumberField(
                            tourSnap,
                            "totalSlots", "total_slots", "slots", "maxSlots", "max_slots", "capacity", "maxPlayers", "max_players"
                        ).toInt().let { if (it > 0) it else 48 }
                        TournamentPrizeCalculator.calculateAutoPerKill(tourPrizePool, tourSlots).toDouble()
                    }
                } else {
                    if (safeKills > 0) safeReward / safeKills.toDouble() else 0.0
                }
                val resolvedRewardPerKill = when {
                    tournamentPerKill > 0.0 -> tournamentPerKill
                    safeKills > 0 && safeReward > 0.0 -> safeReward / safeKills.toDouble()
                    else -> 0.0
                }
                val resolvedSafeReward = if (safeReward > 0.0) {
                    safeReward
                } else {
                    TournamentPrizeCalculator.calculateKillPrizeDouble(safeKills, resolvedRewardPerKill)
                }

                val previouslyCredited = when {
                    matchResultSnap.exists() -> extractNumberField(matchResultSnap, "walletCreditedAmount", "matchEarnings", "amount")
                    winSnap.exists() -> extractNumberField(winSnap, "walletCreditedAmount", "amount", "prizeWon")
                    else -> 0.0
                }
                val previousKills = when {
                    matchResultSnap.exists() -> extractNumberField(matchResultSnap, "kills").toInt()
                    winSnap.exists() -> extractNumberField(winSnap, "kills", "approvedKills").toInt()
                    else -> 0
                }
                val isFirstRecordForMatch = !matchResultSnap.exists() && !winSnap.exists()

                val deltaReward = MoneyUtils.paiseToRupeesDouble(
                    MoneyUtils.doubleToPaise(resolvedSafeReward) - MoneyUtils.doubleToPaise(previouslyCredited)
                )
                val deltaKills = safeKills - previousKills

                // PHASE 2: ALL WRITES AFTER READS
                tx.update(proofRef, mapOf(
                    "status" to "approved",
                    "approvedKills" to safeKills,
                    "rewardCredited" to resolvedSafeReward.toInt(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ))

                val mainBal = if (walletSnap.exists()) extractNumberField(walletSnap, "mainBalance", "balance") else 0.0
                val bonusBal = if (walletSnap.exists()) extractNumberField(walletSnap, "bonusBalance", "bonus") else 0.0
                val winning = if (walletSnap.exists()) extractNumberField(walletSnap, "winningBalance", "winnings", "won") else 0.0
                val totalWon = if (walletSnap.exists()) extractNumberField(walletSnap, "totalWon", "won") else 0.0
                val newWinning = (winning + deltaReward).coerceAtLeast(0.0)
                val newTotalWon = (totalWon + deltaReward).coerceAtLeast(0.0)
                val syncedTotal = mainBal + bonusBal + newWinning

                if (kotlin.math.abs(deltaReward) >= 0.01) {
                    if (walletSnap.exists()) {
                        tx.update(walletRef, mapOf(
                            "winningBalance" to newWinning,
                            "totalWon" to newTotalWon,
                            "totalBalance" to syncedTotal,
                            "updatedAt" to FieldValue.serverTimestamp()
                        ))
                    } else {
                        tx.set(walletRef, mapOf(
                            "id" to proof.userId,
                            "userId" to proof.userId,
                            "mainBalance" to 0.0,
                            "bonusBalance" to 0.0,
                            "winningBalance" to newWinning,
                            "totalBalance" to newWinning,
                            "totalDeposited" to 0.0,
                            "totalWithdrawn" to 0.0,
                            "totalWon" to newTotalWon,
                            "updatedAt" to FieldValue.serverTimestamp()
                        ))
                    }
                }

                if (userSnap.exists()) {
                    val prevKills = extractNumberField(userSnap, "totalKills", "kills", "approvedKills").toInt()
                    val prevWins = extractNumberField(userSnap, "totalWins", "wins", "matchesWon").toInt()
                    val prevMatches = extractNumberField(userSnap, "matchesPlayed", "totalMatches", "matches").toInt()
                    val userPatch = mutableMapOf<String, Any>(
                        "totalKills" to (prevKills + deltaKills).coerceAtLeast(0),
                        "totalWins" to (prevWins + if (isFirstRecordForMatch && resolvedSafeReward > 0.0) 1 else 0),
                        "matchesPlayed" to (prevMatches + if (isFirstRecordForMatch) 1 else 0),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (kotlin.math.abs(deltaReward) >= 0.01) {
                        userPatch["winningBalance"] = newWinning
                        userPatch["totalWon"] = newTotalWon
                        userPatch["balance"] = syncedTotal
                        userPatch["walletBalance"] = syncedTotal
                    }
                    tx.update(userRef, userPatch)
                }

                if (regRef != null && regSnap != null && regSnap.exists()) {
                    tx.update(regRef, mapOf(
                        "kills" to safeKills,
                        "approvedKills" to safeKills,
                        "rewardPerKill" to resolvedRewardPerKill,
                        "prize" to resolvedSafeReward,
                        "prizeWon" to resolvedSafeReward,
                        "amount" to resolvedSafeReward,
                        "isPaid" to (resolvedSafeReward > 0.0),
                        "paid" to (resolvedSafeReward > 0.0),
                        "paymentStatus" to if (resolvedSafeReward > 0.0) "PAID" else "COMPLETED",
                        "status" to if (resolvedSafeReward > 0.0) "PAID" else "COMPLETED",
                        "paidAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                }

                if (resolvedSafeReward > 0.0) {
                    val txData = hashMapOf<String, Any>(
                        "id" to txRef.id,
                        "transactionId" to txRef.id,
                        "referenceId" to deterministicId,
                        "idempotencyKey" to txRef.id,
                        "userId" to proof.userId,
                        "tournamentId" to proof.tournamentId,
                        "type" to "MATCH_WINNING",
                        "transactionType" to "MATCH_WINNING",
                        "direction" to "CREDIT",
                        "amount" to resolvedSafeReward,
                        "amountPaise" to MoneyUtils.doubleToPaise(resolvedSafeReward),
                        "balanceType" to "WINNING",
                        "walletType" to "WINNING",
                        "updatedBalance" to syncedTotal,
                        "title" to "Match Kill Reward (₹${resolvedSafeReward.toInt()})",
                        "description" to "$safeKills Kills in ${proof.tournamentTitle}",
                        "status" to "SUCCESS",
                        "createdAt" to (matchResultSnap.getTimestamp("createdAt") ?: FieldValue.serverTimestamp()),
                        "processedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.set(txRef, txData)
                }

                val preservedCreatedAt = matchResultSnap.getTimestamp("createdAt")
                    ?: winSnap.getTimestamp("createdAt")
                    ?: FieldValue.serverTimestamp()

                val matchResultData = hashMapOf<String, Any>(
                    "resultId" to deterministicId,
                    "matchId" to proof.tournamentId,
                    "tournamentId" to proof.tournamentId,
                    "tournamentTitle" to proof.tournamentTitle,
                    "userId" to proof.userId,
                    "ffName" to proof.ffName,
                    "ffUid" to proof.ffUid,
                    "kills" to safeKills,
                    "approvedKills" to safeKills,
                    "rewardPerKill" to resolvedRewardPerKill,
                    "perKillRate" to resolvedRewardPerKill,
                    "matchEarnings" to resolvedSafeReward,
                    "amount" to resolvedSafeReward,
                    "prizeWon" to resolvedSafeReward,
                    "walletCredited" to (resolvedSafeReward > 0.0),
                    "walletCreditedAmount" to resolvedSafeReward,
                    "status" to "approved",
                    "paidAt" to FieldValue.serverTimestamp(),
                    "createdAt" to preservedCreatedAt,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                tx.set(matchResultRef, matchResultData)
                tx.set(winRef, matchResultData)
            }.await()

            syncUserLeaderboardSnapshot(proof.userId, proof.ffName, proof.ffUid)
            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    suspend fun adminCreateTournament(t: Tournament): Result<Unit> {
        try {
            val docRef = db.collection("tournaments").document()
            val resolvedStartTs = t.matchStartTime
                ?: MatchTimeHelper.resolveMatchStartMillis(t)?.let { Timestamp(java.util.Date(it)) }
            val resolvedStatus = t.status.lowercase(Locale.US).ifBlank { "upcoming" }
            val data = hashMapOf<String, Any>(
                "title" to t.title,
                "category" to t.category,
                "matchType" to t.matchType.ifBlank { t.category },
                "gameMode" to t.gameMode.ifBlank {
                    if (t.category.contains("Clash", ignoreCase = true) || t.category.startsWith("CS ", ignoreCase = true)) "Clash Squad"
                    else if (t.category.contains("Lone", ignoreCase = true)) "Lone Wolf"
                    else "Battle Royale"
                },
                "format" to t.format.ifBlank {
                    if (t.category.contains("1vs1") || t.category.contains("Solo")) "1vs1"
                    else if (t.category.contains("2vs2") || t.category.contains("Duo")) "2vs2"
                    else "4vs4"
                },
                "map" to t.map,
                "posterUrl" to t.posterUrl,
                "matchDate" to t.matchDate,
                "matchTime" to t.matchTime,
                "entryFee" to t.entryFee,
                "prizePool" to t.prizePool,
                "perKillReward" to t.perKillReward,
                "booyahPrize" to t.effectiveBooyahPrize,
                "booyah" to t.effectiveBooyahPrize,
                "booyahReward" to t.effectiveBooyahPrize,
                "booyahEnabled" to t.booyahEnabled,
                "showBooyah" to t.booyahEnabled,
                "totalSlots" to t.totalSlots,
                "joinedSlots" to 0,
                "status" to resolvedStatus,
                "tournamentStatus" to resolvedStatus,
                "published" to t.isPublished,
                "isPublished" to t.isPublished,
                "visible" to t.visible,
                "isVisible" to t.visible,
                "active" to t.active,
                "isActive" to t.active,
                "registrationOpen" to t.registrationOpen,
                "isRegistrationOpen" to t.registrationOpen,
                "registrationStatus" to if (t.registrationOpen) "open" else "closed",
                "registrationCutoffMinutes" to t.registrationCutoffMinutes,
                "roomId" to t.roomId,
                "roomPassword" to t.roomPassword,
                "roomReleased" to t.roomReleased,
                "rules" to t.rules,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            resolvedStartTs?.let {
                data["matchStartTime"] = it
                data["scheduledTimestamp"] = it
                data["startAt"] = it
            }
            t.registrationDeadline?.let {
                data["registrationDeadline"] = it
                data["registrationCloseAt"] = it
            }
            docRef.set(data).await()
            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    suspend fun adminUpdateTournamentPrizes(
        tournamentId: String,
        entryFee: Int,
        prizePool: Int,
        perKillReward: Int,
        booyahPrize: Int,
        booyahEnabled: Boolean
    ): Result<Unit> {
        return try {
            val safeEntryFee = entryFee.coerceAtLeast(0)
            val safePrizePool = prizePool.coerceAtLeast(0)
            val safePerKill = perKillReward.coerceAtLeast(0)
            val safeBooyahPrize = booyahPrize.coerceAtLeast(0)
            db.collection("tournaments").document(tournamentId).update(
                mapOf(
                    "entryFee" to safeEntryFee,
                    "prizePool" to safePrizePool,
                    "perKillReward" to safePerKill,
                    "booyahPrize" to safeBooyahPrize,
                    "booyah" to safeBooyahPrize,
                    "booyahReward" to safeBooyahPrize,
                    "booyahEnabled" to booyahEnabled,
                    "showBooyah" to booyahEnabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Releases Room ID & Password into private `/room_credentials/{tournamentId}` (readable ONLY by
     * Admin and confirmed joined players), while updating public `/tournaments/{tournamentId}` with
     * `roomReleased = true` and `status = "live"` without exposing plaintext credentials publicly.
     */
    suspend fun adminReleaseRoomDetails(tournamentId: String, roomId: String, pass: String): Result<Unit> {
        val cleanMatchId = tournamentId.trim()
        val cleanRoomId = roomId.trim()
        val cleanPass = pass.trim()
        if (cleanMatchId.isBlank() || cleanRoomId.isBlank()) {
            return Result.failure(IllegalArgumentException("Tournament ID and Room ID are required."))
        }

        // 1. Prefer authoritative server Cloud Function (writes /room_credentials + adminLogs + notifications)
        try {
            val payload = JSONObject().apply {
                put("tournamentId", cleanMatchId)
                put("roomId", cleanRoomId)
                put("roomPassword", cleanPass)
            }
            val (status, json) = postToCloudFunction("adminReleaseRoom", payload, includeAuth = true, timeoutMs = 12000)
            if (status == 200 && json?.optBoolean("success", false) == true) {
                return Result.success(Unit)
            }
            if (status in 400..499 && status != 404 && json != null) {
                return Result.failure(IllegalStateException(json.optString("message", "Unable to release room details.")))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {}

        // 2. Direct Admin Firestore fallback: store credentials strictly in private /room_credentials
        try {
            val batch = db.batch()
            val credRef = db.collection("room_credentials").document(cleanMatchId)
            batch.set(
                credRef,
                mapOf(
                    "tournamentId" to cleanMatchId,
                    "roomId" to cleanRoomId,
                    "roomPassword" to cleanPass,
                    "releasedBy" to (auth.currentUser?.uid ?: ""),
                    "releasedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            )
            val tournamentRef = db.collection("tournaments").document(cleanMatchId)
            batch.update(
                tournamentRef,
                mapOf(
                    "roomId" to "",
                    "roomPassword" to "",
                    "roomReleased" to true,
                    "status" to "live",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()

            // Dispatch notification to only the registered/joined players of this match
            try {
                val regsSnap = db.collection("registrations")
                    .whereEqualTo("tournamentId", cleanMatchId)
                    .get()
                    .await()
                val joinedUserIds = regsSnap.documents.mapNotNull { it.getString("userId") }.distinct()
                for (userId in joinedUserIds) {
                    val notifDocId = "${userId}_${cleanMatchId}_LIVE"
                    val notifRef = db.collection("notifications").document(notifDocId)
                    val existingSnap = notifRef.get().await()
                    if (!existingSnap.exists()) {
                        val notifData = hashMapOf(
                            "userId" to userId,
                            "title" to "Your match is now LIVE!",
                            "message" to "Your match is now LIVE! Tap to view Room ID & Password.",
                            "type" to "MATCH",
                            "targetScreen" to "my_matches",
                            "targetId" to cleanMatchId,
                            "eventId" to notifDocId,
                            "read" to false,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                        notifRef.set(notifData).await()
                    }
                }
            } catch (e: Exception) {
                Log.w("TournamentRepo", "Failed to dispatch live match notifications: ${e.message}")
            }

            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    /**
     * Fetches private Room ID & Password for a match the authenticated user has joined.
     * Non-joined users are blocked by Firestore Security Rules and Cloud Function authorization.
     */
    suspend fun fetchJoinedMatchRoomCredentials(tournamentId: String): Pair<String, String>? {
        val cleanMatchId = tournamentId.trim()
        if (cleanMatchId.isBlank() || auth.currentUser == null) return null
        try {
            val snap = db.collection("room_credentials").document(cleanMatchId).get().await()
            if (snap.exists()) {
                val rId = snap.getString("roomId")?.trim().orEmpty()
                val rPass = snap.getString("roomPassword")?.trim().orEmpty()
                if (rId.isNotBlank()) return rId to rPass
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {}

        return try {
            val payload = JSONObject().apply { put("tournamentId", cleanMatchId) }
            val (status, json) = postToCloudFunction("getMatchRoomCredentials", payload, includeAuth = true, timeoutMs = 8000)
            if (status == 200 && json?.optBoolean("success", false) == true) {
                val rId = json.optString("roomId", "").trim()
                val rPass = json.optString("roomPassword", "").trim()
                if (rId.isNotBlank()) rId to rPass else null
            } else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun adminUpdateTournamentStatus(tournamentId: String, status: String): Result<Unit> {
        try {
            val tDoc = db.collection("tournaments").document(tournamentId).get().await()
            val tTitle = tDoc.getString("title") ?: "Free Fire Match"

            db.collection("tournaments").document(tournamentId).update(
                mapOf(
                    "status" to status,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            if (status.equals("live", ignoreCase = true)) {
                try {
                    val regsSnap = db.collection("registrations")
                        .whereEqualTo("tournamentId", tournamentId)
                        .get()
                        .await()
                    val joinedUserIds = regsSnap.documents.mapNotNull { it.getString("userId") }.distinct()
                    for (userId in joinedUserIds) {
                        val notifDocId = "${userId}_${tournamentId}_LIVE"
                        val notifRef = db.collection("notifications").document(notifDocId)
                        val existingSnap = notifRef.get().await()
                        if (!existingSnap.exists()) {
                            val notifData = hashMapOf(
                                "userId" to userId,
                                "title" to "Your match is now LIVE!",
                                "message" to "Your match is now LIVE! Tap to view Room ID & Password.",
                                "type" to "MATCH",
                                "targetScreen" to "my_matches",
                                "targetId" to tournamentId,
                                "eventId" to notifDocId,
                                "read" to false,
                                "createdAt" to FieldValue.serverTimestamp()
                            )
                            notifRef.set(notifData).await()
                        }
                    }
                } catch (e: Exception) {
                    Log.w("TournamentRepo", "Failed to dispatch live match notifications: ${e.message}")
                }
            }

            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    fun observeAllVerifiedWinnings(): Flow<List<VerifiedWinning>> = callbackFlow {
        var latestMatchResults: List<VerifiedWinning> = emptyList()
        var latestSnakeMatchResults: List<VerifiedWinning> = emptyList()
        var latestAdminResults: List<VerifiedWinning> = emptyList()
        var latestWinnings: List<VerifiedWinning> = emptyList()
        var latestPaidRegs: List<VerifiedWinning> = emptyList()
        var latestTournamentResults: List<VerifiedWinning> = emptyList()
        var latestTournamentPerKillRates: Map<String, Double> = emptyMap()

        fun emitAll() {
            trySend(
                mergeAllWinningSources(
                    verifiedWinnings = latestWinnings,
                    paidRegistrations = latestPaidRegs,
                    tournamentResults = latestTournamentResults,
                    matchResults = latestMatchResults + latestSnakeMatchResults + latestAdminResults,
                    tournamentPerKillRates = latestTournamentPerKillRates
                )
            )
        }

        val matchResultsSub = db.collection("matchResults").addSnapshotListener { snap, error ->
            if (error == null && snap != null) {
                latestMatchResults = snap.documents.mapNotNull { parseVerifiedWinningDocument(it, sourcePriority = 3) }
                emitAll()
            }
        }

        val snakeMatchResultsSub = db.collection("match_results").addSnapshotListener { snap, error ->
            if (error == null && snap != null) {
                latestSnakeMatchResults = snap.documents.mapNotNull { parseVerifiedWinningDocument(it, sourcePriority = 3) }
                emitAll()
            }
        }

        val resultsSub = db.collection("results").addSnapshotListener { snap, error ->
            if (error == null && snap != null) {
                latestAdminResults = snap.documents.mapNotNull { parseVerifiedWinningDocument(it, sourcePriority = 3) }
                emitAll()
            }
        }

        val winSub = db.collection("verifiedWinnings").addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "Error observing all verified winnings: ${error.message}")
                emitAll()
                return@addSnapshotListener
            }
            if (snapshot != null) {
                latestWinnings = snapshot.documents.mapNotNull { parseVerifiedWinningDocument(it, sourcePriority = 2) }
                emitAll()
            }
        }

        val regSub = db.collection("registrations").addSnapshotListener { snap, error ->
            if (error != null) return@addSnapshotListener
            if (snap != null) {
                latestPaidRegs = snap.documents.mapNotNull { doc ->
                    val reg = parseRegistrationDocument(doc) ?: return@mapNotNull null
                    if (reg.prizeWon > 0.0 || reg.kills > 0 || reg.isPaid) {
                        VerifiedWinning(
                            id = "reg_${reg.id}",
                            userId = reg.userId,
                            ffName = reg.ffName.ifBlank { reg.ingameName }.ifBlank { reg.userName },
                            ffUid = reg.ffUid.ifBlank { reg.freeFireUid },
                            tournamentId = reg.tournamentId.ifBlank { reg.matchId },
                            amount = reg.prizeWon,
                            kills = reg.kills,
                            status = "approved",
                            createdAt = reg.updatedAt ?: reg.joinedAt,
                            updatedAt = reg.updatedAt ?: reg.joinedAt,
                            sourcePriority = 1
                        )
                    } else null
                }
                emitAll()
            }
        }

        val tourSub = db.collection("tournaments").addSnapshotListener { snap, error ->
            if (error != null) return@addSnapshotListener
            if (snap != null) {
                val rates = HashMap<String, Double>()
                latestTournamentResults = snap.documents.flatMap { doc ->
                    try {
                        val parsed = parseTournamentDocument(doc)
                        val effectiveRate = parsed.effectivePerKillReward.toDouble()
                        if (effectiveRate > 0.0) {
                            rates[parsed.id] = effectiveRate
                        }
                        parsed.embeddedResults.map {
                            it.copy(
                                perKillRate = if (it.perKillRate > 0.0) it.perKillRate else effectiveRate,
                                sourcePriority = 0
                            )
                        }
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
                latestTournamentPerKillRates = rates
                emitAll()
            }
        }

        awaitClose {
            matchResultsSub.remove()
            snakeMatchResultsSub.remove()
            resultsSub.remove()
            winSub.remove()
            regSub.remove()
            tourSub.remove()
        }
    }

    suspend fun adminUpdateSettings(settings: AppSettings): Result<Unit> {
        try {
            val payload = LinkedHashMap<String, Any>().apply {
                put("appName", settings.appName)
                put("announcement", settings.announcement)
                put("primaryColorHex", settings.primaryColorHex)
                put("secondaryColorHex", settings.secondaryColorHex)
                put("referralBonus", settings.referralBonus)
                put("minWithdrawal", settings.minWithdrawal)
                put("maxWithdrawal", WithdrawalConfig.effectiveMaxWithdrawalRupees(settings.maxWithdrawal))
                // Never overwrite existing UPI ID or QR Code URL in appSettings/global with blank defaults
                if (settings.upiId.isNotBlank()) {
                    put("upiId", settings.upiId.trim())
                }
                if (settings.qrCodeUrl.isNotBlank()) {
                    put("qrCodeUrl", settings.qrCodeUrl.trim())
                }
                put("supportEmail", settings.supportEmail)
                put("supportWhatsapp", settings.supportWhatsapp)
                put("antiCheatPolicy", settings.antiCheatPolicy)
                put("termsPolicy", settings.termsPolicy)
                put("telegramChannelName", settings.telegramChannelName)
                put("telegramChannelLink", settings.telegramChannelLink)
                put("telegramAnnouncement", settings.telegramAnnouncement)
                put("telegramPromotionEnabled", settings.telegramPromotionEnabled)
                put("updatedAt", FieldValue.serverTimestamp())
            }
            db.collection("appSettings").document("global").set(
                payload,
                SetOptions.merge()
            ).await()
            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    suspend fun adminUpdateAnnouncement(message: String, title: String = "Announcement", active: Boolean = true): Result<Unit> {
        val cleanMsg = message.trim()
        if (cleanMsg.isBlank()) return Result.failure(Exception("Announcement message cannot be empty"))
        return try {
            db.collection("appSettings").document("global").set(
                mapOf(
                    "announcement" to cleanMsg,
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
            db.collection("announcements").document("global_banner").set(
                mapOf(
                    "title" to title.trim().ifBlank { "Announcement" },
                    "message" to cleanMsg,
                    "active" to active,
                    "priority" to 10,
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminSendBroadcastNotification(title: String, message: String, type: String = "BROADCAST"): Result<Unit> {
        val cleanTitle = title.trim()
        val cleanMsg = message.trim()
        if (cleanTitle.isBlank()) return Result.failure(Exception("Notification title cannot be empty"))
        if (cleanMsg.isBlank()) return Result.failure(Exception("Notification message cannot be empty"))
        return try {
            db.collection("notifications").document().set(
                mapOf(
                    "userId" to "all",
                    "isBroadcast" to true,
                    "title" to cleanTitle,
                    "message" to cleanMsg,
                    "type" to type.trim().ifBlank { "BROADCAST" },
                    "targetScreen" to "",
                    "targetId" to "",
                    "read" to false,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // -------------------------------------------------------------
    // PROMO CODES & TELEGRAM DISTRIBUTION (प्रमो कोड)
    // -------------------------------------------------------------
    private class PromoValidationException(message: String) : Exception(message)

    private fun findPromoValidationException(t: Throwable?): PromoValidationException? {
        var current = t
        var depth = 0
        while (current != null && depth < 6) {
            if (current is PromoValidationException) return current
            current = current.cause
            depth++
        }
        return null
    }

    private fun extractOptionalBoolean(doc: DocumentSnapshot, key: String): Boolean? {
        if (!doc.contains(key)) return null
        return when (val raw = doc.get(key)) {
            is Boolean -> raw
            is Number -> raw.toInt() != 0
            is String -> when (raw.trim().lowercase(Locale.US)) {
                "true", "1", "yes", "active", "enabled" -> true
                "false", "0", "no", "inactive", "disabled" -> false
                else -> null
            }
            else -> null
        }
    }

    private fun extractMaxIntField(doc: DocumentSnapshot, vararg keys: String): Int {
        var maxVal = 0
        for (key in keys) {
            val v = doc.get(key)
            val parsed = when (v) {
                is Number -> v.toInt()
                is String -> v.trim().toDoubleOrNull()?.toInt()
                else -> null
            }
            if (parsed != null && parsed > maxVal) {
                maxVal = parsed
            }
        }
        return maxVal
    }

    private fun extractStringList(doc: DocumentSnapshot, vararg keys: String): List<String> {
        val result = mutableListOf<String>()
        for (key in keys) {
            when (val raw = doc.get(key)) {
                is List<*> -> raw.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotBlank() } }
                    .forEach { result.add(it) }
                is String -> raw.trim().takeIf { it.isNotBlank() }?.let { result.add(it) }
            }
        }
        return result.distinct()
    }

    private fun extractPromoExpiry(doc: DocumentSnapshot): Pair<Long?, String> {
        val expiryKeys = arrayOf(
            "expiryDate", "expiresAt", "expiryAt", "validUntil",
            "endDate", "expireAt", "validTill", "expirationDate", "expiry"
        )
        for (key in expiryKeys) {
            if (!doc.contains(key)) continue
            val raw = doc.get(key) ?: continue
            val millis = PromoCodeDateParser.parseExpiryMillis(raw)
            val label = when (raw) {
                is String -> raw.trim()
                is Timestamp -> try {
                    java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(raw.toDate())
                } catch (_: Exception) { "" }
                is java.util.Date -> try {
                    java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(raw)
                } catch (_: Exception) { "" }
                else -> if (millis != null) {
                    try {
                        java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date(millis))
                    } catch (_: Exception) { "" }
                } else ""
            }
            if (millis != null || label.isNotBlank()) {
                return millis to label
            }
        }
        return null to ""
    }

    private fun extractPromoStart(doc: DocumentSnapshot): Pair<Long?, String> {
        val startKeys = arrayOf(
            "startDate", "startAt", "startsAt", "validFrom", "activeFrom", "fromDate"
        )
        for (key in startKeys) {
            if (!doc.contains(key)) continue
            val raw = doc.get(key) ?: continue
            val millis = PromoCodeDateParser.parseStartMillis(raw)
            val label = when (raw) {
                is String -> raw.trim()
                is Timestamp -> try {
                    java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(raw.toDate())
                } catch (_: Exception) { "" }
                is java.util.Date -> try {
                    java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(raw)
                } catch (_: Exception) { "" }
                else -> if (millis != null) {
                    try {
                        java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date(millis))
                    } catch (_: Exception) { "" }
                } else ""
            }
            if (millis != null || label.isNotBlank()) {
                return millis to label
            }
        }
        return null to ""
    }

    private fun resolvePromoRewardType(doc: DocumentSnapshot): String {
        val raw = listOf("rewardType", "balanceType", "walletType", "creditTo", "rewardWallet")
            .firstNotNullOfOrNull { key ->
                doc.get(key)?.toString()?.trim()?.takeIf { it.isNotBlank() }
            }?.uppercase(Locale.US) ?: "BONUS"
        return when (raw) {
            "MAIN", "MAIN_BALANCE", "DEPOSIT", "DEPOSIT_BALANCE", "CASH", "WALLET" -> "MAIN"
            else -> "BONUS"
        }
    }

    internal fun parsePromoCodeDocument(doc: DocumentSnapshot): PromoCode {
        val rawCodeStr = doc.getString("code")?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.getString("normalizedCode")?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.getString("promoCode")?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.id.trim()
        val canonicalCode = (doc.getString("normalizedCode")?.trim()?.takeIf { it.isNotBlank() } ?: rawCodeStr)
            .uppercase(Locale.US)
        val rewardAmount = extractNumberField(
            doc,
            "rewardAmount", "bonusAmount", "amount", "reward",
            "value", "bonus", "cashAmount", "discountAmount"
        ).coerceAtLeast(0.0)
        val rewardType = resolvePromoRewardType(doc)
        val userLimit = extractNumberField(
            doc,
            "userLimit", "usageLimit", "maxUses", "maxRedemptions",
            "maxLimit", "totalLimit", "limit"
        ).toInt().coerceAtLeast(0)
        val redemptionCount = extractMaxIntField(
            doc,
            "redemptionCount", "usedCount", "usageCount", "redeemedCount"
        )
        val (expiryMillis, expiryLabel) = extractPromoExpiry(doc)
        val (startMillis, startLabel) = extractPromoStart(doc)

        val status = (doc.get("status")?.toString() ?: "").trim()
        val statusLower = status.lowercase(Locale.US)
        val isStatusDisabled = statusLower in setOf(
            "disabled", "inactive", "paused", "expired", "revoked", "draft", "scheduled", "upcoming", "archived"
        )
        val enabledFlag = extractOptionalBoolean(doc, "enabled")
        val isActiveFlag = extractOptionalBoolean(doc, "isActive")
        val activeFlag = extractOptionalBoolean(doc, "active")
        val disabledFlag = extractOptionalBoolean(doc, "disabled")
        val isDisabledFlag = extractOptionalBoolean(doc, "isDisabled")
        val isEnabled = (enabledFlag != false) &&
            (isActiveFlag != false) &&
            (activeFlag != false) &&
            (disabledFlag != true) &&
            (isDisabledFlag != true) &&
            !isStatusDisabled

        val usedByUsersList = (doc.get("usedByUsers") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
        val usedByList = (doc.get("usedBy") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
        val redeemedByList = (doc.get("redeemedBy") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
        val redeemedUsersList = (doc.get("redeemedUsers") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
        val combinedUsedUsers = (usedByUsersList + usedByList + redeemedByList + redeemedUsersList).distinct()

        val minDeposit = extractNumberField(
            doc,
            "minimumDeposit", "minDeposit", "minRequirement", "minimumRequirement",
            "minDepositAmount", "minimumDepositAmount"
        ).coerceAtLeast(0.0)
        val minAmount = extractNumberField(
            doc, "minAmount", "minimumAmount", "minEntry", "minBalance", "minimumEntry"
        ).coerceAtLeast(0.0)
        val perUserLimit = extractNumberField(
            doc, "perUserLimit", "maxUsesPerUser", "userMaxUses"
        ).toInt().let { if (it > 0) it else 1 }
        val allowedUsers = extractStringList(
            doc, "allowedUsers", "applicableUsers", "targetUserIds", "eligibleUsers", "targetUserId", "allowedUserId"
        )

        return PromoCode(
            id = doc.id,
            code = canonicalCode,
            normalizedCode = canonicalCode,
            rewardAmount = rewardAmount,
            rewardType = rewardType,
            userLimit = userLimit,
            redemptionCount = redemptionCount,
            expiryDate = expiryLabel,
            startDate = startLabel,
            enabled = isEnabled,
            telegramChannelName = doc.getString("telegramChannelName") ?: "Moin Battle Official",
            telegramChannelLink = doc.getString("telegramChannelLink") ?: "https://t.me/moinbattleofficial",
            telegramAnnouncement = doc.getString("telegramAnnouncement") ?: "",
            telegramPromotionEnabled = extractOptionalBoolean(doc, "telegramPromotionEnabled") ?: true,
            usedByUsers = combinedUsedUsers,
            createdAt = extractSafeTimestamp(doc, "createdAt"),
            updatedAt = extractSafeTimestamp(doc, "updatedAt"),
            minDeposit = minDeposit,
            minAmount = minAmount,
            expiryMillis = expiryMillis,
            startMillis = startMillis,
            status = status,
            perUserLimit = perUserLimit,
            allowedUsers = allowedUsers
        )
    }

    fun observePromoCodes(): Flow<List<PromoCode>> = callbackFlow {
        val primaryMap = LinkedHashMap<String, PromoCode>()
        val legacyMap = LinkedHashMap<String, PromoCode>()

        fun emitMergedPromoCodes() {
            val merged = LinkedHashMap<String, PromoCode>()
            merged.putAll(primaryMap)
            for ((docId, promo) in legacyMap) {
                val hasSameCodeInPrimary = primaryMap.values.any { it.canonicalCode == promo.canonicalCode }
                if (!merged.containsKey(docId) && !hasSameCodeInPrimary) {
                    merged[docId] = promo
                }
            }
            trySend(merged.values.sortedByDescending { it.createdAt?.seconds ?: 0L })
        }

        val primaryListener = db.collection("promoCodes").addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "observePromoCodes (promoCodes) error: ${error.message}")
                return@addSnapshotListener
            }
            if (snapshot != null) {
                primaryMap.clear()
                for (doc in snapshot.documents) {
                    try {
                        primaryMap[doc.id] = parsePromoCodeDocument(doc)
                    } catch (e: Exception) {
                        Log.w("TournamentRepo", "Failed to parse promoCodes/${doc.id}: ${e.message}")
                    }
                }
                emitMergedPromoCodes()
            }
        }

        val legacyListener = db.collection("promo_codes").addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "observePromoCodes (promo_codes) error: ${error.message}")
                return@addSnapshotListener
            }
            if (snapshot != null) {
                legacyMap.clear()
                for (doc in snapshot.documents) {
                    try {
                        legacyMap[doc.id] = parsePromoCodeDocument(doc)
                    } catch (e: Exception) {
                        Log.w("TournamentRepo", "Failed to parse promo_codes/${doc.id}: ${e.message}")
                    }
                }
                emitMergedPromoCodes()
            }
        }

        awaitClose {
            primaryListener.remove()
            legacyListener.remove()
        }
    }

    suspend fun adminSavePromoCode(promo: PromoCode): Result<Unit> {
        return try {
            val cleanCode = promo.code.trim().uppercase(Locale.US)
            if (cleanCode.isBlank()) {
                return Result.failure(Exception("Promo code cannot be empty"))
            }
            if (promo.rewardAmount <= 0) {
                return Result.failure(Exception("Reward amount must be greater than 0"))
            }

            // Validate Telegram Channel Link if Telegram promotion is enabled
            if (promo.telegramPromotionEnabled && promo.telegramChannelLink.isNotBlank()) {
                if (!TelegramLinkValidator.isValid(promo.telegramChannelLink)) {
                    return Result.failure(Exception("Invalid Telegram Channel link. Must be a valid t.me URL (e.g. https://t.me/moinbattleofficial)"))
                }
            }

            val docRef = if (promo.id.isNotBlank()) {
                db.collection("promoCodes").document(promo.id)
            } else {
                db.collection("promoCodes").document(cleanCode)
            }

            val normalizedTelegramLink = if (promo.telegramChannelLink.isNotBlank()) {
                TelegramLinkValidator.normalize(promo.telegramChannelLink)
            } else ""

            val normalizedRewardType = promo.rewardType.uppercase(Locale.US).let {
                if (it == "MAIN") "MAIN" else "BONUS"
            }

            val data = hashMapOf<String, Any>(
                "code" to cleanCode,
                "normalizedCode" to cleanCode,
                "amount" to promo.rewardAmount,
                "rewardAmount" to promo.rewardAmount,
                "balanceType" to normalizedRewardType,
                "rewardType" to normalizedRewardType,
                "userLimit" to promo.userLimit,
                "maxUses" to promo.userLimit,
                "maxRedemptions" to promo.userLimit,
                "perUserLimit" to promo.perUserLimit.coerceAtLeast(1),
                "maxUsesPerUser" to promo.perUserLimit.coerceAtLeast(1),
                "redemptionCount" to promo.redemptionCount,
                "usedCount" to promo.redemptionCount,
                "expiryDate" to promo.expiryDate,
                "startDate" to promo.startDate,
                "minimumDeposit" to promo.minDeposit,
                "minRequirement" to promo.minDeposit,
                "enabled" to promo.enabled,
                "active" to promo.enabled,
                "isActive" to promo.enabled,
                "status" to if (promo.enabled) "active" else "disabled",
                "telegramChannelName" to promo.telegramChannelName.trim(),
                "telegramChannelLink" to normalizedTelegramLink,
                "telegramAnnouncement" to promo.telegramAnnouncement.trim(),
                "telegramPromotionEnabled" to promo.telegramPromotionEnabled,
                "usedByUsers" to promo.usedByUsers,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (promo.id.isBlank()) {
                data["createdAt"] = FieldValue.serverTimestamp()
            }

            docRef.set(data, SetOptions.merge()).await()

            // Also sync to legacy promo_codes if a legacy doc with the same ID already exists
            if (promo.id.isNotBlank()) {
                try {
                    val legacyRef = db.collection("promo_codes").document(promo.id)
                    if (legacyRef.get().await().exists()) {
                        legacyRef.set(data, SetOptions.merge()).await()
                    }
                } catch (_: Exception) {}
            }

            // Update global AppSettings with active Telegram Promotion info if enabled
            if (promo.telegramPromotionEnabled && normalizedTelegramLink.isNotBlank()) {
                try {
                    db.collection("appSettings").document("global").update(
                        mapOf(
                            "telegramChannelName" to promo.telegramChannelName.trim(),
                            "telegramChannelLink" to normalizedTelegramLink,
                            "telegramAnnouncement" to promo.telegramAnnouncement.trim(),
                            "telegramPromotionEnabled" to promo.telegramPromotionEnabled,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } catch (_: Exception) {}
            }

            Result.success(Unit)
        } catch (e: Exception) {
            Log.e("TournamentRepo", "Error saving promo code: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun adminDeletePromoCode(id: String): Result<Unit> {
        return try {
            try {
                db.collection("promoCodes").document(id).delete().await()
            } catch (_: Exception) {}
            try {
                db.collection("promo_codes").document(id).delete().await()
            } catch (_: Exception) {}
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminTogglePromoCode(id: String, enabled: Boolean): Result<Unit> {
        return try {
            val updates = mapOf(
                "enabled" to enabled,
                "active" to enabled,
                "isActive" to enabled,
                "status" to if (enabled) "active" else "disabled",
                "updatedAt" to FieldValue.serverTimestamp()
            )
            var updatedAny = false
            val primaryRef = db.collection("promoCodes").document(id)
            if (primaryRef.get().await().exists()) {
                primaryRef.update(updates).await()
                updatedAny = true
            }
            val legacyRef = db.collection("promo_codes").document(id)
            if (legacyRef.get().await().exists()) {
                legacyRef.update(updates).await()
                updatedAny = true
            }
            if (!updatedAny) {
                primaryRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminUpdateTelegramPromotion(
        channelName: String,
        channelLink: String,
        announcement: String,
        enabled: Boolean
    ): Result<Unit> {
        return try {
            val normalizedLink = if (channelLink.isNotBlank()) TelegramLinkValidator.normalize(channelLink) else ""
            if (enabled && channelLink.isNotBlank() && !TelegramLinkValidator.isValid(channelLink)) {
                return Result.failure(Exception("Invalid Telegram link. Must be a valid t.me link (e.g. https://t.me/moinbattleofficial)"))
            }
            db.collection("appSettings").document("global").update(
                mapOf(
                    "telegramChannelName" to channelName.trim(),
                    "telegramChannelLink" to normalizedLink,
                    "telegramAnnouncement" to announcement.trim(),
                    "telegramPromotionEnabled" to enabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun pickBestPromoCandidate(docs: List<DocumentSnapshot>): DocumentSnapshot? {
        if (docs.isEmpty()) return null
        if (docs.size == 1) return docs.first()
        return docs.maxByOrNull { doc ->
            val data = doc.data ?: emptyMap()
            var score = 0
            if (isStrictRulePromoEnabled(data)) score += 100
            if (extractStrictRulePromoReward(data) > 0.0) score += 50
            val limit = extractStrictRulePromoUsageLimit(data)
            val used = extractStrictRulePromoUsedCount(data)
            if (limit <= 0.0 || used < limit) score += 25
            val parsed = try { parsePromoCodeDocument(doc) } catch (_: Exception) { null }
            if (parsed != null && !parsed.isExpiredAt(MatchTimeHelper.currentServerTimeMillis())) score += 10
            score
        } ?: docs.first()
    }

    private data class PromoDocLookupResult(
        val snapshot: DocumentSnapshot?,
        val permissionDenied: Boolean
    )

    private suspend fun findFreshPromoCodeInCollection(
        collectionName: String,
        cleanCode: String
    ): PromoDocLookupResult {
        val collection = db.collection(collectionName)
        val candidates = LinkedHashMap<String, DocumentSnapshot>()
        var sawPermissionDenied = false

        fun trackLookupError(label: String, e: Exception) {
            val fsErr = generateSequence(e as Throwable?) { it.cause }
                .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                .firstOrNull()
            if (fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED
            ) {
                sawPermissionDenied = true
            }
            Log.w("MOIN_PROMO", "$label failed in $collectionName: ${e.message}")
        }

        // 1. Direct document ID lookup on server (works even if list queries are restricted)
        if (!cleanCode.contains('/')) {
            try {
                val docRef = collection.document(cleanCode)
                val directDoc = try {
                    docRef.get(Source.SERVER).await()
                } catch (serverErr: Exception) {
                    val fsErr = serverErr as? com.google.firebase.firestore.FirebaseFirestoreException
                    if (fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                        fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED
                    ) {
                        throw serverErr
                    }
                    docRef.get().await()
                }
                if (directDoc.exists()) {
                    candidates[directDoc.id] = directDoc
                }
            } catch (e: Exception) {
                trackLookupError("Direct doc lookup/$cleanCode", e)
            }
        }

        // 2. Fast exact-match query on server for `code`
        try {
            val query = collection.whereEqualTo("code", cleanCode)
            val exactCodeQuery = try {
                query.get(Source.SERVER).await()
            } catch (serverErr: Exception) {
                val fsErr = serverErr as? com.google.firebase.firestore.FirebaseFirestoreException
                if (fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED
                ) {
                    throw serverErr
                }
                query.get().await()
            }
            exactCodeQuery.documents.forEach { candidates[it.id] = it }
        } catch (e: Exception) {
            trackLookupError("code query", e)
        }

        // 3. Fast exact-match query on server for `normalizedCode`
        try {
            val query = collection.whereEqualTo("normalizedCode", cleanCode)
            val exactNormalizedQuery = try {
                query.get(Source.SERVER).await()
            } catch (serverErr: Exception) {
                val fsErr = serverErr as? com.google.firebase.firestore.FirebaseFirestoreException
                if (fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED
                ) {
                    throw serverErr
                }
                query.get().await()
            }
            exactNormalizedQuery.documents.forEach { candidates[it.id] = it }
        } catch (e: Exception) {
            trackLookupError("normalizedCode query", e)
        }

        if (candidates.isNotEmpty()) {
            return PromoDocLookupResult(pickBestPromoCandidate(candidates.values.toList()), sawPermissionDenied)
        }

        // 4. Case-insensitive & trimmed match across fresh server documents
        //    Handles auto-generated document IDs & codes saved by Admin in lowercase/mixed-case or with whitespace
        return try {
            val allDocs = try {
                collection.get(Source.SERVER).await().documents
            } catch (serverErr: Exception) {
                val fsErr = serverErr as? com.google.firebase.firestore.FirebaseFirestoreException
                if (fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    fsErr?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED
                ) {
                    throw serverErr
                }
                collection.get().await().documents
            }
            val matched = allDocs.filter { doc ->
                doc.getString("normalizedCode")?.trim()?.uppercase(Locale.US) == cleanCode ||
                    doc.getString("code")?.trim()?.uppercase(Locale.US) == cleanCode ||
                    doc.getString("promoCode")?.trim()?.uppercase(Locale.US) == cleanCode ||
                    doc.id.trim().uppercase(Locale.US) == cleanCode
            }
            PromoDocLookupResult(pickBestPromoCandidate(matched), sawPermissionDenied)
        } catch (e: Exception) {
            trackLookupError("Full collection scan", e)
            PromoDocLookupResult(null, sawPermissionDenied)
        }
    }

    private suspend fun findFreshPromoCodeDoc(cleanCode: String): PromoDocLookupResult {
        // Primary collection used by Moin Battle Admin Panel: "promoCodes"
        // Fallback collection for legacy records: "promo_codes"
        val primaryRes = findFreshPromoCodeInCollection("promoCodes", cleanCode)
        val primary = primaryRes.snapshot
        val primaryData = primary?.data
        if (primary != null && primaryData != null &&
            isStrictRulePromoEnabled(primaryData) &&
            extractStrictRulePromoReward(primaryData) > 0.0
        ) {
            return primaryRes
        }
        val legacyRes = findFreshPromoCodeInCollection("promo_codes", cleanCode)
        val legacy = legacyRes.snapshot
        val anyPermissionDenied = primaryRes.permissionDenied || legacyRes.permissionDenied
        if (legacy != null) {
            val legacyData = legacy.data ?: emptyMap()
            if (primary == null ||
                (isStrictRulePromoEnabled(legacyData) && extractStrictRulePromoReward(legacyData) > 0.0)
            ) {
                return PromoDocLookupResult(legacy, anyPermissionDenied)
            }
        }
        return PromoDocLookupResult(primary, anyPermissionDenied)
    }

    private fun mapPromoBackendExceptionMessage(t: Throwable): String {
        val fsErr = generateSequence(t as Throwable?) { it.cause }
            .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
            .firstOrNull()
        if (fsErr != null) {
            return when (fsErr.code) {
                com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAVAILABLE,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                    "Network Error: Unable to reach server. Please check your internet connection."
                com.google.firebase.firestore.FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.INTERNAL,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.ABORTED ->
                    "Server Temporarily Unavailable. Please try again in a moment."
                com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                    "Please sign in again to redeem this promo code."
                com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    "Server Temporarily Unavailable: Permission verification failed. Please try again."
                else ->
                    "Server Temporarily Unavailable. Please try again."
            }
        }
        val msgLower = (t.message ?: "").lowercase(Locale.US)
        return when {
            t is java.io.IOException ||
                msgLower.contains("network") ||
                msgLower.contains("offline") ||
                msgLower.contains("unable to resolve host") ||
                msgLower.contains("timeout") ->
                "Network Error: Please check your internet connection and try again."
            else ->
                "Server Temporarily Unavailable. Please try again."
        }
    }

    private suspend fun tryRedeemPromoCodeViaBackend(
        cleanCode: String,
        fallbackRewardType: String = "BONUS"
    ): PromoCodeRedemptionResult? {
        val payload = JSONObject().apply {
            put("code", cleanCode)
        }
        val (status, json) = postToCloudFunction(
            functionName = "redeemPromoCode",
            body = payload,
            includeAuth = true,
            timeoutMs = 3500,
            forceRefreshToken = false
        )
        if (status == 200 && json?.optBoolean("success", false) == true) {
            val credited = json.optDouble("creditedAmount", 0.0)
            val resolvedCode = json.optString("code", cleanCode).trim().ifBlank { cleanCode }
            val resolvedType = json.optString("balanceType", fallbackRewardType)
                .trim()
                .uppercase(Locale.US)
                .let { if (it == "MAIN") "MAIN" else "BONUS" }
            if (credited > 0.0) {
                return PromoCodeRedemptionResult(resolvedCode, credited, resolvedType)
            }
        }
        if (status in 400..499 && json != null && json.has("success") && !json.optBoolean("success", true)) {
            val code = json.optString("code", "").trim()
            val msg = json.optString("message", "").trim()
            if (status == 403 && (
                    code.equals("INTEGRITY_CHECK_FAILED", ignoreCase = true) ||
                    code.equals("APP_CHECK_FAILED", ignoreCase = true) ||
                    code.equals("PLAY_INTEGRITY_FAILED", ignoreCase = true) ||
                    (msg.contains("integrity", ignoreCase = true) && !msg.contains("blocked", ignoreCase = true))
                )
            ) {
                android.util.Log.w("MOIN_PROMO", "Backend promo integrity check unavailable ($code); falling back to Firestore transaction")
                return null
            }
            if (msg.isNotBlank()) {
                throw PromoValidationException(msg)
            }
        }
        return null
    }

    suspend fun redeemPromoCode(userId: String, rawCode: String): Result<PromoCodeRedemptionResult> {
        val cleanCode = rawCode.trim().uppercase(Locale.US)
        if (cleanCode.isBlank()) {
            return Result.failure(PromoValidationException("Invalid Promo Code"))
        }
        val signedInUser = auth.currentUser
        val effectiveUserId = signedInUser?.uid?.trim()?.takeIf { it.isNotBlank() }
            ?: userId.trim()
        if (effectiveUserId.isBlank() || signedInUser == null) {
            return Result.failure(PromoValidationException("Please sign in again to redeem this promo code."))
        }

        return try {
            // SECURITY FIRST: Redeem promo code via authoritative asia-south1 Cloud Function
            val backendFirstPromo = tryRedeemPromoCodeViaBackend(cleanCode, "BONUS")
            if (backendFirstPromo != null) {
                return Result.success(backendFirstPromo)
            }

            val lookupRes = findFreshPromoCodeDoc(cleanCode)
            val matchedDoc = lookupRes.snapshot
            if (matchedDoc == null) {
                return Result.failure(PromoValidationException("Invalid Promo Code"))
            }

            val resolvedHintRewardType = try {
                resolvePromoRewardType(matchedDoc)
            } catch (_: Exception) {
                "BONUS"
            }
            val userRef = db.collection("users").document(effectiveUserId)
            val walletRef = db.collection("wallets").document(effectiveUserId)
            val promoRef = matchedDoc.reference

            data class TxExecutionOutcome(
                val result: PromoCodeRedemptionResult,
                val txDocId: String,
                val txData: Map<String, Any>
            )

            suspend fun executePromoRedemptionTransaction(
                includeUserBalanceSync: Boolean,
                includeTransactionDoc: Boolean,
                minimalLegacySchema: Boolean = false
            ): TxExecutionOutcome {
                return db.runTransaction { tx ->
                    // =========================================================
                    // PHASE 1: READ ALL REQUIRED DOCUMENTS FIRST (Strict Rule!)
                    // =========================================================
                    val promoSnap = tx.get(promoRef)
                    val userSnap = tx.get(userRef)
                    val walletSnap = tx.get(walletRef)

                    // =========================================================
                    // PHASE 2: VALIDATE EVERYTHING FROM LIVE FIRESTORE DATA
                    // =========================================================
                    val userData = userSnap.data ?: emptyMap()
                    val walletData = walletSnap.data ?: emptyMap()
                    if (isBlockedUserDocument(userSnap) || isStrictRuleBlockedUserData(userData)) {
                        throw PromoValidationException("ACCOUNT_BLOCKED: Your account has been blocked by Admin.")
                    }
                    if (isTestUserDocument(userSnap) || isStrictRuleTestUserData(userData)) {
                        throw PromoValidationException("Test accounts cannot redeem promo codes.")
                    }
                    if (!promoSnap.exists()) {
                        throw PromoValidationException("Invalid Promo Code")
                    }

                    val promoData = promoSnap.data ?: emptyMap()
                    val livePromo = parsePromoCodeDocument(promoSnap)
                    val nowMillis = MatchTimeHelper.currentServerTimeMillis()

                    // 0. Canonical code comparison
                    val canonicalPromoCode = livePromo.canonicalCode
                    if (canonicalPromoCode.isBlank() ||
                        (canonicalPromoCode != cleanCode && promoSnap.id.trim().uppercase(Locale.US) != cleanCode)
                    ) {
                        throw PromoValidationException("Invalid Promo Code")
                    }

                    // 1. Explicit expired status
                    if (livePromo.status.equals("expired", ignoreCase = true)) {
                        throw PromoValidationException("Promo Code Expired")
                    }

                    // 2. Enabled / active status (aligned strictly with Firestore rules)
                    if (!livePromo.enabled || !isStrictRulePromoEnabled(promoData)) {
                        throw PromoValidationException("Promo Code Not Active")
                    }

                    // 3. Start date / timestamp check (if configured by Admin)
                    if (livePromo.isNotStartedYetAt(nowMillis)) {
                        throw PromoValidationException("Promo Code Not Active")
                    }

                    // 4. Expiry date / timestamp check
                    if (livePromo.isExpiredAt(nowMillis)) {
                        throw PromoValidationException("Promo Code Expired")
                    }

                    // 5. Optional user/account eligibility restriction
                    if (livePromo.allowedUsers.isNotEmpty() && !livePromo.allowedUsers.contains(effectiveUserId)) {
                        throw PromoValidationException("Promo Code Not Active: Not eligible for your account")
                    }

                    // 6. Per-user usage limit check (aligned strictly with promoPerUserLimit & promoHasUser)
                    val usedByUsersList = (promoData["usedByUsers"] as? List<*>)
                        ?.mapNotNull { it?.toString() } ?: emptyList()
                    val usedByList = (promoData["usedBy"] as? List<*>)
                        ?.mapNotNull { it?.toString() } ?: emptyList()
                    val redeemedByList = (promoData["redeemedBy"] as? List<*>)
                        ?.mapNotNull { it?.toString() } ?: emptyList()
                    val redeemedUsersList = (promoData["redeemedUsers"] as? List<*>)
                        ?.mapNotNull { it?.toString() } ?: emptyList()
                    val userRedemptionCount = maxOf(
                        usedByUsersList.count { it == effectiveUserId },
                        usedByList.count { it == effectiveUserId },
                        redeemedByList.count { it == effectiveUserId },
                        redeemedUsersList.count { it == effectiveUserId }
                    )
                    val rulePerUserLimit = extractStrictRulePromoPerUserLimit(promoData)
                    val effectivePerUserLimit = minOf(livePromo.perUserLimit.coerceAtLeast(1), rulePerUserLimit)
                    if (userRedemptionCount >= effectivePerUserLimit) {
                        throw PromoValidationException("Already Redeemed")
                    }

                    // 7. Global usage limit check (aligned strictly with promoUsageLimit & promoUsedCount)
                    val ruleUsedCount = extractStrictRulePromoUsedCount(promoData)
                    val ruleUsageLimit = extractStrictRulePromoUsageLimit(promoData)
                    val effectiveUsedCount = maxOf(livePromo.redemptionCount.toDouble(), ruleUsedCount)
                    if (livePromo.userLimit > 0 && effectiveUsedCount >= livePromo.userLimit.toDouble()) {
                        throw PromoValidationException("Usage Limit Reached")
                    }
                    if (ruleUsageLimit > 0.0 && ruleUsedCount >= ruleUsageLimit) {
                        throw PromoValidationException("Usage Limit Reached")
                    }

                    // 8. Minimum deposit / minimum requirement check (if configured by Admin)
                    val walletTotalDeposited = if (walletSnap.exists()) {
                        extractNumberField(walletSnap, "totalDeposited", "depositedAmount")
                    } else 0.0
                    val userTotalDeposited = if (userSnap.exists()) {
                        extractNumberField(userSnap, "totalDeposited", "depositedAmount")
                    } else 0.0
                    val totalDeposited = maxOf(walletTotalDeposited, userTotalDeposited)

                    if (livePromo.minDeposit > 0.0 && totalDeposited + 0.0001 < livePromo.minDeposit) {
                        val reqText = PromoCodeFormatUtils.formatAmount(livePromo.minDeposit)
                        throw PromoValidationException("Minimum Deposit Required: ₹$reqText")
                    }

                    if (livePromo.minAmount > 0.0) {
                        val walletTotalBal = if (walletSnap.exists()) {
                            extractNumberField(walletSnap, "mainBalance") +
                                extractNumberField(walletSnap, "bonusBalance") +
                                extractNumberField(walletSnap, "winningBalance")
                        } else 0.0
                        val userTotalBal = if (userSnap.exists()) {
                            extractNumberField(userSnap, "walletBalance", "balance")
                        } else 0.0
                        val effectiveAmount = maxOf(totalDeposited, walletTotalBal, userTotalBal)
                        if (effectiveAmount + 0.0001 < livePromo.minAmount) {
                            val reqText = PromoCodeFormatUtils.formatAmount(livePromo.minAmount)
                            throw PromoValidationException("Minimum Deposit Required: ₹$reqText")
                        }
                    }

                    // 9. Live reward amount validation (strictly matches Firestore promoReward() priority & numeric type)
                    val ruleRewardAmount = extractStrictRulePromoReward(promoData)
                    val liveRewardAmount = MoneyUtils.paiseToRupeesDouble(
                        MoneyUtils.doubleToPaise(ruleRewardAmount)
                    )
                    if (liveRewardAmount <= 0.0) {
                        if (livePromo.rewardAmount > 0.0) {
                            throw PromoValidationException("Promo code reward is not configured as a valid number. Please contact Admin.")
                        }
                        throw PromoValidationException("Invalid Promo Code")
                    }
                    val liveRewardType = livePromo.rewardType
                    val resolvedCode = canonicalPromoCode.ifBlank { cleanCode }

                    // 10. Check deterministic transaction doc for idempotency / duplicate protection
                    val txDocId = if (userRedemptionCount == 0) {
                        "promo_${promoRef.id}_${effectiveUserId}"
                    } else {
                        "promo_${promoRef.id}_${effectiveUserId}_${userRedemptionCount + 1}"
                    }
                    val txRef = db.collection("transactions").document(txDocId)
                    if (includeTransactionDoc) {
                        val existingTxSnap = tx.get(txRef)
                        if (existingTxSnap.exists()) {
                            throw PromoValidationException("Already Redeemed")
                        }
                    }

                    // =========================================================
                    // PHASE 3: PERFORM ALL WRITES AFTER ALL READS
                    // =========================================================
                    // 1. Update ONLY existing usage & count fields using exact Firestore-rule math
                    val promoUpdates = buildRuleSafePromoUpdates(
                        promoData = promoData,
                        effectiveUserId = effectiveUserId,
                        minimalLegacySchema = minimalLegacySchema
                    )
                    tx.update(promoRef, promoUpdates)

                    // 2. Credit user's partitioned wallet atomically with exact Admin reward
                    if (walletSnap.exists()) {
                        val walletUpdates = buildRuleSafeWalletPromoUpdates(
                            walletData = walletData,
                            effectiveUserId = effectiveUserId,
                            promoId = promoRef.id,
                            rewardAmount = liveRewardAmount,
                            rewardType = liveRewardType,
                            includeUserIdField = !minimalLegacySchema || walletData["userId"] != effectiveUserId
                        )
                        tx.update(walletRef, walletUpdates)
                    } else {
                        val initBonus = if (liveRewardType == "BONUS") liveRewardAmount else 0.0
                        val initMain = if (liveRewardType == "MAIN") liveRewardAmount else 0.0
                        tx.set(walletRef, mapOf(
                            "id" to effectiveUserId,
                            "userId" to effectiveUserId,
                            "mainBalance" to initMain,
                            "bonusBalance" to initBonus,
                            "winningBalance" to 0.0,
                            "totalDeposited" to 0.0,
                            "totalWithdrawn" to 0.0,
                            "totalWon" to 0.0,
                            "lastRedeemedPromoId" to promoRef.id,
                            "updatedAt" to FieldValue.serverTimestamp()
                        ))
                    }

                    // 3. Sync user profile document balance atomically (rule-safe delta guard)
                    if (includeUserBalanceSync && userSnap.exists()) {
                        val userUpdates = buildRuleSafeUserPromoUpdates(
                            userData = userData,
                            effectiveUserId = effectiveUserId,
                            promoId = promoRef.id,
                            rewardAmount = liveRewardAmount,
                            rewardType = liveRewardType
                        )
                        tx.update(userRef, userUpdates)
                    }

                    // 4. Record deterministic promo code reward transaction
                    val formattedAmount = PromoCodeFormatUtils.formatAmount(liveRewardAmount)
                    val txData = hashMapOf<String, Any>(
                        "id" to txRef.id,
                        "transactionId" to txRef.id,
                        "userId" to effectiveUserId,
                        "type" to "PROMO_CODE",
                        "transactionType" to "PROMO_CODE",
                        "direction" to "CREDIT",
                        "title" to "Promo Code: $resolvedCode",
                        "description" to "🎁 Promo Code Applied Successfully! ₹$formattedAmount claimed",
                        "amount" to liveRewardAmount,
                        "amountPaise" to MoneyUtils.doubleToPaise(liveRewardAmount),
                        "balanceType" to liveRewardType,
                        "walletType" to liveRewardType,
                        "status" to "SUCCESS",
                        "promoId" to promoRef.id,
                        "orderId" to "PROMO-$resolvedCode",
                        "referenceId" to "PROMO-$resolvedCode",
                        "idempotencyKey" to txRef.id,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "processedAt" to FieldValue.serverTimestamp()
                    )
                    if (includeTransactionDoc) {
                        tx.set(txRef, txData)
                    }

                    TxExecutionOutcome(
                        result = PromoCodeRedemptionResult(resolvedCode, liveRewardAmount, liveRewardType),
                        txDocId = txDocId,
                        txData = txData
                    )
                }.await()
            }

            fun extractFirestoreCode(err: Throwable): com.google.firebase.firestore.FirebaseFirestoreException.Code? {
                return generateSequence(err as Throwable?) { it.cause }
                    .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                    .firstOrNull()
                    ?.code
            }

            suspend fun runWithTransientRetry(
                includeUserBalanceSync: Boolean,
                includeTransactionDoc: Boolean,
                minimalLegacySchema: Boolean = false
            ): TxExecutionOutcome {
                var lastErr: Exception? = null
                for (attempt in 0 until 3) {
                    try {
                        return executePromoRedemptionTransaction(
                            includeUserBalanceSync = includeUserBalanceSync,
                            includeTransactionDoc = includeTransactionDoc,
                            minimalLegacySchema = minimalLegacySchema
                        )
                    } catch (e: Exception) {
                        val validation = findPromoValidationException(e)
                        if (validation != null) throw validation
                        val code = extractFirestoreCode(e)
                        val isTransient = code == com.google.firebase.firestore.FirebaseFirestoreException.Code.ABORTED ||
                            code == com.google.firebase.firestore.FirebaseFirestoreException.Code.INTERNAL ||
                            code == com.google.firebase.firestore.FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED
                        if (isTransient && attempt < 2) {
                            lastErr = e
                            Log.w("MOIN_PROMO", "Transient $code on promo '$cleanCode' (attempt ${attempt + 1}); retrying")
                            kotlinx.coroutines.delay(300L * (attempt + 1))
                            continue
                        }
                        throw e
                    }
                }
                throw lastErr ?: IllegalStateException("Promo redemption retry exhausted")
            }

            val outcome = try {
                runWithTransientRetry(
                    includeUserBalanceSync = false,
                    includeTransactionDoc = true
                )
            } catch (firstErr: Exception) {
                val firstValidation = findPromoValidationException(firstErr)
                if (firstValidation != null) throw firstValidation

                val firstCode = extractFirestoreCode(firstErr)
                if (firstCode == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    firstCode == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED
                ) {
                    Log.w(
                        "MOIN_PROMO",
                        "Attempt 1 ($firstCode) failed for '$cleanCode' at ${promoRef.path}; refreshing token & retrying"
                    )
                    try {
                        signedInUser.getIdToken(true).await()
                    } catch (_: Exception) {
                    }
                    try {
                        runWithTransientRetry(
                            includeUserBalanceSync = false,
                            includeTransactionDoc = true
                        )
                    } catch (secondErr: Exception) {
                        val secondValidation = findPromoValidationException(secondErr)
                        if (secondValidation != null) throw secondValidation
                        val secondCode = extractFirestoreCode(secondErr)
                        if (secondCode == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                            secondCode == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED
                        ) {
                            Log.w(
                                "MOIN_PROMO",
                                "Attempt 2 ($secondCode) failed for '$cleanCode' at ${promoRef.path}; trying backend Cloud Function & minimal atomic fallback"
                            )
                            val backendResult = tryRedeemPromoCodeViaBackend(cleanCode, resolvedHintRewardType)
                            if (backendResult != null) {
                                return Result.success(backendResult)
                            }
                            try {
                                val minimalOutcome = runWithTransientRetry(
                                    includeUserBalanceSync = false,
                                    includeTransactionDoc = false,
                                    minimalLegacySchema = false
                                )
                                try {
                                    db.collection("transactions").document(minimalOutcome.txDocId)
                                        .set(minimalOutcome.txData)
                                        .await()
                                } catch (txLogErr: Exception) {
                                    Log.w("MOIN_PROMO", "Best-effort promo transaction log failed: ${txLogErr.message}")
                                }
                                minimalOutcome
                            } catch (thirdErr: Exception) {
                                val thirdValidation = findPromoValidationException(thirdErr)
                                if (thirdValidation != null) throw thirdValidation
                                val thirdCode = extractFirestoreCode(thirdErr)
                                if (thirdCode == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                                    Log.w(
                                        "MOIN_PROMO",
                                        "Attempt 3 ($thirdCode) failed for '$cleanCode' at ${promoRef.path}; retrying minimal legacy promo+wallet schema"
                                    )
                                    val legacyOutcome = runWithTransientRetry(
                                        includeUserBalanceSync = false,
                                        includeTransactionDoc = false,
                                        minimalLegacySchema = true
                                    )
                                    try {
                                        db.collection("transactions").document(legacyOutcome.txDocId)
                                            .set(legacyOutcome.txData)
                                            .await()
                                    } catch (txLogErr: Exception) {
                                        Log.w("MOIN_PROMO", "Best-effort promo transaction log failed: ${txLogErr.message}")
                                    }
                                    legacyOutcome
                                } else {
                                    throw thirdErr
                                }
                            }
                        } else {
                            throw secondErr
                        }
                    }
                } else {
                    throw firstErr
                }
            }

            Result.success(outcome.result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val validationErr = findPromoValidationException(e)
            if (validationErr != null) {
                Log.w("MOIN_PROMO", "Promo validation failed for '$cleanCode': ${validationErr.message}")
                Result.failure(validationErr)
            } else {
                val mappedMessage = mapPromoBackendExceptionMessage(e)
                Log.e("MOIN_PROMO", "Backend/network error verifying promo code '$cleanCode': ${e.message}", e)
                Result.failure(Exception(mappedMessage, e))
            }
        }
    }

    suspend fun seedInitialDataIfEmpty() {
        // Hardcoded demo tournaments are removed to only display real Admin-created matches.
        try {
            val settingsRef = db.collection("appSettings").document("global")
            val snap = settingsRef.get().await()
            if (!snap.exists()) {
                settingsRef.set(
                    mapOf(
                        "appName" to "MOIN BATTLE",
                        "announcement" to "🔥 Welcome to MOIN BATTLE! Join daily Free Fire tournaments and win real cash rewards!",
                        "primaryColorHex" to "#10B981",
                        "secondaryColorHex" to "#06B6D4",
                        "referralBonus" to 5,
                        "minWithdrawal" to 100,
                        "supportEmail" to "moinbattlehelp@gmail.com",
                        "supportWhatsapp" to "+919876543210",
                        "antiCheatPolicy" to "Strict zero-tolerance policy against hacking, scripting, emulators, or teaming up. Violators will face permanent device and account ban with balance forfeiture.",
                        "termsPolicy" to "Players must be 18+ to enter paid cash tournaments. Entry fees are non-refundable once the match begins.",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        } catch (e: Exception) {
            Log.w("TournamentRepo", "Error initializing settings: ${e.message}")
        }
    }

    private val knownReferralPrefs by lazy {
        try {
            context.getSharedPreferences("moin_known_referral_codes", Context.MODE_PRIVATE)
        } catch (_: Throwable) {
            null
        }
    }

    private fun cacheKnownReferralCode(cleanCode: String, ownerName: String, referrerId: String) {
        try {
            if (cleanCode.length < 4) return
            val safeName = ownerName.trim().replace("|", " ").take(60).ifBlank { "Player" }
            val safeUid = referrerId.trim().replace("|", "")
            knownReferralPrefs?.edit()?.putString(cleanCode, "$safeName|$safeUid")?.apply()
        } catch (_: Throwable) {}
    }

    private fun getCachedKnownReferralCode(cleanCode: String): Pair<String, String>? {
        return try {
            val raw = knownReferralPrefs?.getString(cleanCode, null)?.takeIf { it.isNotBlank() } ?: return null
            val parts = raw.split("|", limit = 2)
            val ownerName = parts.getOrNull(0)?.trim()?.ifBlank { "Player" } ?: "Player"
            val referrerId = parts.getOrNull(1)?.trim().orEmpty()
            ownerName to referrerId
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun syncReferralCodeIndex(userId: String, referralCode: String, ownerName: String) {
        val cleanCode = AuthValidation.sanitizeReferralCode(referralCode)
        val cleanName = ownerName.trim().take(60).ifBlank { "Player" }
        if (userId.isBlank() || cleanCode.length < 4) return
        cacheKnownReferralCode(cleanCode, cleanName, userId)
        try {
            db.collection("referral_codes").document(cleanCode)
                .set(
                    mapOf(
                        "referralCode" to cleanCode,
                        "ownerName" to cleanName,
                        "referrerId" to userId,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
        } catch (t: Throwable) {
            Log.w("TournamentRepo", "syncReferralCodeIndex notice: ${t.message}")
        }
        // Secondary privacy-safe index in email_registry/{sha256("ref:$cleanCode")} so valid referral codes
        // resolve even before updated referral_codes rules are published in Firebase Console.
        try {
            val refHash = AuthValidation.hashReferralFallbackForEmailRegistry(cleanCode)
            val fallbackRef = db.collection("email_registry").document(refHash)
            val snap = fallbackRef.get().await()
            if (!snap.exists()) {
                fallbackRef.set(
                    mapOf(
                        "registered" to true,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        } catch (t: Throwable) {
            Log.w("TournamentRepo", "syncReferralCodeIndex email_registry fallback notice: ${t.message}")
        }
    }

    private fun extractReferrerDisplayName(doc: DocumentSnapshot): String {
        return doc.getString("ffName")?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.getString("freeFireName")?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.getString("fullName")?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.getString("name")?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.getString("displayName")?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.getString("email")?.substringBefore("@")?.trim()?.takeIf { it.isNotBlank() }
            ?: "Player"
    }

    private fun resolveFirebaseProjectId(): String {
        val dbProject = try {
            db.app.options.projectId?.trim().takeUnless { it.isNullOrBlank() }
        } catch (_: Throwable) {
            null
        }
        val defaultProject = try {
            FirebaseApp.getInstance().options.projectId?.trim().takeUnless { it.isNullOrBlank() }
        } catch (_: Throwable) {
            null
        }
        return dbProject ?: defaultProject ?: "moinbattle"
    }

    private fun resolveCloudFunctionUrl(functionName: String): String {
        val projectId = resolveFirebaseProjectId()
        return "https://asia-south1-$projectId.cloudfunctions.net/$functionName"
    }

    private suspend fun postToCloudFunction(
        functionName: String,
        body: JSONObject,
        includeAuth: Boolean = true,
        timeoutMs: Int = 5500,
        forceRefreshToken: Boolean = false
    ): Pair<Int, JSONObject?> {
        val projectId = resolveFirebaseProjectId()
        if (projectId.startsWith("demo-", ignoreCase = true)) {
            Log.d("JOIN_MATCH", "DEMO_PROJECT_FAST_FALLBACK fn=$functionName projectId=$projectId")
            return 404 to null
        }
        return postToUrl(
            targetUrl = resolveCloudFunctionUrl(functionName),
            body = body,
            includeAuth = includeAuth,
            timeoutMs = timeoutMs,
            forceRefreshToken = forceRefreshToken
        )
    }

    private suspend fun postToUrl(
        targetUrl: String,
        body: JSONObject,
        includeAuth: Boolean = true,
        timeoutMs: Int = 5500,
        forceRefreshToken: Boolean = false
    ): Pair<Int, JSONObject?> = withContext(Dispatchers.IO) {
        try {
            val currentUid = auth.currentUser?.uid.orEmpty()
            val idToken = if (includeAuth) {
                try {
                    auth.currentUser?.getIdToken(forceRefreshToken)?.await()?.token
                } catch (_: Throwable) {
                    null
                }
            } else {
                null
            }
            val actionName = targetUrl.substringAfterLast("/").substringBefore("?").ifBlank { "api" }
            val integrityHeaders = try {
                com.example.security.AppIntegrityGuard.collectHeadersForAction(
                    context = context,
                    uid = currentUid,
                    action = actionName
                ).toHeaderMap()
            } catch (_: Throwable) {
                emptyMap()
            }

            val url = URL(targetUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                if (!idToken.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $idToken")
                }
                integrityHeaders.forEach { (k, v) ->
                    setRequestProperty(k, v)
                }
            }
            conn.outputStream.use { os ->
                os.write(body.toString().toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val parsed = try {
                if (text.isNotBlank()) JSONObject(text) else null
            } catch (_: Throwable) {
                null
            }
            conn.disconnect()
            if (code !in 200..299) {
                val safeCode = parsed?.optString("code", "").orEmpty().take(48)
                Log.w(
                    "JOIN_MATCH",
                    "HTTP_NON_2XX action=$actionName status=$code backendCode=$safeCode hasAuth=${!idToken.isNullOrBlank()} hasJson=${parsed != null}"
                )
            }
            code to parsed
        } catch (t: Throwable) {
            Log.w("JOIN_MATCH", "HTTP_UNAVAILABLE type=${t.javaClass.simpleName}")
            0 to null
        }
    }

    private suspend fun tryCompleteRegistrationProfileViaBackend(
        ffName: String,
        ffUid: String,
        mobileNumber: String,
        referralCode: String
    ): Boolean {
        val payload = JSONObject().apply {
            put("ffName", ffName)
            put("ffUid", ffUid)
            put("mobileNumber", mobileNumber)
            if (referralCode.isNotBlank()) put("referralCode", referralCode)
        }
        val (status, json) = postToCloudFunction("completeUserRegistrationProfile", payload, includeAuth = true)
        if (status == 409 && json?.optString("code") == "DUPLICATE_FF_UID") {
            val msg = json.optString("message").takeIf { it.isNotBlank() }
                ?: "This Free Fire UID ($ffUid) is already registered with another account."
            throw IllegalStateException(msg)
        }
        return status == 200 && json?.optBoolean("success", false) == true
    }

    internal suspend fun callJoinTournamentBackend(
        tournament: Tournament,
        userProfile: UserProfile,
        selectedSlot: Int,
        teamMembers: String,
        idempotencyKey: String
    ): MatchJoinSuccessDetails {
        val ingameName = userProfile.ffName.ifBlank { userProfile.fullName.ifBlank { "Player $selectedSlot" } }
        // SECURITY: Never send walletBalance, entryFee, or paymentStatus from client.
        val payload = JSONObject().apply {
            put("tournamentId", tournament.id)
            put("slotNumber", selectedSlot)
            put("ingameName", ingameName)
            put("teamMembers", teamMembers)
            put("idempotencyKey", idempotencyKey)
        }

        val testExecutor = joinTournamentHttpExecutorForTesting
        var resultPair: Pair<Int, JSONObject?> = if (testExecutor != null) {
            testExecutor(payload, idempotencyKey)
        } else {
            postToCloudFunction(
                functionName = "joinTournament",
                body = payload,
                includeAuth = true,
                timeoutMs = 15000,
                forceRefreshToken = false
            )
        }

        // Single automatic retry with fresh token if auth token expired (reuses identical idempotencyKey)
        if (testExecutor == null && resultPair.first == 401) {
            resultPair = postToCloudFunction(
                functionName = "joinTournament",
                body = payload,
                includeAuth = true,
                timeoutMs = 15000,
                forceRefreshToken = true
            )
        }

        val (status, json) = resultPair
        if (status == 200 && json?.optBoolean("success", false) == true) {
            val serverSlot = json.optInt("slotNumber", selectedSlot).coerceAtLeast(1)
            val serverEntryFee = json.optDouble("entryFee", tournament.entryFee.toDouble()).toInt().coerceAtLeast(0)
            val serverRemaining = json.optDouble("remainingBalance", 0.0).coerceAtLeast(0.0)
            val serverTitle = json.optString("matchTitle", "").ifBlank { tournament.displayTitle }
            val serverIgn = json.optString("ingameName", "").ifBlank { ingameName }
            return MatchJoinSuccessDetails(
                tournamentId = tournament.id,
                matchTitle = serverTitle,
                matchType = tournament.canonicalMatchType,
                map = tournament.map,
                matchDate = tournament.matchDate,
                matchTime = tournament.matchTime,
                slotNumber = serverSlot,
                ingameName = serverIgn,
                entryFee = serverEntryFee,
                remainingBalance = serverRemaining
            )
        }

        if (status == 0) {
            Log.w("JOIN_MATCH", "BACKEND_NETWORK_FAILURE tournamentId=${tournament.id} slot=$selectedSlot")
            throw JoinMatchException(
                JoinMatchErrorCode.NETWORK_ERROR,
                "Network connection problem. Please check your internet and try again."
            )
        }

        if (status == 404 && json == null) {
            Log.w("JOIN_MATCH", "BACKEND_NOT_DEPLOYED status=404 region=asia-south1 fn=joinTournament tournamentId=${tournament.id} fallback=firestore_tx")
            throw JoinMatchException(
                JoinMatchErrorCode.SERVER_ERROR,
                "Match joining service is temporarily unavailable. Please try again shortly."
            )
        }

        val codeStr = json?.optString("code", "").orEmpty().trim().uppercase(Locale.US)
        val rawMsg = json?.optString("message", "").orEmpty().trim()
        Log.w(
            "JOIN_MATCH",
            "BACKEND_ERROR status=$status code=$codeStr tournamentId=${tournament.id} slot=$selectedSlot"
        )
        val mappedCode = when (codeStr) {
            "INSUFFICIENT_BALANCE" -> JoinMatchErrorCode.INSUFFICIENT_BALANCE
            "SLOT_TAKEN", "INVALID_SLOT" -> JoinMatchErrorCode.SLOT_TAKEN
            "ALREADY_JOINED" -> JoinMatchErrorCode.ALREADY_JOINED
            "MATCH_FULL" -> JoinMatchErrorCode.MATCH_FULL
            "DEADLINE_PASSED" -> JoinMatchErrorCode.DEADLINE_PASSED
            "REGISTRATION_CLOSED" -> JoinMatchErrorCode.REGISTRATION_CLOSED
            "MATCH_NOT_OPEN" -> JoinMatchErrorCode.MATCH_NOT_OPEN
            "INVALID_TOURNAMENT" -> JoinMatchErrorCode.INVALID_TOURNAMENT
            "RATE_LIMITED" -> JoinMatchErrorCode.RATE_LIMITED
            "ACCOUNT_BLOCKED", "ACCOUNT_DELETED" -> JoinMatchErrorCode.PERMISSION_DENIED
            "INTEGRITY_CHECK_FAILED" -> JoinMatchErrorCode.PERMISSION_DENIED
            "UNAUTHENTICATED", "INVALID_TOKEN", "SESSION_REVOKED" -> JoinMatchErrorCode.AUTH_REQUIRED
            else -> when {
                rawMsg.contains("insufficient", ignoreCase = true) -> JoinMatchErrorCode.INSUFFICIENT_BALANCE
                rawMsg.contains("slot", ignoreCase = true) && rawMsg.contains("occupied", ignoreCase = true) -> JoinMatchErrorCode.SLOT_TAKEN
                rawMsg.contains("already joined", ignoreCase = true) -> JoinMatchErrorCode.ALREADY_JOINED
                rawMsg.contains("full", ignoreCase = true) -> JoinMatchErrorCode.MATCH_FULL
                status == 401 -> JoinMatchErrorCode.AUTH_REQUIRED
                status == 429 -> JoinMatchErrorCode.RATE_LIMITED
                status == 403 -> JoinMatchErrorCode.PERMISSION_DENIED
                else -> JoinMatchErrorCode.SERVER_ERROR
            }
        }
        val finalMsg = when {
            mappedCode == JoinMatchErrorCode.INSUFFICIENT_BALANCE ->
                INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE
            mappedCode == JoinMatchErrorCode.RATE_LIMITED ->
                rawMsg.ifBlank { "Too many requests. Please wait a moment and try again." }
            mappedCode == JoinMatchErrorCode.SERVER_ERROR && status >= 500 ->
                "Match server is temporarily busy. Please try again shortly."
            rawMsg.isNotBlank() -> rawMsg
            mappedCode == JoinMatchErrorCode.AUTH_REQUIRED -> "Please login again."
            mappedCode == JoinMatchErrorCode.PERMISSION_DENIED -> "Your account is not permitted to join this match."
            else -> "Match server is temporarily busy. Please try again shortly."
        }
        throw JoinMatchException(mappedCode, finalMsg)
    }

    private suspend fun trySubmitDepositViaBackend(
        amount: Int,
        utr: String,
        screenshotUrl: String,
        clientRequestId: String
    ): Result<Unit>? {
        val payload = JSONObject().apply {
            put("amount", amount)
            put("utr", utr)
            put("screenshotUrl", screenshotUrl)
            put("clientRequestId", clientRequestId)
        }
        val (status, json) = postToCloudFunction("submitDepositRequest", payload, includeAuth = true, timeoutMs = 12000)
        if (status == 200 && json?.optBoolean("success", false) == true) {
            return Result.success(Unit)
        }
        if (status in 400..499 && status != 404 && json != null) {
            val msg = json.optString("message", "").ifBlank { "Unable to submit deposit. Please try again." }
            return Result.failure(IllegalStateException(msg))
        }
        return null
    }

    private suspend fun trySubmitWithdrawalViaBackend(
        amount: Int,
        upiId: String,
        accountHolderName: String,
        bankAccount: String,
        ifscCode: String,
        clientRequestId: String
    ): Result<Unit>? {
        val payload = JSONObject().apply {
            put("amount", amount)
            put("upiId", upiId)
            put("accountHolderName", accountHolderName)
            put("bankAccount", bankAccount)
            put("ifscCode", ifscCode)
            put("clientRequestId", clientRequestId)
        }
        val (status, json) = postToCloudFunction("submitWithdrawalRequest", payload, includeAuth = true, timeoutMs = 12000)
        if (status == 200 && json?.optBoolean("success", false) == true) {
            return Result.success(Unit)
        }
        if (status in 400..499 && status != 404 && json != null) {
            val msg = json.optString("message", "").ifBlank { "Unable to submit withdrawal request. Please try again." }
            return Result.failure(IllegalStateException(msg))
        }
        return null
    }

    private suspend fun tryValidateReferralCodeViaBackend(rawCode: String): ReferralLookupResult? {
        val payload = JSONObject().apply { put("referralCode", rawCode) }
        val (status, json) = postToCloudFunction(
            functionName = "validateReferralCode",
            body = payload,
            includeAuth = auth.currentUser != null,
            timeoutMs = 8500
        )
        if (status == 200 && json?.optBoolean("valid", false) == true) {
            val owner = json.optString("ownerName", "Player").trim().ifBlank { "Player" }
            val refId = json.optString("referrerId", "").trim()
            return ReferralLookupResult.Valid(ownerName = owner, referrerId = refId)
        }
        if (status == 400 && json != null && !json.optBoolean("valid", true)) {
            val codeStr = json.optString("code", "")
            if (codeStr in setOf("INVALID_REFERRAL_CODE", "INVALID_FORMAT", "SELF_REFERRAL", "REFERRER_INELIGIBLE", "ALREADY_REFERRED")) {
                return ReferralLookupResult.Invalid
            }
        }
        return null
    }

    private suspend fun tryApplyReferralCodeViaBackend(rawCode: String): Result<String>? {
        val payload = JSONObject().apply { put("referralCode", rawCode) }
        val (status, json) = postToCloudFunction("applyReferralCode", payload, includeAuth = true)
        if (status == 200 && json?.optBoolean("success", false) == true) {
            return Result.success(json.optString("ownerName", "Player").trim().ifBlank { "Player" })
        }
        if (status in 400..499 && status != 404 && json != null) {
            val msg = json.optString("message", "Invalid referral code. Please check and try again.")
            return Result.failure(Exception(msg))
        }
        return null
    }

    private data class UserReferralQueryOutcome(
        val doc: DocumentSnapshot?,
        val anyQuerySucceeded: Boolean,
        val anyPermissionDenied: Boolean = false
    )

    private suspend fun findUserDocByReferralCodeDetailed(rawCode: String, cleanCode: String): UserReferralQueryOutcome = coroutineScope {
        val trimmedRaw = rawCode.trim()
        val lowerCode = cleanCode.lowercase(Locale.US)
        val candidates = buildList {
            add("referralCode" to cleanCode)
            add("referralCodeUpper" to cleanCode)
            add("referral_code" to cleanCode)
            add("referCode" to cleanCode)
            add("refer_code" to cleanCode)
            add("myReferralCode" to cleanCode)
            add("refCode" to cleanCode)
            if (trimmedRaw.isNotBlank() && trimmedRaw != cleanCode) {
                add("referralCode" to trimmedRaw)
                add("referral_code" to trimmedRaw)
                add("referCode" to trimmedRaw)
            }
            if (lowerCode != cleanCode && lowerCode != trimmedRaw) {
                add("referralCode" to lowerCode)
                add("referral_code" to lowerCode)
                add("referCode" to lowerCode)
            }
        }.filter { it.second.isNotBlank() }.distinct()

        val outcomes = candidates.map { (field, value) ->
            async {
                try {
                    val query = db.collection("users")
                        .whereEqualTo(field, value)
                        .limit(1)
                    val snap = try {
                        query.get(Source.SERVER).await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (serverErr: Exception) {
                        val fsErr = serverErr as? FirebaseFirestoreException
                        if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                            throw serverErr
                        }
                        query.get().await()
                    }
                    Result.success(snap.documents.firstOrNull())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("TournamentRepo", "findUserDocByReferralCode ($field=$value) notice: ${e.message}")
                    Result.failure<DocumentSnapshot?>(e)
                }
            }
        }.map { it.await() }

        val matchedDoc = outcomes.firstNotNullOfOrNull { it.getOrNull() }
        val anySucceeded = outcomes.any { it.isSuccess }
        val anyPermDenied = outcomes.any { isFirestorePermissionDenied(it.exceptionOrNull()) }
        UserReferralQueryOutcome(
            doc = matchedDoc,
            anyQuerySucceeded = anySucceeded,
            anyPermissionDenied = anyPermDenied
        )
    }

    private suspend fun findUserDocByReferralCode(rawCode: String, cleanCode: String): DocumentSnapshot? {
        return findUserDocByReferralCodeDetailed(rawCode, cleanCode).doc
    }

    private data class ReferralIndexLookupOutcome(
        val doc: DocumentSnapshot?,
        val anyReadSucceeded: Boolean,
        val anyPermissionDenied: Boolean = false
    )

    suspend fun lookupReferralOwnerDetailed(code: String): ReferralLookupResult = coroutineScope {
        val cleanCode = AuthValidation.sanitizeReferralCode(code)
        if (cleanCode.length < 4) return@coroutineScope ReferralLookupResult.Invalid
        if (cleanCode.equals("MB772910", ignoreCase = true)) {
            return@coroutineScope ReferralLookupResult.Valid(ownerName = "MOIN BATTLE Official")
        }

        val currentUid = auth.currentUser?.uid.orEmpty()

        // Run privacy-safe referral_codes/{code}, /users lookup, and email_registry fallback concurrently
        // so valid codes resolve in a single network round-trip even if live rules are still migrating.
        val indexDeferred = async {
            val indexCandidates = listOf(cleanCode, code.trim(), cleanCode.lowercase(Locale.US))
                .filter { it.isNotBlank() && !it.contains('/') }
                .distinct()
            val results = indexCandidates.map { docId ->
                async {
                    try {
                        val ref = db.collection("referral_codes").document(docId)
                        val snap = try {
                            ref.get(Source.SERVER).await()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (serverErr: Exception) {
                            val fsErr = serverErr as? FirebaseFirestoreException
                            if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                                throw serverErr
                            }
                            ref.get().await()
                        }
                        Result.success(snap.takeIf { it.exists() })
                    } catch (e: CancellationException) {
                        throw e
                    } catch (indexErr: Exception) {
                        Log.w("TournamentRepo", "referral_codes lookup ($docId) notice: ${indexErr.message}")
                        Result.failure<DocumentSnapshot?>(indexErr)
                    }
                }
            }.map { it.await() }
            ReferralIndexLookupOutcome(
                doc = results.firstNotNullOfOrNull { it.getOrNull() },
                anyReadSucceeded = results.any { it.isSuccess },
                anyPermissionDenied = results.any { isFirestorePermissionDenied(it.exceptionOrNull()) }
            )
        }

        val usersDeferred = async {
            findUserDocByReferralCodeDetailed(code, cleanCode)
        }

        val fallbackRegistryDeferred = async {
            try {
                val refHash = AuthValidation.hashReferralFallbackForEmailRegistry(cleanCode)
                val ref = db.collection("email_registry").document(refHash)
                val snap = try {
                    ref.get(Source.SERVER).await()
                } catch (e: CancellationException) {
                    throw e
                } catch (serverErr: Exception) {
                    val fsErr = serverErr as? FirebaseFirestoreException
                    if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        throw serverErr
                    }
                    ref.get().await()
                }
                snap.exists() && snap.getBoolean("registered") == true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("TournamentRepo", "email_registry referral fallback lookup notice: ${e.message}")
                false
            }
        }

        val indexOutcome = indexDeferred.await()
        val indexDoc = indexOutcome.doc
        if (indexDoc != null && indexDoc.exists()) {
            usersDeferred.cancel()
            fallbackRegistryDeferred.cancel()
            val refUid = indexDoc.getString("referrerId")?.trim().orEmpty()
            if (currentUid.isNotBlank() && refUid == currentUid) {
                return@coroutineScope ReferralLookupResult.Invalid
            }
            val isDisabled = try {
                indexDoc.getBoolean("disabled") == true || indexDoc.getBoolean("enabled") == false
            } catch (_: Throwable) {
                false
            }
            if (isDisabled) {
                return@coroutineScope ReferralLookupResult.Invalid
            }
            val indexedName = indexDoc.getString("ownerName")?.trim()?.takeIf { it.isNotBlank() }
                ?: indexDoc.getString("ffName")?.trim()?.takeIf { it.isNotBlank() }
                ?: indexDoc.getString("freeFireName")?.trim()?.takeIf { it.isNotBlank() }
                ?: indexDoc.getString("fullName")?.trim()?.takeIf { it.isNotBlank() }
                ?: indexDoc.getString("name")?.trim()?.takeIf { it.isNotBlank() }
                ?: indexDoc.getString("displayName")?.trim()?.takeIf { it.isNotBlank() }
                ?: "Player"
            cacheKnownReferralCode(cleanCode, indexedName, refUid)
            return@coroutineScope ReferralLookupResult.Valid(ownerName = indexedName, referrerId = refUid)
        }

        val userLookup = usersDeferred.await()
        val userDoc = userLookup.doc
        if (userDoc != null) {
            fallbackRegistryDeferred.cancel()
            if (currentUid.isNotBlank() && userDoc.id == currentUid) {
                return@coroutineScope ReferralLookupResult.Invalid
            }
            if (isBlockedUserDocument(userDoc) || isTestUserDocument(userDoc) ||
                userDoc.getBoolean("isDeleted") == true || userDoc.getBoolean("referralDisabled") == true
            ) {
                return@coroutineScope ReferralLookupResult.Invalid
            }
            val resolvedName = extractReferrerDisplayName(userDoc)
            cacheKnownReferralCode(cleanCode, resolvedName, userDoc.id)
            return@coroutineScope ReferralLookupResult.Valid(ownerName = resolvedName, referrerId = userDoc.id)
        }

        val foundInFallbackRegistry = fallbackRegistryDeferred.await()
        if (foundInFallbackRegistry) {
            val cached = getCachedKnownReferralCode(cleanCode)
            if (cached != null && currentUid.isNotBlank() && cached.second == currentUid) {
                return@coroutineScope ReferralLookupResult.Invalid
            }
            return@coroutineScope ReferralLookupResult.Valid(
                ownerName = cached?.first ?: "MOIN BATTLE Player",
                referrerId = cached?.second.orEmpty()
            )
        }

        // 3. Backend asia-south1 Cloud Function fallback (Admin SDK checks both referral_codes & users and backfills index)
        tryValidateReferralCodeViaBackend(code)?.let { backendResult ->
            if (backendResult is ReferralLookupResult.Valid) {
                cacheKnownReferralCode(cleanCode, backendResult.ownerName, backendResult.referrerId)
            }
            return@coroutineScope backendResult
        }

        // 4. Distinguish genuine non-existent code vs permission-denied rules vs network/server unavailability
        if (userLookup.anyQuerySucceeded || indexOutcome.anyReadSucceeded) {
            ReferralLookupResult.Invalid
        } else {
            val permissionBlocked = indexOutcome.anyPermissionDenied || userLookup.anyPermissionDenied
            if (permissionBlocked) {
                val cached = getCachedKnownReferralCode(cleanCode)
                if (cached != null) {
                    if (currentUid.isNotBlank() && cached.second == currentUid) {
                        return@coroutineScope ReferralLookupResult.Invalid
                    }
                    return@coroutineScope ReferralLookupResult.Valid(
                        ownerName = cached.first,
                        referrerId = cached.second
                    )
                }
            }
            ReferralLookupResult.Unavailable(
                reason = "Unable to verify referral code right now. Please check your internet connection and try again.",
                isPermissionDenied = permissionBlocked
            )
        }
    }

    suspend fun lookupReferralOwner(code: String): String? {
        return when (val result = lookupReferralOwnerDetailed(code)) {
            is ReferralLookupResult.Valid -> result.ownerName
            is ReferralLookupResult.Invalid -> null
            is ReferralLookupResult.Unavailable -> null
        }
    }

    suspend fun applyReferralCode(currentUserId: String, code: String): Result<String> {
        val cleanCode = AuthValidation.sanitizeReferralCode(code)
        if (cleanCode.isBlank()) return Result.failure(Exception("Referral code cannot be empty"))

        // SECURITY FIRST: Apply referral code via authoritative asia-south1 Cloud Function
        val backendFirstReferral = tryApplyReferralCodeViaBackend(cleanCode)
        if (backendFirstReferral != null) {
            return backendFirstReferral
        }

        return try {
            val userRef = db.collection("users").document(currentUserId)
            val userSnap = userRef.get().await()
            if (!userSnap.exists()) return Result.failure(Exception("User profile not found"))
            if (isBlockedUserDocument(userSnap)) {
                return Result.failure(IllegalStateException("ACCOUNT_BLOCKED: Your account has been blocked by Admin."))
            }
            if (isTestUserDocument(userSnap)) {
                return Result.failure(IllegalStateException("Test accounts cannot claim referral rewards."))
            }

            val myCode = userSnap.getString("referralCode") ?: ""
            if (myCode.equals(cleanCode, ignoreCase = true)) {
                return Result.failure(Exception("You cannot apply your own referral code."))
            }

            val existingRef = userSnap.getString("referredBy") ?: ""
            if (existingRef.isNotBlank()) {
                return Result.failure(Exception("You have already applied a referral code ($existingRef)."))
            }

            val userLookup = findUserDocByReferralCodeDetailed(code, cleanCode)
            val referrerDoc = userLookup.doc
            val indexDoc = if (referrerDoc == null) {
                try {
                    db.collection("referral_codes").document(cleanCode).get().await()
                } catch (_: Throwable) {
                    null
                }
            } else {
                null
            }

            val referrerId: String
            val ownerName: String
            when {
                referrerDoc != null -> {
                    if (isBlockedUserDocument(referrerDoc) || isTestUserDocument(referrerDoc) ||
                        referrerDoc.getBoolean("isDeleted") == true || referrerDoc.getBoolean("referralDisabled") == true
                    ) {
                        return Result.failure(Exception("Invalid referral code. Please check and try again."))
                    }
                    referrerId = referrerDoc.id
                    ownerName = extractReferrerDisplayName(referrerDoc)
                }
                indexDoc != null && indexDoc.exists() -> {
                    referrerId = indexDoc.getString("referrerId")?.trim().orEmpty()
                    ownerName = indexDoc.getString("ownerName")?.trim()?.takeIf { it.isNotBlank() } ?: "Player"
                }
                cleanCode.equals("MB772910", ignoreCase = true) -> {
                    userRef.set(
                        mapOf(
                            "referredBy" to cleanCode,
                            "updatedAt" to FieldValue.serverTimestamp()
                        ),
                        SetOptions.merge()
                    ).await()
                    return Result.success("MOIN BATTLE Official")
                }
                else -> {
                    // Try backend asia-south1 Cloud Function before falling back or rejecting
                    tryApplyReferralCodeViaBackend(cleanCode)?.let { return it }
                    val cachedRef = if (!userLookup.anyQuerySucceeded) getCachedKnownReferralCode(cleanCode) else null
                    if (cachedRef != null) {
                        referrerId = cachedRef.second
                        ownerName = cachedRef.first
                    } else {
                        return Result.failure(Exception("Invalid referral code. No player found with code $cleanCode."))
                    }
                }
            }

            if (referrerId == currentUserId) {
                return Result.failure(Exception("You cannot apply your own referral code."))
            }
            if (referrerId.isBlank()) {
                userRef.set(
                    mapOf(
                        "referredBy" to cleanCode,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).await()
                return Result.success(ownerName)
            }

            // Atomically record referral claim, link referredBy, and credit ₹5 Per Refer bonus to referrer
            val referralReward = 5.0
            val referralClaimRef = db.collection("referrals").document(currentUserId)
            val existingClaim = try { referralClaimRef.get().await() } catch (_: Throwable) { null }
            if (existingClaim?.exists() == true) {
                return Result.failure(Exception("You have already applied a referral code."))
            }

            val referrerWalletRef = db.collection("wallets").document(referrerId)
            val referrerTxRef = db.collection("transactions").document("referral_$currentUserId")
            val newPlayerName = userSnap.getString("ffName")?.takeIf { it.isNotBlank() }
                ?: userSnap.getString("fullName")?.takeIf { it.isNotBlank() }
                ?: "a friend"

            try {
                val batch = db.batch()
                batch.update(
                    userRef,
                    mapOf(
                        "referredBy" to cleanCode,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.set(
                    referralClaimRef,
                    mapOf(
                        "referredUserId" to currentUserId,
                        "referrerId" to referrerId,
                        "referralCode" to cleanCode,
                        "rewardAmount" to referralReward,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.update(
                    referrerWalletRef,
                    mapOf(
                        "bonusBalance" to FieldValue.increment(referralReward),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.set(
                    referrerTxRef,
                    mapOf(
                        "userId" to referrerId,
                        "type" to "REFERRAL_BONUS",
                        "amount" to referralReward,
                        "balanceType" to "BONUS",
                        "title" to "Referral Bonus",
                        "description" to "₹5 Per Refer bonus for inviting $newPlayerName",
                        "status" to "SUCCESS",
                        "referredUserId" to currentUserId,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.commit().await()
            } catch (batchErr: Exception) {
                Log.w("TournamentRepo", "Atomic referral credit fallback: ${batchErr.message}")
                val backendRes = tryApplyReferralCodeViaBackend(cleanCode)
                if (backendRes != null) {
                    return backendRes
                }
                // Fallback: still link referredBy on the user profile if referrer wallet doc was missing
                userRef.set(
                    mapOf(
                        "referredBy" to cleanCode,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).await()
            }

            Result.success(ownerName)
        } catch (e: Exception) {
            Log.e("TournamentRepo", "Error applying referral code: ${e.message}")
            Result.failure(e)
        }
    }

    // -------------------------------------------------------------
    // SUPPORT TICKETS & REAL-TIME CHAT (सपोर्ट टिकट)
    // -------------------------------------------------------------
    private fun parseSupportTicketDocument(doc: DocumentSnapshot): SupportTicket? {
        return try {
            val uidVal = extractStringField(doc, "userId", "uid")
            val emailVal = extractStringField(doc, "userEmail", "email")
            val msgVal = extractStringField(doc, "message", "description")
            val replyVal = extractStringField(doc, "adminReply", "reply")
            val lastMsgVal = extractStringField(doc, "lastMessage").ifBlank { replyVal.ifBlank { msgVal } }
            SupportTicket(
                id = doc.id,
                userId = uidVal,
                uid = uidVal,
                userName = extractStringField(doc, "userName", "name", "ffName"),
                userEmail = emailVal,
                category = extractStringField(doc, "category").ifBlank { "Deposit Issue" },
                subject = extractStringField(doc, "subject", "title"),
                message = msgVal,
                status = extractStringField(doc, "status").ifBlank { "OPEN" },
                adminReply = replyVal,
                lastMessage = lastMsgVal,
                lastSenderRole = extractStringField(doc, "lastSenderRole").ifBlank {
                    if (replyVal.isNotBlank()) "ADMIN" else "USER"
                },
                unreadByAdmin = doc.getBoolean("unreadByAdmin") ?: false,
                unreadByUser = doc.getBoolean("unreadByUser") ?: false,
                closedAt = extractSafeTimestamp(doc, "closedAt"),
                closedBy = extractStringField(doc, "closedBy"),
                createdAt = extractSafeTimestamp(doc, "createdAt"),
                updatedAt = extractSafeTimestamp(doc, "updatedAt")
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun submitSupportTicket(
        category: String,
        subject: String,
        message: String,
        userName: String
    ): Result<String> {
        val currentUser = auth.currentUser ?: return Result.failure(Exception("Please sign in to create a support ticket."))
        val uid = currentUser.uid
        val userEmail = currentUser.email ?: ""
        val cleanSubject = subject.trim().take(200)
        val cleanMessage = message.trim().take(2000)
        val cleanCategory = category.trim().ifBlank { "General" }.take(60)
        val cleanUserName = userName.trim().ifBlank { userEmail.substringBefore("@").ifBlank { "Player" } }
        if (cleanSubject.isBlank()) return Result.failure(Exception("Subject cannot be empty"))
        if (cleanMessage.isBlank()) return Result.failure(Exception("Message cannot be empty"))

        return try {
            val userSnap = try { db.collection("users").document(uid).get().await() } catch (_: Exception) { null }
            if (isBlockedUserDocument(userSnap)) {
                return Result.failure(IllegalStateException("ACCOUNT_BLOCKED: Your account has been blocked by Admin."))
            }

            val docRef = db.collection("support_tickets").document()
            val msgRef = docRef.collection("messages").document()
            val ticketData = hashMapOf<String, Any?>(
                "id" to docRef.id,
                "ticketId" to docRef.id,
                "userId" to uid,
                "uid" to uid,
                "userName" to cleanUserName,
                "userEmail" to userEmail,
                "email" to userEmail,
                "category" to cleanCategory,
                "subject" to cleanSubject,
                "message" to cleanMessage,
                "lastMessage" to cleanMessage,
                "lastSenderRole" to "USER",
                "status" to "OPEN",
                "adminReply" to "",
                "unreadByAdmin" to true,
                "unreadByUser" to false,
                "closedAt" to null,
                "closedBy" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val initialMsgData = hashMapOf<String, Any>(
                "id" to msgRef.id,
                "ticketId" to docRef.id,
                "senderId" to uid,
                "senderRole" to "USER",
                "senderName" to cleanUserName,
                "message" to cleanMessage,
                "createdAt" to FieldValue.serverTimestamp()
            )
            try {
                val batch = db.batch()
                batch.set(docRef, ticketData)
                batch.set(msgRef, initialMsgData)
                batch.commit().await()
            } catch (batchErr: Exception) {
                // Fallback if external Firestore rules don't yet have /messages subcollection rule deployed
                Log.w("TournamentRepo", "Support ticket batch fallback to ticket doc only: ${batchErr.message}")
                docRef.set(ticketData).await()
            }
            Result.success(docRef.id)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun observeMySupportTickets(userId: String): Flow<List<SupportTicket>> = callbackFlow {
        val byUserId = LinkedHashMap<String, SupportTicket>()
        val byUid = LinkedHashMap<String, SupportTicket>()

        fun emitMerged() {
            val merged = LinkedHashMap<String, SupportTicket>()
            merged.putAll(byUserId)
            for ((k, v) in byUid) merged.putIfAbsent(k, v)
            val sorted = merged.values.sortedByDescending {
                maxOf(it.updatedAt?.seconds ?: 0L, it.createdAt?.seconds ?: 0L)
            }
            trySend(sorted)
        }

        val listener1 = db.collection("support_tickets")
            .whereEqualTo("userId", userId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "observeMySupportTickets(userId) notice: ${error.message}")
                    return@addSnapshotListener
                }
                byUserId.clear()
                snapshot?.documents?.forEach { doc ->
                    parseSupportTicketDocument(doc)?.let { byUserId[it.id] = it }
                }
                emitMerged()
            }

        val listener2 = db.collection("support_tickets")
            .whereEqualTo("uid", userId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    return@addSnapshotListener
                }
                byUid.clear()
                snapshot?.documents?.forEach { doc ->
                    parseSupportTicketDocument(doc)?.let { byUid[it.id] = it }
                }
                emitMerged()
            }

        awaitClose {
            listener1.remove()
            listener2.remove()
        }
    }

    fun observeAllSupportTickets(): Flow<List<SupportTicket>> = callbackFlow {
        val listener = db.collection("support_tickets").addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("TournamentRepo", "observeAllSupportTickets notice: ${error.message}")
                trySend(emptyList())
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val list = snapshot.documents.mapNotNull { parseSupportTicketDocument(it) }
                val sorted = list.sortedByDescending {
                    maxOf(it.updatedAt?.seconds ?: 0L, it.createdAt?.seconds ?: 0L)
                }
                trySend(sorted)
            } else {
                trySend(emptyList())
            }
        }
        awaitClose { listener.remove() }
    }

    fun observeSupportTicketMessages(ticketId: String): Flow<List<SupportMessage>> = callbackFlow {
        if (ticketId.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        var parentTicket: SupportTicket? = null
        var subMessages: List<SupportMessage> = emptyList()

        fun emitCombined() {
            if (subMessages.isNotEmpty()) {
                trySend(subMessages.sortedBy { it.createdAt?.seconds ?: Long.MAX_VALUE })
            } else {
                // Backward compatibility for legacy tickets created before subcollection chat existed
                val t = parentTicket
                if (t != null) {
                    val synth = mutableListOf<SupportMessage>()
                    if (t.message.isNotBlank()) {
                        synth.add(
                            SupportMessage(
                                id = "${t.id}_initial",
                                ticketId = t.id,
                                senderId = t.effectiveUserId,
                                senderRole = "USER",
                                senderName = t.userName.ifBlank { "Player" },
                                message = t.message,
                                createdAt = t.createdAt
                            )
                        )
                    }
                    if (t.adminReply.isNotBlank()) {
                        synth.add(
                            SupportMessage(
                                id = "${t.id}_legacy_reply",
                                ticketId = t.id,
                                senderId = "admin",
                                senderRole = "ADMIN",
                                senderName = "Support Team",
                                message = t.adminReply,
                                createdAt = t.updatedAt ?: t.createdAt
                            )
                        )
                    }
                    trySend(synth)
                } else {
                    trySend(emptyList())
                }
            }
        }

        val ticketListener = db.collection("support_tickets").document(ticketId)
            .addSnapshotListener { snap, _ ->
                if (snap != null && snap.exists()) {
                    parentTicket = parseSupportTicketDocument(snap)
                    emitCombined()
                }
            }

        val messagesListener = db.collection("support_tickets").document(ticketId)
            .collection("messages")
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("TournamentRepo", "observeSupportTicketMessages($ticketId) notice: ${error.message}")
                    emitCombined()
                    return@addSnapshotListener
                }
                subMessages = snapshot?.documents?.mapNotNull { doc ->
                    try {
                        SupportMessage(
                            id = doc.id,
                            ticketId = ticketId,
                            senderId = extractStringField(doc, "senderId", "userId"),
                            senderRole = extractStringField(doc, "senderRole", "role").ifBlank { "USER" },
                            senderName = extractStringField(doc, "senderName", "userName"),
                            message = extractStringField(doc, "message", "text"),
                            createdAt = extractSafeTimestamp(doc, "createdAt")
                        )
                    } catch (_: Exception) {
                        null
                    }
                }.orEmpty()
                emitCombined()
            }

        awaitClose {
            ticketListener.remove()
            messagesListener.remove()
        }
    }

    suspend fun sendSupportTicketMessage(
        ticketId: String,
        message: String,
        isAdminSender: Boolean,
        senderName: String
    ): Result<Unit> {
        val currentUser = auth.currentUser ?: return Result.failure(Exception("Not authenticated"))
        val cleanMsg = message.trim().take(2000)
        if (ticketId.isBlank()) return Result.failure(Exception("Invalid ticket ID"))
        if (cleanMsg.isBlank()) return Result.failure(Exception("Message cannot be empty"))

        return try {
            val ticketRef = db.collection("support_tickets").document(ticketId)
            val ticketSnap = ticketRef.get().await()
            if (!ticketSnap.exists()) {
                return Result.failure(Exception("Support ticket not found."))
            }
            val parsedTicket = parseSupportTicketDocument(ticketSnap)
                ?: return Result.failure(Exception("Support ticket could not be loaded."))

            if (!isAdminSender) {
                val userSnap = try { db.collection("users").document(currentUser.uid).get().await() } catch (_: Exception) { null }
                if (isBlockedUserDocument(userSnap)) {
                    return Result.failure(IllegalStateException("ACCOUNT_BLOCKED: Your account has been blocked by Admin."))
                }
                if (parsedTicket.effectiveUserId != currentUser.uid) {
                    return Result.failure(Exception("You do not have permission to reply to this ticket."))
                }
                if (parsedTicket.isClosed) {
                    return Result.failure(
                        IllegalStateException("This ticket has been closed by Admin. Please raise a new ticket for further assistance.")
                    )
                }
            }

            val senderRole = if (isAdminSender) "ADMIN" else "USER"
            val resolvedSenderName = if (isAdminSender) {
                "Support Team"
            } else {
                senderName.trim().ifBlank { parsedTicket.userName.ifBlank { "Player" } }
            }
            val msgRef = ticketRef.collection("messages").document()
            val msgData = hashMapOf<String, Any>(
                "id" to msgRef.id,
                "ticketId" to ticketId,
                "senderId" to currentUser.uid,
                "senderRole" to senderRole,
                "senderName" to resolvedSenderName,
                "message" to cleanMsg,
                "createdAt" to FieldValue.serverTimestamp()
            )
            // Users ONLY update non-status chat metadata (never touch status/closedAt/closedBy)
            val ticketUpdates = mutableMapOf<String, Any>(
                "lastMessage" to cleanMsg,
                "lastSenderRole" to senderRole,
                "unreadByAdmin" to !isAdminSender,
                "unreadByUser" to isAdminSender,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (isAdminSender) {
                ticketUpdates["adminReply"] = cleanMsg
            }

            val batch = db.batch()
            batch.set(msgRef, msgData)
            batch.update(ticketRef, ticketUpdates)
            batch.commit().await()

            // Send real-time notification to user when Admin replies
            if (isAdminSender && parsedTicket.effectiveUserId.isNotBlank()) {
                try {
                    db.collection("notifications").add(
                        hashMapOf(
                            "userId" to parsedTicket.effectiveUserId,
                            "title" to "Support Team Replied",
                            "message" to "Ticket #${ticketId.takeLast(6)}: ${cleanMsg.take(120)}",
                            "type" to "SUPPORT",
                            "targetScreen" to "profile",
                            "ticketId" to ticketId,
                            "read" to false,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } catch (notifErr: Exception) {
                    Log.w("TournamentRepo", "Support reply notification notice: ${notifErr.message}")
                }
            }

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminReplySupportTicket(ticketId: String, reply: String, markResolved: Boolean = true): Result<Unit> {
        val nextStatus = if (markResolved) "RESOLVED" else "IN_PROGRESS"
        return adminUpdateSupportTicketStatus(ticketId, nextStatus, reply)
    }

    // -------------------------------------------------------------
    // MATCH RESULTS & PRIZE DISTRIBUTION (KILLS & PRIZES)
    // -------------------------------------------------------------
    private suspend fun syncUserLeaderboardSnapshot(userId: String, fallbackName: String = "", fallbackFfUid: String = "") {
        if (userId.isBlank()) return
        try {
            val allMatchDocs = mutableListOf<VerifiedWinning>()
            val seenIds = HashSet<String>()
            for (col in listOf("matchResults", "verifiedWinnings")) {
                try {
                    val snap = db.collection(col).whereEqualTo("userId", userId).get().await()
                    val priority = if (col == "matchResults") 3 else 2
                    for (doc in snap.documents) {
                        val parsed = parseVerifiedWinningDocument(doc, sourcePriority = priority)
                        if (parsed != null && seenIds.add("${col}_${doc.id}")) {
                            allMatchDocs.add(parsed)
                        }
                    }
                } catch (_: Exception) {}
            }
            val merged = mergeAllWinningSources(
                verifiedWinnings = allMatchDocs.filter { it.sourcePriority == 2 },
                matchResults = allMatchDocs.filter { it.sourcePriority == 3 }
            )
            val rejectedStatuses = setOf("rejected", "declined", "cancelled", "canceled", "failed", "pending", "unpaid", "invalid")
            val validResults = merged.filter { it.status.trim().lowercase(Locale.US) !in rejectedStatuses }
            val nowMillis = MatchTimeHelper.currentServerTimeMillis()

            val userDoc = try { db.collection("users").document(userId).get().await() } catch (_: Exception) { null }
            val resolvedName = userDoc?.let { extractStringField(it, "ffName", "freeFireName", "fullName") }
                ?.takeIf { it.isNotBlank() }
                ?: fallbackName.ifBlank { "Pro Player" }
            val resolvedFfUid = userDoc?.let { extractStringField(it, "ffUid", "freeFireUid") }
                ?.takeIf { it.isNotBlank() }
                ?: fallbackFfUid

            suspend fun writePeriodDoc(docId: String, period: String, items: List<VerifiedWinning>) {
                val totalKills = items.sumOf { it.kills.coerceAtLeast(0) }
                val totalEarnings = MoneyUtils.paiseToRupeesDouble(
                    items.sumOf {
                        val amt = if (it.amount > 0.0) it.amount else if (it.kills > 0 && it.perKillRate > 0.0) it.kills * it.perKillRate else 0.0
                        MoneyUtils.doubleToPaise(amt.coerceAtLeast(0.0))
                    }
                )
                val totalWins = items.count { it.amount > 0.0 }
                val totalMatches = items.size
                db.collection("leaderboard").document(docId).set(
                    mapOf(
                        "id" to docId,
                        "userId" to userId,
                        "playerName" to resolvedName,
                        "ffName" to resolvedName,
                        "freeFireUid" to resolvedFfUid,
                        "ffUid" to resolvedFfUid,
                        "period" to period,
                        "totalKills" to totalKills,
                        "totalEarnings" to totalEarnings,
                        "totalWins" to totalWins,
                        "totalMatches" to totalMatches,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    com.google.firebase.firestore.SetOptions.merge()
                ).await()
            }

            writePeriodDoc("lb_$userId", "all", validResults)
            for ((periodKey, filterLabel) in listOf("daily" to "Daily", "weekly" to "Weekly", "monthly" to "Monthly")) {
                val periodStart = computeLeaderboardPeriodStartMillis(filterLabel, nowMillis)
                val periodEnd = computeLeaderboardPeriodEndMillis(filterLabel, nowMillis)
                val periodItems = validResults.filter {
                    val createdMs = it.createdAt?.toDate()?.time?.takeIf { t -> t > 0L } ?: 0L
                    val updatedMs = it.updatedAt?.toDate()?.time?.takeIf { t -> t > 0L } ?: 0L
                    val ts = maxOf(createdMs, updatedMs)
                    ts > 0L && ts >= periodStart && ts < periodEnd
                }
                writePeriodDoc("lb_${periodKey}_$userId", periodKey, periodItems)
            }
        } catch (e: Exception) {
            Log.w("TournamentRepo", "syncUserLeaderboardSnapshot warning for $userId: ${e.message}")
        }
    }

    suspend fun adminDeclareTournamentResults(
        tournament: Tournament,
        results: List<Pair<Registration, Pair<Int, Double>>>
    ): Result<Unit> {
        return try {
            val matchPerKillRate = tournament.effectivePerKillReward.toDouble().coerceAtLeast(0.0)
            data class PreparedMatchOutcome(
                val reg: Registration,
                val resolvedKills: Int,
                val resolvedPrize: Double,
                val computedKillPrize: Double,
                val computedBooyahPrize: Double,
                val isBooyahWinner: Boolean,
                val rank: Int
            )

            val rawPrepared = results.map { (reg, outcome) ->
                val explicitKills = outcome.first.coerceAtLeast(0)
                val explicitPrize = outcome.second.coerceAtLeast(0.0)
                val resolvedPrize = if (explicitPrize > 0.0) {
                    explicitPrize
                } else if (explicitKills > 0 && matchPerKillRate > 0.0) {
                    explicitKills * matchPerKillRate
                } else {
                    0.0
                }
                val resolvedKills = TournamentPrizeCalculator.resolveEffectiveKills(
                    explicitKills = explicitKills,
                    totalAmount = resolvedPrize,
                    perKillRate = matchPerKillRate
                )
                val computedKillPrize = TournamentPrizeCalculator.calculateKillPrizeDouble(resolvedKills, matchPerKillRate)
                val computedBooyahPrize = (resolvedPrize - computedKillPrize).coerceAtLeast(0.0)
                val isBooyahWinner = computedBooyahPrize > 0.0
                PreparedMatchOutcome(
                    reg = reg,
                    resolvedKills = resolvedKills,
                    resolvedPrize = resolvedPrize,
                    computedKillPrize = computedKillPrize,
                    computedBooyahPrize = computedBooyahPrize,
                    isBooyahWinner = isBooyahWinner,
                    rank = 0
                )
            }

            // Compute 1-based match finishing rank (#1, #2, #3...) for every scoring participant
            val rankByRegKey = HashMap<String, Int>()
            rawPrepared
                .filter { it.resolvedPrize > 0.0 || it.resolvedKills > 0 }
                .sortedWith(
                    compareByDescending<PreparedMatchOutcome> { it.resolvedPrize }
                        .thenByDescending { it.resolvedKills }
                        .thenByDescending { it.isBooyahWinner }
                        .thenBy { it.reg.ffName.ifBlank { it.reg.userName }.lowercase(Locale.US) }
                )
                .forEachIndexed { idx, item ->
                    val key = item.reg.userId.ifBlank { item.reg.id }
                    if (key.isNotBlank()) rankByRegKey[key] = idx + 1
                }

            val preparedOutcomes = rawPrepared.map { item ->
                val key = item.reg.userId.ifBlank { item.reg.id }
                item.copy(rank = rankByRegKey[key] ?: 0)
            }

            for (prepared in preparedOutcomes) {
                val reg = prepared.reg
                val safeKills = prepared.resolvedKills
                val resolvedPrize = prepared.resolvedPrize
                val computedKillPrize = prepared.computedKillPrize
                val computedBooyahPrize = prepared.computedBooyahPrize
                val isBooyahWinner = prepared.isBooyahWinner
                val playerRank = prepared.rank

                val deterministicId = if (tournament.id.isNotBlank() && reg.userId.isNotBlank()) {
                    "${tournament.id}_${reg.userId}"
                } else {
                    reg.id.ifBlank { db.collection("matchResults").document().id }
                }
                val matchResultRef = db.collection("matchResults").document(deterministicId)
                val winDocRef = db.collection("verifiedWinnings").document(deterministicId)
                val regDocRef = if (reg.id.isNotBlank()) {
                    db.collection("registrations").document(reg.id)
                } else if (tournament.id.isNotBlank() && reg.userId.isNotBlank()) {
                    db.collection("registrations").document("${tournament.id}_${reg.userId}")
                } else null
                val walletRef = db.collection("wallets").document(reg.userId)
                val userRef = db.collection("users").document(reg.userId)
                val txRef = db.collection("transactions").document("match_win_${deterministicId}")
                val resolvedName = reg.ffName.ifBlank { reg.ingameName }.ifBlank { reg.userName }
                val resolvedFfUid = reg.ffUid.ifBlank { reg.freeFireUid }

                db.runTransaction { tx ->
                    // PHASE 1: ALL READS FIRST
                    val walletSnap = tx.get(walletRef)
                    val userSnap = tx.get(userRef)
                    val prevResultSnap = tx.get(matchResultRef)
                    val prevWinSnap = tx.get(winDocRef)
                    val regSnap = regDocRef?.let { tx.get(it) }

                    val alreadyCredited = when {
                        prevResultSnap.exists() -> extractNumberField(prevResultSnap, "walletCreditedAmount", "matchEarnings", "amount")
                        prevWinSnap.exists() -> extractNumberField(prevWinSnap, "walletCreditedAmount", "amount", "prizeWon")
                        else -> 0.0
                    }
                    val previousKills = when {
                        prevResultSnap.exists() -> extractNumberField(prevResultSnap, "kills").toInt()
                        prevWinSnap.exists() -> extractNumberField(prevWinSnap, "kills", "approvedKills").toInt()
                        else -> 0
                    }
                    val isFirstRecordForMatch = !prevResultSnap.exists() && !prevWinSnap.exists()
                    val deltaPrize = MoneyUtils.paiseToRupeesDouble(
                        MoneyUtils.doubleToPaise(resolvedPrize) - MoneyUtils.doubleToPaise(alreadyCredited)
                    )
                    val deltaKills = safeKills - previousKills

                    val (mainBal, currWinning, bonusBal) = extractWalletBalanceBreakdown(walletSnap)
                    val currWon = if (walletSnap.exists()) extractNumberField(walletSnap, "totalWon", "won") else 0.0
                    val newWinning = (currWinning + deltaPrize).coerceAtLeast(0.0)
                    val newTotalWon = (currWon + deltaPrize).coerceAtLeast(0.0)
                    val syncedTotal = MoneyUtils.paiseToRupeesDouble(
                        MoneyUtils.doubleToPaise(mainBal) +
                            MoneyUtils.doubleToPaise(bonusBal) +
                            MoneyUtils.doubleToPaise(newWinning)
                    )

                    // PHASE 2: ALL WRITES AFTER READS (Idempotent & safe on Admin edits)
                    val preservedCreatedAt = prevResultSnap.getTimestamp("createdAt")
                        ?: prevWinSnap.getTimestamp("createdAt")
                        ?: FieldValue.serverTimestamp()

                    val matchResultData = hashMapOf<String, Any>(
                        "resultId" to deterministicId,
                        "matchId" to tournament.id,
                        "tournamentId" to tournament.id,
                        "tournamentTitle" to tournament.title,
                        "userId" to reg.userId,
                        "ffName" to resolvedName,
                        "ffUid" to resolvedFfUid,
                        "kills" to safeKills,
                        "approvedKills" to safeKills,
                        "rank" to playerRank,
                        "position" to playerRank,
                        "placement" to playerRank,
                        "rewardPerKill" to matchPerKillRate,
                        "perKillRate" to matchPerKillRate,
                        "killPrize" to computedKillPrize,
                        "booyahPrize" to computedBooyahPrize,
                        "isBooyah" to isBooyahWinner,
                        "matchEarnings" to resolvedPrize,
                        "amount" to resolvedPrize,
                        "prize" to resolvedPrize,
                        "prizeWon" to resolvedPrize,
                        "walletCredited" to (resolvedPrize > 0.0),
                        "walletCreditedAmount" to resolvedPrize,
                        "status" to "approved",
                        "paid" to (resolvedPrize > 0.0),
                        "isPaid" to (resolvedPrize > 0.0),
                        "paidAt" to FieldValue.serverTimestamp(),
                        "createdAt" to preservedCreatedAt,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.set(matchResultRef, matchResultData)
                    tx.set(winDocRef, matchResultData)

                    if (regDocRef != null && regSnap != null && regSnap.exists()) {
                        tx.update(regDocRef, mapOf(
                            "kills" to safeKills,
                            "approvedKills" to safeKills,
                            "rank" to playerRank,
                            "position" to playerRank,
                            "placement" to playerRank,
                            "rewardPerKill" to matchPerKillRate,
                            "killPrize" to computedKillPrize,
                            "booyahPrize" to computedBooyahPrize,
                            "isBooyah" to isBooyahWinner,
                            "prize" to resolvedPrize,
                            "prizeWon" to resolvedPrize,
                            "amount" to resolvedPrize,
                            "isPaid" to (resolvedPrize > 0.0),
                            "paid" to (resolvedPrize > 0.0),
                            "paymentStatus" to if (resolvedPrize > 0.0) "PAID" else "COMPLETED",
                            "status" to if (resolvedPrize > 0.0) "PAID" else "COMPLETED",
                            "paidAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        ))
                    }

                    if (kotlin.math.abs(deltaPrize) >= 0.01) {
                        if (walletSnap.exists()) {
                            tx.update(walletRef, mapOf(
                                "winningBalance" to newWinning,
                                "totalWon" to newTotalWon,
                                "totalBalance" to syncedTotal,
                                "updatedAt" to FieldValue.serverTimestamp()
                            ))
                        } else {
                            tx.set(walletRef, mapOf(
                                "id" to reg.userId,
                                "userId" to reg.userId,
                                "mainBalance" to 0.0,
                                "bonusBalance" to 0.0,
                                "winningBalance" to newWinning,
                                "totalBalance" to newWinning,
                                "totalDeposited" to 0.0,
                                "totalWithdrawn" to 0.0,
                                "totalWon" to newTotalWon,
                                "updatedAt" to FieldValue.serverTimestamp()
                            ))
                        }
                    }

                    if (userSnap.exists()) {
                        val prevKills = extractNumberField(userSnap, "totalKills", "kills", "approvedKills").toInt()
                        val prevWins = extractNumberField(userSnap, "totalWins", "wins", "matchesWon").toInt()
                        val prevMatches = extractNumberField(userSnap, "matchesPlayed", "totalMatches", "matches").toInt()
                        val wasWinner = !isFirstRecordForMatch && alreadyCredited > 0.0
                        val isWinnerNow = resolvedPrize > 0.0
                        val deltaWins = (if (isWinnerNow) 1 else 0) - (if (wasWinner) 1 else 0)
                        val userUpdates = mutableMapOf<String, Any>(
                            "totalKills" to (prevKills + deltaKills).coerceAtLeast(0),
                            "totalWins" to (prevWins + deltaWins).coerceAtLeast(0),
                            "matchesPlayed" to (prevMatches + if (isFirstRecordForMatch) 1 else 0),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (kotlin.math.abs(deltaPrize) >= 0.01) {
                            userUpdates["winningBalance"] = newWinning
                            userUpdates["totalWon"] = newTotalWon
                            userUpdates["balance"] = syncedTotal
                            userUpdates["walletBalance"] = syncedTotal
                        }
                        tx.update(userRef, userUpdates)
                    }

                    if (resolvedPrize > 0.0) {
                        val txData = hashMapOf<String, Any>(
                            "id" to txRef.id,
                            "transactionId" to txRef.id,
                            "referenceId" to deterministicId,
                            "idempotencyKey" to txRef.id,
                            "userId" to reg.userId,
                            "tournamentId" to tournament.id,
                            "type" to "MATCH_WINNING",
                            "transactionType" to "MATCH_WINNING",
                            "direction" to "CREDIT",
                            "amount" to resolvedPrize,
                            "amountPaise" to MoneyUtils.doubleToPaise(resolvedPrize),
                            "balanceType" to "WINNING",
                            "walletType" to "WINNING",
                            "updatedBalance" to syncedTotal,
                            "title" to "Match Winnings (₹${resolvedPrize.toInt()})",
                            "description" to "Match: ${tournament.title} ($safeKills Kills)",
                            "status" to "SUCCESS",
                            "createdAt" to preservedCreatedAt,
                            "processedAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        tx.set(txRef, txData)
                    }
                }.await()

                syncUserLeaderboardSnapshot(reg.userId, resolvedName, resolvedFfUid)
            }

            val embeddedResultsPayload = ArrayList<Map<String, Any>>()
            val declaredOutcomeByUid = LinkedHashMap<String, Pair<Int, Double>>()
            for (prepared in preparedOutcomes) {
                val reg = prepared.reg
                val safeKills = prepared.resolvedKills
                val resolvedPrize = prepared.resolvedPrize
                if (reg.userId.isNotBlank()) {
                    declaredOutcomeByUid[reg.userId] = Pair(safeKills, resolvedPrize)
                }
                val resolvedName = reg.ffName.ifBlank { reg.ingameName }.ifBlank { reg.userName }
                val resolvedFfUid = reg.ffUid.ifBlank { reg.freeFireUid }
                embeddedResultsPayload.add(
                    hashMapOf<String, Any>(
                        "userId" to reg.userId,
                        "ffName" to resolvedName,
                        "ffUid" to resolvedFfUid,
                        "kills" to safeKills,
                        "rank" to prepared.rank,
                        "position" to prepared.rank,
                        "placement" to prepared.rank,
                        "killPrize" to prepared.computedKillPrize,
                        "booyahPrize" to prepared.computedBooyahPrize,
                        "isBooyah" to prepared.isBooyahWinner,
                        "prize" to resolvedPrize,
                        "prizeWon" to resolvedPrize,
                        "amount" to resolvedPrize,
                        "isPaid" to (resolvedPrize > 0.0),
                        "status" to if (resolvedPrize > 0.0) "paid" else "approved"
                    )
                )
            }

            val tournamentPatch = hashMapOf<String, Any>(
                "status" to "completed",
                "results" to embeddedResultsPayload,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            for ((slotKey, occupant) in tournament.occupiedSlots) {
                val declared = declaredOutcomeByUid[occupant.userId] ?: continue
                tournamentPatch["occupiedSlots.$slotKey.kills"] = declared.first
                tournamentPatch["occupiedSlots.$slotKey.prizeWon"] = declared.second
                tournamentPatch["occupiedSlots.$slotKey.isPaid"] = (declared.second > 0.0)
            }
            db.collection("tournaments").document(tournament.id).update(tournamentPatch).await()

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminCancelTournamentAndRefund(tournament: Tournament): Result<Unit> {
        return try {
            val regSnap = db.collection("registrations")
                .whereEqualTo("tournamentId", tournament.id)
                .get()
                .await()

            for (doc in regSnap.documents) {
                val userId = doc.getString("userId") ?: continue
                val feePaid = doc.getLong("entryFeePaid")?.toDouble()
                    ?: doc.getLong("entryFee")?.toDouble()
                    ?: tournament.entryFee.toDouble()
                if (feePaid > 0) {
                    val walletRef = db.collection("wallets").document(userId)
                    val userRef = db.collection("users").document(userId)
                    val txDocId = "match_refund_${tournament.id}_$userId"
                    val txRef = db.collection("transactions").document(txDocId)
                    db.runTransaction { tx ->
                        val walletSnap = tx.get(walletRef)
                        val userSnap = tx.get(userRef)
                        val existingTxSnap = tx.get(txRef)
                        if (existingTxSnap.exists()) {
                            return@runTransaction
                        }
                        val currentMain = if (walletSnap.exists()) extractNumberField(walletSnap, "mainBalance", "balance", "walletBalance") else 0.0
                        val currentBonus = if (walletSnap.exists()) extractNumberField(walletSnap, "bonusBalance", "bonus") else 0.0
                        val currentWinning = if (walletSnap.exists()) extractNumberField(walletSnap, "winningBalance", "winnings", "won") else 0.0
                        val newMain = currentMain + feePaid
                        val syncedTotal = newMain + currentBonus + currentWinning

                        if (walletSnap.exists()) {
                            tx.update(walletRef, mapOf(
                                "mainBalance" to newMain,
                                "totalBalance" to syncedTotal,
                                "updatedAt" to FieldValue.serverTimestamp()
                            ))
                        } else {
                            tx.set(walletRef, mapOf(
                                "id" to userId,
                                "userId" to userId,
                                "mainBalance" to newMain,
                                "bonusBalance" to 0.0,
                                "winningBalance" to 0.0,
                                "totalBalance" to newMain,
                                "totalDeposited" to 0.0,
                                "totalWithdrawn" to 0.0,
                                "totalWon" to 0.0,
                                "updatedAt" to FieldValue.serverTimestamp()
                            ))
                        }

                        if (userSnap.exists()) {
                            tx.update(userRef, mapOf(
                                "mainBalance" to newMain,
                                "balance" to syncedTotal,
                                "walletBalance" to syncedTotal,
                                "updatedAt" to FieldValue.serverTimestamp()
                            ))
                        }

                        val txData = hashMapOf(
                            "userId" to userId,
                            "tournamentId" to tournament.id,
                            "type" to "MATCH_REFUND",
                            "category" to "match_refund",
                            "amount" to feePaid,
                            "balanceType" to "MAIN",
                            "title" to "Match Refund",
                            "description" to "Refund for cancelled match: ${tournament.title}",
                            "status" to "SUCCESS",
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                        tx.set(txRef, txData)
                    }.await()
                }
            }

            db.collection("tournaments").document(tournament.id).update(
                mapOf(
                    "status" to "cancelled",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // -------------------------------------------------------------
    // DYNAMIC CONTENT: SUPPORT ITEMS, SOCIAL CHANNELS, LEGAL POLICIES
    // -------------------------------------------------------------
    fun observeSupportItems(): Flow<List<SupportItem>> = callbackFlow {
        val listener = db.collection("supportItems")
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    Log.w("TournamentRepo", "supportItems listener err: ${err.message}")
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    try {
                        val data = doc.data ?: return@mapNotNull null
                        DynamicContentParser.parseSupportItem(doc.id, data)
                    } catch (e: Exception) {
                        Log.w("TournamentRepo", "supportItems parse err doc=${doc.id}: ${e.message}")
                        null
                    }
                }?.sortedWith(compareBy<SupportItem> { it.displayOrder }.thenBy { it.id }) ?: emptyList()
                trySend(list)
            }
        awaitClose { listener.remove() }
    }

    fun observeSocialChannels(): Flow<List<SocialChannel>> = callbackFlow {
        val listener = db.collection("socialChannels")
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    Log.w("TournamentRepo", "socialChannels listener err: ${err.message}")
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    try {
                        val data = doc.data ?: return@mapNotNull null
                        DynamicContentParser.parseSocialChannel(doc.id, data)
                    } catch (e: Exception) {
                        Log.w("TournamentRepo", "socialChannels parse err doc=${doc.id}: ${e.message}")
                        null
                    }
                }?.sortedWith(compareBy<SocialChannel> { it.displayOrder }.thenBy { it.id }) ?: emptyList()
                trySend(list)
            }
        awaitClose { listener.remove() }
    }

    fun observeLegalPolicies(): Flow<List<LegalPolicy>> = callbackFlow {
        val listener = db.collection("legalPolicies")
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    Log.w("TournamentRepo", "legalPolicies listener err: ${err.message}")
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    try {
                        val data = doc.data ?: return@mapNotNull null
                        DynamicContentParser.parseLegalPolicy(doc.id, data)
                    } catch (e: Exception) {
                        Log.w("TournamentRepo", "legalPolicies parse err doc=${doc.id}: ${e.message}")
                        null
                    }
                }?.sortedWith(compareBy<LegalPolicy> { it.displayOrder }.thenBy { it.id }) ?: emptyList()
                trySend(list)
            }
        awaitClose { listener.remove() }
    }

    suspend fun adminSaveSupportItem(item: SupportItem): Result<Unit> = runCatching {
        val col = db.collection("supportItems")
        val docRef = if (item.id.isBlank()) col.document() else col.document(item.id)
        val trimmedLogoUrl = item.logoUrl.trim()
        val effectiveIcon = item.icon.trim().ifBlank { item.actionType.trim().ifBlank { "support_agent" } }
        val effectiveLogoType = item.logoType.trim().ifBlank {
            if (trimmedLogoUrl.isNotBlank()) "custom" else "builtin"
        }
        val effectiveLogoKey = item.logoKey.trim().ifBlank { effectiveIcon }
        val data = hashMapOf(
            "id" to docRef.id,
            "title" to item.title,
            "description" to item.description,
            "icon" to effectiveIcon,
            "logoUrl" to trimmedLogoUrl,
            "logoType" to effectiveLogoType,
            "logoKey" to effectiveLogoKey,
            "buttonText" to item.buttonText,
            "actionType" to item.actionType,
            "actionValue" to item.actionValue,
            "enabled" to item.enabled,
            "displayOrder" to item.displayOrder,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (item.id.isBlank()) {
            data["createdAt"] = FieldValue.serverTimestamp()
        }
        docRef.set(data, com.google.firebase.firestore.SetOptions.merge()).await()
    }

    suspend fun adminDeleteSupportItem(itemId: String): Result<Unit> = runCatching {
        db.collection("supportItems").document(itemId).delete().await()
    }

    suspend fun adminSaveSocialChannel(channel: SocialChannel): Result<Unit> = runCatching {
        val col = db.collection("socialChannels")
        val docRef = if (channel.id.isBlank()) col.document() else col.document(channel.id)
        val trimmedLogoUrl = channel.logoUrl.trim()
        val effectivePlatform = channel.platform.trim()
        val effectiveIcon = channel.icon.trim().ifBlank { effectivePlatform }
        val effectiveLogoType = channel.logoType.trim().ifBlank {
            if (trimmedLogoUrl.isNotBlank()) "custom" else "builtin"
        }
        val effectiveLogoKey = channel.logoKey.trim().ifBlank { effectivePlatform.ifBlank { effectiveIcon } }
        val data = hashMapOf(
            "id" to docRef.id,
            "name" to channel.name,
            "description" to channel.description,
            "platform" to effectivePlatform,
            "icon" to effectiveIcon,
            "logoUrl" to trimmedLogoUrl,
            "logoType" to effectiveLogoType,
            "logoKey" to effectiveLogoKey,
            "buttonText" to channel.buttonText,
            "url" to channel.url,
            "enabled" to channel.enabled,
            "displayOrder" to channel.displayOrder,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (channel.id.isBlank()) {
            data["createdAt"] = FieldValue.serverTimestamp()
        }
        docRef.set(data, com.google.firebase.firestore.SetOptions.merge()).await()
    }

    suspend fun adminDeleteSocialChannel(channelId: String): Result<Unit> = runCatching {
        db.collection("socialChannels").document(channelId).delete().await()
    }

    suspend fun adminSaveLegalPolicy(policy: LegalPolicy): Result<Unit> = runCatching {
        val col = db.collection("legalPolicies")
        val docRef = if (policy.id.isBlank()) col.document() else col.document(policy.id)
        val trimmedLogoUrl = policy.logoUrl.trim()
        val effectiveIcon = policy.icon.trim().ifBlank { "gavel" }
        val effectiveLogoType = policy.logoType.trim().ifBlank {
            if (trimmedLogoUrl.isNotBlank()) "custom" else "builtin"
        }
        val effectiveLogoKey = policy.logoKey.trim().ifBlank { effectiveIcon }
        val data = hashMapOf(
            "id" to docRef.id,
            "title" to policy.title,
            "description" to policy.description,
            "icon" to effectiveIcon,
            "logoUrl" to trimmedLogoUrl,
            "logoType" to effectiveLogoType,
            "logoKey" to effectiveLogoKey,
            "content" to policy.content,
            "enabled" to policy.enabled,
            "displayOrder" to policy.displayOrder,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (policy.id.isBlank()) {
            data["createdAt"] = FieldValue.serverTimestamp()
        }
        docRef.set(data, com.google.firebase.firestore.SetOptions.merge()).await()
    }

    suspend fun adminDeleteLegalPolicy(policyId: String): Result<Unit> = runCatching {
        db.collection("legalPolicies").document(policyId).delete().await()
    }

    suspend fun adminUpdateSupportTicketStatus(ticketId: String, status: String, adminReply: String): Result<Unit> = runCatching {
        val currentAdmin = auth.currentUser ?: throw IllegalStateException("Admin authentication required.")
        val normalizedStatus = when (status.trim().uppercase(Locale.US).replace(' ', '_')) {
            "CLOSED", "CLOSE" -> "CLOSED"
            "RESOLVED" -> "RESOLVED"
            "IN_PROGRESS", "INPROGRESS", "ANSWERED" -> "IN_PROGRESS"
            else -> "OPEN"
        }
        val cleanReply = adminReply.trim().take(2000)
        val ticketRef = db.collection("support_tickets").document(ticketId)
        val existingSnap = ticketRef.get().await()
        val ownerUid = if (existingSnap.exists()) extractStringField(existingSnap, "userId", "uid") else ""

        val updates = mutableMapOf<String, Any>(
            "status" to normalizedStatus,
            "unreadByUser" to true,
            "unreadByAdmin" to false,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (cleanReply.isNotBlank()) {
            updates["adminReply"] = cleanReply
            updates["lastMessage"] = cleanReply
            updates["lastSenderRole"] = "ADMIN"
        }
        if (normalizedStatus == "CLOSED") {
            updates["closedAt"] = FieldValue.serverTimestamp()
            updates["closedBy"] = currentAdmin.email ?: currentAdmin.uid
        }

        val batch = db.batch()
        batch.update(ticketRef, updates)
        if (cleanReply.isNotBlank()) {
            val msgRef = ticketRef.collection("messages").document()
            batch.set(
                msgRef,
                hashMapOf(
                    "id" to msgRef.id,
                    "ticketId" to ticketId,
                    "senderId" to currentAdmin.uid,
                    "senderRole" to "ADMIN",
                    "senderName" to "Support Team",
                    "message" to cleanReply,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
        }
        batch.commit().await()

        if (ownerUid.isNotBlank()) {
            try {
                val statusMsg = if (normalizedStatus == "CLOSED") {
                    "Your support ticket #${ticketId.takeLast(6)} has been closed by Admin."
                } else {
                    "Your support ticket #${ticketId.takeLast(6)} status changed to $normalizedStatus."
                }
                db.collection("notifications").add(
                    hashMapOf(
                        "userId" to ownerUid,
                        "title" to if (normalizedStatus == "CLOSED") "Support Ticket Closed" else "Support Ticket Updated",
                        "message" to if (cleanReply.isNotBlank()) "$statusMsg Reply: ${cleanReply.take(100)}" else statusMsg,
                        "type" to "SUPPORT",
                        "targetScreen" to "profile",
                        "ticketId" to ticketId,
                        "read" to false,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } catch (notifErr: Exception) {
                Log.w("TournamentRepo", "Ticket status notification notice: ${notifErr.message}")
            }
        }
    }

    suspend fun seedDefaultContentIfEmpty() {
        try {
            val supportSnap = db.collection("supportItems").limit(1).get().await()
            if (supportSnap.isEmpty) {
                val defaults = listOf(
                    SupportItem(
                        title = "24/7 Live Support Chat",
                        description = "Instant responses from our Free Fire tournament moderators",
                        icon = "support_agent",
                        buttonText = "ONLINE",
                        actionType = "live_chat",
                        actionValue = "",
                        enabled = true,
                        displayOrder = 1
                    ),
                    SupportItem(
                        title = "Support Tickets",
                        description = "Submit queries regarding deposits, withdrawals or matches",
                        icon = "confirmation_number",
                        buttonText = "OPEN",
                        actionType = "ticket",
                        actionValue = "",
                        enabled = true,
                        displayOrder = 2
                    ),
                    SupportItem(
                        title = "WhatsApp Helpline",
                        description = "Chat directly with Moin Battle WhatsApp support team",
                        icon = "whatsapp",
                        buttonText = "CHAT",
                        actionType = "whatsapp",
                        actionValue = "+919876543210",
                        enabled = true,
                        displayOrder = 3
                    ),
                    SupportItem(
                        title = "Official Support Email",
                        description = "For sponsorships, partnership & tournament complaints",
                        icon = "email",
                        buttonText = "EMAIL",
                        actionType = "email",
                        actionValue = "support@moinbattle.com",
                        enabled = true,
                        displayOrder = 4
                    )
                )
                for (item in defaults) {
                    adminSaveSupportItem(item)
                }
            }

            val socialSnap = db.collection("socialChannels").limit(1).get().await()
            if (socialSnap.isEmpty) {
                val defaultSocials = listOf(
                    SocialChannel(
                        name = "Telegram Official Channel",
                        description = "Daily custom room passwords, live updates & giveaways",
                        platform = "telegram",
                        icon = "telegram",
                        buttonText = "JOIN",
                        url = "https://t.me/moinbattle",
                        enabled = true,
                        displayOrder = 1
                    ),
                    SocialChannel(
                        name = "YouTube Gaming Channel",
                        description = "Watch Free Fire live match streaming, highlights & top kills",
                        platform = "youtube",
                        icon = "youtube",
                        buttonText = "WATCH",
                        url = "https://youtube.com/@moinbattle",
                        enabled = true,
                        displayOrder = 2
                    ),
                    SocialChannel(
                        name = "Instagram Official Page",
                        description = "Match schedules, winner shoutouts & community tournaments",
                        platform = "instagram",
                        icon = "instagram",
                        buttonText = "FOLLOW",
                        url = "https://instagram.com/moinbattle",
                        enabled = true,
                        displayOrder = 3
                    )
                )
                for (s in defaultSocials) {
                    adminSaveSocialChannel(s)
                }
            }

            val legalSnap = db.collection("legalPolicies").limit(1).get().await()
            if (legalSnap.isEmpty) {
                val defaultPolicies = listOf(
                    LegalPolicy(
                        title = "Fair Play & Anti-Cheat Rules",
                        description = "Strict zero tolerance policy on hacks, scripts & modded APKs",
                        icon = "shield",
                        content = "1. ZERO TOLERANCE ON CHEATING\nAny player found using scripts, config files, headshot hacks, wallhacks, or modified Free Fire APKs will face immediate permanent ban from Moin Battle with complete forfeiture of wallet balances.\n\n2. DEVICE & EMULATOR POLICY\nOnly genuine Android and iOS mobile devices are permitted in standard mobile tournaments. PC/Emulators (Bluestacks, LDPlayer, Gameloop) are strictly prohibited unless the match title explicitly designates an Emulator lobby.\n\n3. SCREENSHOT & KILL PROOF REQUIREMENT\nPlayers claiming per-kill rewards must upload clean, uncropped end-game score screenshots showing kills and Free Fire UID within 30 minutes of match completion.",
                        enabled = true,
                        displayOrder = 1
                    ),
                    LegalPolicy(
                        title = "Terms & Conditions",
                        description = "User agreement, account safety & tournament participation guidelines",
                        icon = "gavel",
                        content = "1. ACCEPTANCE OF TERMS\nBy registering on Moin Battle, you agree to comply with all rules and terms outlined herein.\n\n2. ACCURATE REGISTRATION\nPlayers must enter their exact Free Fire in-game name and UID. Prizes will only be credited to verified participating accounts.\n\n3. ROOM CREDENTIALS\nRoom ID and Password are confidential and shared 15 minutes before match start exclusively with registered players. Sharing credentials with unauthorized third parties will result in account suspension.",
                        enabled = true,
                        displayOrder = 2
                    ),
                    LegalPolicy(
                        title = "Refund & Cancellation Policy",
                        description = "Match cancellation, server downtime & payment refund terms",
                        icon = "restore",
                        content = "1. TOURNAMENT CANCELLATION\nIf a tournament is cancelled by administration due to technical issues, game updates, or insufficient participants, 100% of the entry fee is automatically refunded to players' wallets immediately.\n\n2. USER DISCONNECTION\nMoin Battle is not liable for individual player network disconnections, device battery depletion, or personal Free Fire app crashes during a live match.\n\n3. WITHDRAWAL REFUNDS\nIf a withdrawal is rejected due to invalid bank account numbers or inactive UPI IDs, the entire requested amount is automatically restored to the user's winning balance.",
                        enabled = true,
                        displayOrder = 3
                    ),
                    LegalPolicy(
                        title = "18+ Responsible Gaming Notice",
                        description = "Age verification, financial discipline & responsible esports advisory",
                        icon = "warning",
                        content = "1. AGE RESTRICTION (18+)\nMoin Battle esports tournaments with paid entry fees are strictly intended for participants aged 18 years and older.\n\n2. SKILL-BASED ESPORTS\nTournaments on Moin Battle are pure games of skill requiring gaming strategy, reflexes, and gunplay mastery in Garena Free Fire.\n\n3. FINANCIAL DISCIPLINE\nPlay responsibly. Do not participate with funds you cannot afford to lose. Set personal limits on deposits and play time.",
                        enabled = true,
                        displayOrder = 4
                    ),
                    LegalPolicy(
                        title = "Help & Support Contact Desk",
                        description = "Operating hours, grievance redressal & contact details",
                        icon = "support",
                        content = "1. 24/7 ONLINE DESK\nOur tournament moderation desk is active 24/7 for match room issues, kill verification, and deposit/withdrawal support.\n\n2. RESOLUTION TIMELINE\n- Deposit verifications: 5 - 15 minutes\n- Withdrawals (IMPS / UPI): 10 minutes - 2 hours\n- Support tickets: Under 2 hours response time\n\n3. OFFICIAL ESCALATION EMAIL\nEmail: support@moinbattle.com",
                        enabled = true,
                        displayOrder = 5
                    )
                )
                for (p in defaultPolicies) {
                    adminSaveLegalPolicy(p)
                }
            }
        } catch (e: Exception) {
            Log.w("TournamentRepo", "seedDefaultContentIfEmpty note: ${e.message}")
        }
    }

    // ==================== HOME SLIDERS / BANNERS (REALTIME SYNC: /sliders + /banners + /appSettings/sliders) ====================

    private fun parseBooleanFlexible(raw: Any?, defaultValue: Boolean): Boolean {
        return when (raw) {
            is Boolean -> raw
            is Number -> raw.toInt() != 0
            is String -> {
                val trimmed = raw.trim().lowercase()
                when (trimmed) {
                    "true", "1", "yes", "active", "enabled", "published", "live", "visible" -> true
                    "false", "0", "no", "inactive", "disabled", "unpublished", "hidden", "archived" -> false
                    else -> defaultValue
                }
            }
            else -> defaultValue
        }
    }

    private fun parseIntFlexible(raw: Any?, defaultValue: Int = 0): Int {
        return when (raw) {
            is Number -> raw.toInt()
            is String -> raw.trim().toDoubleOrNull()?.toInt() ?: defaultValue
            else -> defaultValue
        }
    }

    private fun parseTimestampFlexible(raw: Any?): Timestamp? {
        return when (raw) {
            is Timestamp -> raw
            is java.util.Date -> Timestamp(raw)
            is Number -> {
                val n = raw.toLong()
                if (n <= 0L) null
                else if (n > 10_000_000_000L) Timestamp(java.util.Date(n))
                else Timestamp(n, 0)
            }
            is Map<*, *> -> {
                val sec = (raw["seconds"] as? Number)?.toLong()
                    ?: (raw["_seconds"] as? Number)?.toLong()
                val nano = (raw["nanoseconds"] as? Number)?.toInt()
                    ?: (raw["_nanoseconds"] as? Number)?.toInt()
                    ?: 0
                if (sec != null && sec > 0L) Timestamp(sec, nano) else null
            }
            else -> null
        }
    }

    private fun parseSliderFromMap(docId: String, data: Map<String, Any?>): SliderBanner? {
        return try {
            val rawUrl = listOf(
                "imageUrl", "image_url", "bannerUrl", "banner_url", "sliderUrl", "slider_url",
                "url", "image", "photoUrl", "src", "downloadUrl", "storagePath", "imagePath", "path"
            ).firstNotNullOfOrNull { key ->
                (data[key] as? String)?.trim()?.takeIf { it.isNotBlank() }
            } ?: ""

            val resolvedUrl = SliderImageUrlValidator.resolveStorageHttpUrl(rawUrl)
            if (resolvedUrl.isBlank()) {
                Log.w("MOIN_SLIDER", "Skipped slider doc $docId: empty imageUrl")
                return null
            }

            val title = listOf("title", "heading", "name", "label")
                .firstNotNullOfOrNull { key -> (data[key] as? String)?.trim() }
                ?: ""

            val subtitle = listOf("subtitle", "subTitle", "sub_title", "description", "caption", "text")
                .firstNotNullOfOrNull { key -> (data[key] as? String)?.trim() }
                ?: ""

            val link = listOf(
                "link", "linkUrl", "link_url", "action", "actionUrl", "action_url",
                "targetUrl", "target_url", "redirectUrl", "redirect_url", "clickUrl", "click_url",
                "bannerLink", "banner_link", "externalLink", "external_link",
                "targetScreen", "deeplink", "deepLink", "href"
            ).firstNotNullOfOrNull { key ->
                (data[key] as? String)?.trim()?.takeIf { it.isNotBlank() }
            } ?: ""

            val activeRaw = listOf("isActive", "is_active", "active", "enabled", "visible", "isPublished", "status")
                .firstNotNullOfOrNull { key -> if (data.containsKey(key)) data[key] else null }
            // Default to true if Admin Web Panel omitted the active boolean when creating a new banner
            val isActive = parseBooleanFlexible(activeRaw, defaultValue = true)

            val sortRaw = listOf("sortOrder", "sort_order", "order", "displayOrder", "priority", "index", "position")
                .firstNotNullOfOrNull { key -> if (data.containsKey(key)) data[key] else null }
            val sortOrder = parseIntFlexible(sortRaw, defaultValue = 0)

            val createdAt = parseTimestampFlexible(data["createdAt"] ?: data["created_at"])
            val updatedAt = parseTimestampFlexible(data["updatedAt"] ?: data["updated_at"]) ?: createdAt

            SliderBanner(
                id = docId.ifBlank { resolvedUrl.hashCode().toUInt().toString(16) },
                imageUrl = resolvedUrl,
                title = title,
                subtitle = subtitle,
                link = link,
                isActive = isActive,
                sortOrder = sortOrder,
                createdAt = createdAt,
                updatedAt = updatedAt
            )
        } catch (t: Throwable) {
            Log.w("MOIN_SLIDER", "parseSliderFromMap skipped doc $docId: ${t.message}")
            null
        }
    }

    private fun parseSliderDocument(doc: DocumentSnapshot): SliderBanner? {
        if (!doc.exists()) return null
        val data = doc.data ?: return null
        return parseSliderFromMap(doc.id, data)
    }

    /**
     * Extracts sliders stored inside `/appSettings/sliders` or `/appSettings/global`
     * (supports `sliders` / `banners` / `items` as either a Map<id, Map> or List<Map or String>,
     * as well as single `sliderImageUrl` / `bannerUrl` fields).
     */
    @Suppress("UNCHECKED_CAST")
    private fun extractSlidersFromSettingsDoc(doc: DocumentSnapshot?): List<SliderBanner> {
        if (doc == null || !doc.exists()) return emptyList()
        val data = doc.data ?: return emptyList()
        val results = mutableListOf<SliderBanner>()

        val containerKeys = listOf("sliders", "banners", "homeSliders", "home_sliders", "sliderList", "items")
        for (key in containerKeys) {
            when (val container = data[key]) {
                is Map<*, *> -> {
                    for ((k, v) in container) {
                        val entryId = (k as? String)?.trim().orEmpty()
                        val entryMap = v as? Map<String, Any?> ?: continue
                        val resolvedId = (entryMap["id"] as? String)?.trim()?.takeIf { it.isNotBlank() } ?: entryId
                        parseSliderFromMap(resolvedId, entryMap)?.let { results.add(it) }
                    }
                }
                is List<*> -> {
                    container.forEachIndexed { idx, item ->
                        when (item) {
                            is Map<*, *> -> {
                                val entryMap = item as? Map<String, Any?> ?: return@forEachIndexed
                                val resolvedId = (entryMap["id"] as? String)?.trim()?.takeIf { it.isNotBlank() }
                                    ?: "settings_${doc.id}_$idx"
                                parseSliderFromMap(resolvedId, entryMap)?.let { results.add(it) }
                            }
                            is String -> {
                                val resolvedUrl = SliderImageUrlValidator.resolveStorageHttpUrl(item)
                                if (SliderImageUrlValidator.isValidRemoteImageUrl(resolvedUrl)) {
                                    results.add(
                                        SliderBanner(
                                            id = "settings_${doc.id}_$idx",
                                            imageUrl = resolvedUrl,
                                            isActive = true,
                                            sortOrder = idx
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Also check if the document itself is a single slider doc or has a top-level bannerUrl/sliderUrl
        if (results.isEmpty() && doc.id != "global") {
            parseSliderFromMap(doc.id, data)?.let { results.add(it) }
        } else if (doc.id == "global") {
            val singleBannerUrl = listOf("bannerUrl", "banner_url", "sliderUrl", "slider_url", "homeBannerUrl")
                .firstNotNullOfOrNull { k -> (data[k] as? String)?.trim()?.takeIf { it.isNotBlank() } }
            if (!singleBannerUrl.isNullOrBlank()) {
                val resolvedUrl = SliderImageUrlValidator.resolveStorageHttpUrl(singleBannerUrl)
                if (SliderImageUrlValidator.isValidRemoteImageUrl(resolvedUrl)) {
                    results.add(
                        SliderBanner(
                            id = "global_banner",
                            imageUrl = resolvedUrl,
                            title = (data["bannerTitle"] as? String)?.trim().orEmpty(),
                            subtitle = (data["bannerSubtitle"] as? String)?.trim().orEmpty(),
                            link = (data["bannerLink"] as? String)?.trim().orEmpty(),
                            isActive = parseBooleanFlexible(data["bannerActive"], true),
                            sortOrder = 0,
                            updatedAt = parseTimestampFlexible(data["updatedAt"])
                        )
                    )
                }
            }
        }

        return results
    }

    private fun mergeSliderLists(vararg sources: List<SliderBanner>): List<SliderBanner> {
        val mergedById = LinkedHashMap<String, SliderBanner>()
        for (source in sources) {
            for (slider in source) {
                val key = slider.id.trim().ifBlank { slider.imageUrl }
                val existing = mergedById[key]
                if (existing == null || slider.updatedAtMillis >= existing.updatedAtMillis) {
                    mergedById[key] = slider
                }
            }
        }
        return mergedById.values.toList()
    }

    /**
     * Real-time Firestore listener for active Home sliders (`isActive == true`, sorted by `sortOrder`).
     * Synchronizes in real time across `/sliders`, `/banners`, `/appSettings/sliders`, and `/appSettings/global`
     * with automatic query fallback so that sliders uploaded from the Admin Web Panel or in-app Admin Panel
     * appear immediately without app restart and without `PERMISSION_DENIED` errors.
     */
    fun observeActiveSliders(): Flow<List<SliderBanner>> = callbackFlow {
        if (auth.currentUser == null) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }

        var slidersCollectionItems: List<SliderBanner> = emptyList()
        var bannersCollectionItems: List<SliderBanner> = emptyList()
        var settingsSlidersItems: List<SliderBanner> = emptyList()
        var globalSettingsItems: List<SliderBanner> = emptyList()

        fun emitMergedActive() {
            val combined = mergeSliderLists(
                slidersCollectionItems,
                bannersCollectionItems,
                settingsSlidersItems,
                globalSettingsItems
            )
            val activeList = SliderImageUrlValidator.filterActiveForHome(combined)
            trySend(activeList)
        }

        var primarySlidersListener: com.google.firebase.firestore.ListenerRegistration? = null
        var fallbackSlidersListener: com.google.firebase.firestore.ListenerRegistration? = null

        fun attachFallbackActiveQuery() {
            if (fallbackSlidersListener != null) return
            fallbackSlidersListener = db.collection(SliderImageUrlValidator.SLIDERS_COLLECTION)
                .whereEqualTo("isActive", true)
                .addSnapshotListener { snap, err ->
                    if (err != null) {
                        Log.w("MOIN_SLIDER", "sliders active query fallback note: ${err.message}")
                        emitMergedActive()
                        return@addSnapshotListener
                    }
                    if (snap != null) {
                        slidersCollectionItems = snap.documents.mapNotNull { parseSliderDocument(it) }
                        emitMergedActive()
                    }
                }
        }

        // 1. Primary /sliders collection listener (reads all docs so active/enabled/isActive aliases all work;
        // falls back to whereEqualTo("isActive", true) if rules require the filter)
        primarySlidersListener = db.collection(SliderImageUrlValidator.SLIDERS_COLLECTION)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.i("MOIN_SLIDER", "Switching /sliders listener to isActive filtered query: ${error.message}")
                    attachFallbackActiveQuery()
                    emitMergedActive()
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    slidersCollectionItems = snapshot.documents.mapNotNull { parseSliderDocument(it) }
                    emitMergedActive()
                }
            }

        // 2. Secondary /banners collection listener (in case Admin Web Panel saves to "banners")
        val bannersListener = db.collection(SliderImageUrlValidator.BANNERS_COLLECTION)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    // Silently ignore if /banners is unused or restricted
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    bannersCollectionItems = snapshot.documents.mapNotNull { parseSliderDocument(it) }
                    emitMergedActive()
                }
            }

        // 3. Always-readable /appSettings/sliders mirror document (permitted by match /appSettings/{settingId})
        val settingsSlidersListener = db.collection(SliderImageUrlValidator.APP_SETTINGS_COLLECTION)
            .document(SliderImageUrlValidator.APP_SETTINGS_SLIDERS_DOC)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("MOIN_SLIDER", "appSettings/sliders listener note: ${error.message}")
                    return@addSnapshotListener
                }
                settingsSlidersItems = extractSlidersFromSettingsDoc(snapshot)
                emitMergedActive()
            }

        // 4. /appSettings/global document (if Admin Web Panel stores sliders/banners inside appSettings/global)
        val globalSettingsListener = db.collection(SliderImageUrlValidator.APP_SETTINGS_COLLECTION)
            .document("global")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    return@addSnapshotListener
                }
                globalSettingsItems = extractSlidersFromSettingsDoc(snapshot)
                emitMergedActive()
            }

        awaitClose {
            primarySlidersListener?.remove()
            fallbackSlidersListener?.remove()
            bannersListener.remove()
            settingsSlidersListener.remove()
            globalSettingsListener.remove()
        }
    }

    /**
     * Forces a fresh server fetch of active sliders (used during manual Home pull-to-refresh).
     */
    suspend fun fetchActiveSlidersFromServer(): Result<List<SliderBanner>> {
        if (auth.currentUser == null) return Result.success(emptyList())
        return try {
            val fromSliders = try {
                db.collection(SliderImageUrlValidator.SLIDERS_COLLECTION)
                    .get(Source.SERVER)
                    .await()
                    .documents
                    .mapNotNull { parseSliderDocument(it) }
            } catch (_: Exception) {
                try {
                    db.collection(SliderImageUrlValidator.SLIDERS_COLLECTION)
                        .whereEqualTo("isActive", true)
                        .get(Source.SERVER)
                        .await()
                        .documents
                        .mapNotNull { parseSliderDocument(it) }
                } catch (_: Exception) {
                    emptyList()
                }
            }

            val fromBanners = try {
                db.collection(SliderImageUrlValidator.BANNERS_COLLECTION)
                    .get(Source.SERVER)
                    .await()
                    .documents
                    .mapNotNull { parseSliderDocument(it) }
            } catch (_: Exception) {
                emptyList()
            }

            val fromSettingsSliders = try {
                val doc = db.collection(SliderImageUrlValidator.APP_SETTINGS_COLLECTION)
                    .document(SliderImageUrlValidator.APP_SETTINGS_SLIDERS_DOC)
                    .get(Source.SERVER)
                    .await()
                extractSlidersFromSettingsDoc(doc)
            } catch (_: Exception) {
                emptyList()
            }

            val fromGlobalSettings = try {
                val doc = db.collection(SliderImageUrlValidator.APP_SETTINGS_COLLECTION)
                    .document("global")
                    .get(Source.SERVER)
                    .await()
                extractSlidersFromSettingsDoc(doc)
            } catch (_: Exception) {
                emptyList()
            }

            val merged = mergeSliderLists(fromSliders, fromBanners, fromSettingsSliders, fromGlobalSettings)
            val activeList = SliderImageUrlValidator.filterActiveForHome(merged)
            Result.success(activeList)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (e: Exception) {
            Log.w("MOIN_SLIDER", "fetchActiveSlidersFromServer warning: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Real-time Firestore listener for ALL sliders (active + inactive) used in Admin Panel.
     */
    fun observeAllSliders(): Flow<List<SliderBanner>> = callbackFlow {
        if (auth.currentUser == null) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }

        var slidersCollectionItems: List<SliderBanner> = emptyList()
        var bannersCollectionItems: List<SliderBanner> = emptyList()
        var settingsSlidersItems: List<SliderBanner> = emptyList()

        fun emitAllSorted() {
            val allList = mergeSliderLists(slidersCollectionItems, bannersCollectionItems, settingsSlidersItems)
                .sortedWith(
                    compareBy<SliderBanner> { it.sortOrder }
                        .thenByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                        .thenBy { it.id }
                )
            trySend(allList)
        }

        val slidersListener = db.collection(SliderImageUrlValidator.SLIDERS_COLLECTION)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("MOIN_SLIDER", "observeAllSliders /sliders note: ${error.message}")
                    emitAllSorted()
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    slidersCollectionItems = snapshot.documents.mapNotNull { parseSliderDocument(it) }
                    emitAllSorted()
                }
            }

        val bannersListener = db.collection(SliderImageUrlValidator.BANNERS_COLLECTION)
            .addSnapshotListener { snapshot, error ->
                if (error != null) return@addSnapshotListener
                if (snapshot != null) {
                    bannersCollectionItems = snapshot.documents.mapNotNull { parseSliderDocument(it) }
                    emitAllSorted()
                }
            }

        val settingsSlidersListener = db.collection(SliderImageUrlValidator.APP_SETTINGS_COLLECTION)
            .document(SliderImageUrlValidator.APP_SETTINGS_SLIDERS_DOC)
            .addSnapshotListener { snapshot, error ->
                if (error != null) return@addSnapshotListener
                settingsSlidersItems = extractSlidersFromSettingsDoc(snapshot)
                emitAllSorted()
            }

        awaitClose {
            slidersListener.remove()
            bannersListener.remove()
            settingsSlidersListener.remove()
        }
    }

    fun generateNewSliderId(): String {
        return db.collection(SliderImageUrlValidator.SLIDERS_COLLECTION).document().id
    }

    /**
     * Uploads slider image bytes to Firebase Storage at `sliders/{sliderId}/image` and returns
     * the real Firebase Storage HTTPS download URL (never a local/blob/data URI).
     */
    suspend fun uploadSliderImage(
        sliderId: String,
        imageBytes: ByteArray,
        contentType: String = "image/jpeg"
    ): Result<String> {
        return try {
            requireUserId()
            val cleanId = sliderId.trim()
            if (cleanId.isBlank()) {
                return Result.failure(IllegalArgumentException("Slider ID cannot be empty."))
            }
            if (imageBytes.isEmpty()) {
                return Result.failure(IllegalArgumentException("Please select a valid banner image."))
            }
            val storagePath = "${SliderImageUrlValidator.SLIDERS_COLLECTION}/$cleanId/image"
            val ref = storage.reference.child(storagePath)
            val metadata = com.google.firebase.storage.StorageMetadata.Builder()
                .setContentType(contentType.ifBlank { "image/jpeg" })
                .setCacheControl("public, max-age=3600")
                .build()
            ref.putBytes(imageBytes, metadata).await()
            val downloadUrl = ref.downloadUrl.await().toString()
            if (!SliderImageUrlValidator.isValidRemoteImageUrl(downloadUrl)) {
                return Result.failure(IllegalStateException("Firebase Storage returned an invalid image URL."))
            }
            Log.i("MOIN_SLIDER", "Slider image uploaded to Storage ($storagePath): $downloadUrl")
            Result.success(downloadUrl)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (e: Exception) {
            val refId = com.example.error.CrashReporter.recordNonFatal(
                throwable = e,
                screen = "ADMIN_SLIDER",
                action = "UPLOAD_SLIDER_IMAGE",
                audience = com.example.error.ErrorAudience.ADMIN
            )
            Result.failure(
                Exception(
                    com.example.error.ErrorSanitizer.sanitizeForAdmin(
                        throwable = e,
                        fallback = "Failed to upload slider image. Please try again.",
                        refId = refId
                    ),
                    e
                )
            )
        }
    }

    /**
     * Creates or updates a slider document in Firestore `/sliders/{sliderId}` AND mirrors it into
     * `/appSettings/sliders` so that active sliders synchronize in real time across Admin and User App.
     */
    suspend fun saveSlider(slider: SliderBanner): Result<SliderBanner> {
        return try {
            requireUserId()
            val cleanUrl = SliderImageUrlValidator.resolveStorageHttpUrl(slider.imageUrl)
            if (!SliderImageUrlValidator.isValidRemoteImageUrl(cleanUrl)) {
                return Result.failure(IllegalArgumentException("A valid Firebase Storage HTTPS image URL is required."))
            }
            val docId = slider.id.trim().ifBlank { generateNewSliderId() }
            val docRef = db.collection(SliderImageUrlValidator.SLIDERS_COLLECTION).document(docId)
            val existingSnap = try {
                docRef.get().await()
            } catch (_: Exception) {
                null
            }
            val isUpdate = existingSnap?.exists() == true

            val payload = hashMapOf<String, Any>(
                "id" to docId,
                "imageUrl" to cleanUrl,
                "title" to slider.title.trim(),
                "subtitle" to slider.subtitle.trim(),
                "link" to slider.link.trim(),
                "isActive" to slider.isActive,
                "active" to slider.isActive,
                "sortOrder" to slider.sortOrder,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!isUpdate) {
                payload["createdAt"] = FieldValue.serverTimestamp()
            }

            var wrotePrimary = false
            var primaryError: Exception? = null
            try {
                if (isUpdate) {
                    docRef.set(payload, SetOptions.merge()).await()
                } else {
                    docRef.set(payload).await()
                }
                wrotePrimary = true
            } catch (e: Exception) {
                primaryError = e
                Log.w("MOIN_SLIDER", "Primary /sliders/$docId write note, mirroring to /appSettings/sliders: ${e.message}")
            }

            // Mirror to /appSettings/sliders for guaranteed realtime availability on all rule versions
            var wroteMirror = false
            try {
                val mirrorEntry = hashMapOf<String, Any>(
                    "id" to docId,
                    "imageUrl" to cleanUrl,
                    "title" to slider.title.trim(),
                    "subtitle" to slider.subtitle.trim(),
                    "link" to slider.link.trim(),
                    "isActive" to slider.isActive,
                    "active" to slider.isActive,
                    "sortOrder" to slider.sortOrder,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (!isUpdate) {
                    mirrorEntry["createdAt"] = FieldValue.serverTimestamp()
                }
                db.collection(SliderImageUrlValidator.APP_SETTINGS_COLLECTION)
                    .document(SliderImageUrlValidator.APP_SETTINGS_SLIDERS_DOC)
                    .set(
                        mapOf(
                            "sliders" to mapOf(docId to mirrorEntry),
                            "updatedAt" to FieldValue.serverTimestamp()
                        ),
                        SetOptions.merge()
                    )
                    .await()
                wroteMirror = true
            } catch (e: Exception) {
                Log.w("MOIN_SLIDER", "Mirror /appSettings/sliders write note: ${e.message}")
            }

            if (!wrotePrimary && !wroteMirror) {
                throw (primaryError ?: Exception("Failed to write slider document to Firestore."))
            }

            Result.success(
                slider.copy(
                    id = docId,
                    imageUrl = cleanUrl,
                    title = slider.title.trim(),
                    subtitle = slider.subtitle.trim(),
                    link = slider.link.trim()
                )
            )
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (e: Exception) {
            val refId = com.example.error.CrashReporter.recordNonFatal(
                throwable = e,
                screen = "ADMIN_SLIDER",
                action = "SAVE_SLIDER",
                audience = com.example.error.ErrorAudience.ADMIN
            )
            Result.failure(
                Exception(
                    com.example.error.ErrorSanitizer.sanitizeForAdmin(
                        throwable = e,
                        fallback = "Failed to save slider. Please try again.",
                        refId = refId
                    ),
                    e
                )
            )
        }
    }

    suspend fun toggleSliderActive(sliderId: String, isActive: Boolean): Result<Unit> {
        return try {
            requireUserId()
            val cleanId = sliderId.trim()
            if (cleanId.isBlank()) return Result.failure(IllegalArgumentException("Invalid slider ID"))

            var updatedPrimary = false
            var primaryError: Exception? = null
            try {
                db.collection(SliderImageUrlValidator.SLIDERS_COLLECTION)
                    .document(cleanId)
                    .update(
                        mapOf(
                            "isActive" to isActive,
                            "active" to isActive,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    .await()
                updatedPrimary = true
            } catch (e: Exception) {
                primaryError = e
            }

            var updatedMirror = false
            try {
                db.collection(SliderImageUrlValidator.APP_SETTINGS_COLLECTION)
                    .document(SliderImageUrlValidator.APP_SETTINGS_SLIDERS_DOC)
                    .set(
                        mapOf(
                            "sliders" to mapOf(
                                cleanId to mapOf(
                                    "id" to cleanId,
                                    "isActive" to isActive,
                                    "active" to isActive,
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            ),
                            "updatedAt" to FieldValue.serverTimestamp()
                        ),
                        SetOptions.merge()
                    )
                    .await()
                updatedMirror = true
            } catch (_: Exception) {}

            if (!updatedPrimary && !updatedMirror) {
                throw (primaryError ?: Exception("Failed to toggle slider active state."))
            }
            Result.success(Unit)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteSlider(sliderId: String): Result<Unit> {
        return try {
            requireUserId()
            val cleanId = sliderId.trim()
            if (cleanId.isBlank()) return Result.failure(IllegalArgumentException("Invalid slider ID"))

            var deletedPrimary = false
            var primaryError: Exception? = null
            try {
                db.collection(SliderImageUrlValidator.SLIDERS_COLLECTION)
                    .document(cleanId)
                    .delete()
                    .await()
                deletedPrimary = true
            } catch (e: Exception) {
                primaryError = e
            }

            var deletedMirror = false
            try {
                db.collection(SliderImageUrlValidator.APP_SETTINGS_COLLECTION)
                    .document(SliderImageUrlValidator.APP_SETTINGS_SLIDERS_DOC)
                    .update(
                        mapOf(
                            "sliders.$cleanId" to FieldValue.delete(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    .await()
                deletedMirror = true
            } catch (_: Exception) {}

            // Best-effort cleanup of the uploaded Storage object
            try {
                storage.reference
                    .child("${SliderImageUrlValidator.SLIDERS_COLLECTION}/$cleanId/image")
                    .delete()
                    .await()
            } catch (_: Throwable) {
                // Ignore if image lived at a custom URL or was already removed
            }

            if (!deletedPrimary && !deletedMirror) {
                throw (primaryError ?: Exception("Failed to delete slider."))
            }
            Result.success(Unit)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        private val STRICT_PROMO_REWARD_KEYS = listOf(
            "rewardAmount", "bonusAmount", "amount", "reward",
            "value", "bonus", "cashAmount", "discountAmount"
        )
        private val STRICT_PROMO_USAGE_LIMIT_KEYS = listOf(
            "userLimit", "usageLimit", "maxUses", "maxRedemptions",
            "maxLimit", "totalLimit", "limit"
        )
        private val STRICT_PROMO_USED_COUNT_KEYS = listOf(
            "redemptionCount", "usedCount", "usageCount", "redeemedCount"
        )
        private val STRICT_PROMO_PER_USER_LIMIT_KEYS = listOf(
            "perUserLimit", "maxUsesPerUser", "userMaxUses"
        )
        private val STRICT_PROMO_USER_LIST_KEYS = listOf(
            "usedByUsers", "usedBy", "redeemedBy", "redeemedUsers"
        )
        private val STRICT_PROMO_DISABLED_STATUSES = setOf(
            "disabled", "inactive", "paused", "expired", "revoked"
        )
        private val STRICT_RULE_BLOCKED_STATUSES = setOf(
            "blocked", "BLOCKED", "Blocked", "suspended", "SUSPENDED", "banned", "BANNED"
        )
        private val STRICT_RULE_TEST_TYPES = setOf(
            "TEST", "test", "TEST_USER", "test_user", "DEMO", "demo", "SANDBOX", "sandbox"
        )
        private val STRICT_RULE_TEST_ROLES = setOf(
            "test", "TEST", "test_user", "TEST_USER", "tester", "demo"
        )

        internal fun isStrictRuleBlockedUserData(data: Map<String, Any?>): Boolean {
            if (data["isBlocked"] == true) return true
            val accountStatus = data["accountStatus"] as? String
            if (accountStatus != null && accountStatus in STRICT_RULE_BLOCKED_STATUSES) return true
            val status = data["status"] as? String
            return status != null && status in STRICT_RULE_BLOCKED_STATUSES
        }

        internal fun isStrictRuleTestUserData(data: Map<String, Any?>): Boolean {
            if (data["isTestUser"] == true || data["testUser"] == true) return true
            val accountType = data["accountType"] as? String
            if (accountType != null && accountType in STRICT_RULE_TEST_TYPES) return true
            val userType = data["userType"] as? String
            if (userType != null && userType in STRICT_RULE_TEST_TYPES) return true
            val role = data["role"] as? String
            return role != null && role in STRICT_RULE_TEST_ROLES
        }

        internal fun extractStrictRulePromoReward(data: Map<String, Any?>): Double {
            for (key in STRICT_PROMO_REWARD_KEYS) {
                val raw = data[key]
                if (raw is Number && raw.toDouble() > 0.0) {
                    return raw.toDouble()
                }
            }
            for (key in listOf("rewardAmount", "bonusAmount", "amount", "reward")) {
                val raw = data[key]
                if (raw is String) {
                    val cleaned = raw.lowercase(Locale.US)
                        .replace("₹", "")
                        .replace("rs.", "")
                        .replace("rs", "")
                        .replace("inr", "")
                        .replace("/-", "")
                        .replace(",", "")
                        .replace(Regex("\\s+"), "")
                        .trim()
                    val parsed = cleaned.toDoubleOrNull()
                    if (parsed != null && parsed > 0.0) {
                        return parsed
                    }
                }
            }
            return 0.0
        }

        internal fun isStrictRulePromoEnabled(data: Map<String, Any?>): Boolean {
            if (data["enabled"] != null && data["enabled"] != true) return false
            if (data["isActive"] != null && data["isActive"] != true) return false
            if (data["active"] != null && data["active"] != true) return false
            if (data["disabled"] != null && data["disabled"] != false) return false
            if (data["isDisabled"] != null && data["isDisabled"] != false) return false
            val status = data["status"]
            if (status is String && status.trim().lowercase(Locale.US) in STRICT_PROMO_DISABLED_STATUSES) {
                return false
            }
            return true
        }

        internal fun extractStrictRulePromoUsageLimit(data: Map<String, Any?>): Double {
            for (key in STRICT_PROMO_USAGE_LIMIT_KEYS) {
                val raw = data[key]
                if (raw is Number && raw.toDouble() > 0.0) {
                    return raw.toDouble()
                }
            }
            return 0.0
        }

        internal fun extractStrictRulePromoUsedCount(data: Map<String, Any?>): Double {
            val c1 = (data["redemptionCount"] as? Number)?.toDouble() ?: 0.0
            val c2 = (data["usedCount"] as? Number)?.toDouble() ?: 0.0
            val c3 = (data["usageCount"] as? Number)?.toDouble() ?: 0.0
            val c4 = (data["redeemedCount"] as? Number)?.toDouble() ?: 0.0
            return maxOf(c1, c2, c3, c4)
        }

        internal fun extractStrictRulePromoPerUserLimit(data: Map<String, Any?>): Int {
            for (key in STRICT_PROMO_PER_USER_LIMIT_KEYS) {
                val raw = data[key]
                if (raw is Number && raw.toDouble() > 0.0) {
                    return raw.toInt()
                }
            }
            return 1
        }

        internal fun computeStrictRuleExistingBalanceSum(data: Map<String, Any?>): Double {
            return ((data["mainBalance"] as? Number)?.toDouble() ?: 0.0) +
                ((data["bonusBalance"] as? Number)?.toDouble() ?: 0.0) +
                ((data["winningBalance"] as? Number)?.toDouble() ?: 0.0) +
                ((data["winnings"] as? Number)?.toDouble() ?: 0.0) +
                ((data["depositBalance"] as? Number)?.toDouble() ?: 0.0) +
                ((data["walletBalance"] as? Number)?.toDouble() ?: 0.0) +
                ((data["balance"] as? Number)?.toDouble() ?: 0.0)
        }

        internal fun computeStrictRuleIncomingBalanceSum(data: Map<String, Any?>): Double {
            return ((data["mainBalance"] as? Number)?.toDouble() ?: 0.0) +
                ((data["bonusBalance"] as? Number)?.toDouble() ?: 0.0) +
                ((data["winningBalance"] as? Number)?.toDouble() ?: 0.0) +
                ((data["balance"] as? Number)?.toDouble() ?: 0.0)
        }

        internal fun isStrictRulePromoBalanceTransitionValid(
            existingData: Map<String, Any?>,
            updates: Map<String, Any>,
            ruleReward: Double
        ): Boolean {
            val oldSum = computeStrictRuleExistingBalanceSum(existingData)
            val merged = HashMap<String, Any?>(existingData)
            merged.putAll(updates)
            val newSum = computeStrictRuleIncomingBalanceSum(merged)
            val delta = newSum - oldSum
            return newSum <= (oldSum + 0.001) || (delta > 0.0 && delta <= (ruleReward * 2.0 + 0.01))
        }

        internal fun buildRuleSafePromoUpdates(
            promoData: Map<String, Any?>,
            effectiveUserId: String,
            minimalLegacySchema: Boolean = false
        ): HashMap<String, Any> {
            val promoUpdates = hashMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val listKeysToUpdate = if (minimalLegacySchema) {
                val primaryListKey = STRICT_PROMO_USER_LIST_KEYS.firstOrNull { promoData.containsKey(it) }
                    ?: "usedByUsers"
                listOf(primaryListKey)
            } else {
                val existingListKeys = STRICT_PROMO_USER_LIST_KEYS.filter { promoData.containsKey(it) }
                existingListKeys.ifEmpty { listOf("usedByUsers") }
            }
            for (key in listKeysToUpdate) {
                val existingList = promoData[key] as? List<*>
                val nextList = ArrayList<Any?>()
                if (existingList != null) {
                    nextList.addAll(existingList)
                }
                nextList.add(effectiveUserId)
                promoUpdates[key] = nextList
            }

            val ruleUsedCount = extractStrictRulePromoUsedCount(promoData)
            val nextCount: Number = if (ruleUsedCount % 1.0 == 0.0) {
                ruleUsedCount.toLong() + 1L
            } else {
                ruleUsedCount + 1.0
            }
            val countKeysToUpdate = if (minimalLegacySchema) {
                val primaryCountKey = STRICT_PROMO_USED_COUNT_KEYS.firstOrNull { promoData.containsKey(it) }
                    ?: "redemptionCount"
                listOf(primaryCountKey)
            } else {
                val existingCountKeys = STRICT_PROMO_USED_COUNT_KEYS.filter { promoData.containsKey(it) }
                existingCountKeys.ifEmpty { listOf("redemptionCount") }
            }
            for (key in countKeysToUpdate) {
                promoUpdates[key] = nextCount
            }
            return promoUpdates
        }

        internal fun buildRuleSafeWalletPromoUpdates(
            walletData: Map<String, Any?>,
            effectiveUserId: String,
            promoId: String,
            rewardAmount: Double,
            rewardType: String,
            includeUserIdField: Boolean = true
        ): HashMap<String, Any> {
            val updates = hashMapOf<String, Any>(
                "lastRedeemedPromoId" to promoId,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (includeUserIdField) {
                updates["userId"] = effectiveUserId
            }
            if (walletData.containsKey("uid") && walletData["uid"] != effectiveUserId) {
                updates["uid"] = effectiveUserId
            }
            val componentKeys = listOf("mainBalance", "depositBalance", "winningBalance", "winnings", "bonusBalance", "bonus")
            val hasComponentFields = componentKeys.any { walletData[it] != null }
            val legacyAggregateMain = if (!hasComponentFields) {
                listOf("balance", "walletBalance", "totalBalance")
                    .firstNotNullOfOrNull { key -> (walletData[key] as? Number)?.toDouble()?.coerceAtLeast(0.0) }
                    ?: 0.0
            } else {
                0.0
            }

            val currentMainVal = ((walletData["mainBalance"] as? Number)?.toDouble()
                ?: (walletData["depositBalance"] as? Number)?.toDouble()
                ?: legacyAggregateMain).coerceAtLeast(0.0)
            val currentBonusVal = ((walletData["bonusBalance"] as? Number)?.toDouble()
                ?: (walletData["bonus"] as? Number)?.toDouble()
                ?: 0.0).coerceAtLeast(0.0)
            val currentWinVal = ((walletData["winningBalance"] as? Number)?.toDouble()
                ?: (walletData["winnings"] as? Number)?.toDouble()
                ?: 0.0).coerceAtLeast(0.0)

            val targetKey = if (rewardType == "MAIN") "mainBalance" else "bonusBalance"
            val currentTarget = if (rewardType == "MAIN") currentMainVal else currentBonusVal
            updates[targetKey] = MoneyUtils.paiseToRupeesDouble(
                MoneyUtils.doubleToPaise(currentTarget + rewardAmount)
            )

            // Carry legacy alias / aggregate balances into canonical component keys required by Firestore rules
            if (targetKey != "mainBalance" && walletData["mainBalance"] == null && currentMainVal > 0.0) {
                updates["mainBalance"] = MoneyUtils.paiseToRupeesDouble(MoneyUtils.doubleToPaise(currentMainVal))
            }
            if (targetKey != "bonusBalance" && walletData["bonusBalance"] == null && currentBonusVal > 0.0) {
                updates["bonusBalance"] = MoneyUtils.paiseToRupeesDouble(MoneyUtils.doubleToPaise(currentBonusVal))
            }
            if (walletData["winningBalance"] == null && currentWinVal > 0.0) {
                updates["winningBalance"] = MoneyUtils.paiseToRupeesDouble(MoneyUtils.doubleToPaise(currentWinVal))
            }

            // Sanitize non-target balance buckets if corrupt (non-number string or < 0) so wallets/{uid} rule (is number && >= 0) passes
            for (bucketKey in listOf("mainBalance", "bonusBalance", "winningBalance")) {
                if (bucketKey == targetKey || updates.containsKey(bucketKey)) continue
                if (!walletData.containsKey(bucketKey)) continue
                val rawVal = walletData[bucketKey] ?: continue
                if (rawVal !is Number) {
                    updates[bucketKey] = 0.0
                } else if (rawVal.toDouble() < 0.0) {
                    val candidate = HashMap(updates).apply { put(bucketKey, 0.0) }
                    if (isStrictRulePromoBalanceTransitionValid(walletData, candidate, rewardAmount)) {
                        updates[bucketKey] = 0.0
                    }
                }
            }

            // Sync existing aggregate balance keys so checkPromoAggBalances matches nM + nB + nW
            val hasAggKeys = listOf("balance", "totalBalance", "walletBalance").any { walletData.containsKey(it) }
            if (hasAggKeys) {
                val effectiveMain = (updates["mainBalance"] as? Number)?.toDouble()
                    ?: if (walletData.containsKey("mainBalance") && walletData["mainBalance"] !is Number) 0.0 else currentMainVal
                val effectiveBonus = (updates["bonusBalance"] as? Number)?.toDouble()
                    ?: if (walletData.containsKey("bonusBalance") && walletData["bonusBalance"] !is Number) 0.0 else currentBonusVal
                val effectiveWin = (updates["winningBalance"] as? Number)?.toDouble()
                    ?: if (walletData.containsKey("winningBalance") && walletData["winningBalance"] !is Number) 0.0 else currentWinVal
                val newTotal = MoneyUtils.paiseToRupeesDouble(
                    MoneyUtils.doubleToPaise(effectiveMain + effectiveBonus + effectiveWin)
                )
                for (aggKey in listOf("balance", "totalBalance", "walletBalance")) {
                    if (walletData.containsKey(aggKey)) {
                        updates[aggKey] = newTotal
                    }
                }
            }
            return updates
        }

        internal fun buildRuleSafeUserPromoUpdates(
            userData: Map<String, Any?>,
            effectiveUserId: String,
            promoId: String,
            rewardAmount: Double,
            rewardType: String
        ): HashMap<String, Any> {
            val currentMain = (userData["mainBalance"] as? Number)?.toDouble() ?: 0.0
            val currentBonus = (userData["bonusBalance"] as? Number)?.toDouble() ?: 0.0
            val currentWinning = (userData["winningBalance"] as? Number)?.toDouble() ?: 0.0
            val newMain = if (rewardType == "MAIN") {
                MoneyUtils.paiseToRupeesDouble(MoneyUtils.doubleToPaise(currentMain.coerceAtLeast(0.0) + rewardAmount))
            } else {
                currentMain
            }
            val newBonus = if (rewardType == "BONUS") {
                MoneyUtils.paiseToRupeesDouble(MoneyUtils.doubleToPaise(currentBonus.coerceAtLeast(0.0) + rewardAmount))
            } else {
                currentBonus
            }
            val totalBal = MoneyUtils.paiseToRupeesDouble(
                MoneyUtils.doubleToPaise(
                    newMain.coerceAtLeast(0.0) + newBonus.coerceAtLeast(0.0) + currentWinning.coerceAtLeast(0.0)
                )
            )

            val updates = hashMapOf<String, Any>(
                "userId" to effectiveUserId,
                "walletBalance" to totalBal,
                "lastRedeemedPromoId" to promoId,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (userData.containsKey("uid") && userData["uid"] != effectiveUserId) {
                updates["uid"] = effectiveUserId
            }
            if (rewardType == "BONUS") {
                updates["bonusBalance"] = newBonus
            } else {
                updates["mainBalance"] = newMain
            }
            if (userData.containsKey("balance")) {
                val existingBal = (userData["balance"] as? Number)?.toDouble() ?: 0.0
                val nextBal = MoneyUtils.paiseToRupeesDouble(
                    MoneyUtils.doubleToPaise(existingBal.coerceAtLeast(0.0) + rewardAmount)
                )
                val candidate = HashMap(updates).apply { put("balance", nextBal) }
                if (isStrictRulePromoBalanceTransitionValid(userData, candidate, rewardAmount)) {
                    updates["balance"] = nextBal
                }
            }
            return updates
        }

        internal fun isNonMatchCreditText(rawText: String): Boolean {
            if (rawText.isBlank()) return false
            val text = rawText.trim().lowercase(Locale.US)
            if (text.contains("match") || text.contains("tournament") || text.contains("booyah") || text.contains("kill")) {
                return false
            }
            val nonMatchTokens = listOf(
                "admin_credit", "admin credit", "admin_add", "admin add", "admin_adjust", "admin adjust",
                "admin_balance", "admin balance", "admin_bonus", "admin bonus", "admin_topup", "admin_wallet",
                "manual_credit", "manual credit", "manual_add", "manual add", "manual_adjust", "manual adjust",
                "wallet_credit", "wallet credit", "wallet_adjust", "wallet adjust", "balance_add", "balance add",
                "deposit", "topup", "top_up", "add_money", "add money",
                "signup_bonus", "sign_up_bonus", "sign-up bonus", "welcome_bonus", "welcome bonus",
                "referral_bonus", "referral bonus", "referral_reward", "referral reward",
                "promo_code", "promo code", "promo_reward", "promo reward",
                "spin_win", "daily_spin", "spin reward", "spin_reward",
                "withdrawal_refund", "withdrawal refund", "refund"
            )
            if (nonMatchTokens.any { text.contains(it) }) return true
            val exactNonMatchTypes = setOf(
                "admin", "bonus", "referral", "promo", "spin", "deposit", "credit", "adjustment", "withdrawal"
            )
            return text.split(' ', '_', '-', '/').any { token -> token in exactNonMatchTypes }
        }

        internal fun computeLeaderboardPeriodStartMillis(filter: String, nowMillis: Long): Long {
            val normalized = filter.trim().lowercase(Locale.US)
            if (normalized == "all" || normalized == "all time" || normalized == "all_time") {
                return 0L
            }
            val cal = Calendar.getInstance(MatchTimeHelper.IST_TIMEZONE).apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return when (normalized) {
                "daily" -> {
                    // Strictly TODAY only (00:00:00 IST today)
                    cal.timeInMillis
                }
                "monthly" -> {
                    // Strictly 1 month only (last 30 calendar days including today in IST)
                    cal.add(Calendar.DAY_OF_MONTH, -29)
                    cal.timeInMillis
                }
                else -> {
                    // Strictly 1 week only (last 7 calendar days including today in IST)
                    cal.add(Calendar.DAY_OF_MONTH, -6)
                    cal.timeInMillis
                }
            }
        }

        internal fun computeLeaderboardPeriodEndMillis(filter: String, nowMillis: Long): Long {
            val normalized = filter.trim().lowercase(Locale.US)
            if (normalized == "all" || normalized == "all time" || normalized == "all_time") {
                return Long.MAX_VALUE
            }
            val cal = Calendar.getInstance(MatchTimeHelper.IST_TIMEZONE).apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                add(Calendar.DAY_OF_MONTH, 1)
            }
            return cal.timeInMillis
        }

        private fun resolvePerMatchAmount(item: VerifiedWinning, tournamentPerKillRates: Map<String, Double>): Double {
            val matchRate = item.perKillRate.takeIf { it > 0.0 }
                ?: tournamentPerKillRates[item.tournamentId.trim()]
                ?: 0.0
            val combined = TournamentPrizeCalculator.resolveCombinedMatchPrize(
                explicitTotalAmount = item.amount,
                killPrize = item.killPrize,
                booyahPrize = item.booyahPrize,
                kills = item.kills,
                perKillRate = matchRate
            )
            return MoneyUtils.paiseToRupeesDouble(MoneyUtils.doubleToPaise(combined))
        }

        fun mergeAllWinningSources(
            verifiedWinnings: List<VerifiedWinning>,
            paidRegistrations: List<VerifiedWinning> = emptyList(),
            tournamentResults: List<VerifiedWinning> = emptyList(),
            matchResults: List<VerifiedWinning> = emptyList(),
            tournamentPerKillRates: Map<String, Double> = emptyMap()
        ): List<VerifiedWinning> {
            val mergedByKey = LinkedHashMap<String, VerifiedWinning>()
            val allItems = matchResults + verifiedWinnings + paidRegistrations + tournamentResults
            for (rawItem in allItems) {
                val tId = rawItem.tournamentId.trim()
                val uId = rawItem.userId.trim()
                val fUid = rawItem.ffUid.trim()
                val fName = rawItem.ffName.trim().lowercase(Locale.US)
                val playerKey = uId.ifBlank { fUid }.ifBlank { fName }.ifBlank { rawItem.id }
                if (playerKey.isBlank()) continue
                val resolvedRate = rawItem.perKillRate.takeIf { it > 0.0 } ?: (tournamentPerKillRates[tId] ?: 0.0)
                val resolvedAmt = resolvePerMatchAmount(rawItem.copy(perKillRate = resolvedRate), tournamentPerKillRates)
                val resolvedItemKills = TournamentPrizeCalculator.resolveEffectiveKills(
                    explicitKills = rawItem.kills,
                    totalAmount = resolvedAmt,
                    killPrize = rawItem.killPrize,
                    booyahPrize = rawItem.booyahPrize,
                    perKillRate = resolvedRate
                )
                val item = rawItem.copy(
                    perKillRate = resolvedRate,
                    amount = resolvedAmt,
                    kills = resolvedItemKills
                )

                val dedupKey = if (tId.isNotBlank()) "${tId}__$playerKey" else "NOTID__${item.id.ifBlank { playerKey }}"
                val existing = mergedByKey[dedupKey]
                if (existing == null) {
                    mergedByKey[dedupKey] = item
                } else {
                    val existingUpdateTime = (existing.updatedAt ?: existing.createdAt)?.toDate()?.time ?: 0L
                    val itemUpdateTime = (item.updatedAt ?: item.createdAt)?.toDate()?.time ?: 0L

                    // Prefer strictly newer Admin edits or higher authoritative sourcePriority (e.g. matchResults over registrations)
                    // so Admin corrections (including lowering kills or rejecting a match) recalculate cleanly instead of sticking at maxOf(),
                    // while preventing a lower-priority zero-value embedded tournament snapshot from wiping out real kills/prizes
                    // or overwriting an authoritative match result timestamp with a later tournament document edit time.
                    val rejectedStatusSet = setOf("rejected", "declined", "cancelled", "canceled", "invalid")
                    val itemIsRejected = item.status.trim().lowercase(Locale.US) in rejectedStatusSet
                    val existingIsRejected = existing.status.trim().lowercase(Locale.US) in rejectedStatusSet
                    val itemHasData = item.amount > 0.0 || item.kills > 0 || item.booyahPrize > 0.0 || itemIsRejected
                    val existingHasData = existing.amount > 0.0 || existing.kills > 0 || existing.booyahPrize > 0.0 || existingIsRejected

                    val itemIsStrictlyNewer = itemUpdateTime > existingUpdateTime && itemUpdateTime > 0L &&
                        (item.sourcePriority >= existing.sourcePriority || itemHasData || !existingHasData)
                    val existingIsStrictlyNewer = existingUpdateTime > itemUpdateTime && existingUpdateTime > 0L &&
                        (existing.sourcePriority >= item.sourcePriority || existingHasData || !itemHasData)
                    val itemWinsAuthority = when {
                        itemIsStrictlyNewer -> true
                        existingIsStrictlyNewer -> false
                        item.sourcePriority != existing.sourcePriority -> item.sourcePriority > existing.sourcePriority
                        else -> false
                    }
                    val existingWinsAuthority = when {
                        existingIsStrictlyNewer -> true
                        itemIsStrictlyNewer -> false
                        existing.sourcePriority != item.sourcePriority -> existing.sourcePriority > item.sourcePriority
                        else -> false
                    }

                    val existingHasHigherPriority = existing.sourcePriority > item.sourcePriority
                    val itemHasHigherPriority = item.sourcePriority > existing.sourcePriority
                    val preferredCreatedTs = when {
                        existing.createdAt == null -> item.createdAt
                        item.createdAt == null -> existing.createdAt
                        existingHasHigherPriority -> existing.createdAt
                        itemHasHigherPriority -> item.createdAt
                        (item.createdAt.toDate().time) >= (existing.createdAt.toDate().time) -> item.createdAt
                        else -> existing.createdAt
                    }
                    val preferredUpdatedTs = when {
                        existing.updatedAt == null && item.updatedAt == null -> preferredCreatedTs
                        existing.updatedAt == null -> if (existingHasHigherPriority && existing.createdAt != null) existing.createdAt else item.updatedAt
                        item.updatedAt == null -> if (itemHasHigherPriority && item.createdAt != null) item.createdAt else existing.updatedAt
                        existingHasHigherPriority && existingUpdateTime > 0L -> existing.updatedAt
                        itemHasHigherPriority && itemUpdateTime > 0L -> item.updatedAt
                        itemUpdateTime >= existingUpdateTime -> item.updatedAt
                        else -> existing.updatedAt
                    }

                    val chosenStatus = when {
                        itemWinsAuthority -> item.status.ifBlank { existing.status }
                        existingWinsAuthority -> existing.status.ifBlank { item.status }
                        existing.status.equals("approved", true) || item.status.equals("approved", true) ||
                            existing.status.equals("paid", true) || item.status.equals("paid", true) -> "approved"
                        else -> existing.status.ifBlank { item.status }
                    }
                    val isChosenRejected = chosenStatus.trim().lowercase(Locale.US) in rejectedStatusSet
                    val chosenRate = when {
                        itemWinsAuthority && item.perKillRate > 0.0 -> item.perKillRate
                        existing.perKillRate > 0.0 -> existing.perKillRate
                        else -> item.perKillRate
                    }
                    val chosenKillPrize = when {
                        itemWinsAuthority -> item.killPrize
                        existingWinsAuthority -> existing.killPrize
                        else -> maxOf(existing.killPrize, item.killPrize)
                    }
                    val chosenBooyahPrize = when {
                        itemWinsAuthority -> item.booyahPrize
                        existingWinsAuthority -> existing.booyahPrize
                        else -> maxOf(existing.booyahPrize, item.booyahPrize)
                    }
                    val chosenIsBooyah = when {
                        itemWinsAuthority -> item.isBooyah || chosenBooyahPrize > 0.0
                        existingWinsAuthority -> existing.isBooyah || chosenBooyahPrize > 0.0
                        else -> existing.isBooyah || item.isBooyah || chosenBooyahPrize > 0.0
                    }
                    val rawChosenAmount = when {
                        itemWinsAuthority -> item.amount
                        existingWinsAuthority -> existing.amount
                        else -> maxOf(existing.amount, item.amount)
                    }
                    // Never allow a higher-priority cash-only winning record (kills == 0, amount > 0)
                    // to erase real non-zero kills already recorded on another source.
                    val rawChosenKills = when {
                        isChosenRejected -> 0
                        itemWinsAuthority -> if (item.kills > 0 || item.amount <= 0.0) item.kills else maxOf(item.kills, existing.kills)
                        existingWinsAuthority -> if (existing.kills > 0 || existing.amount <= 0.0) existing.kills else maxOf(existing.kills, item.kills)
                        else -> maxOf(existing.kills, item.kills)
                    }
                    val chosenAmount = if (isChosenRejected) {
                        rawChosenAmount
                    } else {
                        MoneyUtils.paiseToRupeesDouble(
                            MoneyUtils.doubleToPaise(
                                TournamentPrizeCalculator.resolveCombinedMatchPrize(
                                    explicitTotalAmount = rawChosenAmount,
                                    killPrize = chosenKillPrize,
                                    booyahPrize = chosenBooyahPrize,
                                    kills = rawChosenKills,
                                    perKillRate = chosenRate
                                )
                            )
                        )
                    }
                    val chosenKills = if (isChosenRejected) {
                        0
                    } else {
                        TournamentPrizeCalculator.resolveEffectiveKills(
                            explicitKills = rawChosenKills,
                            totalAmount = chosenAmount,
                            killPrize = chosenKillPrize,
                            booyahPrize = chosenBooyahPrize,
                            perKillRate = chosenRate
                        )
                    }
                    val chosenRank = when {
                        itemWinsAuthority && item.rank > 0 -> item.rank
                        existingWinsAuthority && existing.rank > 0 -> existing.rank
                        existing.rank > 0 -> existing.rank
                        else -> item.rank
                    }

                    mergedByKey[dedupKey] = existing.copy(
                        userId = existing.userId.ifBlank { item.userId },
                        ffName = existing.ffName.ifBlank { item.ffName },
                        ffUid = existing.ffUid.ifBlank { item.ffUid },
                        avatarUrl = existing.avatarUrl.ifBlank { item.avatarUrl },
                        tournamentId = existing.tournamentId.ifBlank { item.tournamentId },
                        tournamentTitle = existing.tournamentTitle.ifBlank { item.tournamentTitle },
                        amount = chosenAmount,
                        kills = chosenKills,
                        perKillRate = chosenRate,
                        status = chosenStatus,
                        createdAt = preferredCreatedTs,
                        updatedAt = preferredUpdatedTs,
                        sourcePriority = maxOf(existing.sourcePriority, item.sourcePriority),
                        killPrize = chosenKillPrize,
                        booyahPrize = chosenBooyahPrize,
                        isBooyah = chosenIsBooyah,
                        rank = chosenRank
                    )
                }
            }
            return mergedByKey.values.toList()
        }

        fun buildLeaderboardPlayers(
            filter: String,
            winnings: List<VerifiedWinning>,
            usersById: Map<String, UserProfile> = emptyMap(),
            nowMillis: Long = MatchTimeHelper.currentServerTimeMillis(),
            maxCount: Int = 99,
            tournamentPerKillRates: Map<String, Double> = emptyMap(),
            adminLeaderboardEntries: List<LeaderboardPlayer> = emptyList()
        ): List<LeaderboardPlayer> {
            val normalizedFilter = filter.trim().lowercase(Locale.US)
            val isAllTimeFilter = normalizedFilter == "all" || normalizedFilter == "all time" || normalizedFilter == "all_time"
            val startTimeMillis = computeLeaderboardPeriodStartMillis(filter, nowMillis)
            val endTimeMillis = computeLeaderboardPeriodEndMillis(filter, nowMillis)

            // Build secondary lookup by ffUid so match winnings missing userId can still resolve display name/avatar
            val usersByFfUid = HashMap<String, UserProfile>()
            for (u in usersById.values) {
                val fUid = u.ffUid.trim()
                if (fUid.isNotBlank()) {
                    usersByFfUid[fUid] = u
                }
            }

            val rejectedStatuses = setOf("rejected", "declined", "cancelled", "canceled", "failed", "pending", "unpaid", "invalid")
            val userStats = LinkedHashMap<String, LeaderboardPlayer>()
            val usersWithMatchLevelRecords = HashSet<String>()

            for (w in winnings) {
                val statusLower = w.status.trim().lowercase(Locale.US)
                val matchedProfile = usersById[w.userId]
                    ?: (if (w.ffUid.isNotBlank()) usersByFfUid[w.ffUid.trim()] else null)
                val uid = w.userId.trim()
                    .ifBlank { matchedProfile?.userId?.trim().orEmpty() }
                    .ifBlank { matchedProfile?.id?.trim().orEmpty() }
                    .ifBlank { w.ffUid.trim() }
                    .ifBlank { w.id.trim() }
                if (uid.isBlank()) continue
                if (statusLower in rejectedStatuses) {
                    usersWithMatchLevelRecords.add(uid)
                    continue
                }
                // Exclude any non-match credit or record not linked to an actual match
                val idLower = w.id.trim().lowercase(Locale.US)
                val hasNonMatchIdPrefix = idLower.startsWith("admin_") ||
                    idLower.startsWith("deposit_") ||
                    idLower.startsWith("welcome_") ||
                    idLower.startsWith("promo_") ||
                    idLower.startsWith("referral_") ||
                    idLower.startsWith("spin_") ||
                    idLower.startsWith("refund_")
                if (hasNonMatchIdPrefix) continue
                if (w.tournamentId.isBlank() && isNonMatchCreditText(w.tournamentTitle)) continue
                if (w.tournamentId.isBlank() && w.tournamentTitle.isBlank() && w.kills <= 0) continue

                val createdMs = w.createdAt?.toDate()?.time?.takeIf { it > 0L } ?: 0L
                val updatedMs = w.updatedAt?.toDate()?.time?.takeIf { it > 0L } ?: 0L
                val timeMillis = maxOf(createdMs, updatedMs)
                // Always track that we observed match-level records for this player
                usersWithMatchLevelRecords.add(uid)
                if (!isAllTimeFilter) {
                    // Strict period window: Daily = today only, Weekly = 1 week (7 days), Monthly = 1 month (30 days)
                    if (timeMillis <= 0L || timeMillis < startTimeMillis || timeMillis >= endTimeMillis) continue
                }

                val resolvedName = w.ffName.trim()
                    .ifBlank { matchedProfile?.ffName?.trim().orEmpty() }
                    .ifBlank { matchedProfile?.fullName?.trim().orEmpty() }
                    .ifBlank { "Pro Player" }
                val resolvedFfUid = w.ffUid.trim().ifBlank { matchedProfile?.ffUid?.trim().orEmpty() }
                val resolvedAvatar = w.avatarUrl.trim().ifBlank { matchedProfile?.avatarUrl?.trim().orEmpty() }
                val amt = resolvePerMatchAmount(w, tournamentPerKillRates).coerceAtLeast(0.0)
                val effectiveRate = w.perKillRate.takeIf { it > 0.0 }
                    ?: (tournamentPerKillRates[w.tournamentId.trim()] ?: 0.0)
                val kills = TournamentPrizeCalculator.resolveEffectiveKills(
                    explicitKills = w.kills,
                    totalAmount = amt,
                    killPrize = w.killPrize,
                    booyahPrize = w.booyahPrize,
                    perKillRate = effectiveRate
                )
                // Strictly require an actual match prize (> ₹0) to appear on the leaderboard
                if (amt <= 0.0) continue
                val winInc = 1

                val existing = userStats[uid]
                if (existing != null) {
                    userStats[uid] = existing.copy(
                        ffName = existing.ffName.ifBlank { resolvedName },
                        ffUid = existing.ffUid.ifBlank { resolvedFfUid },
                        avatarUrl = existing.avatarUrl.ifBlank { resolvedAvatar },
                        totalEarnings = MoneyUtils.paiseToRupeesDouble(
                            MoneyUtils.doubleToPaise(existing.totalEarnings) + MoneyUtils.doubleToPaise(amt)
                        ),
                        totalKills = existing.totalKills + kills,
                        totalWins = existing.totalWins + winInc,
                        matchesPlayed = existing.matchesPlayed + 1,
                        totalPoints = 0
                    )
                } else {
                    userStats[uid] = LeaderboardPlayer(
                        userId = uid,
                        ffName = resolvedName,
                        ffUid = resolvedFfUid,
                        avatarUrl = resolvedAvatar,
                        totalWins = winInc,
                        totalKills = kills,
                        matchesPlayed = 1,
                        totalEarnings = amt,
                        rank = 1,
                        totalPoints = 0
                    )
                }
            }

            // Admin leaderboard collection entries are ONLY allowed for explicit All Time queries,
            // never for Daily / Weekly / Monthly (which must strictly reflect match prizes in that window).
            if (isAllTimeFilter) {
                for (lb in adminLeaderboardEntries) {
                    val uid = lb.userId.trim()
                    if (uid.isBlank() || uid in usersWithMatchLevelRecords || lb.totalEarnings <= 0.0) continue
                    val matchedProfile = usersById[uid]
                    val resolvedName = lb.ffName.takeIf { it.isNotBlank() && it != "Pro Player" }
                        ?: matchedProfile?.ffName?.takeIf { it.isNotBlank() }
                        ?: matchedProfile?.fullName?.takeIf { it.isNotBlank() }
                        ?: "Pro Player"
                    if (!userStats.containsKey(uid)) {
                        userStats[uid] = lb.copy(
                            ffName = resolvedName,
                            ffUid = lb.ffUid.ifBlank { matchedProfile?.ffUid.orEmpty() },
                            avatarUrl = lb.avatarUrl.ifBlank { matchedProfile?.avatarUrl.orEmpty() }
                        )
                    }
                }
            }

            // Enrich display name/UID/avatar from usersById ONLY for players who won match prizes.
            // NEVER inject players or balances from users/{uid}.winningBalance / totalWon (e.g., admin-added balance).
            val seenUids = HashSet<String>()
            for (u in usersById.values) {
                val uid = u.userId.trim().ifBlank { u.id.trim() }
                if (uid.isBlank() || !seenUids.add(uid)) continue
                val existing = userStats[uid] ?: continue
                userStats[uid] = existing.copy(
                    ffName = existing.ffName.takeIf { it.isNotBlank() && it != "Pro Player" }
                        ?: u.ffName.ifBlank { u.fullName }.ifBlank { existing.ffName.ifBlank { "Pro Player" } },
                    ffUid = existing.ffUid.ifBlank { u.ffUid },
                    avatarUrl = existing.avatarUrl.ifBlank { u.avatarUrl }
                )
            }

            return userStats.values
                .filter { it.totalEarnings > 0.0 }
                .sortedWith(
                    compareByDescending<LeaderboardPlayer> { it.totalEarnings }
                        .thenByDescending { it.totalKills }
                        .thenByDescending { it.totalWins }
                        .thenBy { it.ffName.lowercase(Locale.US) }
                )
                .take(maxCount)
                .mapIndexed { idx, player -> player.copy(rank = idx + 1) }
        }

        fun normalizeTransactionFields(
            id: String,
            userId: String,
            rawType: String = "",
            rawCategory: String = "",
            rawTitle: String = "",
            rawDescription: String = "",
            rawStatus: String = "SUCCESS",
            rawAmount: Double = 0.0,
            rawAmountPaise: Long = 0L,
            rawBalanceType: String = "MAIN",
            rawOrderId: String = "",
            updatedBalance: Double = 0.0,
            rawRejectionReason: String = "",
            rawWithdrawalId: String = "",
            rawDepositId: String = "",
            rawRequestId: String = "",
            createdAt: Timestamp? = null,
            processedAt: Timestamp? = null,
            rawReferenceId: String = "",
            rawTournamentId: String = "",
            rawGateway: String = "",
            rawPaymentMethod: String = ""
        ): WalletTransaction {
            val cleanType = rawType.trim()
            val cleanCategory = rawCategory.trim()
            val cleanTitle = rawTitle.trim()
            val cleanDesc = rawDescription.trim()
            val cleanStatus = rawStatus.trim()
            val cleanReason = rawRejectionReason.trim()
            val cleanWithdrawalId = rawWithdrawalId.trim()
            val cleanDepositId = rawDepositId.trim()
            val cleanRequestId = rawRequestId.trim()
            val cleanReferenceId = rawReferenceId.trim()
            val cleanOrderId = rawOrderId.trim().ifBlank { cleanReferenceId }
            val cleanTournamentId = rawTournamentId.trim()
            val cleanGateway = rawGateway.trim()
            val cleanPaymentMethod = rawPaymentMethod.trim()
            val absAmount = kotlin.math.abs(rawAmount)
            val resolvedAmountPaise = if (rawAmountPaise > 0L) rawAmountPaise else MoneyUtils.doubleToPaise(absAmount)

            val hasMatchCancelOrDepositRefundKeyword =
                cleanType.equals("MATCH_REFUND", ignoreCase = true) ||
                cleanType.equals("DEPOSIT_REFUND", ignoreCase = true) ||
                cleanType.equals("TOURNAMENT_REFUND", ignoreCase = true) ||
                cleanType.equals("ENTRY_REFUND", ignoreCase = true) ||
                cleanType.equals("ENTRY_FEE_REFUND", ignoreCase = true) ||
                cleanType.equals("CANCEL_REFUND", ignoreCase = true) ||
                cleanType.equals("MATCH_CANCEL_REFUND", ignoreCase = true) ||
                cleanCategory.equals("match_refund", ignoreCase = true) ||
                cleanCategory.equals("deposit_refund", ignoreCase = true) ||
                cleanCategory.equals("tournament_refund", ignoreCase = true) ||
                cleanCategory.equals("entry_refund", ignoreCase = true) ||
                cleanCategory.equals("cancel_refund", ignoreCase = true) ||
                id.startsWith("match_refund", ignoreCase = true) ||
                cleanTitle.contains("deposit refund", ignoreCase = true) ||
                cleanTitle.contains("deposit rifound", ignoreCase = true) ||
                cleanTitle.contains("deposit refuod", ignoreCase = true) ||
                cleanTitle.contains("deposit_refund", ignoreCase = true) ||
                cleanTitle.contains("match refund", ignoreCase = true) ||
                cleanTitle.contains("match refuod", ignoreCase = true) ||
                cleanTitle.contains("match rifound", ignoreCase = true) ||
                cleanTitle.contains("match cancelled", ignoreCase = true) ||
                cleanTitle.contains("match canceled", ignoreCase = true) ||
                cleanTitle.contains("match cancal", ignoreCase = true) ||
                cleanTitle.contains("cancelled match", ignoreCase = true) ||
                cleanTitle.contains("canceled match", ignoreCase = true) ||
                cleanTitle.contains("entry fee refund", ignoreCase = true) ||
                cleanTitle.contains("entry refund", ignoreCase = true) ||
                cleanTitle.contains("tournament refund", ignoreCase = true) ||
                cleanTitle.contains("tournament cancelled", ignoreCase = true) ||
                cleanDesc.contains("deposit refund", ignoreCase = true) ||
                cleanDesc.contains("deposit rifound", ignoreCase = true) ||
                cleanDesc.contains("match refund", ignoreCase = true) ||
                cleanDesc.contains("cancelled match", ignoreCase = true) ||
                cleanDesc.contains("canceled match", ignoreCase = true) ||
                cleanDesc.contains("match cancelled", ignoreCase = true) ||
                cleanDesc.contains("match canceled", ignoreCase = true) ||
                cleanDesc.contains("entry fee refund", ignoreCase = true) ||
                cleanDesc.contains("tournament cancelled", ignoreCase = true)

            val hasExplicitRefundWord =
                cleanType.contains("refund", ignoreCase = true) ||
                cleanCategory.contains("refund", ignoreCase = true) ||
                cleanTitle.contains("refund", ignoreCase = true) ||
                cleanTitle.contains("rifound", ignoreCase = true) ||
                cleanTitle.contains("refuod", ignoreCase = true) ||
                cleanDesc.contains("refund", ignoreCase = true) ||
                id.endsWith("_refund", ignoreCase = true)

            // CRITICAL FIX: A "Withdrawal Payment" / "Withdrawal Approved" / "Withdrawal Paid" record
            // must NEVER be classified as WITHDRAWAL_REFUND or a wallet CREDIT even if rawType == "CREDIT" or "WITHDRAWAL_PAYMENT".
            // Only classify as WITHDRAWAL_REFUND when an explicit refund word is present.
            val isWithdrawalRefund = !hasMatchCancelOrDepositRefundKeyword && hasExplicitRefundWord && (
                cleanType.equals("WITHDRAWAL_REFUND", ignoreCase = true) ||
                cleanCategory.equals("withdrawal_refund", ignoreCase = true) ||
                cleanCategory.equals("withdrawal refund", ignoreCase = true) ||
                cleanTitle.equals("Withdrawal Refund", ignoreCase = true) ||
                (id.endsWith("_refund", ignoreCase = true) && !id.contains("match", ignoreCase = true) && !id.contains("deposit", ignoreCase = true)) ||
                cleanWithdrawalId.isNotBlank() ||
                cleanTitle.contains("withdraw", ignoreCase = true) ||
                cleanDesc.contains("withdraw", ignoreCase = true) ||
                cleanCategory.contains("withdraw", ignoreCase = true) ||
                cleanTitle.contains("payout", ignoreCase = true) ||
                cleanDesc.contains("payout", ignoreCase = true)
            )

            val isMatchRefund = !isWithdrawalRefund && (
                hasMatchCancelOrDepositRefundKeyword ||
                (cleanTournamentId.isNotBlank() && hasExplicitRefundWord)
            )

            val isGenericRefund = !isWithdrawalRefund && !isMatchRefund && (
                cleanType.equals("REFUND", ignoreCase = true) ||
                cleanCategory.equals("refund", ignoreCase = true) ||
                hasExplicitRefundWord
            )

            val isWithdrawalDebitOrPayout = !isWithdrawalRefund && !isMatchRefund && !isGenericRefund && (
                cleanType.equals("WITHDRAWAL", ignoreCase = true) ||
                    cleanType.equals("WITHDRAWAL_PAYMENT", ignoreCase = true) ||
                    cleanType.equals("WITHDRAW_PAYMENT", ignoreCase = true) ||
                    cleanType.equals("WITHDRAW", ignoreCase = true) ||
                    cleanType.equals("PAYOUT", ignoreCase = true) ||
                    cleanType.equals("PAYOUT_PAYMENT", ignoreCase = true) ||
                    cleanType.equals("PAYOUT_APPROVED", ignoreCase = true) ||
                    cleanType.equals("PAYOUT_SUCCESS", ignoreCase = true) ||
                    cleanType.equals("PAYOUT_COMPLETED", ignoreCase = true) ||
                    cleanType.equals("PAYOUT_REJECTED", ignoreCase = true) ||
                    cleanType.equals("PAYOUT_FAILED", ignoreCase = true) ||
                    cleanType.equals("UPI_PAYOUT", ignoreCase = true) ||
                    cleanType.equals("BANK_PAYOUT", ignoreCase = true) ||
                    cleanType.equals("CASHOUT", ignoreCase = true) ||
                    cleanType.equals("WITHDRAWAL_APPROVED", ignoreCase = true) ||
                    cleanType.equals("WITHDRAWAL_SUCCESS", ignoreCase = true) ||
                    cleanType.equals("WITHDRAWAL_PAID", ignoreCase = true) ||
                    cleanType.equals("WITHDRAWAL_COMPLETED", ignoreCase = true) ||
                    cleanType.equals("WITHDRAWAL_REJECTED", ignoreCase = true) ||
                    cleanType.equals("WITHDRAWAL_FAILED", ignoreCase = true) ||
                    cleanType.equals("WITHDRAWAL_CANCELLED", ignoreCase = true) ||
                    cleanType.equals("WITHDRAWAL_CANCELED", ignoreCase = true) ||
                    cleanType.equals("WITHDRAWAL_REVERSAL", ignoreCase = true) ||
                    cleanCategory.equals("withdrawal", ignoreCase = true) ||
                    cleanCategory.equals("withdrawal_payment", ignoreCase = true) ||
                    cleanCategory.equals("withdrawal_approved", ignoreCase = true) ||
                    cleanCategory.equals("withdrawal_rejected", ignoreCase = true) ||
                    cleanCategory.equals("payout", ignoreCase = true) ||
                    cleanTitle.equals("Withdrawal Payment", ignoreCase = true) ||
                    cleanTitle.contains("withdrawal payment", ignoreCase = true) ||
                    cleanTitle.contains("withdrawal paid", ignoreCase = true) ||
                    cleanTitle.contains("withdrawal approved", ignoreCase = true) ||
                    cleanTitle.contains("withdrawal rejected", ignoreCase = true) ||
                    cleanTitle.contains("withdrawal failed", ignoreCase = true) ||
                    cleanTitle.contains("withdrawal cancelled", ignoreCase = true) ||
                    cleanTitle.contains("withdrawal canceled", ignoreCase = true) ||
                    cleanTitle.contains("withdrawal success", ignoreCase = true) ||
                    cleanTitle.contains("withdrawal completed", ignoreCase = true) ||
                    cleanTitle.contains("payout payment", ignoreCase = true) ||
                    cleanTitle.contains("payout approved", ignoreCase = true) ||
                    cleanTitle.contains("payout rejected", ignoreCase = true) ||
                    cleanTitle.contains("payout failed", ignoreCase = true) ||
                    cleanTitle.contains("payout completed", ignoreCase = true) ||
                    ((cleanType.equals("debit", ignoreCase = true) ||
                        cleanType.equals("credit", ignoreCase = true) ||
                        cleanType.equals("payment", ignoreCase = true) ||
                        cleanType.equals("transaction", ignoreCase = true) ||
                        cleanType.isBlank()) && (
                        cleanWithdrawalId.isNotBlank() ||
                            cleanTitle.contains("withdraw", ignoreCase = true) ||
                            cleanDesc.contains("withdraw", ignoreCase = true) ||
                            cleanTitle.contains("payout", ignoreCase = true) ||
                            cleanDesc.contains("payout", ignoreCase = true) ||
                            cleanTitle.contains("cashout", ignoreCase = true)
                        ))
                )

            val isDepositTypeOrCompanion = !isWithdrawalRefund && !isMatchRefund && !isGenericRefund && !isWithdrawalDebitOrPayout && (
                    cleanType.equals("DEPOSIT", ignoreCase = true) ||
                    cleanType.equals("DEPOSIT_REQUEST", ignoreCase = true) ||
                    cleanType.equals("DEPOSIT_APPROVED", ignoreCase = true) ||
                    cleanType.equals("DEPOSIT_ACCEPTED", ignoreCase = true) ||
                    cleanType.equals("DEPOSIT_SUCCESS", ignoreCase = true) ||
                    cleanType.equals("DEPOSIT_COMPLETED", ignoreCase = true) ||
                    cleanType.equals("DEPOSIT_VERIFIED", ignoreCase = true) ||
                    cleanType.equals("DEPOSIT_REJECTED", ignoreCase = true) ||
                    cleanType.equals("DEPOSIT_DECLINED", ignoreCase = true) ||
                    cleanType.equals("DEPOSIT_FAILED", ignoreCase = true) ||
                    cleanType.equals("DEPOSIT_CANCELLED", ignoreCase = true) ||
                    cleanType.equals("DEPOSIT_CANCELED", ignoreCase = true) ||
                    cleanType.equals("MANUAL_UPI", ignoreCase = true) ||
                    cleanType.equals("MANUAL_UPI_DEPOSIT", ignoreCase = true) ||
                    cleanType.equals("MANUAL_DEPOSIT", ignoreCase = true) ||
                    cleanType.equals("UPI_DEPOSIT", ignoreCase = true) ||
                    cleanType.equals("WALLET_DEPOSIT", ignoreCase = true) ||
                    cleanType.equals("ADD_CASH", ignoreCase = true) ||
                    cleanType.equals("ADD CASH", ignoreCase = true) ||
                    cleanType.equals("ADD_MONEY", ignoreCase = true) ||
                    cleanType.equals("ADD MONEY", ignoreCase = true) ||
                    cleanType.equals("WALLET_CREDIT", ignoreCase = true) ||
                    cleanType.equals("ADMIN_DEPOSIT", ignoreCase = true) ||
                    cleanType.equals("ADMIN_CREDIT", ignoreCase = true) ||
                    cleanType.equals("TOPUP", ignoreCase = true) ||
                    cleanType.equals("TOP_UP", ignoreCase = true) ||
                    cleanType.equals("RECHARGE", ignoreCase = true) ||
                    cleanCategory.equals("deposit", ignoreCase = true) ||
                    cleanCategory.equals("deposit_request", ignoreCase = true) ||
                    cleanCategory.equals("deposit_approved", ignoreCase = true) ||
                    cleanCategory.equals("deposit_rejected", ignoreCase = true) ||
                    cleanCategory.equals("add_cash", ignoreCase = true) ||
                    cleanCategory.equals("add_money", ignoreCase = true) ||
                    cleanCategory.equals("manual_upi", ignoreCase = true) ||
                    cleanDepositId.isNotBlank() ||
                    id.startsWith("deposit_", ignoreCase = true) ||
                    cleanTitle.contains("deposit", ignoreCase = true) ||
                    cleanTitle.contains("add cash", ignoreCase = true) ||
                    cleanTitle.contains("add money", ignoreCase = true) ||
                    cleanTitle.contains("manual upi", ignoreCase = true) ||
                    cleanTitle.contains("upi payment", ignoreCase = true) ||
                    cleanTitle.contains("payment approved", ignoreCase = true) ||
                    cleanTitle.contains("payment accepted", ignoreCase = true) ||
                    cleanTitle.contains("payment rejected", ignoreCase = true) ||
                    cleanTitle.contains("payment failed", ignoreCase = true) ||
                    cleanTitle.contains("request approved", ignoreCase = true) ||
                    cleanTitle.contains("request accepted", ignoreCase = true) ||
                    cleanTitle.contains("request rejected", ignoreCase = true) ||
                    ((cleanType.equals("credit", ignoreCase = true) ||
                        cleanType.equals("debit", ignoreCase = true) ||
                        cleanType.equals("payment", ignoreCase = true) ||
                        cleanType.equals("transaction", ignoreCase = true) ||
                        cleanType.equals("approved", ignoreCase = true) ||
                        cleanType.equals("accepted", ignoreCase = true) ||
                        cleanType.equals("rejected", ignoreCase = true) ||
                        cleanType.isBlank()) && (
                        cleanTitle.contains("wallet credit", ignoreCase = true) ||
                            cleanTitle.contains("balance added", ignoreCase = true) ||
                            cleanTitle.contains("money added", ignoreCase = true) ||
                            cleanTitle.contains("cash added", ignoreCase = true) ||
                            cleanDesc.contains("deposit", ignoreCase = true) ||
                            cleanDesc.contains("manual upi", ignoreCase = true) ||
                            cleanDesc.contains("utr", ignoreCase = true)
                        ))
                )

            val normalizedType = when {
                isWithdrawalRefund -> "WITHDRAWAL_REFUND"
                isMatchRefund -> "MATCH_REFUND"
                isGenericRefund -> "REFUND"
                isWithdrawalDebitOrPayout -> "WITHDRAWAL"
                isDepositTypeOrCompanion -> "DEPOSIT"
                cleanType.equals("MATCH_ENTRY", ignoreCase = true) ||
                    cleanType.equals("entry_fee", ignoreCase = true) ||
                    cleanType.equals("match_join", ignoreCase = true) ||
                    cleanCategory.equals("match_entry", ignoreCase = true) ||
                    id.startsWith("match_entry_", ignoreCase = true) -> "MATCH_ENTRY"
                cleanType.equals("MATCH_WINNING", ignoreCase = true) ||
                    cleanType.equals("winning", ignoreCase = true) ||
                    cleanType.equals("prize", ignoreCase = true) ||
                    cleanType.equals("match_prize", ignoreCase = true) ||
                    cleanType.equals("kill_reward", ignoreCase = true) ||
                    cleanType.equals("tournament_winning", ignoreCase = true) ||
                    cleanCategory.equals("match_winning", ignoreCase = true) -> "MATCH_WINNING"
                cleanType.equals("SPIN_REWARD", ignoreCase = true) ||
                    cleanType.equals("spin_win", ignoreCase = true) ||
                    cleanType.equals("daily_spin", ignoreCase = true) ||
                    cleanCategory.equals("spin_reward", ignoreCase = true) -> "SPIN_REWARD"
                cleanType.equals("PROMO_CODE", ignoreCase = true) ||
                    cleanType.equals("promo_bonus", ignoreCase = true) ||
                    cleanType.equals("promo", ignoreCase = true) ||
                    cleanCategory.equals("promo_code", ignoreCase = true) ||
                    cleanCategory.equals("promo", ignoreCase = true) ||
                    cleanOrderId.startsWith("PROMO-", ignoreCase = true) ||
                    cleanTitle.contains("Promo Code", ignoreCase = true) -> "PROMO_CODE"
                cleanType.equals("REFERRAL_BONUS", ignoreCase = true) ||
                    cleanType.equals("referral_reward", ignoreCase = true) ||
                    cleanType.equals("referral", ignoreCase = true) ||
                    cleanType.equals("bonus", ignoreCase = true) ||
                    cleanCategory.equals("referral", ignoreCase = true) -> "REFERRAL_BONUS"
                else -> cleanType.uppercase(Locale.US).ifBlank { "DEPOSIT" }
            }

            val statusLower = cleanStatus.lowercase(Locale.US)
            val inferredDecisionFromTypeOrTitle = when {
                cleanType.contains("REJECT", ignoreCase = true) ||
                    cleanType.contains("DECLIN", ignoreCase = true) ||
                    cleanType.contains("FAIL", ignoreCase = true) ||
                    cleanTitle.contains("rejected", ignoreCase = true) ||
                    cleanTitle.contains("declined", ignoreCase = true) ||
                    cleanTitle.contains("failed", ignoreCase = true) -> "REJECTED"
                cleanType.contains("APPROV", ignoreCase = true) ||
                    cleanType.contains("ACCEPT", ignoreCase = true) ||
                    cleanType.contains("SUCCESS", ignoreCase = true) ||
                    cleanType.contains("COMPLET", ignoreCase = true) ||
                    cleanType.contains("PAID", ignoreCase = true) ||
                    cleanTitle.contains("approved", ignoreCase = true) ||
                    cleanTitle.contains("accepted", ignoreCase = true) ||
                    cleanTitle.contains("success", ignoreCase = true) ||
                    cleanTitle.contains("credited", ignoreCase = true) -> "SUCCESS"
                else -> ""
            }
            val normalizedStatus = when {
                normalizedType == "WITHDRAWAL_REFUND" || normalizedType == "REFUND" || normalizedType == "MATCH_REFUND" -> {
                    if (statusLower == "rejected" || statusLower == "failed") "REJECTED" else "SUCCESS"
                }
                statusLower in setOf("rejected", "declined", "cancelled", "canceled", "failed", "reject", "unverified") -> "REJECTED"
                statusLower in setOf("success", "successful", "approved", "accept", "accepted", "paid", "completed", "verified", "done", "credited") -> "SUCCESS"
                inferredDecisionFromTypeOrTitle.isNotEmpty() && (statusLower.isBlank() || statusLower == "pending") -> inferredDecisionFromTypeOrTitle
                statusLower in setOf("processing", "in_progress", "in progress") -> "PROCESSING"
                statusLower in setOf("pending", "pending approval", "pending_approval", "initiated", "requested", "submitted", "verifying") -> "PENDING"
                inferredDecisionFromTypeOrTitle.isNotEmpty() -> inferredDecisionFromTypeOrTitle
                else -> cleanStatus.uppercase(Locale.US).ifBlank { "SUCCESS" }
            }

            val normalizedTitle = when (normalizedType) {
                "WITHDRAWAL_REFUND" -> "Withdrawal Refund"
                "MATCH_REFUND" -> "Match Refund"
                "WITHDRAWAL" -> cleanTitle.ifBlank { "Withdrawal" }
                "DEPOSIT" -> cleanTitle.ifBlank { "UPI Deposit" }
                else -> cleanTitle
            }

            val normalizedDesc = when (normalizedType) {
                "WITHDRAWAL_REFUND" -> cleanDesc.ifBlank { "Refund for rejected withdrawal" }
                "MATCH_REFUND" -> cleanDesc
                    .replace("Deposit Refund", "Match Refund", ignoreCase = true)
                    .replace("Deposit Rifound", "Match Refund", ignoreCase = true)
                    .replace("Deposit Refuod", "Match Refund", ignoreCase = true)
                    .replace("DEPOSIT_REFUND", "Match Refund", ignoreCase = true)
                    .ifBlank { "Refund for cancelled match" }
                else -> cleanDesc
            }

            val resolvedWalletType = when {
                normalizedType == "WITHDRAWAL" || normalizedType == "WITHDRAWAL_REFUND" || normalizedType == "MATCH_WINNING" -> {
                    val rawUpper = rawBalanceType.trim().uppercase(Locale.US)
                    if (rawUpper == "WINNING" || rawUpper == "MAIN" || rawUpper == "BONUS") {
                        if (normalizedType == "WITHDRAWAL") "WINNING" else rawUpper
                    } else {
                        "WINNING"
                    }
                }
                else -> rawBalanceType.trim().uppercase(Locale.US).ifBlank { "MAIN" }
            }

            val resolvedDirection = WalletTransaction.inferDirection(normalizedType, normalizedTitle)
            val resolvedReferenceId = cleanReferenceId.ifBlank { cleanOrderId }
            val resolvedIdempotencyKey = cleanRequestId.ifBlank {
                when {
                    normalizedType == "WITHDRAWAL" && cleanWithdrawalId.isNotBlank() -> "withdrawal_${cleanWithdrawalId}"
                    normalizedType == "DEPOSIT" && cleanDepositId.isNotBlank() -> "deposit_${cleanDepositId}"
                    normalizedType == "MATCH_ENTRY" && cleanTournamentId.isNotBlank() && userId.isNotBlank() -> "match_entry_${cleanTournamentId}_${userId}"
                    else -> id
                }
            }

            return WalletTransaction(
                id = id,
                userId = userId,
                type = normalizedType,
                amount = absAmount,
                amountPaise = resolvedAmountPaise,
                balanceType = resolvedWalletType,
                title = normalizedTitle,
                description = normalizedDesc,
                status = normalizedStatus,
                orderId = cleanOrderId,
                updatedBalance = updatedBalance,
                rejectionReason = cleanReason,
                withdrawalId = cleanWithdrawalId,
                depositId = cleanDepositId,
                requestId = cleanRequestId,
                createdAt = createdAt,
                transactionId = id,
                referenceId = resolvedReferenceId,
                transactionType = normalizedType,
                walletType = resolvedWalletType,
                direction = resolvedDirection,
                processedAt = processedAt ?: createdAt,
                idempotencyKey = resolvedIdempotencyKey,
                tournamentId = cleanTournamentId,
                gateway = cleanGateway,
                paymentMethod = cleanPaymentMethod
            )
        }

        private fun statusPriority(status: String): Int = when (status.trim().uppercase(Locale.US)) {
            "SUCCESS" -> 4
            "REJECTED", "FAILED" -> 3
            "PROCESSING" -> 2
            "PENDING" -> 1
            else -> 0
        }

        private fun isPayoutCompanionTitle(title: String): Boolean {
            val lower = title.trim().lowercase(Locale.US)
            return lower == "withdrawal payment" ||
                lower == "withdrawal approved" ||
                lower == "withdrawal accepted" ||
                lower == "withdrawal paid" ||
                lower == "withdrawal success" ||
                lower == "withdrawal completed" ||
                lower == "withdrawal rejected" ||
                lower == "withdrawal declined" ||
                lower == "withdrawal failed" ||
                lower == "withdrawal cancelled" ||
                lower == "withdrawal canceled" ||
                lower == "payout" ||
                lower == "payout payment" ||
                lower == "payout approved" ||
                lower == "payout accepted" ||
                lower == "payout paid" ||
                lower == "payout completed" ||
                lower == "payout rejected" ||
                lower == "payout failed" ||
                lower.contains("withdrawal approved") ||
                lower.contains("withdrawal accepted") ||
                lower.contains("withdrawal rejected") ||
                lower.contains("withdrawal payment") ||
                lower.contains("payout approved") ||
                lower.contains("payout rejected")
        }

        private fun isDepositCompanionTitle(title: String): Boolean {
            val lower = title.trim().lowercase(Locale.US)
            return lower == "deposit approved" ||
                lower == "deposit accepted" ||
                lower == "deposit success" ||
                lower == "deposit completed" ||
                lower == "deposit verified" ||
                lower == "deposit rejected" ||
                lower == "deposit declined" ||
                lower == "deposit failed" ||
                lower == "deposit cancelled" ||
                lower == "deposit canceled" ||
                lower == "add cash approved" ||
                lower == "add cash accepted" ||
                lower == "add cash rejected" ||
                lower == "add money approved" ||
                lower == "add money accepted" ||
                lower == "add money rejected" ||
                lower == "payment approved" ||
                lower == "payment accepted" ||
                lower == "payment rejected" ||
                lower == "payment failed" ||
                lower == "request approved" ||
                lower == "request accepted" ||
                lower == "request rejected" ||
                lower == "wallet credited" ||
                lower == "wallet credit" ||
                lower == "balance added" ||
                lower == "money added" ||
                lower == "cash added" ||
                lower.contains("deposit approved") ||
                lower.contains("deposit accepted") ||
                lower.contains("deposit rejected") ||
                lower.contains("deposit failed") ||
                lower.contains("payment approved") ||
                lower.contains("payment accepted") ||
                lower.contains("payment rejected") ||
                lower.contains("add cash approved") ||
                lower.contains("add cash rejected")
        }

        private fun depositStatusPriority(dep: Deposit): Int = when {
            dep.isApproved -> 4
            dep.isRejected -> 3
            dep.isPending -> 1
            else -> 0
        }

        private fun mergePreferredDeposit(a: Deposit, b: Deposit): Deposit {
            val prioA = depositStatusPriority(a)
            val prioB = depositStatusPriority(b)
            val primary = when {
                prioB > prioA -> b
                prioA > prioB -> a
                (b.updatedAt?.seconds ?: 0L) > (a.updatedAt?.seconds ?: 0L) -> b
                else -> a
            }
            val secondary = if (primary === a) b else a
            val earliestCreatedAt = when {
                a.createdAt != null && b.createdAt != null ->
                    if (a.createdAt.seconds <= b.createdAt.seconds) a.createdAt else b.createdAt
                else -> primary.createdAt ?: secondary.createdAt
            }
            val latestUpdatedAt = when {
                a.updatedAt != null && b.updatedAt != null ->
                    if (a.updatedAt.seconds >= b.updatedAt.seconds) a.updatedAt else b.updatedAt
                else -> primary.updatedAt ?: secondary.updatedAt
            }
            val canonicalId = when {
                a.id.isNotBlank() && b.id.isNotBlank() -> {
                    if (a.requestId.isNotBlank() && a.id.endsWith(a.requestId)) a.id
                    else if (b.requestId.isNotBlank() && b.id.endsWith(b.requestId)) b.id
                    else if ((a.createdAt?.seconds ?: Long.MAX_VALUE) <= (b.createdAt?.seconds ?: Long.MAX_VALUE)) a.id
                    else b.id
                }
                else -> primary.id.ifBlank { secondary.id }
            }
            return primary.copy(
                id = canonicalId,
                depositId = canonicalId,
                userId = primary.userId.ifBlank { secondary.userId },
                userEmail = primary.userEmail.ifBlank { secondary.userEmail },
                userName = primary.userName.ifBlank { secondary.userName },
                freeFireName = primary.freeFireName.ifBlank { secondary.freeFireName },
                freeFireUid = primary.freeFireUid.ifBlank { secondary.freeFireUid },
                amount = if (primary.amount > 0.0) primary.amount else secondary.amount,
                amountPaise = if (primary.amountPaise > 0L) primary.amountPaise else secondary.amountPaise,
                utr = primary.utr.ifBlank { secondary.utr },
                utrNumber = primary.utrNumber.ifBlank { secondary.utrNumber },
                normalizedUtr = primary.normalizedUtr.ifBlank { secondary.normalizedUtr },
                screenshotUrl = primary.screenshotUrl.ifBlank { secondary.screenshotUrl },
                rejectionReason = primary.rejectionReason.ifBlank { secondary.rejectionReason },
                adminRemark = primary.adminRemark.ifBlank { secondary.adminRemark },
                requestId = primary.requestId.ifBlank { secondary.requestId },
                transactionId = primary.transactionId.ifBlank { secondary.transactionId },
                createdAt = earliestCreatedAt,
                updatedAt = latestUpdatedAt,
                processedAt = primary.processedAt ?: secondary.processedAt ?: latestUpdatedAt
            )
        }

        fun deduplicateDepositRecords(rawDeposits: List<Deposit>): List<Deposit> {
            if (rawDeposits.size <= 1) return rawDeposits
            val mergedByKey = LinkedHashMap<String, Deposit>()
            for (dep in rawDeposits) {
                val normUtr = dep.normalizedUtr.ifBlank { DepositConfig.normalizeUtr(dep.effectiveUtr) }
                val key = when {
                    normUtr.isNotBlank() ->
                        "UTR_${dep.userId}_${normUtr}"
                    dep.requestId.isNotBlank() ->
                        "REQ_${dep.userId}_${dep.requestId}"
                    dep.depositId.isNotBlank() ->
                        "ID_${dep.depositId}"
                    else ->
                        "DOC_${dep.id.ifBlank { "${dep.userId}_${dep.amount}_${dep.createdAt?.seconds}" }}"
                }
                val existing = mergedByKey[key]
                mergedByKey[key] = if (existing == null) dep else mergePreferredDeposit(existing, dep)
            }
            return mergedByKey.values.toList()
        }

        private fun pickCanonicalWithdrawalTitle(aTitle: String, bTitle: String): String {
            return when {
                aTitle.isNotBlank() && !isPayoutCompanionTitle(aTitle) -> aTitle
                bTitle.isNotBlank() && !isPayoutCompanionTitle(bTitle) -> bTitle
                aTitle.isNotBlank() -> "Withdrawal"
                bTitle.isNotBlank() -> "Withdrawal"
                else -> "Withdrawal"
            }
        }

        private fun pickCanonicalDepositTitle(aTitle: String, bTitle: String): String {
            return when {
                aTitle.isNotBlank() && !isDepositCompanionTitle(aTitle) -> aTitle
                bTitle.isNotBlank() && !isDepositCompanionTitle(bTitle) -> bTitle
                else -> "Manual UPI"
            }
        }

        private fun isCanonicalTxId(id: String): Boolean {
            return id.startsWith("withdrawal_", ignoreCase = true) ||
                id.startsWith("deposit_", ignoreCase = true) ||
                id.startsWith("match_entry_", ignoreCase = true) ||
                id.startsWith("match_refund_", ignoreCase = true)
        }

        private fun mergePreferredTx(a: WalletTransaction, b: WalletTransaction): WalletTransaction {
            val prioA = statusPriority(a.status)
            val prioB = statusPriority(b.status)
            val primary = when {
                prioB > prioA -> b
                prioA > prioB -> a
                isCanonicalTxId(b.id) && !isCanonicalTxId(a.id) -> b
                isCanonicalTxId(a.id) && !isCanonicalTxId(b.id) -> a
                else -> a
            }
            val secondary = if (primary === a) b else a
            val resolvedId = when {
                isCanonicalTxId(a.id) && !isCanonicalTxId(b.id) -> a.id
                isCanonicalTxId(b.id) && !isCanonicalTxId(a.id) -> b.id
                else -> primary.id.ifBlank { secondary.id }
            }
            val resolvedTitle = when (primary.type) {
                "WITHDRAWAL" -> pickCanonicalWithdrawalTitle(a.title, b.title)
                "DEPOSIT" -> pickCanonicalDepositTitle(a.title, b.title)
                else -> primary.title.ifBlank { secondary.title }
            }
            val resolvedOrderId = primary.orderId.ifBlank { secondary.orderId }
            val resolvedReferenceId = primary.referenceId.ifBlank { secondary.referenceId }.ifBlank { resolvedOrderId }
            val resolvedWithdrawalId = primary.withdrawalId.ifBlank { secondary.withdrawalId }
            val resolvedDepositId = primary.depositId.ifBlank { secondary.depositId }
            val resolvedRequestId = primary.requestId.ifBlank { secondary.requestId }
            val earliestCreatedAt = when {
                a.createdAt != null && b.createdAt != null ->
                    if (a.createdAt.seconds <= b.createdAt.seconds) a.createdAt else b.createdAt
                else -> primary.createdAt ?: secondary.createdAt
            }
            return primary.copy(
                id = resolvedId,
                transactionId = resolvedId,
                title = resolvedTitle,
                description = primary.description.ifBlank { secondary.description },
                orderId = resolvedOrderId,
                referenceId = resolvedReferenceId,
                updatedBalance = if (primary.updatedBalance > 0.0) primary.updatedBalance else secondary.updatedBalance,
                rejectionReason = primary.rejectionReason.ifBlank { secondary.rejectionReason },
                withdrawalId = resolvedWithdrawalId,
                depositId = resolvedDepositId,
                requestId = resolvedRequestId,
                idempotencyKey = primary.idempotencyKey.ifBlank { secondary.idempotencyKey },
                createdAt = earliestCreatedAt,
                processedAt = primary.processedAt ?: secondary.processedAt ?: earliestCreatedAt
            )
        }

        fun reconcileTransactionsWithWithdrawals(
            userId: String,
            rawTransactions: List<WalletTransaction>,
            withdrawals: List<Withdrawal>,
            deposits: List<Deposit> = emptyList()
        ): List<WalletTransaction> {
            // 1. Normalize and deduplicate raw transactions by document id
            val dedupMap = LinkedHashMap<String, WalletTransaction>()
            for (tx in rawTransactions) {
                val normalized = normalizeTransactionFields(
                    id = tx.id,
                    userId = tx.userId.ifBlank { userId },
                    rawType = tx.type,
                    rawTitle = tx.title,
                    rawDescription = tx.description,
                    rawStatus = tx.status,
                    rawAmount = tx.amount,
                    rawAmountPaise = tx.amountPaise,
                    rawBalanceType = tx.balanceType,
                    rawOrderId = tx.orderId,
                    updatedBalance = tx.updatedBalance,
                    rawRejectionReason = tx.rejectionReason,
                    rawWithdrawalId = tx.withdrawalId,
                    rawDepositId = tx.depositId,
                    rawRequestId = tx.requestId,
                    createdAt = tx.createdAt,
                    processedAt = tx.processedAt,
                    rawReferenceId = tx.referenceId,
                    rawTournamentId = tx.tournamentId,
                    rawGateway = tx.gateway,
                    rawPaymentMethod = tx.paymentMethod
                )
                val key = normalized.id.ifBlank { "${normalized.type}_${normalized.createdAt?.seconds}_${normalized.amount}" }
                val existing = dedupMap[key]
                dedupMap[key] = if (existing == null) normalized else mergePreferredTx(existing, normalized)
            }

            val txList = dedupMap.values.toMutableList()
            val matchedOrigIndices = mutableSetOf<Int>()
            val duplicateWithdrawIndicesToDrop = mutableSetOf<Int>()
            val knownWithdrawalIds = withdrawals.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }.toSet()

            val sortedWithdrawals = withdrawals.sortedBy { it.createdAt?.seconds ?: 0L }

            for (w in sortedWithdrawals) {
                // Normalize to strictly one of: PENDING, PROCESSING, SUCCESS, REJECTED
                val normalizedWStatus = WithdrawalStatus.normalize(w.status)
                val isRejected = normalizedWStatus == WithdrawalStatus.REJECTED || normalizedWStatus == WithdrawalStatus.FAILED
                val absWAmount = kotlin.math.abs(w.amount)

                val cleanMethodDesc = when {
                    w.payoutMethod.equals("BANK", ignoreCase = true) || w.bankAccount.isNotBlank() ->
                        "A/C: ${w.bankAccount}" + (if (w.ifscCode.isNotBlank()) " (IFSC: ${w.ifscCode})" else "")
                    w.upiId.isNotBlank() -> "UPI: ${w.upiId}"
                    else -> "UPI / Bank Transfer"
                }

                // A. Match ALL WITHDRAWAL transactions belonging to this withdrawal (linked OR unlinked admin approval/payout duplicates)
                val directlyLinkedIndices = txList.indices.filter { idx ->
                    idx !in matchedOrigIndices &&
                        idx !in duplicateWithdrawIndicesToDrop &&
                        txList[idx].type == "WITHDRAWAL" && (
                        (w.transactionId.isNotBlank() && txList[idx].id == w.transactionId) ||
                            (w.id.isNotBlank() && (
                                txList[idx].withdrawalId == w.id ||
                                    txList[idx].id == "withdrawal_${w.id}" ||
                                    txList[idx].id == w.id ||
                                    txList[idx].referenceId == w.id ||
                                    txList[idx].orderId == w.id
                                )) ||
                            (w.requestId.isNotBlank() && (
                                txList[idx].requestId == w.requestId ||
                                    txList[idx].idempotencyKey == w.requestId
                                )) ||
                            (w.referenceId.isNotBlank() && (
                                txList[idx].orderId.equals(w.referenceId, ignoreCase = true) ||
                                    txList[idx].referenceId.equals(w.referenceId, ignoreCase = true) ||
                                    txList[idx].withdrawalId.equals(w.referenceId, ignoreCase = true)
                                )) ||
                            (w.paymentReference.isNotBlank() && (
                                txList[idx].orderId.equals(w.paymentReference, ignoreCase = true) ||
                                    txList[idx].referenceId.equals(w.paymentReference, ignoreCase = true) ||
                                    txList[idx].withdrawalId.equals(w.paymentReference, ignoreCase = true)
                                ))
                        )
                }

                // Also catch unlinked duplicate WITHDRAWAL / "Withdrawal Payment" / "Withdrawal Approved" / "Withdrawal Rejected" docs
                // created during admin approve/reject (even if stored >24h later or with UTR inside withdrawalId)
                val unlinkedMatchingIndices = txList.indices.filter { idx ->
                    idx !in matchedOrigIndices &&
                        idx !in duplicateWithdrawIndicesToDrop &&
                        idx !in directlyLinkedIndices &&
                        txList[idx].type == "WITHDRAWAL" &&
                        (txList[idx].withdrawalId.isBlank() || txList[idx].withdrawalId !in knownWithdrawalIds) &&
                        kotlin.math.abs(txList[idx].amount - absWAmount) < 0.01 &&
                        (
                            isCloseTimestamp(txList[idx].createdAt, w.createdAt) ||
                                isCloseTimestamp(txList[idx].createdAt, w.updatedAt) ||
                                (
                                    (txList[idx].status == "SUCCESS" || txList[idx].status == "REJECTED" || isPayoutCompanionTitle(txList[idx].title)) &&
                                        isAfterWithinWindow(txList[idx].createdAt, w.createdAt)
                                    )
                            )
                }

                // Harvest any rejectionReason from legacy WITHDRAWAL_REFUND / REFUND docs linked or matching this withdrawal, then suppress them
                var harvestedRefundReason = ""
                txList.indices.forEach { idx ->
                    val t = txList[idx]
                    if (t.type == "WITHDRAWAL_REFUND" || t.type == "REFUND") {
                        val isLinkedRefund = (w.id.isNotBlank() && (
                            t.id == "${w.id}_refund" ||
                                t.withdrawalId == w.id ||
                                t.id.contains(w.id)
                            )) ||
                            (w.requestId.isNotBlank() && t.requestId == w.requestId) ||
                            (isRejected &&
                                (t.withdrawalId.isBlank() || t.withdrawalId !in knownWithdrawalIds) &&
                                kotlin.math.abs(t.amount - absWAmount) < 0.01 &&
                                isRefundAfterOrNearWithdrawal(t.createdAt, w.createdAt))
                        if (isLinkedRefund) {
                            if (harvestedRefundReason.isBlank() && t.rejectionReason.isNotBlank()) {
                                harvestedRefundReason = t.rejectionReason
                            }
                            duplicateWithdrawIndicesToDrop.add(idx)
                        }
                    }
                }

                val allMatchingIndices = (directlyLinkedIndices + unlinkedMatchingIndices).distinct()
                val primaryIdx = allMatchingIndices.firstOrNull { idx ->
                    txList[idx].id == w.transactionId || txList[idx].id == "withdrawal_${w.id}"
                } ?: allMatchingIndices.firstOrNull { idx ->
                    !isPayoutCompanionTitle(txList[idx].title)
                } ?: allMatchingIndices.firstOrNull() ?: -1

                var mergedRejectionReason = ""
                var mergedOrderId = ""
                var mergedDesc = ""
                var mergedTitle = ""
                var mergedUpdatedBal = 0.0
                var earliestCreatedAt: Timestamp? = null
                if (primaryIdx != -1) {
                    val primaryTx = txList[primaryIdx]
                    mergedRejectionReason = primaryTx.rejectionReason
                    mergedOrderId = primaryTx.orderId
                    mergedDesc = primaryTx.description
                    mergedUpdatedBal = primaryTx.updatedBalance
                    mergedTitle = if (!isPayoutCompanionTitle(primaryTx.title)) primaryTx.title else ""
                    earliestCreatedAt = primaryTx.createdAt
                    for (extraIdx in allMatchingIndices) {
                        if (extraIdx == primaryIdx) continue
                        val extraTx = txList[extraIdx]
                        if (mergedTitle.isBlank() && !isPayoutCompanionTitle(extraTx.title)) {
                            mergedTitle = extraTx.title
                        }
                        if (mergedRejectionReason.isBlank() && extraTx.rejectionReason.isNotBlank()) {
                            mergedRejectionReason = extraTx.rejectionReason
                        }
                        if (mergedOrderId.isBlank() && extraTx.orderId.isNotBlank()) {
                            mergedOrderId = extraTx.orderId
                        }
                        if (mergedDesc.isBlank() && extraTx.description.isNotBlank()) {
                            mergedDesc = extraTx.description
                        }
                        if (mergedUpdatedBal <= 0.0 && extraTx.updatedBalance > 0.0) {
                            mergedUpdatedBal = extraTx.updatedBalance
                        }
                        if (extraTx.createdAt != null && (earliestCreatedAt == null || extraTx.createdAt.seconds < earliestCreatedAt.seconds)) {
                            earliestCreatedAt = extraTx.createdAt
                        }
                        duplicateWithdrawIndicesToDrop.add(extraIdx)
                    }
                }

                val defaultWithdrawalTitle = if (w.payoutMethod.equals("BANK", ignoreCase = true) || w.bankAccount.isNotBlank()) {
                    "Withdrawal to Bank"
                } else {
                    "Withdrawal to UPI"
                }

                if (primaryIdx != -1) {
                    matchedOrigIndices.add(primaryIdx)
                    val origTx = txList[primaryIdx]
                    val finalOrderId = mergedOrderId.ifBlank { w.referenceId.ifBlank { w.paymentReference } }
                    val finalWithdrawalId = w.id.ifBlank { origTx.withdrawalId }
                    val finalRequestId = origTx.requestId.ifBlank { w.requestId }
                    txList[primaryIdx] = origTx.copy(
                        type = "WITHDRAWAL",
                        transactionType = "WITHDRAWAL",
                        direction = "DEBIT",
                        balanceType = "WINNING",
                        walletType = "WINNING",
                        title = mergedTitle.ifBlank { defaultWithdrawalTitle },
                        status = normalizedWStatus,
                        amount = if (origTx.amount > 0.0) kotlin.math.abs(origTx.amount) else absWAmount,
                        description = mergedDesc.ifBlank { cleanMethodDesc },
                        orderId = finalOrderId,
                        referenceId = finalOrderId,
                        updatedBalance = mergedUpdatedBal,
                        rejectionReason = if (isRejected) {
                            w.rejectionReason.ifBlank { mergedRejectionReason }.ifBlank { harvestedRefundReason }
                        } else {
                            ""
                        },
                        withdrawalId = finalWithdrawalId,
                        requestId = finalRequestId,
                        idempotencyKey = finalRequestId.ifBlank { "withdrawal_${finalWithdrawalId}" },
                        createdAt = earliestCreatedAt ?: w.createdAt,
                        processedAt = w.updatedAt ?: origTx.processedAt ?: earliestCreatedAt ?: w.createdAt
                    )
                } else {
                    val synthId = w.transactionId.ifBlank { "withdrawal_${w.id}" }
                    val finalOrderId = w.referenceId.ifBlank { w.paymentReference }
                    txList.add(
                        WalletTransaction(
                            id = synthId,
                            userId = userId.ifBlank { w.userId },
                            type = "WITHDRAWAL",
                            amount = absWAmount,
                            amountPaise = MoneyUtils.doubleToPaise(absWAmount),
                            balanceType = "WINNING",
                            title = defaultWithdrawalTitle,
                            description = cleanMethodDesc,
                            status = normalizedWStatus,
                            orderId = finalOrderId,
                            rejectionReason = if (isRejected) w.rejectionReason.ifBlank { harvestedRefundReason } else "",
                            withdrawalId = w.id,
                            requestId = w.requestId,
                            createdAt = w.createdAt ?: w.updatedAt,
                            transactionId = synthId,
                            referenceId = finalOrderId,
                            transactionType = "WITHDRAWAL",
                            walletType = "WINNING",
                            direction = "DEBIT",
                            processedAt = w.updatedAt ?: w.createdAt,
                            idempotencyKey = w.requestId.ifBlank { synthId }
                        )
                    )
                    matchedOrigIndices.add(txList.lastIndex)
                }
            }

            // B1b. Collapse ANY admin approve/reject companion doc OR duplicate SUCCESS withdrawal doc
            // (including when Admin Web Panel approves a withdrawal and inserts a second SUCCESS transaction
            // alongside the original withdrawal transaction!) into ONE single canonical withdrawal record.
            for (idx in txList.indices) {
                if (idx in duplicateWithdrawIndicesToDrop) continue
                val tx = txList[idx]
                val isAdminDecisionWithdrawal = tx.type == "WITHDRAWAL" && (
                    isPayoutCompanionTitle(tx.title) ||
                        tx.status == "SUCCESS" ||
                        tx.status == "REJECTED"
                    )
                if (isAdminDecisionWithdrawal) {
                    val primaryMatchIdx = txList.indices.firstOrNull { candidateIdx ->
                        candidateIdx != idx &&
                            candidateIdx !in duplicateWithdrawIndicesToDrop &&
                            txList[candidateIdx].type == "WITHDRAWAL" &&
                            kotlin.math.abs(txList[candidateIdx].amount - tx.amount) < 0.01 &&
                            (
                                // 1. Same explicit withdrawalId / requestId / referenceId / orderId -> ALWAYS duplicate!
                                (tx.withdrawalId.isNotBlank() && txList[candidateIdx].withdrawalId == tx.withdrawalId) ||
                                    (tx.requestId.isNotBlank() && txList[candidateIdx].requestId == tx.requestId) ||
                                    (tx.orderId.isNotBlank() && txList[candidateIdx].orderId.equals(tx.orderId, ignoreCase = true)) ||
                                    (tx.referenceId.isNotBlank() && txList[candidateIdx].referenceId.equals(tx.referenceId, ignoreCase = true)) ||
                                    // 2. Companion payout doc or PENDING/PROCESSING pair within window
                                    (
                                        (
                                            (isPayoutCompanionTitle(tx.title) && !isPayoutCompanionTitle(txList[candidateIdx].title)) ||
                                                (txList[candidateIdx].status == "PENDING" || txList[candidateIdx].status == "PROCESSING") ||
                                                // 3. Two SUCCESS rows for the exact same withdrawal where one has canonical ID and the other is an unlinked Admin-approval duplicate
                                                (
                                                    tx.status == "SUCCESS" &&
                                                        txList[candidateIdx].status == "SUCCESS" &&
                                                        (isCanonicalTxId(txList[candidateIdx].id) && !isCanonicalTxId(tx.id)) &&
                                                        (tx.withdrawalId.isBlank() || tx.withdrawalId == txList[candidateIdx].withdrawalId || tx.withdrawalId !in knownWithdrawalIds)
                                                    )
                                            ) &&
                                            (
                                                isCloseTimestamp(txList[candidateIdx].createdAt, tx.createdAt) ||
                                                    isAfterWithinWindow(tx.createdAt, txList[candidateIdx].createdAt)
                                                )
                                        )
                                )
                    }
                    if (primaryMatchIdx != null) {
                        txList[primaryMatchIdx] = mergePreferredTx(txList[primaryMatchIdx], tx)
                        duplicateWithdrawIndicesToDrop.add(idx)
                    } else if (isPayoutCompanionTitle(tx.title)) {
                        // Standalone payout record with no separate request doc: normalize title to "Withdrawal" and ensure DEBIT
                        txList[idx] = tx.copy(
                            title = "Withdrawal",
                            direction = "DEBIT",
                            transactionType = "WITHDRAWAL",
                            balanceType = "WINNING",
                            walletType = "WINNING"
                        )
                    }
                }
            }

            // B1c. Strict final guard: guarantee at most ONE WITHDRAWAL row per unique withdrawalId or requestId
            val seenWithdrawalKeys = HashMap<String, Int>()
            for (idx in txList.indices) {
                if (idx in duplicateWithdrawIndicesToDrop) continue
                val tx = txList[idx]
                if (tx.type != "WITHDRAWAL") continue
                val strictKey = when {
                    tx.withdrawalId.isNotBlank() -> "WID_${tx.withdrawalId}"
                    tx.requestId.isNotBlank() -> "REQ_${tx.requestId}"
                    else -> ""
                }
                if (strictKey.isNotBlank()) {
                    val prevIdx = seenWithdrawalKeys[strictKey]
                    if (prevIdx != null && prevIdx !in duplicateWithdrawIndicesToDrop) {
                        txList[prevIdx] = mergePreferredTx(txList[prevIdx], tx)
                        duplicateWithdrawIndicesToDrop.add(idx)
                    } else {
                        seenWithdrawalKeys[strictKey] = idx
                    }
                }
            }

            // Suppress ANY remaining orphan/legacy WITHDRAWAL_REFUND / REFUND rows so no separate refund row duplicates a withdrawal
            // (MATCH_REFUND for cancelled tournaments uses a distinct type and remains untouched)
            txList.indices.forEach { idx ->
                val t = txList[idx]
                if (t.type == "WITHDRAWAL_REFUND" || t.type == "REFUND") {
                    duplicateWithdrawIndicesToDrop.add(idx)
                }
            }

            // B2. Reconcile deposits cleanly (1 deposit = 1 DEPOSIT row; Admin approve/reject updates the SAME row in-place!)
            val duplicateDepositIndicesToDrop = mutableSetOf<Int>()
            val matchedDepositIndices = mutableSetOf<Int>()
            val deduplicatedDeposits = deduplicateDepositRecords(deposits)
            val knownDepositIds = (deposits.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } } +
                deduplicatedDeposits.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }).toSet()
            val sortedDeposits = deduplicatedDeposits.sortedBy { it.createdAt?.seconds ?: 0L }

            for (dep in sortedDeposits) {
                val depIsApproved = dep.isApproved
                val depIsRejected = dep.isRejected
                val resolvedDepStatus = when {
                    depIsApproved -> "SUCCESS"
                    depIsRejected -> "REJECTED"
                    else -> "PENDING"
                }
                val absDepAmount = kotlin.math.abs(dep.amount)
                val normUtr = dep.normalizedUtr.ifBlank { DepositConfig.normalizeUtr(dep.effectiveUtr) }
                val effectiveUtrDisplay = dep.effectiveUtr

                val directlyLinkedDepositIndices = txList.indices.filter { idx ->
                    idx !in matchedDepositIndices &&
                        idx !in duplicateDepositIndicesToDrop &&
                        txList[idx].type == "DEPOSIT" && (
                        (dep.transactionId.isNotBlank() && txList[idx].id == dep.transactionId) ||
                            (dep.id.isNotBlank() && (
                                txList[idx].depositId == dep.id ||
                                    txList[idx].id == "deposit_${dep.id}" ||
                                    txList[idx].id == dep.id ||
                                    txList[idx].referenceId == dep.id ||
                                    txList[idx].orderId == dep.id
                                )) ||
                            (dep.requestId.isNotBlank() && (
                                txList[idx].requestId == dep.requestId ||
                                    txList[idx].idempotencyKey == dep.requestId ||
                                    txList[idx].id.endsWith("_${dep.requestId}")
                                )) ||
                            (normUtr.isNotBlank() && (
                                DepositConfig.normalizeUtr(txList[idx].orderId) == normUtr ||
                                    DepositConfig.normalizeUtr(txList[idx].referenceId) == normUtr ||
                                    DepositConfig.normalizeUtr(txList[idx].depositId) == normUtr ||
                                    DepositConfig.normalizeUtr(txList[idx].description).contains(normUtr)
                                ))
                        )
                }

                // Also catch unlinked Admin-created deposit approval/rejection transaction docs
                // (e.g., Admin Web Panel creates a 2nd doc without depositId/UTR when approving or rejecting)
                val unlinkedDepositIndices = txList.indices.filter { idx ->
                    if (idx in matchedDepositIndices ||
                        idx in duplicateDepositIndicesToDrop ||
                        idx in directlyLinkedDepositIndices ||
                        txList[idx].type != "DEPOSIT"
                    ) {
                        return@filter false
                    }
                    val candidateTx = txList[idx]
                    if (candidateTx.depositId.isNotBlank() && candidateTx.depositId in knownDepositIds && candidateTx.depositId != dep.id) {
                        return@filter false
                    }
                    val candidateNormOrderUtr = DepositConfig.normalizeUtr(candidateTx.orderId)
                    // If the candidate transaction has a valid 12-digit UTR that belongs to a DIFFERENT deposit, don't merge it here
                    if (normUtr.isNotBlank() &&
                        candidateNormOrderUtr.length >= 10 &&
                        candidateNormOrderUtr.all { it.isDigit() } &&
                        candidateNormOrderUtr != normUtr
                    ) {
                        return@filter false
                    }
                    kotlin.math.abs(candidateTx.amount - absDepAmount) < 0.01 &&
                        (
                            isCloseTimestamp(candidateTx.createdAt, dep.createdAt) ||
                                isCloseTimestamp(candidateTx.createdAt, dep.updatedAt) ||
                                isCloseTimestamp(candidateTx.createdAt, dep.processedAt) ||
                                (
                                    (candidateTx.status == "SUCCESS" ||
                                        candidateTx.status == "REJECTED" ||
                                        candidateTx.status == "PENDING" ||
                                        isDepositCompanionTitle(candidateTx.title)) &&
                                        isAfterWithinWindow(candidateTx.createdAt, dep.createdAt)
                                    )
                            )
                }

                val candidateIndices = (directlyLinkedDepositIndices + unlinkedDepositIndices).distinct()

                val isOnlineDep = dep.isOnlineGateway
                val depGwName = dep.gatewayDisplayName
                val refLabel = if (isOnlineDep) "Order" else "UTR"
                val depOrderOrUtr = if (isOnlineDep) dep.effectiveOrderId else effectiveUtrDisplay

                val defaultDesc = when {
                    depIsApproved -> if (depOrderOrUtr.isNotBlank()) {
                        if (isOnlineDep) {
                            "$depGwName Successful ($refLabel: $depOrderOrUtr). Amount added to wallet."
                        } else {
                            "Payment approved (UTR: $depOrderOrUtr). Amount added to wallet."
                        }
                    } else {
                        "$depGwName approved. Amount has been added to your wallet."
                    }
                    depIsRejected -> if (depOrderOrUtr.isNotBlank()) {
                        if (isOnlineDep) {
                            "$depGwName Failed ($refLabel: $depOrderOrUtr)."
                        } else {
                            "Payment rejected (UTR: $depOrderOrUtr)."
                        }
                    } else {
                        if (isOnlineDep) "$depGwName Failed." else "Payment rejected."
                    }
                    else -> if (depOrderOrUtr.isNotBlank()) {
                        if (isOnlineDep) {
                            "$depGwName • Order: $depOrderOrUtr • Pending verification."
                        } else {
                            "Manual UPI • UTR: $depOrderOrUtr • Payment verification pending."
                        }
                    } else {
                        "$depGwName verification pending."
                    }
                }
                val defaultTitle = if (isOnlineDep) "$depGwName Deposit" else "Manual UPI"

                if (candidateIndices.isNotEmpty()) {
                    val primaryIdx = candidateIndices.firstOrNull { idx ->
                        txList[idx].id == dep.transactionId || txList[idx].id == "deposit_${dep.id}"
                    } ?: candidateIndices.firstOrNull { idx ->
                        !isDepositCompanionTitle(txList[idx].title)
                    } ?: candidateIndices.first()

                    var mergedTx = txList[primaryIdx]
                    for (extraIdx in candidateIndices) {
                        if (extraIdx == primaryIdx) continue
                        mergedTx = mergePreferredTx(mergedTx, txList[extraIdx])
                        duplicateDepositIndicesToDrop.add(extraIdx)
                    }
                    matchedDepositIndices.add(primaryIdx)
                    val effectiveDepStatus = when {
                        resolvedDepStatus == "SUCCESS" || mergedTx.status == "SUCCESS" -> "SUCCESS"
                        resolvedDepStatus == "REJECTED" || mergedTx.status == "REJECTED" -> "REJECTED"
                        else -> "PENDING"
                    }
                    val finalOrderId = depOrderOrUtr.ifBlank { mergedTx.orderId }
                    val finalReqId = dep.requestId.ifBlank { mergedTx.requestId }
                    val resolvedDepTitle = if (mergedTx.title.isNotBlank() && !isDepositCompanionTitle(mergedTx.title)) {
                        mergedTx.title
                    } else {
                        defaultTitle
                    }
                    val effectiveDesc = when (effectiveDepStatus) {
                        "SUCCESS" -> if (finalOrderId.isNotBlank()) {
                            if (isOnlineDep) {
                                "$depGwName Successful (Order: $finalOrderId). Amount added to wallet."
                            } else {
                                "Payment approved (UTR: $finalOrderId). Amount added to wallet."
                            }
                        } else {
                            "Payment approved. Amount has been added to your wallet."
                        }
                        "REJECTED" -> if (finalOrderId.isNotBlank()) {
                            if (isOnlineDep) {
                                "$depGwName Failed (Order: $finalOrderId)."
                            } else {
                                "Payment rejected (UTR: $finalOrderId)."
                            }
                        } else {
                            if (isOnlineDep) "$depGwName Failed." else "Payment rejected."
                        }
                        else -> defaultDesc
                    }
                    txList[primaryIdx] = mergedTx.copy(
                        type = "DEPOSIT",
                        transactionType = "DEPOSIT",
                        direction = "CREDIT",
                        amount = if (mergedTx.amount > 0.0) kotlin.math.abs(mergedTx.amount) else absDepAmount,
                        amountPaise = if (mergedTx.amountPaise > 0L) mergedTx.amountPaise else MoneyUtils.doubleToPaise(absDepAmount),
                        title = resolvedDepTitle,
                        description = effectiveDesc,
                        status = effectiveDepStatus,
                        orderId = finalOrderId,
                        referenceId = finalOrderId,
                        depositId = dep.id,
                        requestId = finalReqId,
                        idempotencyKey = finalReqId.ifBlank { "deposit_${dep.id}" },
                        rejectionReason = if (effectiveDepStatus == "REJECTED") {
                            dep.effectiveAdminRemark.ifBlank { mergedTx.rejectionReason }
                        } else {
                            ""
                        },
                        createdAt = mergedTx.createdAt ?: dep.createdAt ?: dep.updatedAt,
                        processedAt = dep.processedAt ?: dep.updatedAt ?: mergedTx.processedAt ?: mergedTx.createdAt ?: dep.createdAt,
                        gateway = dep.gateway.ifBlank { mergedTx.gateway },
                        paymentMethod = dep.paymentMethod.ifBlank { mergedTx.paymentMethod }
                    )
                } else {
                    val synthId = dep.transactionId.ifBlank { "deposit_${dep.id}" }
                    txList.add(
                        WalletTransaction(
                            id = synthId,
                            userId = userId.ifBlank { dep.userId },
                            type = "DEPOSIT",
                            amount = absDepAmount,
                            amountPaise = MoneyUtils.doubleToPaise(absDepAmount),
                            balanceType = "MAIN",
                            title = defaultTitle,
                            description = defaultDesc,
                            status = resolvedDepStatus,
                            orderId = depOrderOrUtr,
                            rejectionReason = if (depIsRejected) dep.effectiveAdminRemark else "",
                            depositId = dep.id,
                            requestId = dep.requestId,
                            createdAt = dep.createdAt ?: dep.updatedAt,
                            transactionId = synthId,
                            referenceId = depOrderOrUtr,
                            transactionType = "DEPOSIT",
                            walletType = "MAIN",
                            direction = "CREDIT",
                            processedAt = dep.processedAt ?: dep.updatedAt ?: dep.createdAt,
                            idempotencyKey = dep.requestId.ifBlank { synthId },
                            gateway = dep.gateway,
                            paymentMethod = dep.paymentMethod
                        )
                    )
                    matchedDepositIndices.add(txList.lastIndex)
                }
            }

            // B2b. Even if `deposits` list was empty or had not emitted yet (or an unlinked companion doc was not
            // consumed in B2), collapse ANY Admin approve/reject companion DEPOSIT doc ("Deposit Approved",
            // "Deposit Rejected", or a SUCCESS/REJECTED doc paired with a PENDING/settled deposit doc of the
            // same amount) into ONE single deposit transaction!
            for (idx in txList.indices) {
                if (idx in duplicateDepositIndicesToDrop) continue
                val tx = txList[idx]
                val isAdminDecisionDeposit = tx.type == "DEPOSIT" && (
                    isDepositCompanionTitle(tx.title) ||
                        tx.status == "SUCCESS" ||
                        tx.status == "REJECTED"
                    )
                if (isAdminDecisionDeposit) {
                    val txNormUtr = DepositConfig.normalizeUtr(tx.orderId)
                    val primaryMatchIdx = txList.indices.firstOrNull { candidateIdx ->
                        if (candidateIdx == idx ||
                            candidateIdx in duplicateDepositIndicesToDrop ||
                            txList[candidateIdx].type != "DEPOSIT" ||
                            kotlin.math.abs(txList[candidateIdx].amount - tx.amount) >= 0.01
                        ) {
                            return@firstOrNull false
                        }
                        val cand = txList[candidateIdx]
                        val candNormUtr = DepositConfig.normalizeUtr(cand.orderId)
                        // Never merge two distinct deposits that have different valid 12-digit UTRs
                        if (txNormUtr.length >= 10 && txNormUtr.all { it.isDigit() } &&
                            candNormUtr.length >= 10 && candNormUtr.all { it.isDigit() } &&
                            txNormUtr != candNormUtr
                        ) {
                            return@firstOrNull false
                        }
                        val isPairable =
                            (isDepositCompanionTitle(tx.title) && !isDepositCompanionTitle(cand.title)) ||
                                (cand.status == "PENDING" && (tx.status == "SUCCESS" || tx.status == "REJECTED")) ||
                                (!isCanonicalTxId(tx.id) && isCanonicalTxId(cand.id) &&
                                    (tx.depositId.isBlank() || tx.depositId == cand.depositId) &&
                                    (txNormUtr.isBlank() || txNormUtr == candNormUtr))
                        isPairable && (
                            (tx.depositId.isNotBlank() && cand.depositId == tx.depositId) ||
                                (tx.requestId.isNotBlank() && cand.requestId == tx.requestId) ||
                                (txNormUtr.isNotBlank() && candNormUtr == txNormUtr) ||
                                isCloseTimestamp(cand.createdAt, tx.createdAt) ||
                                isAfterWithinWindow(tx.createdAt, cand.createdAt)
                            )
                    }
                    if (primaryMatchIdx != null) {
                        txList[primaryMatchIdx] = mergePreferredTx(txList[primaryMatchIdx], tx)
                        duplicateDepositIndicesToDrop.add(idx)
                    } else if (isDepositCompanionTitle(tx.title)) {
                        txList[idx] = tx.copy(
                            title = "Manual UPI",
                            direction = "CREDIT",
                            transactionType = "DEPOSIT"
                        )
                    }
                }
            }

            // C. Global logical deduplication across all transaction types (1 event = 1 row)
            val seenLogicalKeys = HashSet<String>()
            val mergedByLogicalKey = LinkedHashMap<String, WalletTransaction>()
            val orderedKeys = mutableListOf<String>()

            txList.forEachIndexed { index, tx ->
                if (index in duplicateWithdrawIndicesToDrop || index in duplicateDepositIndicesToDrop) {
                    return@forEachIndexed
                }

                val logicalKey = when {
                    tx.type == "WITHDRAWAL" && tx.withdrawalId.isNotBlank() ->
                        "WD_${tx.withdrawalId}"
                    tx.type == "WITHDRAWAL" && tx.requestId.isNotBlank() ->
                        "WD_REQ_${tx.requestId}"
                    tx.type == "WITHDRAWAL" && tx.referenceId.isNotBlank() ->
                        "WD_REF_${tx.referenceId.uppercase(Locale.US)}"
                    tx.type == "DEPOSIT" && tx.depositId.isNotBlank() ->
                        "DEP_${tx.depositId}"
                    tx.type == "DEPOSIT" && tx.requestId.isNotBlank() ->
                        "DEP_REQ_${tx.requestId}"
                    tx.type == "DEPOSIT" && tx.orderId.isNotBlank() ->
                        "DEP_UTR_${DepositConfig.normalizeUtr(tx.orderId)}_${MoneyUtils.doubleToPaise(tx.amount)}"
                    tx.type == "MATCH_ENTRY" && tx.tournamentId.isNotBlank() ->
                        "MATCH_ENTRY_${tx.tournamentId}_${tx.userId.ifBlank { userId }}"
                    tx.type == "MATCH_ENTRY" && tx.id.startsWith("match_entry_", ignoreCase = true) ->
                        "MATCH_ENTRY_ID_${tx.id.lowercase(Locale.US)}"
                    tx.requestId.isNotBlank() ->
                        "${tx.type}_REQ_${tx.requestId}"
                    else -> "ID_${tx.id.ifBlank { "${tx.type}_${tx.createdAt?.seconds}_${tx.amount}" }}"
                }

                val existing = mergedByLogicalKey[logicalKey]
                if (existing == null) {
                    mergedByLogicalKey[logicalKey] = tx
                    orderedKeys.add(logicalKey)
                    seenLogicalKeys.add(logicalKey)
                } else {
                    mergedByLogicalKey[logicalKey] = mergePreferredTx(existing, tx)
                }
            }

            val finalDeduplicated = orderedKeys.mapNotNull { mergedByLogicalKey[it] }

            // D. Sort newest first by createdAt with deterministic ID tie-breaker
            return finalDeduplicated.sortedWith(
                compareByDescending<WalletTransaction> { it.createdAt?.seconds ?: 0L }
                    .thenByDescending { it.createdAt?.nanoseconds ?: 0 }
                    .thenBy { it.id }
            )
        }

        private fun isCloseTimestamp(ts1: Timestamp?, ts2: Timestamp?): Boolean {
            if (ts1 == null || ts2 == null) return true
            return kotlin.math.abs(ts1.seconds - ts2.seconds) <= 86400L
        }

        private fun isAfterWithinWindow(tsAfter: Timestamp?, tsBefore: Timestamp?, maxWindowSeconds: Long = 30L * 86400L): Boolean {
            if (tsAfter == null || tsBefore == null) return true
            val diff = tsAfter.seconds - tsBefore.seconds
            return diff >= -300L && diff <= maxWindowSeconds
        }

        private fun isRefundAfterOrNearWithdrawal(refundTs: Timestamp?, withdrawalTs: Timestamp?): Boolean {
            if (refundTs == null || withdrawalTs == null) return true
            return refundTs.seconds >= (withdrawalTs.seconds - 300L)
        }
    }
}

