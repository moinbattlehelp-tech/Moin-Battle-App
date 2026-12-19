package com.example.data.repository

import com.example.base.FirestoreEmulatorTestBase
import com.example.data.model.UserProfile
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class WalletAndBroadcastRuleTest : FirestoreEmulatorTestBase() {

    private suspend fun seedUser(
        email: String,
        walletMain: Double,
        walletWinning: Double,
        userDocBalance: Double? = null,
        userDocWinning: Double? = null
    ): Triple<String, com.google.firebase.firestore.FirebaseFirestore, com.google.firebase.auth.FirebaseAuth> {
        val (userFs, userAuth) = getOrCreateEmulatorApp("emulator-user-${UUID.randomUUID()}")
        val uid = signInTestUser(email, userAuth)

        withTimeout(TIMEOUT_MS) {
            userFs.collection("users").document(uid).set(
                mapOf(
                    "userId" to uid,
                    "email" to email,
                    "fullName" to "Test Player",
                    "ffName" to "TestPlayerFF",
                    "ffUid" to "12345678",
                    "role" to "user",
                    "isBlocked" to false
                )
            ).await()
            userFs.collection("wallets").document(uid).set(
                mapOf(
                    "userId" to uid,
                    "mainBalance" to 0.0,
                    "bonusBalance" to 0.0,
                    "winningBalance" to 0.0,
                    "totalDeposited" to 0.0,
                    "totalWon" to 0.0
                )
            ).await()
        }

        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)

        withTimeout(TIMEOUT_MS) {
            adminFs.collection("wallets").document(uid).update(
                mapOf(
                    "mainBalance" to walletMain,
                    "winningBalance" to walletWinning,
                    "totalWon" to walletWinning
                )
            ).await()
            if (userDocBalance != null || userDocWinning != null) {
                val userUpdate = mutableMapOf<String, Any>()
                if (userDocBalance != null) {
                    userUpdate["balance"] = userDocBalance
                    userUpdate["walletBalance"] = userDocBalance
                }
                if (userDocWinning != null) {
                    userUpdate["winningBalance"] = userDocWinning
                }
                adminFs.collection("users").document(uid).update(userUpdate).await()
            }
        }
        return Triple(uid, userFs, userAuth)
    }

    @Test
    fun deposit_fixedAmounts50To500_succeedsAndCustomAmountIsRejected() = runBlocking {
        val email = "dep_${UUID.randomUUID()}@test.com"
        val (uid, userFs, userAuth) = seedUser(email, walletMain = 0.0, walletWinning = 0.0)
        val repo = TournamentRepository(appContext, userFs, userAuth)
        val profile = UserProfile(userId = uid, email = email, fullName = "DepPlayer", ffName = "DepFF", ffUid = "112233")

        val uniqueUtr = "4150${(10000000L..99999999L).random()}"
        val allowedRes = withTimeout(TIMEOUT_MS) {
            repo.submitDepositRequest(
                amount = 150,
                utr = uniqueUtr,
                paymentMethod = "UPI",
                screenshotUrl = "https://example.com/s.jpg",
                userProfile = profile
            )
        }
        assertTrue(
            "Expected deposit ₹150 to succeed, got: ${allowedRes.exceptionOrNull()} | cause=${allowedRes.exceptionOrNull()?.cause}",
            allowedRes.isSuccess
        )

        val userDeposits = withTimeout(TIMEOUT_MS) {
            repo.observeUserDeposits(uid).first { it.isNotEmpty() }
        }
        assertEquals(1, userDeposits.size)
        assertEquals(150.0, userDeposits[0].amount, 0.01)
        assertTrue(userDeposits[0].isPending)
        assertEquals(uniqueUtr, userDeposits[0].effectiveUtr)
        assertEquals("https://example.com/s.jpg", userDeposits[0].screenshotUrl)

        // Admin approves deposit -> credits mainBalance once; duplicate approval is rejected
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        val adminRepo = TournamentRepository(appContext, adminFs, adminAuth)

        val approveRes = withTimeout(TIMEOUT_MS) {
            adminRepo.adminApproveDeposit(userDeposits[0])
        }
        assertTrue("Admin deposit approval should succeed: ${approveRes.exceptionOrNull()}", approveRes.isSuccess)

        val walletAfterApprove = withTimeout(TIMEOUT_MS) {
            userFs.collection("wallets").document(uid).get().await()
        }
        assertEquals(150.0, walletAfterApprove.getDouble("mainBalance")!!, 0.01)

        val duplicateApproveRes = withTimeout(TIMEOUT_MS) {
            adminRepo.adminApproveDeposit(userDeposits[0])
        }
        assertTrue("Duplicate approval must fail so wallet is not double-credited", duplicateApproveRes.isFailure)

        // Submit second deposit and test Admin rejection -> wallet remains 150.0 & tx becomes FAILED
        val secondUtr = "4200${(10000000L..99999999L).random()}"
        val secondDepRes = withTimeout(TIMEOUT_MS) {
            repo.submitDepositRequest(
                amount = 200,
                utr = secondUtr,
                paymentMethod = "UPI",
                screenshotUrl = "https://example.com/s2.jpg",
                userProfile = profile
            )
        }
        assertTrue(secondDepRes.isSuccess)
        val secondDep = withTimeout(TIMEOUT_MS) {
            repo.observeUserDeposits(uid).first { list -> list.any { it.effectiveUtr == secondUtr } }
        }.first { it.effectiveUtr == secondUtr }

        val rejectRes = withTimeout(TIMEOUT_MS) {
            adminRepo.adminRejectDeposit(secondDep, "Invalid UTR screenshot")
        }
        assertTrue("Admin deposit rejection should succeed: ${rejectRes.exceptionOrNull()}", rejectRes.isSuccess)

        val rejectedDep = withTimeout(TIMEOUT_MS) {
            repo.observeUserDeposits(uid).first { list ->
                list.any { it.id == secondDep.id && it.isRejected }
            }
        }.first { it.id == secondDep.id }
        assertTrue(rejectedDep.isRejected)
        assertEquals("Invalid UTR screenshot", rejectedDep.effectiveAdminRemark)

        val walletAfterReject = withTimeout(TIMEOUT_MS) {
            userFs.collection("wallets").document(uid).get().await()
        }
        assertEquals(150.0, walletAfterReject.getDouble("mainBalance")!!, 0.01)

        val rejectedDepTxSnap = withTimeout(TIMEOUT_MS) {
            userFs.collection("transactions").document("deposit_${secondDep.id}").get().await()
        }
        assertEquals("REJECTED", rejectedDepTxSnap.getString("status"))
        assertEquals("Invalid UTR screenshot", rejectedDepTxSnap.getString("rejectionReason"))

        // Repeat rejection must fail cleanly
        val dupRejectDepRes = withTimeout(TIMEOUT_MS) {
            adminRepo.adminRejectDeposit(secondDep, "Invalid UTR screenshot")
        }
        assertTrue("Duplicate deposit rejection must fail cleanly", dupRejectDepRes.isFailure)

        // Blank UTR and < 12-digit UTR rejected at repository
        val blankUtrRes = withTimeout(TIMEOUT_MS) {
            repo.submitDepositRequest(
                amount = 100,
                utr = "   ",
                paymentMethod = "UPI",
                screenshotUrl = "https://example.com/s.jpg",
                userProfile = profile
            )
        }
        assertTrue("Expected blank UTR to fail", blankUtrRes.isFailure)

        val shortUtrRes = withTimeout(TIMEOUT_MS) {
            repo.submitDepositRequest(
                amount = 100,
                utr = "12345678901",
                paymentMethod = "UPI",
                screenshotUrl = "https://example.com/s.jpg",
                userProfile = profile
            )
        }
        assertTrue("Expected 11-digit UTR to fail", shortUtrRes.isFailure)

        // Custom amount rejected at repository
        val customRes = withTimeout(TIMEOUT_MS) {
            repo.submitDepositRequest(
                amount = 75,
                utr = "407512345678",
                paymentMethod = "UPI",
                screenshotUrl = "https://example.com/s.jpg",
                userProfile = profile
            )
        }
        assertTrue("Expected custom amount ₹75 to fail", customRes.isFailure)

        // Direct Firestore bypass with custom amount 75 also denied by rules
        val directErr = try {
            withTimeout(TIMEOUT_MS) {
                userFs.collection("deposits").document("custom_75").set(
                    mapOf(
                        "userId" to uid,
                        "amount" to 75,
                        "utr" to "UTR75DIRECT",
                        "status" to "PENDING",
                        "balanceCredited" to false
                    )
                ).await()
            }
            null
        } catch (e: Throwable) {
            e.unwrapFirestoreException()
        }
        assertNotNull("Direct custom deposit write must fail rules", directErr)
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, directErr!!.code)

        userAuth.signOut()
    }

    @Test
    fun promoCode_redeemExecutesAllReadsBeforeWrites_andCreditsWalletAtomically() = runBlocking {
        val email = "promo_${UUID.randomUUID()}@test.com"
        val (uid, userFs, userAuth) = seedUser(email, walletMain = 20.0, walletWinning = 0.0, userDocBalance = 20.0)

        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)

        val promoCodeStr = "MOIN50_${UUID.randomUUID().toString().take(4).uppercase()}"
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("promo_codes").document("promo_test_50").set(
                mapOf(
                    "code" to promoCodeStr,
                    "bonusAmount" to 50,
                    "rewardType" to "bonus",
                    "usageLimit" to 10,
                    "usedCount" to 0,
                    "usedByUsers" to emptyList<String>(),
                    "enabled" to true,
                    "expiryDate" to "2099-12-31"
                )
            ).await()
        }

        val userRepo = TournamentRepository(appContext, userFs, userAuth)
        val redeemRes = withTimeout(TIMEOUT_MS) {
            userRepo.redeemPromoCode(userId = uid, rawCode = promoCodeStr)
        }
        assertTrue(
            "Expected promo code redemption to succeed (reads before writes + rules), got: ${redeemRes.exceptionOrNull()}",
            redeemRes.isSuccess
        )
        assertEquals(50.0, redeemRes.getOrThrow().amount, 0.01)

        val walletSnap = withTimeout(TIMEOUT_MS) { userFs.collection("wallets").document(uid).get().await() }
        assertEquals(50.0, walletSnap.getDouble("bonusBalance")!!, 0.01)

        // Second attempt by same user must fail with already redeemed
        val duplicateRes = withTimeout(TIMEOUT_MS) {
            userRepo.redeemPromoCode(userId = uid, rawCode = promoCodeStr)
        }
        assertTrue("Duplicate promo code redemption must fail", duplicateRes.isFailure)
        assertEquals("You have already used this promo code", duplicateRes.exceptionOrNull()?.message)

        userAuth.signOut()
    }

    @Test
    fun withdrawal_succeedsWhenUsersDocHasZeroBalanceAndOnlyWalletHasWinnings() = runBlocking {
        val email = "wd_${UUID.randomUUID()}@test.com"
        // Exact scenario causing PERMISSION_DENIED previously:
        // wallets/{uid} has winningBalance=250, users/{uid} has 0 balance fields
        val (uid, userFs, userAuth) = seedUser(
            email = email,
            walletMain = 50.0,
            walletWinning = 250.0,
            userDocBalance = null,
            userDocWinning = null
        )
        val repo = TournamentRepository(appContext, userFs, userAuth)

        val wdRes = withTimeout(TIMEOUT_MS) {
            repo.submitWithdrawalRequest(
                amount = 100,
                upiId = "winner@upi",
                accountHolderName = "Winner"
            )
        }
        assertTrue("Expected withdrawal ₹100 to succeed, got: ${wdRes.exceptionOrNull()}", wdRes.isSuccess)

        val walletSnap = withTimeout(TIMEOUT_MS) { userFs.collection("wallets").document(uid).get().await() }
        assertEquals(150.0, walletSnap.getDouble("winningBalance")!!, 0.01)

        val withdrawals = withTimeout(TIMEOUT_MS) {
            repo.observeUserWithdrawals(uid).first { it.isNotEmpty() }
        }
        assertEquals(1, withdrawals.size)
        assertEquals(100.0, withdrawals[0].amount, 0.01)
        assertEquals("PENDING", withdrawals[0].status)

        val txs = withTimeout(TIMEOUT_MS) {
            repo.observeTransactions(uid).first { it.isNotEmpty() }
        }
        assertEquals(1, txs.size)
        assertTrue(txs.any { it.type == "WITHDRAWAL" && it.amount == 100.0 && it.status == "PENDING" })

        userAuth.signOut()
    }

    @Test
    fun broadcastNotificationsAndInAppAnnouncements_deliverToRegularUser() = runBlocking {
        val email = "notif_${UUID.randomUUID()}@test.com"
        val (uid, userFs, userAuth) = seedUser(email, walletMain = 0.0, walletWinning = 0.0)
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)

        val adminRepo = TournamentRepository(appContext, adminFs, adminAuth)
        val bcastRes = withTimeout(TIMEOUT_MS) {
            adminRepo.adminSendBroadcastNotification("Mega Giveaway", "Join Room #99 at 8 PM")
        }
        assertTrue("Admin broadcast should succeed: ${bcastRes.exceptionOrNull()}", bcastRes.isSuccess)

        val annRes = withTimeout(TIMEOUT_MS) {
            adminRepo.adminUpdateAnnouncement("Grand Finale Tonight at 9 PM!")
        }
        assertTrue("Admin announcement should succeed: ${annRes.exceptionOrNull()}", annRes.isSuccess)

        // Also simulate Admin Web writing updatedAt as ISO string on appSettings/global
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("appSettings").document("global").update(
                mapOf("updatedAt" to "2026-11-13T10:30:00.000Z")
            ).await()
        }

        val userRepo = TournamentRepository(appContext, userFs, userAuth)
        val notifs = withTimeout(TIMEOUT_MS) {
            userRepo.observeNotifications(uid).first { list ->
                list.any { it.title == "Mega Giveaway" }
            }
        }
        assertTrue(notifs.any { it.message == "Join Room #99 at 8 PM" && it.isBroadcast })

        val settings = withTimeout(TIMEOUT_MS) {
            userRepo.observeAppSettings().first { it.announcement == "Grand Finale Tonight at 9 PM!" }
        }
        assertEquals("Grand Finale Tonight at 9 PM!", settings.announcement)

        val announcements = withTimeout(TIMEOUT_MS) {
            userRepo.observeAnnouncements().first { it.isNotEmpty() }
        }
        assertEquals("Grand Finale Tonight at 9 PM!", announcements[0].message)

        userAuth.signOut()
    }

    @Test
    fun withdrawal_idempotentClientRequestIdAndOversizedRejection_andSingleRefundOnReject() = runBlocking {
        val email = "wd_idemp_${UUID.randomUUID()}@test.com"
        val (uid, userFs, userAuth) = seedUser(
            email = email,
            walletMain = 50.0,
            walletWinning = 1000.0,
            userDocBalance = 50.0,
            userDocWinning = 1000.0
        )
        val repo = TournamentRepository(appContext, userFs, userAuth)
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        val adminRepo = TournamentRepository(appContext, adminFs, adminAuth)

        // 1. Oversized concatenated amount (180008000) rejected safely without creating docs
        val oversizedRes = withTimeout(TIMEOUT_MS) {
            repo.submitWithdrawalRequest(
                amount = 180008000,
                upiId = "winner@upi",
                accountHolderName = "Winner",
                clientRequestId = "req_huge"
            )
        }
        assertTrue(oversizedRes.isFailure)

        // 2. Five retries/taps with identical clientRequestId -> ONLY 1 withdrawal, 1 tx, single ₹300 deduction
        val reqId = "wd_req_${UUID.randomUUID().toString().take(8)}"
        repeat(5) {
            val res = withTimeout(TIMEOUT_MS) {
                repo.submitWithdrawalRequest(
                    amount = 300,
                    upiId = "winner@upi",
                    accountHolderName = "Winner",
                    clientRequestId = reqId
                )
            }
            assertTrue("Idempotent retry #$it should succeed without duplicating: ${res.exceptionOrNull()}", res.isSuccess)
        }

        val withdrawalsSnap = withTimeout(TIMEOUT_MS) {
            userFs.collection("withdrawals").whereEqualTo("userId", uid).get().await()
        }
        assertEquals("Must create exactly 1 withdrawal doc", 1, withdrawalsSnap.size())

        val txSnap = withTimeout(TIMEOUT_MS) {
            userFs.collection("transactions").whereEqualTo("userId", uid).get().await()
        }
        assertEquals("Must create exactly 1 transaction doc", 1, txSnap.size())
        val txDocBefore = txSnap.documents[0]
        val origTxId = txDocBefore.id
        val origAmount = txDocBefore.getDouble("amount")
        val origUpi = txDocBefore.getString("upiId")
        val origDesc = txDocBefore.getString("description")
        val origRefId = txDocBefore.getString("referenceId")
        val origCreatedAt = txDocBefore.getTimestamp("createdAt")
        assertEquals("PENDING", txDocBefore.getString("status"))

        val walletAfterReq = withTimeout(TIMEOUT_MS) { userFs.collection("wallets").document(uid).get().await() }
        assertEquals(700.0, walletAfterReq.getDouble("winningBalance")!!, 0.01)

        // 3. Admin marks PROCESSING -> still strictly 1 tx doc, only status changes
        val wObj = repo.observeUserWithdrawals(uid).first { it.isNotEmpty() }.first()
        val procRes = withTimeout(TIMEOUT_MS) { adminRepo.adminMarkWithdrawalProcessing(wObj) }
        assertTrue("Marking PROCESSING should succeed: ${procRes.exceptionOrNull()}", procRes.isSuccess)
        val txSnapAfterProc = withTimeout(TIMEOUT_MS) {
            userFs.collection("transactions").whereEqualTo("userId", uid).get().await()
        }
        assertEquals("Must still have exactly 1 tx doc after PROCESSING", 1, txSnapAfterProc.size())
        assertEquals(origTxId, txSnapAfterProc.documents[0].id)
        assertEquals("PROCESSING", txSnapAfterProc.documents[0].getString("status"))
        assertEquals(origDesc, txSnapAfterProc.documents[0].getString("description"))
        assertEquals(origRefId, txSnapAfterProc.documents[0].getString("referenceId"))

        // 4. Rejecting/failing withdrawal twice -> refunds ₹300 ONLY once (1000.0), updates SAME single tx to FAILED
        val wProcessing = repo.observeUserWithdrawals(uid).first { it.any { w -> w.status == "PROCESSING" } }.first()
        val reject1 = withTimeout(TIMEOUT_MS) { adminRepo.adminRejectWithdrawal(wProcessing, "Invalid VPA") }
        assertTrue("First rejection should succeed: ${reject1.exceptionOrNull()}", reject1.isSuccess)
        val reject2 = withTimeout(TIMEOUT_MS) { adminRepo.adminRejectWithdrawal(wProcessing, "Invalid VPA") }
        assertTrue("Second rejection must fail cleanly without double refund", reject2.isFailure)

        val walletAfterReject = withTimeout(TIMEOUT_MS) { userFs.collection("wallets").document(uid).get().await() }
        assertEquals(1000.0, walletAfterReject.getDouble("winningBalance")!!, 0.01)

        val txSnapAfterFail = withTimeout(TIMEOUT_MS) {
            userFs.collection("transactions").whereEqualTo("userId", uid).get().await()
        }
        assertEquals("Must still have strictly 1 tx doc after REJECTED (no duplicate refund tx)", 1, txSnapAfterFail.size())
        val txDocAfterFail = txSnapAfterFail.documents[0]
        assertEquals(origTxId, txDocAfterFail.id)
        assertEquals("REJECTED", txDocAfterFail.getString("status"))
        assertEquals("Invalid VPA", txDocAfterFail.getString("rejectionReason"))
        assertEquals(origAmount!!, txDocAfterFail.getDouble("amount")!!, 0.001)
        assertEquals(origUpi, txDocAfterFail.getString("upiId"))
        assertEquals(origDesc, txDocAfterFail.getString("description"))
        assertEquals(origRefId, txDocAfterFail.getString("referenceId"))
        assertEquals(origCreatedAt, txDocAfterFail.getTimestamp("createdAt"))

        // Verify reconciled stream also exposes strictly 1 REJECTED withdrawal with reason and zero refund tx
        val reconciledAfterReject = withTimeout(TIMEOUT_MS) {
            repo.observeTransactions(uid).first { list -> list.any { it.status == "REJECTED" } }
        }
        assertEquals(1, reconciledAfterReject.size)
        assertEquals("WITHDRAWAL", reconciledAfterReject[0].type)
        assertEquals("REJECTED", reconciledAfterReject[0].status)
        assertEquals("Invalid VPA", reconciledAfterReject[0].rejectionReason)

        userAuth.signOut()
    }

    @Test
    fun deposit_idempotentClientRequestId_normalizesUtr_andUpdatesSingleTransactionOnApprove() = runBlocking {
        val email = "dep_idemp_${UUID.randomUUID()}@test.com"
        val (uid, userFs, userAuth) = seedUser(email, walletMain = 0.0, walletWinning = 0.0)
        val repo = TournamentRepository(appContext, userFs, userAuth)
        val profile = UserProfile(userId = uid, email = email, fullName = "DepIdemp", ffName = "DepFF", ffUid = "998877")

        val rawUtr = "5200${(10000000L..99999999L).random()}"
        val reqId = "dep_req_${UUID.randomUUID().toString().take(8)}"

        // 1. Repeat 5 times with same clientRequestId -> 1 deposit doc, 1 tx doc
        repeat(5) {
            val res = withTimeout(TIMEOUT_MS) {
                repo.submitDepositRequest(
                    amount = 200,
                    utr = rawUtr,
                    paymentMethod = "UPI",
                    screenshotUrl = "https://example.com/dep.jpg",
                    userProfile = profile,
                    clientRequestId = reqId
                )
            }
            assertTrue("Deposit retry #$it should succeed: ${res.exceptionOrNull()}", res.isSuccess)
        }

        val deps = withTimeout(TIMEOUT_MS) {
            userFs.collection("deposits").whereEqualTo("userId", uid).get().await()
        }
        assertEquals("Must create exactly 1 deposit doc", 1, deps.size())

        val txsBeforeApprove = withTimeout(TIMEOUT_MS) {
            userFs.collection("transactions").whereEqualTo("userId", uid).get().await()
        }
        assertEquals("Must create exactly 1 PENDING tx doc before approval", 1, txsBeforeApprove.size())
        assertEquals("PENDING", txsBeforeApprove.documents[0].getString("status"))

        // 2. Duplicate UTR differing only by whitespace must fail even with new clientRequestId
        val spacedUpperUtr = "  ${rawUtr.chunked(4).joinToString(" ")}  "
        val dupUtrRes = withTimeout(TIMEOUT_MS) {
            repo.submitDepositRequest(
                amount = 200,
                utr = spacedUpperUtr,
                paymentMethod = "UPI",
                screenshotUrl = "https://example.com/dep2.jpg",
                userProfile = profile,
                clientRequestId = "new_req_${UUID.randomUUID().toString().take(6)}"
            )
        }
        assertTrue("Duplicate normalized UTR must be rejected", dupUtrRes.isFailure)

        // 3. Admin approves -> credits ₹200 once & updates the SINGLE existing tx doc from PENDING -> SUCCESS
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        val adminRepo = TournamentRepository(appContext, adminFs, adminAuth)

        val depModel = repo.observeUserDeposits(uid).first { it.isNotEmpty() }.first()
        val approveRes = withTimeout(TIMEOUT_MS) { adminRepo.adminApproveDeposit(depModel) }
        assertTrue("Approve must succeed: ${approveRes.exceptionOrNull()}", approveRes.isSuccess)

        val txsAfterApprove = withTimeout(TIMEOUT_MS) {
            userFs.collection("transactions").whereEqualTo("userId", uid).get().await()
        }
        assertEquals("Approval must update single tx doc without adding duplicate", 1, txsAfterApprove.size())
        assertEquals("SUCCESS", txsAfterApprove.documents[0].getString("status"))

        val walletSnap = withTimeout(TIMEOUT_MS) { userFs.collection("wallets").document(uid).get().await() }
        assertEquals(200.0, walletSnap.getDouble("mainBalance")!!, 0.01)

        userAuth.signOut()
    }

    @Test
    fun userProfile_avatarUploadSucceeds_andFreeFireNameEnforces60DayCooldown() = runBlocking {
        val email = "profile_ff_${UUID.randomUUID()}@test.com"
        val (uid, userFs, userAuth) = seedUser(email, walletMain = 0.0, walletWinning = 0.0)
        val repo = TournamentRepository(appContext, userFs, userAuth)

        // 1. Profile avatar upload (falls back cleanly to Base64 data URL in test environment) updates avatarUrl
        val sampleJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val avatarRes = withTimeout(TIMEOUT_MS) {
            repo.uploadAndSaveProfileAvatar(sampleJpeg)
        }
        assertTrue("Profile avatar save should succeed: ${avatarRes.exceptionOrNull()}", avatarRes.isSuccess)
        val snapAfterAvatar = withTimeout(TIMEOUT_MS) { userFs.collection("users").document(uid).get().await() }
        assertTrue(snapAfterAvatar.getString("avatarUrl").orEmpty().startsWith("data:image/jpeg;base64,"))

        // 2. First Free Fire Name change succeeds and stamps ffNameLastChangedAt
        val firstChange = withTimeout(TIMEOUT_MS) {
            repo.updateFreeFireName("MoinLegendFF")
        }
        assertTrue("First ffName change should succeed: ${firstChange.exceptionOrNull()}", firstChange.isSuccess)

        val refreshed = withTimeout(TIMEOUT_MS) { repo.refreshUserProfile(uid) }
        assertNotNull(refreshed)
        assertEquals("MoinLegendFF", refreshed!!.ffName)
        assertNotNull(refreshed.ffNameLastChangedAt)
        assertFalse("Should be on 60-day cooldown immediately after changing", refreshed.canChangeFfName())
        assertTrue("Days remaining should be >= 59", refreshed.daysUntilFfNameChange() >= 59)

        // 3. Second Free Fire Name change within 60 days is rejected by repository AND by Firestore rules
        val secondChange = withTimeout(TIMEOUT_MS) {
            repo.updateFreeFireName("AnotherNameTooSoon")
        }
        assertTrue("Second ffName change within 60 days must fail", secondChange.isFailure)
        assertTrue(secondChange.exceptionOrNull()?.message?.contains("60 days", ignoreCase = true) == true)

        val directRuleBypassErr = try {
            withTimeout(TIMEOUT_MS) {
                userFs.collection("users").document(uid).update(
                    mapOf(
                        "userId" to uid,
                        "ffName" to "BypassAttempt",
                        "freeFireName" to "BypassAttempt"
                    )
                ).await()
            }
            null
        } catch (e: Throwable) {
            e.unwrapFirestoreException()
        }
        assertNotNull("Direct Firestore bypass within 60 days must be denied by security rules", directRuleBypassErr)
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, directRuleBypassErr!!.code)

        userAuth.signOut()
    }

    @Test
    fun withdrawal_processingToSuccess_keepsSingleTransactionUnchangedExceptStatus() = runBlocking {
        val email = "wd_succ_${UUID.randomUUID()}@test.com"
        val (uid, userFs, userAuth) = seedUser(
            email = email,
            walletMain = 0.0,
            walletWinning = 600.0,
            userDocBalance = 0.0,
            userDocWinning = 600.0
        )
        val repo = TournamentRepository(appContext, userFs, userAuth)
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        val adminRepo = TournamentRepository(appContext, adminFs, adminAuth)

        val reqId = "wd_succ_${UUID.randomUUID().toString().take(8)}"
        val submitRes = withTimeout(TIMEOUT_MS) {
            repo.submitWithdrawalRequest(
                amount = 250,
                upiId = "",
                accountHolderName = "Moin Player",
                bankAccount = "123456789012",
                ifscCode = "SBIN0001234",
                clientRequestId = reqId
            )
        }
        assertTrue("Bank withdrawal should succeed: ${submitRes.exceptionOrNull()}", submitRes.isSuccess)

        val txBeforeSnap = withTimeout(TIMEOUT_MS) {
            userFs.collection("transactions").whereEqualTo("userId", uid).get().await()
        }
        assertEquals(1, txBeforeSnap.size())
        val txBefore = txBeforeSnap.documents[0]
        val origId = txBefore.id
        val origAmount = txBefore.getDouble("amount")!!
        val origBank = txBefore.getString("bankAccount")
        val origIfsc = txBefore.getString("ifscCode")
        val origRef = txBefore.getString("referenceId")
        val origCreatedAt = txBefore.getTimestamp("createdAt")
        assertEquals("PENDING", txBefore.getString("status"))

        val wPending = repo.observeUserWithdrawals(uid).first { it.isNotEmpty() }.first()
        assertEquals("PENDING", wPending.status)

        // Transition PENDING -> PROCESSING
        val procRes = withTimeout(TIMEOUT_MS) { adminRepo.adminMarkWithdrawalProcessing(wPending) }
        assertTrue("PENDING -> PROCESSING must succeed: ${procRes.exceptionOrNull()}", procRes.isSuccess)
        val wProcessing = repo.observeUserWithdrawals(uid).first { it.any { w -> w.status == "PROCESSING" } }.first()
        assertEquals("PROCESSING", wProcessing.status)

        // Transition PROCESSING -> SUCCESS
        val approveRes = withTimeout(TIMEOUT_MS) { adminRepo.adminApproveWithdrawal(wProcessing, "UTR998877665544") }
        assertTrue("PROCESSING -> SUCCESS must succeed: ${approveRes.exceptionOrNull()}", approveRes.isSuccess)

        // Second approval attempt must fail (prevent duplicate processing)
        val dupApproveRes = withTimeout(TIMEOUT_MS) { adminRepo.adminApproveWithdrawal(wProcessing, "UTR998877665544") }
        assertTrue("Duplicate withdrawal approval must fail", dupApproveRes.isFailure)

        val txAfterSnap = withTimeout(TIMEOUT_MS) {
            userFs.collection("transactions").whereEqualTo("userId", uid).get().await()
        }
        assertEquals("Must remain strictly 1 transaction doc after SUCCESS", 1, txAfterSnap.size())
        val txAfter = txAfterSnap.documents[0]
        assertEquals(origId, txAfter.id)
        assertEquals("SUCCESS", txAfter.getString("status"))
        assertEquals(origAmount, txAfter.getDouble("amount")!!, 0.001)
        assertEquals(origBank, txAfter.getString("bankAccount"))
        assertEquals(origIfsc, txAfter.getString("ifscCode"))
        assertEquals(origRef, txAfter.getString("referenceId"))
        assertEquals(origCreatedAt, txAfter.getTimestamp("createdAt"))

        // User App reconciled transaction stream also shows strictly 1 SUCCESS withdrawal
        val observedTxs = withTimeout(TIMEOUT_MS) {
            repo.observeTransactions(uid).first { list -> list.any { it.status == "SUCCESS" } }
        }
        assertEquals(1, observedTxs.size)
        assertEquals("SUCCESS", observedTxs[0].status)
        assertEquals(origId, observedTxs[0].id)

        userAuth.signOut()
    }

    @Test
    fun deposit_succeedsWhenUserProfileLacksRoleField_andAdminCreditsWalletOnce() = runBlocking {
        val email = "dep_norole_${UUID.randomUUID()}@test.com"
        val (userFs, userAuth) = getOrCreateEmulatorApp("emulator-user-${UUID.randomUUID()}")
        val uid = signInTestUser(email, userAuth)

        // Seed user document WITHOUT `role` field (exact condition that triggered PERMISSION_DENIED previously)
        withTimeout(TIMEOUT_MS) {
            userFs.collection("users").document(uid).set(
                mapOf(
                    "userId" to uid,
                    "email" to email,
                    "ffName" to "NoRoleFF",
                    "ffUid" to "1234567890",
                    "accountStatus" to "active"
                )
            ).await()
            userFs.collection("wallets").document(uid).set(
                mapOf(
                    "userId" to uid,
                    "mainBalance" to 0.0,
                    "bonusBalance" to 0.0,
                    "winningBalance" to 0.0,
                    "totalDeposited" to 0.0,
                    "totalWon" to 0.0
                )
            ).await()
        }

        val repo = TournamentRepository(appContext, userFs, userAuth)
        val profile = UserProfile(userId = uid, email = email, fullName = "NoRoleFF", ffName = "NoRoleFF", ffUid = "1234567890")
        val uniqueUtr = "6300${(10000000L..99999999L).random()}"
        val submitRes = withTimeout(TIMEOUT_MS) {
            repo.submitDepositRequest(
                amount = 250,
                utr = uniqueUtr,
                paymentMethod = "UPI",
                screenshotUrl = "https://example.com/receipt.jpg",
                userProfile = profile,
                clientRequestId = "norole_dep_${UUID.randomUUID().toString().take(8)}"
            )
        }
        assertTrue(
            "Deposit submission must succeed without PERMISSION_DENIED when users doc has no role field: ${submitRes.exceptionOrNull()}",
            submitRes.isSuccess
        )

        val dep = withTimeout(TIMEOUT_MS) {
            repo.observeUserDeposits(uid).first { it.isNotEmpty() }
        }.first()
        assertEquals(250.0, dep.amount, 0.01)

        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        val adminRepo = TournamentRepository(appContext, adminFs, adminAuth)

        val approve1 = withTimeout(TIMEOUT_MS) { adminRepo.adminApproveDeposit(dep) }
        assertTrue("Admin deposit approval should succeed: ${approve1.exceptionOrNull()}", approve1.isSuccess)

        val approve2 = withTimeout(TIMEOUT_MS) { adminRepo.adminApproveDeposit(dep) }
        assertTrue("Second approval must be rejected to prevent duplicate wallet credit", approve2.isFailure)

        val walletAfter = withTimeout(TIMEOUT_MS) { userFs.collection("wallets").document(uid).get().await() }
        assertEquals(250.0, walletAfter.getDouble("mainBalance")!!, 0.01)

        userAuth.signOut()
    }

    @Test
    fun promoCode_adminWebSchema_caseInsensitiveExactRewardLiveUpdatesAndAllValidations() = runBlocking {
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)

        val suffix = UUID.randomUUID().toString().take(5).lowercase()
        val mixedCode = "MBonus5_$suffix"
        val docId = "admin_web_promo_$suffix"

        // 1. Seed Admin Web style promo code in primary `promoCodes` collection (random docId != code, lowercase/mixed code, amount/bonusAmount=5, maxUses=2, usedCount=0, usedBy=[], isActive=true, Timestamp expiry)
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("promoCodes").document(docId).set(
                mapOf(
                    "code" to "  $mixedCode  ",
                    "normalizedCode" to mixedCode.uppercase(),
                    "bonusAmount" to 5.0,
                    "amount" to 5.0,
                    "walletType" to "BONUS",
                    "balanceType" to "BONUS",
                    "usageLimit" to 2,
                    "maxUses" to 2,
                    "usedCount" to 0,
                    "usedBy" to emptyList<String>(),
                    "isActive" to true,
                    "active" to true,
                    "expiresAt" to com.google.firebase.Timestamp(4_102_444_800L, 0)
                )
            ).await()
        }

        // User 1 redeems using lowercase + leading/trailing spaces -> must resolve from promoCodes and credit EXACT ₹5
        val (uid1, u1Fs, u1Auth) = seedUser("promo_u1_$suffix@test.com", walletMain = 0.0, walletWinning = 0.0, userDocBalance = 0.0)
        val u1Repo = TournamentRepository(appContext, u1Fs, u1Auth)

        val r1 = withTimeout(TIMEOUT_MS) {
            u1Repo.redeemPromoCode(uid1, "   ${mixedCode.lowercase()}   ")
        }
        assertTrue("Expected exact ₹5 redemption to succeed, got: ${r1.exceptionOrNull()}", r1.isSuccess)
        assertEquals(5.0, r1.getOrThrow().amount, 0.001)
        assertEquals("BONUS", r1.getOrThrow().balanceType)

        val w1 = withTimeout(TIMEOUT_MS) { u1Fs.collection("wallets").document(uid1).get().await() }
        assertEquals(5.0, w1.getDouble("bonusBalance")!!, 0.001)

        // Verify promo doc in `promoCodes` updated ONLY existing Admin fields (usedCount=1, usedBy contains uid1, no invented redemptionCount/usedByUsers)
        val promoAfter1 = withTimeout(TIMEOUT_MS) { adminFs.collection("promoCodes").document(docId).get().await() }
        assertEquals(1L, promoAfter1.getLong("usedCount"))
        assertFalse("Must not invent redemptionCount field on Admin doc", promoAfter1.contains("redemptionCount"))
        assertFalse("Must not invent usedByUsers field on Admin doc", promoAfter1.contains("usedByUsers"))
        assertTrue((promoAfter1.get("usedBy") as? List<*>)?.contains(uid1) == true)

        // Same user tries again -> exact error message "Already Redeemed"
        val r1Dup = withTimeout(TIMEOUT_MS) { u1Repo.redeemPromoCode(uid1, mixedCode.uppercase()) }
        assertTrue(r1Dup.isFailure)
        assertEquals("Already Redeemed", r1Dup.exceptionOrNull()?.message)
        u1Auth.signOut()

        // 2. Admin disables promo -> User 2 immediately sees "Promo Code Not Active" (fresh server read)
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("promoCodes").document(docId).update("isActive", false).await()
        }
        val (uid2, u2Fs, u2Auth) = seedUser("promo_u2_$suffix@test.com", walletMain = 0.0, walletWinning = 0.0, userDocBalance = 0.0)
        val u2Repo = TournamentRepository(appContext, u2Fs, u2Auth)

        val r2Disabled = withTimeout(TIMEOUT_MS) { u2Repo.redeemPromoCode(uid2, mixedCode) }
        assertTrue(r2Disabled.isFailure)
        assertEquals("Promo Code Not Active", r2Disabled.exceptionOrNull()?.message)

        // 3. Admin re-enables and updates reward to ₹7.50 -> User 2 gets exact ₹7.50 live reward
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("promoCodes").document(docId).update(
                mapOf("isActive" to true, "bonusAmount" to 7.5, "amount" to 7.5)
            ).await()
        }
        val r2Live = withTimeout(TIMEOUT_MS) { u2Repo.redeemPromoCode(uid2, mixedCode) }
        assertTrue("Expected live updated ₹7.50 redemption to succeed, got: ${r2Live.exceptionOrNull()}", r2Live.isSuccess)
        assertEquals(7.5, r2Live.getOrThrow().amount, 0.001)
        val w2 = withTimeout(TIMEOUT_MS) { u2Fs.collection("wallets").document(uid2).get().await() }
        assertEquals(7.5, w2.getDouble("bonusBalance")!!, 0.001)
        u2Auth.signOut()

        // 4. Usage limit (2/2) reached -> User 3 gets exact usage limit message "Usage Limit Reached"
        val (uid3, u3Fs, u3Auth) = seedUser("promo_u3_$suffix@test.com", walletMain = 0.0, walletWinning = 0.0, userDocBalance = 0.0)
        val u3Repo = TournamentRepository(appContext, u3Fs, u3Auth)

        val r3Limit = withTimeout(TIMEOUT_MS) { u3Repo.redeemPromoCode(uid3, mixedCode) }
        assertTrue(r3Limit.isFailure)
        assertEquals("Usage Limit Reached", r3Limit.exceptionOrNull()?.message)

        // 5. Invalid code -> exact error message "Invalid Promo Code"
        val rInvalid = withTimeout(TIMEOUT_MS) { u3Repo.redeemPromoCode(uid3, "NO_SUCH_CODE_$suffix") }
        assertTrue(rInvalid.isFailure)
        assertEquals("Invalid Promo Code", rInvalid.exceptionOrNull()?.message)

        // 6. Expired promo (past Timestamp) -> exact error message "Promo Code Expired"
        val expCode = "EXP_$suffix".uppercase()
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("promoCodes").document("exp_$suffix").set(
                mapOf(
                    "code" to expCode,
                    "bonusAmount" to 15,
                    "isActive" to true,
                    "expiresAt" to com.google.firebase.Timestamp(1_577_836_800L, 0)
                )
            ).await()
        }
        val rExpired = withTimeout(TIMEOUT_MS) { u3Repo.redeemPromoCode(uid3, expCode) }
        assertTrue(rExpired.isFailure)
        assertEquals("Promo Code Expired", rExpired.exceptionOrNull()?.message)

        // 7. Minimum deposit requirement -> exact error message with Admin-configured amount
        val minDepCode = "MINDEP_$suffix".uppercase()
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("promoCodes").document("mindep_$suffix").set(
                mapOf(
                    "code" to minDepCode,
                    "bonusAmount" to 25,
                    "minimumDeposit" to 100,
                    "isActive" to true
                )
            ).await()
        }
        val rMinDep = withTimeout(TIMEOUT_MS) { u3Repo.redeemPromoCode(uid3, minDepCode) }
        assertTrue(rMinDep.isFailure)
        assertEquals("Minimum Deposit Required: ₹100", rMinDep.exceptionOrNull()?.message)

        u3Auth.signOut()
    }

    companion object {
        private const val ADMIN_EMAIL = "allgaming95110@gmail.com"
        private const val TIMEOUT_MS = 10_000L
    }
}


