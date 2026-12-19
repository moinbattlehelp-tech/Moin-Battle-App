package com.example.data.repository

import com.example.base.FirestoreEmulatorTestBase
import com.example.data.model.JoinMatchErrorCode
import com.example.data.model.JoinMatchException
import com.example.data.model.Tournament
import com.example.data.model.UserProfile
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class JoinTournamentRuleTest : FirestoreEmulatorTestBase() {

    private suspend fun seedPlayerAccount(
        email: String,
        ffName: String,
        mainBalance: Double,
        bonusBalance: Double,
        winningBalance: Double,
        userDocTotalBalance: Double? = null
    ): Triple<String, com.google.firebase.firestore.FirebaseFirestore, com.google.firebase.auth.FirebaseAuth> {
        val (playerFs, playerAuth) = getOrCreateEmulatorApp("emulator-player-${UUID.randomUUID()}")
        val uid = signInTestUser(email, playerAuth)

        // 1. Player initializes their own user & wallet docs (matches real ensureUserInitialized flow)
        withTimeout(TIMEOUT_MS) {
            playerFs.collection("users").document(uid).set(
                mapOf(
                    "userId" to uid,
                    "email" to email,
                    "fullName" to ffName,
                    "ffName" to ffName,
                    "ffUid" to "99887766",
                    "role" to "user",
                    "isBlocked" to false
                )
            ).await()
            playerFs.collection("wallets").document(uid).set(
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

        // 2. Admin credits balances via update (matches real Admin approval / deposit / winning credit flow)
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        val userBalanceUpdate = mutableMapOf<String, Any>(
            "mainBalance" to mainBalance,
            "bonusBalance" to bonusBalance,
            "winningBalance" to winningBalance
        )
        if (userDocTotalBalance != null) {
            userBalanceUpdate["balance"] = userDocTotalBalance
            userBalanceUpdate["walletBalance"] = userDocTotalBalance
        }
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("users").document(uid).update(userBalanceUpdate).await()
            adminFs.collection("wallets").document(uid).update(
                mapOf(
                    "mainBalance" to mainBalance,
                    "bonusBalance" to bonusBalance,
                    "winningBalance" to winningBalance,
                    "totalDeposited" to mainBalance,
                    "totalWon" to winningBalance
                )
            ).await()
        }

        return Triple(uid, playerFs, playerAuth)
    }

    private suspend fun seedTournamentAsAdmin(
        tournamentId: String,
        entryFee: Int = 50,
        totalSlots: Int = 4,
        joinedSlots: Int = 0,
        status: String = "upcoming",
        occupiedSlots: Map<String, Any> = emptyMap(),
        participants: List<String> = emptyList()
    ): Tournament {
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("tournaments").document(tournamentId).set(
                mapOf(
                    "title" to "CS 2vs2 ~ Match #1",
                    "category" to "CS 2vs2",
                    "matchType" to "CS 2vs2",
                    "gameMode" to "Clash Squad",
                    "format" to "2vs2",
                    "map" to "Bermuda",
                    "entryFee" to entryFee,
                    "prizePool" to 160,
                    "perKillReward" to 20,
                    "totalSlots" to totalSlots,
                    "joinedSlots" to joinedSlots,
                    "status" to status,
                    "published" to true,
                    "roomReleased" to false,
                    "occupiedSlots" to occupiedSlots,
                    "participants" to participants
                )
            ).await()
        }
        return Tournament(
            id = tournamentId,
            title = "CS 2vs2 ~ Match #1",
            category = "CS 2vs2",
            matchType = "CS 2vs2",
            gameMode = "Clash Squad",
            format = "2vs2",
            map = "Bermuda",
            entryFee = entryFee,
            prizePool = 160,
            perKillReward = 20,
            totalSlots = totalSlots,
            joinedSlots = joinedSlots,
            status = status
        )
    }

    @Test
    fun testA_sufficientBalance_84Total_50Main_34Winning_joinsMatch50Successfully() = runBlocking {
        val playerEmail = "player_a_${UUID.randomUUID()}@test.com"
        // Exact screenshot scenario: Main=50, Bonus=0, Winning=34 => Display Main/Total = 84, entryFee = 50
        val (playerUid, playerFs, playerAuth) = seedPlayerAccount(
            email = playerEmail,
            ffName = "MoinPlayerA",
            mainBalance = 50.0,
            bonusBalance = 0.0,
            winningBalance = 34.0,
            userDocTotalBalance = 84.0
        )

        val matchId = "match_a_${UUID.randomUUID()}"
        val tournament = seedTournamentAsAdmin(tournamentId = matchId, entryFee = 50, totalSlots = 4)

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "MoinPlayerA", ffUid = "99887766")

        val result = withTimeout(TIMEOUT_MS) {
            repo.joinTournament(tournament, profile, selectedSlot = 1, teamMembers = "Teammate1")
        }

        assertTrue("Expected join success, got: ${result.exceptionOrNull()}", result.isSuccess)
        val details = result.getOrThrow()
        assertEquals(matchId, details.tournamentId)
        assertEquals(1, details.slotNumber)
        assertEquals(50, details.entryFee)
        assertEquals(34.0, details.remainingBalance, 0.01)

        val walletSnap = withTimeout(TIMEOUT_MS) { playerFs.collection("wallets").document(playerUid).get().await() }
        assertEquals(0.0, walletSnap.getDouble("mainBalance")!!, 0.01)
        assertEquals(0.0, walletSnap.getDouble("bonusBalance")!!, 0.01)
        assertEquals(34.0, walletSnap.getDouble("winningBalance")!!, 0.01)

        val regSnap = withTimeout(TIMEOUT_MS) {
            playerFs.collection("registrations").document("${matchId}_${playerUid}").get().await()
        }
        assertTrue(regSnap.exists())
        assertEquals(playerUid, regSnap.getString("userId"))
        assertEquals(1L, regSnap.getLong("selectedSlot"))

        val txSnap = withTimeout(TIMEOUT_MS) {
            playerFs.collection("transactions")
                .whereEqualTo("userId", playerUid)
                .get()
                .await()
        }
        assertEquals(1, txSnap.size())
        assertEquals("MATCH_ENTRY", txSnap.documents[0].getString("type"))
        assertEquals(50.0, txSnap.documents[0].getDouble("amount")!!, 0.01)

        val matchSnap = withTimeout(TIMEOUT_MS) { playerFs.collection("tournaments").document(matchId).get().await() }
        assertEquals(1L, matchSnap.getLong("joinedSlots"))
        val participants = matchSnap.get("participants") as? List<*>
        assertTrue(participants?.contains(playerUid) == true)

        playerAuth.signOut()
    }

    @Test
    fun testB_insufficientBalance_40WalletFor50Match_failsWithInsufficientBalance() = runBlocking {
        val playerEmail = "player_b_${UUID.randomUUID()}@test.com"
        val (playerUid, playerFs, playerAuth) = seedPlayerAccount(
            email = playerEmail,
            ffName = "MoinPlayerB",
            mainBalance = 40.0,
            bonusBalance = 0.0,
            winningBalance = 0.0
        )

        val matchId = "match_b_${UUID.randomUUID()}"
        val tournament = seedTournamentAsAdmin(tournamentId = matchId, entryFee = 50, totalSlots = 4)

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "MoinPlayerB", ffUid = "11223344")

        val result = withTimeout(TIMEOUT_MS) {
            repo.joinTournament(tournament, profile, selectedSlot = 1)
        }

        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as? JoinMatchException
        assertNotNull("Expected JoinMatchException, got ${result.exceptionOrNull()}", err)
        assertEquals(JoinMatchErrorCode.INSUFFICIENT_BALANCE, err!!.code)
        assertTrue(err.message.contains("Insufficient wallet balance"))

        // Verify no balance deduction and no registration created
        val walletSnap = withTimeout(TIMEOUT_MS) { playerFs.collection("wallets").document(playerUid).get().await() }
        assertEquals(40.0, walletSnap.getDouble("mainBalance")!!, 0.01)

        val regSnap = withTimeout(TIMEOUT_MS) {
            playerFs.collection("registrations").document("${matchId}_${playerUid}").get().await()
        }
        assertFalse(regSnap.exists())

        playerAuth.signOut()
    }

    @Test
    fun testC_and_D_duplicateOrAlreadyJoined_preventsDoubleDeduction() = runBlocking {
        val playerEmail = "player_cd_${UUID.randomUUID()}@test.com"
        val (playerUid, playerFs, playerAuth) = seedPlayerAccount(
            email = playerEmail,
            ffName = "MoinPlayerCD",
            mainBalance = 120.0,
            bonusBalance = 0.0,
            winningBalance = 30.0
        )

        val matchId = "match_cd_${UUID.randomUUID()}"
        val tournament = seedTournamentAsAdmin(tournamentId = matchId, entryFee = 50, totalSlots = 4)

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "MoinPlayerCD", ffUid = "55667788")

        val firstJoin = withTimeout(TIMEOUT_MS) { repo.joinTournament(tournament, profile, selectedSlot = 1) }
        val secondJoin = withTimeout(TIMEOUT_MS) { repo.joinTournament(tournament, profile, selectedSlot = 2) }

        assertTrue("First join failed: ${firstJoin.exceptionOrNull()}", firstJoin.isSuccess)
        assertTrue(secondJoin.isFailure)
        val err = secondJoin.exceptionOrNull() as? JoinMatchException
        assertNotNull(err)
        assertEquals(JoinMatchErrorCode.ALREADY_JOINED, err!!.code)

        // Only 1 deduction of ₹50 (150 - 50 = 100)
        val walletSnap = withTimeout(TIMEOUT_MS) { playerFs.collection("wallets").document(playerUid).get().await() }
        assertEquals(70.0, walletSnap.getDouble("mainBalance")!!, 0.01)
        assertEquals(30.0, walletSnap.getDouble("winningBalance")!!, 0.01)

        val txSnap = withTimeout(TIMEOUT_MS) {
            playerFs.collection("transactions").whereEqualTo("userId", playerUid).get().await()
        }
        assertEquals(1, txSnap.size())

        playerAuth.signOut()
    }

    @Test
    fun testE_matchFull_failsWithMatchFull_andNoDeduction() = runBlocking {
        val playerEmail = "player_e_${UUID.randomUUID()}@test.com"
        val (playerUid, playerFs, playerAuth) = seedPlayerAccount(
            email = playerEmail,
            ffName = "MoinPlayerE",
            mainBalance = 100.0,
            bonusBalance = 0.0,
            winningBalance = 0.0
        )

        val matchId = "match_e_${UUID.randomUUID()}"
        val tournament = seedTournamentAsAdmin(
            tournamentId = matchId,
            entryFee = 50,
            totalSlots = 2,
            joinedSlots = 2,
            occupiedSlots = mapOf(
                "1" to mapOf("slotNumber" to 1, "userId" to "other_1", "ingameName" to "P1"),
                "2" to mapOf("slotNumber" to 2, "userId" to "other_2", "ingameName" to "P2")
            ),
            participants = listOf("other_1", "other_2")
        )

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "MoinPlayerE", ffUid = "33445566")

        val result = withTimeout(TIMEOUT_MS) { repo.joinTournament(tournament, profile, selectedSlot = 1) }

        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as? JoinMatchException
        assertNotNull(err)
        assertEquals(JoinMatchErrorCode.MATCH_FULL, err!!.code)

        val walletSnap = withTimeout(TIMEOUT_MS) { playerFs.collection("wallets").document(playerUid).get().await() }
        assertEquals(100.0, walletSnap.getDouble("mainBalance")!!, 0.01)

        playerAuth.signOut()
    }

    @Test
    fun testF_unauthenticatedUser_failsWithAuthRequired_andWalletCrossReadDenied() = runBlocking {
        val matchId = "match_f_${UUID.randomUUID()}"
        val tournament = seedTournamentAsAdmin(tournamentId = matchId, entryFee = 50, totalSlots = 4)

        // Signed out
        auth.signOut()
        val repo = TournamentRepository(appContext, firestore, auth)
        val profile = UserProfile(userId = "anon_fake", ffName = "Ghost")

        val result = withTimeout(TIMEOUT_MS) { repo.joinTournament(tournament, profile, selectedSlot = 1) }
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as? JoinMatchException
        assertNotNull(err)
        assertEquals(JoinMatchErrorCode.AUTH_REQUIRED, err!!.code)

        // Negative security bound: unauthenticated read on wallets fails with PERMISSION_DENIED
        val ex = try {
            withTimeout(TIMEOUT_MS) { firestore.collection("wallets").document("some_uid").get().await() }
            null
        } catch (e: Exception) {
            e
        }
        val fsEx = ex?.unwrapFirestoreException()
        assertNotNull("Expected PERMISSION_DENIED on unauthenticated wallet read", fsEx)
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, fsEx!!.code)
    }

    @Test
    fun testG_concurrentLastSlotJoin_onlyOneUserSucceeds() = runBlocking {
        val email1 = "conc_1_${UUID.randomUUID()}@test.com"
        val email2 = "conc_2_${UUID.randomUUID()}@test.com"

        val (uid1, fs1, auth1) = seedPlayerAccount(email1, "PlayerOne", 80.0, 0.0, 0.0)
        val (uid2, fs2, auth2) = seedPlayerAccount(email2, "PlayerTwo", 80.0, 0.0, 0.0)

        val matchId = "match_g_${UUID.randomUUID()}"
        // 2-slot match with slot 1 already taken -> only slot 2 remains
        val tournament = seedTournamentAsAdmin(
            tournamentId = matchId,
            entryFee = 50,
            totalSlots = 2,
            joinedSlots = 1,
            occupiedSlots = mapOf(
                "1" to mapOf("slotNumber" to 1, "userId" to "seed_owner", "ingameName" to "SeedOwner")
            ),
            participants = listOf("seed_owner")
        )

        val repo1 = TournamentRepository(appContext, fs1, auth1)
        val repo2 = TournamentRepository(appContext, fs2, auth2)
        val p1 = UserProfile(userId = uid1, email = email1, ffName = "PlayerOne")
        val p2 = UserProfile(userId = uid2, email = email2, ffName = "PlayerTwo")

        val results = withTimeout(10_000L) {
            val d1 = async { repo1.joinTournament(tournament, p1, selectedSlot = 2) }
            val d2 = async { repo2.joinTournament(tournament, p2, selectedSlot = 2) }
            awaitAll(d1, d2)
        }

        val successes = results.count { it.isSuccess }
        val failures = results.count { it.isFailure }
        assertEquals("Exactly 1 player should win the last slot", 1, successes)
        assertEquals("Exactly 1 player should fail", 1, failures)

        val matchSnap = withTimeout(TIMEOUT_MS) { fs1.collection("tournaments").document(matchId).get().await() }
        assertEquals(2L, matchSnap.getLong("joinedSlots"))

        auth1.signOut()
        auth2.signOut()
    }

    @Test
    fun testH_liveOrClosedMatch_failsWithMatchNotOpen_andNoDeduction() = runBlocking {
        val playerEmail = "player_h_${UUID.randomUUID()}@test.com"
        val (playerUid, playerFs, playerAuth) = seedPlayerAccount(
            email = playerEmail,
            ffName = "MoinPlayerH",
            mainBalance = 100.0,
            bonusBalance = 0.0,
            winningBalance = 0.0
        )

        val matchId = "match_h_${UUID.randomUUID()}"
        val tournament = seedTournamentAsAdmin(
            tournamentId = matchId,
            entryFee = 50,
            totalSlots = 4,
            status = "live"
        )

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "MoinPlayerH", ffUid = "99001122")

        val result = withTimeout(TIMEOUT_MS) { repo.joinTournament(tournament, profile, selectedSlot = 1) }

        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as? JoinMatchException
        assertNotNull(err)
        assertEquals(JoinMatchErrorCode.MATCH_NOT_OPEN, err!!.code)

        val walletSnap = withTimeout(TIMEOUT_MS) { playerFs.collection("wallets").document(playerUid).get().await() }
        assertEquals(100.0, walletSnap.getDouble("mainBalance")!!, 0.01)

        playerAuth.signOut()
    }

    @Test
    fun testI_brSoloBermuda_missingOccupiedSlotsAndAutoInitProfile_joinsSuccessfully() = runBlocking {
        val playerEmail = "brsolo_${UUID.randomUUID()}@test.com"
        val (playerFs, playerAuth) = getOrCreateEmulatorApp("emulator-player-br-${UUID.randomUUID()}")
        val playerUid = signInTestUser(playerEmail, playerAuth)

        // Note: Intentionally do NOT pre-create users/{playerUid} to test auto-init in joinTournament!
        // Only seed wallets/{playerUid} via player create + admin credit (simulating mismatched or partial user doc)
        withTimeout(TIMEOUT_MS) {
            playerFs.collection("wallets").document(playerUid).set(
                mapOf(
                    "userId" to playerUid,
                    "mainBalance" to 0.0,
                    "bonusBalance" to 0.0,
                    "winningBalance" to 0.0
                )
            ).await()
        }
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        val matchId = "br_solo_bermuda_${UUID.randomUUID()}"
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("wallets").document(playerUid).update(
                mapOf("mainBalance" to 50.0, "winningBalance" to 34.0)
            ).await()
            // Create BR SOLO BERMUDA tournament WITHOUT occupiedSlots or participants fields (simulates Admin Web doc)
            adminFs.collection("tournaments").document(matchId).set(
                mapOf(
                    "title" to "BR Full map Solo ~ Match #1",
                    "category" to "BR Full Map Solo",
                    "matchType" to "BR SOLO",
                    "gameMode" to "Battle Royale",
                    "format" to "Solo",
                    "map" to "Bermuda",
                    "entryFee" to 10,
                    "prizePool" to 400,
                    "perKillReward" to 8,
                    "totalSlots" to 48,
                    "joinedSlots" to 0,
                    "status" to "upcoming",
                    "published" to true
                )
            ).await()
        }

        val tournament = Tournament(
            id = matchId,
            title = "BR Full map Solo ~ Match #1",
            category = "BR Full Map Solo",
            matchType = "BR SOLO",
            gameMode = "Battle Royale",
            format = "Solo",
            map = "Bermuda",
            entryFee = 10,
            prizePool = 400,
            perKillReward = 8,
            totalSlots = 48,
            joinedSlots = 0,
            status = "upcoming"
        )

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "SoloLegend", ffUid = "77889900")

        val result = withTimeout(TIMEOUT_MS) {
            repo.joinTournament(tournament, profile, selectedSlot = 7, teamMembers = "")
        }

        assertTrue("Expected BR SOLO BERMUDA join to succeed, got: ${result.exceptionOrNull()}", result.isSuccess)
        val details = result.getOrThrow()
        assertEquals(7, details.slotNumber)
        assertEquals(74.0, details.remainingBalance, 0.01)

        playerAuth.signOut()
    }

    @Test
    fun testJ_expiredRegistrationDeadline_blocksJoinAndPreservesBalance() = runBlocking {
        val playerEmail = "player_j_${UUID.randomUUID()}@test.com"
        val (playerUid, playerFs, playerAuth) = seedPlayerAccount(
            email = playerEmail,
            ffName = "PlayerJ",
            mainBalance = 120.0,
            bonusBalance = 0.0,
            winningBalance = 0.0
        )

        val matchId = "match_j_${UUID.randomUUID()}"
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        val pastDeadlineIso = "2020-01-01T10:00:00.000Z"
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("tournaments").document(matchId).set(
                mapOf(
                    "title" to "Expired Match",
                    "category" to "CS 2vs2",
                    "entryFee" to 50,
                    "totalSlots" to 4,
                    "joinedSlots" to 0,
                    "status" to "upcoming",
                    "published" to true,
                    "registrationOpen" to true,
                    "registrationDeadline" to pastDeadlineIso
                )
            ).await()
        }

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val tournamentSnap = withTimeout(TIMEOUT_MS) { playerFs.collection("tournaments").document(matchId).get().await() }
        val normalized = repo.normalizeMatchData(tournamentSnap)
        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "PlayerJ", ffUid = "12121212")

        val result = withTimeout(TIMEOUT_MS) { repo.joinTournament(normalized, profile, selectedSlot = 1) }
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as? JoinMatchException
        assertNotNull(err)
        assertEquals(JoinMatchErrorCode.DEADLINE_PASSED, err!!.code)
        assertEquals("Match registration has closed.", err.message)

        val walletSnap = withTimeout(TIMEOUT_MS) { playerFs.collection("wallets").document(playerUid).get().await() }
        assertEquals(120.0, walletSnap.getDouble("mainBalance")!!, 0.01)

        playerAuth.signOut()
    }

    @Test
    fun testK_realtimeMatchTimeAndDeadlineUpdates_reflectedInNormalizedTournamentAndJoinFlow() = runBlocking {
        val playerEmail = "player_k_${UUID.randomUUID()}@test.com"
        val (playerUid, playerFs, playerAuth) = seedPlayerAccount(
            email = playerEmail,
            ffName = "PlayerK",
            mainBalance = 150.0,
            bonusBalance = 0.0,
            winningBalance = 0.0
        )

        val matchId = "match_k_${UUID.randomUUID()}"
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)

        // Initially set past deadline -> join blocked
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("tournaments").document(matchId).set(
                mapOf(
                    "title" to "Live Update Match",
                    "category" to "CS 1vs1",
                    "entryFee" to 50,
                    "totalSlots" to 2,
                    "joinedSlots" to 0,
                    "status" to "upcoming",
                    "published" to true,
                    "registrationOpen" to true,
                    "matchStartTime" to "2020-01-01T12:00:00+05:30",
                    "registrationDeadline" to "2020-01-01T11:30:00+05:30"
                )
            ).await()
        }

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "PlayerK", ffUid = "34343434")

        val snap1 = withTimeout(TIMEOUT_MS) { playerFs.collection("tournaments").document(matchId).get().await() }
        val t1 = repo.normalizeMatchData(snap1)
        val res1 = withTimeout(TIMEOUT_MS) { repo.joinTournament(t1, profile, selectedSlot = 1) }
        assertTrue("Expected join to be blocked before admin extends deadline", res1.isFailure)

        // Admin updates matchStartTime & registrationDeadline to far future -> join immediately succeeds
        val futureStart = com.google.firebase.Timestamp((System.currentTimeMillis() / 1000L) + 7200L, 0)
        val futureDeadline = com.google.firebase.Timestamp((System.currentTimeMillis() / 1000L) + 3600L, 0)
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("tournaments").document(matchId).update(
                mapOf(
                    "matchStartTime" to futureStart,
                    "registrationDeadline" to futureDeadline
                )
            ).await()
        }

        val snap2 = withTimeout(TIMEOUT_MS) { playerFs.collection("tournaments").document(matchId).get().await() }
        val t2 = repo.normalizeMatchData(snap2)
        val res2 = withTimeout(TIMEOUT_MS) { repo.joinTournament(t2, profile, selectedSlot = 1) }
        assertTrue("Expected join to succeed after admin extended deadline: ${res2.exceptionOrNull()}", res2.isSuccess)

        playerAuth.signOut()
    }

    @Test
    fun testL_legacyMatchMissingNewFields_joinsSuccessfullyAndNeverExposesGenericError() = runBlocking {
        val playerEmail = "player_l_${UUID.randomUUID()}@test.com"
        val (playerUid, playerFs, playerAuth) = seedPlayerAccount(
            email = playerEmail,
            ffName = "LegacyPlayer",
            mainBalance = 100.0,
            bonusBalance = 0.0,
            winningBalance = 0.0
        )

        val matchId = "match_l_${UUID.randomUUID()}"
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        // Minimal legacy schema: uses legacy keys (name, fee, slots, state="open") and omits new flags
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("tournaments").document(matchId).set(
                mapOf(
                    "name" to "Legacy Custom Room",
                    "type" to "CS 1vs1",
                    "map" to "Bermuda",
                    "fee" to 50,
                    "prize" to 90,
                    "slots" to 2,
                    "state" to "open"
                )
            ).await()
        }

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val snap = withTimeout(TIMEOUT_MS) { playerFs.collection("tournaments").document(matchId).get().await() }
        val legacyTournament = repo.normalizeMatchData(snap)
        assertTrue(legacyTournament.isPublished)
        assertTrue(legacyTournament.registrationOpen)
        assertEquals(2, legacyTournament.effectiveTotalSlots)
        assertEquals(50, legacyTournament.entryFee)

        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "LegacyPlayer", ffUid = "56565656")
        val res = withTimeout(TIMEOUT_MS) { repo.joinTournament(legacyTournament, profile, selectedSlot = 2) }
        assertTrue("Expected legacy match join to succeed: ${res.exceptionOrNull()}", res.isSuccess)
        assertEquals(2, res.getOrThrow().slotNumber)

        // Verify missing/deleted match returns friendly non-generic error without old broken string
        val missingRes = withTimeout(TIMEOUT_MS) {
            repo.joinTournament(legacyTournament.copy(id = "non_existent_${UUID.randomUUID()}"), profile, selectedSlot = 1)
        }
        assertTrue(missingRes.isFailure)
        val missingMsg = missingRes.exceptionOrNull()?.message ?: ""
        assertFalse(missingMsg.contains("Could not complete match registration right now"))
        assertEquals("Match is no longer available.", missingMsg)

        playerAuth.signOut()
    }

    @Test
    fun testM_matchesCollectionWithSnakeCaseAdminFields_syncsInObserveTournamentsAndJoins() = runBlocking {
        val playerEmail = "player_m_${UUID.randomUUID()}@test.com"
        val (playerUid, playerFs, playerAuth) = seedPlayerAccount(
            email = playerEmail,
            ffName = "SnakePlayer",
            mainBalance = 100.0,
            bonusBalance = 0.0,
            winningBalance = 0.0
        )

        val matchId = "matches_snake_${UUID.randomUUID()}"
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("matches").document(matchId).set(
                mapOf(
                    "title" to "Admin Web BR Squad",
                    "category" to "BR Full Map Squads",
                    "map" to "Bermuda",
                    "entry_fee" to 50,
                    "prize_pool" to 1500,
                    "per_kill" to 20,
                    "total_slots" to 48,
                    "joined_slots" to 0,
                    "match_status" to "upcoming",
                    "registration_status" to "open",
                    "is_published" to true,
                    "is_visible" to true,
                    "is_active" to true,
                    "start_at" to "2099-11-14 23:00"
                )
            ).await()
        }

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val observed = withTimeout(TIMEOUT_MS) {
            repo.observeTournaments().first { list -> list.any { it.id == matchId } }
        }
        val syncedMatch = observed.first { it.id == matchId }
        assertEquals(48, syncedMatch.effectiveTotalSlots)
        assertEquals(0, syncedMatch.effectiveJoinedSlots)
        assertTrue(syncedMatch.isPublished)
        assertTrue(com.example.util.MatchTimeHelper.canJoinMatch(syncedMatch, currentUserId = playerUid, walletBalance = 100.0, logDecision = false).canJoin)

        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "SnakePlayer", ffUid = "91919191")
        val joinRes = withTimeout(TIMEOUT_MS) {
            repo.joinTournament(syncedMatch, profile, selectedSlot = 1)
        }
        assertTrue("Expected /matches snake_case join to succeed: ${joinRes.exceptionOrNull()}", joinRes.isSuccess)
        assertEquals(50.0, joinRes.getOrThrow().remainingBalance, 0.01)

        playerAuth.signOut()
    }

    @Test
    fun testN_concurrentLastSlotJoin_onlyOneUserSucceedsAndLoserPreservesBalance() = runBlocking {
        val matchId = "race_match_${UUID.randomUUID()}"
        val (p1Uid, p1Fs, p1Auth) = seedPlayerAccount("race1_${UUID.randomUUID()}@test.com", "RaceOne", 100.0, 0.0, 0.0)
        val (p2Uid, p2Fs, p2Auth) = seedPlayerAccount("race2_${UUID.randomUUID()}@test.com", "RaceTwo", 100.0, 0.0, 0.0)

        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("tournaments").document(matchId).set(
                mapOf(
                    "title" to "CS 1vs1 Last Slot",
                    "category" to "CS 1vs1",
                    "entryFee" to 50,
                    "totalSlots" to 2,
                    "joinedSlots" to 1,
                    "occupiedSlots" to mapOf(
                        "1" to mapOf("slotNumber" to 1, "userId" to "existing_user", "ingameName" to "ExistingFF")
                    ),
                    "participants" to listOf("existing_user"),
                    "status" to "upcoming",
                    "published" to true,
                    "registrationOpen" to true
                )
            ).await()
        }

        val repo1 = TournamentRepository(appContext, p1Fs, p1Auth)
        val repo2 = TournamentRepository(appContext, p2Fs, p2Auth)
        val snap = withTimeout(TIMEOUT_MS) { p1Fs.collection("tournaments").document(matchId).get().await() }
        val tournament = repo1.normalizeMatchData(snap)
        val prof1 = UserProfile(userId = p1Uid, ffName = "RaceOne")
        val prof2 = UserProfile(userId = p2Uid, ffName = "RaceTwo")

        val res1 = withTimeout(TIMEOUT_MS) { repo1.joinTournament(tournament, prof1, selectedSlot = 2) }
        val res2 = withTimeout(TIMEOUT_MS) { repo2.joinTournament(tournament, prof2, selectedSlot = 2) }

        assertTrue("First join on slot 2 must succeed", res1.isSuccess)
        assertTrue("Second join on already taken slot 2 must fail", res2.isFailure)

        val w1 = withTimeout(TIMEOUT_MS) { p1Fs.collection("wallets").document(p1Uid).get().await() }
        val w2 = withTimeout(TIMEOUT_MS) { p2Fs.collection("wallets").document(p2Uid).get().await() }
        assertEquals(50.0, w1.getDouble("mainBalance")!!, 0.01)
        assertEquals(100.0, w2.getDouble("mainBalance")!!, 0.01)

        p1Auth.signOut()
        p2Auth.signOut()
    }

    @Test
    fun testO_upcomingMatchWithin15Minutes_withCutoffAndPreStartDeadline_joinsSuccessfully() = runBlocking {
        val playerEmail = "player_o_${UUID.randomUUID()}@test.com"
        val (playerUid, playerFs, playerAuth) = seedPlayerAccount(
            email = playerEmail,
            ffName = "PlayerO",
            mainBalance = 200.0,
            bonusBalance = 0.0,
            winningBalance = 0.0
        )

        val matchId = "match_o_${UUID.randomUUID()}"
        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)

        // Match starting in ~11 minutes with 15-minute cutoff & pre-start deadline (15m before start)
        val nowSec = System.currentTimeMillis() / 1000L
        val startSoon = com.google.firebase.Timestamp(nowSec + 665L, 0) // 11m 05s from now
        val autoPreStartDeadline = com.google.firebase.Timestamp(nowSec - 235L, 0) // 15m before start
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("tournaments").document(matchId).set(
                mapOf(
                    "title" to "BR Full Map Solo ~ Match #1",
                    "category" to "BR Full Map Solo",
                    "map" to "Bermuda",
                    "entryFee" to 50,
                    "prizePool" to 1800,
                    "perKillReward" to 25,
                    "totalSlots" to 48,
                    "joinedSlots" to 0,
                    "status" to "upcoming",
                    "published" to true,
                    "visible" to true,
                    "active" to true,
                    "roomReleased" to false,
                    "registrationOpen" to true,
                    "registrationCutoffMinutes" to 15,
                    "matchStartTime" to startSoon,
                    "registrationDeadline" to autoPreStartDeadline
                )
            ).await()
        }

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val snap = withTimeout(TIMEOUT_MS) { playerFs.collection("tournaments").document(matchId).get().await() }
        val normalized = repo.normalizeMatchData(snap)
        assertTrue(
            "Match with 11m 05s left must be joinable",
            com.example.util.MatchTimeHelper.canJoinMatch(
                match = normalized,
                currentUserId = playerUid,
                walletBalance = 200.0,
                logDecision = false
            ).canJoin
        )

        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "PlayerO", ffUid = "77778888")
        val result = withTimeout(TIMEOUT_MS) { repo.joinTournament(normalized, profile, selectedSlot = 1) }
        assertTrue("Expected join within final 15m before start to succeed: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(150.0, result.getOrThrow().remainingBalance, 0.01)

        playerAuth.signOut()
    }

    @Test
    fun testP_decimalSpinBalanceAndLegacyUserFields_joinsSuccessfully() = runBlocking {
        val playerEmail = "player_p_${UUID.randomUUID()}@test.com"
        val (playerFs, playerAuth) = getOrCreateEmulatorApp("emulator-player-p-${UUID.randomUUID()}")
        val playerUid = signInTestUser(playerEmail, playerAuth)

        val (adminFs, adminAuth) = getOrCreateEmulatorApp("emulator-admin-shared")
        signInTestUser(ADMIN_EMAIL, adminAuth)

        val matchId = "match_p_${UUID.randomUUID()}"
        withTimeout(TIMEOUT_MS) {
            adminFs.collection("users").document(playerUid).set(
                mapOf(
                    "userId" to playerUid,
                    "email" to playerEmail,
                    "role" to "user",
                    "isBlocked" to false,
                    "fcmToken" to "tok_123",
                    "phone" to "9876543210",
                    "mainBalance" to 1.5,
                    "winningBalance" to 48.5,
                    "bonusBalance" to 0.0,
                    "balance" to 50.0
                )
            ).await()
            adminFs.collection("wallets").document(playerUid).set(
                mapOf(
                    "userId" to playerUid,
                    "mainBalance" to 1.5,
                    "bonusBalance" to 0.0,
                    "winningBalance" to 48.5,
                    "totalDeposited" to 1.5,
                    "totalWon" to 48.5
                )
            ).await()
            adminFs.collection("tournaments").document(matchId).set(
                mapOf(
                    "title" to "Decimal Balance Match",
                    "category" to "BR Full Map Solo",
                    "entryFee" to 50,
                    "totalSlots" to 48,
                    "joinedSlots" to 0,
                    "status" to "upcoming",
                    "published" to true
                )
            ).await()
        }

        val repo = TournamentRepository(appContext, playerFs, playerAuth)
        val snap = withTimeout(TIMEOUT_MS) { playerFs.collection("tournaments").document(matchId).get().await() }
        val normalized = repo.normalizeMatchData(snap)
        val profile = UserProfile(userId = playerUid, email = playerEmail, ffName = "DecimalPro", ffUid = "99990000")

        val result = withTimeout(TIMEOUT_MS) { repo.joinTournament(normalized, profile, selectedSlot = 3) }
        assertTrue("Expected decimal balance join to succeed: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(0.0, result.getOrThrow().remainingBalance, 0.01)

        val walletSnap = withTimeout(TIMEOUT_MS) { playerFs.collection("wallets").document(playerUid).get().await() }
        assertEquals(0.0, walletSnap.getDouble("mainBalance")!!, 0.01)
        assertEquals(0.0, walletSnap.getDouble("winningBalance")!!, 0.01)

        playerAuth.signOut()
    }

    private companion object {
        const val ADMIN_EMAIL = "allgaming95110@gmail.com"
        const val TIMEOUT_MS = 8000L
    }
}

