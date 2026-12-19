package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE
import com.example.data.model.JoinMatchErrorCode
import com.example.data.model.JoinMatchException
import com.example.data.model.Tournament
import com.example.data.model.UserProfile
import com.example.data.model.Wallet
import com.example.data.model.hasSufficientBalanceForMatch
import com.example.data.repository.TournamentRepository
import com.example.ui.screens.TournamentJoinDialog
import com.example.ui.theme.MoinBattleTheme
import com.google.firebase.Timestamp
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MatchJoinPaymentValidationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hasSufficientBalanceForMatch_strictlyEnforcesExactPaiseComparison() {
        // Required reject cases
        assertFalse("₹0 balance must reject ₹20 match", hasSufficientBalanceForMatch(0.0, 20))
        assertFalse("₹10 balance must reject ₹20 match", hasSufficientBalanceForMatch(10.0, 20))
        assertFalse("₹19 balance must reject ₹20 match", hasSufficientBalanceForMatch(19.0, 20))
        assertFalse("₹19.99 balance must reject ₹20 match", hasSufficientBalanceForMatch(19.99, 20))
        assertFalse("Negative balance must reject ₹20 match", hasSufficientBalanceForMatch(-5.0, 20))

        // Required allow cases
        assertTrue("₹20 balance must allow ₹20 match", hasSufficientBalanceForMatch(20.0, 20))
        assertTrue("₹50 balance must allow ₹20 match", hasSufficientBalanceForMatch(50.0, 20))
        assertTrue("₹0 balance must allow free ₹0 match", hasSufficientBalanceForMatch(0.0, 0))
    }

    @Test
    fun joinDialog_with10RupeesFor20EntryFee_showsExactInsufficientMessageAndBlocksConfirm() {
        val now = System.currentTimeMillis()
        val match = Tournament(
            id = "match_20_fee_1",
            title = "BR Solo ₹20 Match",
            category = "BR Full Map Solo",
            map = "Bermuda",
            entryFee = 20,
            prizePool = 500,
            totalSlots = 48,
            joinedSlots = 0,
            status = "upcoming",
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )
        var confirmClicked = false
        var addMoneyClicked = false

        composeRule.setContent {
            MoinBattleTheme {
                TournamentJoinDialog(
                    tournament = match,
                    wallet = Wallet(userId = "u_10", mainBalance = 10.0, bonusBalance = 0.0, winningBalance = 0.0),
                    userProfile = UserProfile(userId = "u_10", ffName = "Player10", mainBalance = 10.0),
                    serverNowMillis = now,
                    onDismiss = {},
                    onConfirmJoin = { _, _, _ -> confirmClicked = true },
                    onAddBalance = { addMoneyClicked = true },
                    liveRegistrationsOverride = emptyList()
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText(INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_join_match_button").assertDoesNotExist()
        composeRule.onNodeWithTag("join_add_balance_button").assertIsDisplayed().performClick()
        assertFalse("Confirm join must NEVER trigger with ₹10 balance for ₹20 match", confirmClicked)
        assertTrue("Add Money button should be clickable when balance is insufficient", addMoneyClicked)
    }

    @Test
    fun joinDialog_with19RupeesFor20EntryFee_showsExactInsufficientMessage() {
        val now = System.currentTimeMillis()
        val match = Tournament(
            id = "match_20_fee_19",
            title = "BR Solo ₹20 Match",
            category = "BR Full Map Solo",
            map = "Bermuda",
            entryFee = 20,
            prizePool = 500,
            totalSlots = 48,
            joinedSlots = 0,
            status = "upcoming",
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )

        composeRule.setContent {
            MoinBattleTheme {
                TournamentJoinDialog(
                    tournament = match,
                    wallet = Wallet(userId = "u_19", mainBalance = 19.0, bonusBalance = 0.0, winningBalance = 0.0),
                    userProfile = UserProfile(userId = "u_19", ffName = "Player19", mainBalance = 19.0),
                    serverNowMillis = now,
                    onDismiss = {},
                    onConfirmJoin = { _, _, _ -> },
                    onAddBalance = {},
                    liveRegistrationsOverride = emptyList()
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText(INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_join_match_button").assertDoesNotExist()
    }

    @Test
    fun joinDialog_with20And50RupeesFor20EntryFee_allowsConfirmJoin() {
        val now = System.currentTimeMillis()
        val match = Tournament(
            id = "match_20_fee_ok",
            title = "BR Solo ₹20 Match",
            category = "BR Full Map Solo",
            map = "Bermuda",
            entryFee = 20,
            prizePool = 500,
            totalSlots = 48,
            joinedSlots = 0,
            status = "upcoming",
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )
        var confirmedSlot = -1

        composeRule.setContent {
            MoinBattleTheme {
                TournamentJoinDialog(
                    tournament = match,
                    wallet = Wallet(userId = "u_20", mainBalance = 20.0, bonusBalance = 0.0, winningBalance = 0.0),
                    userProfile = UserProfile(userId = "u_20", ffName = "Player20", mainBalance = 20.0),
                    serverNowMillis = now,
                    onDismiss = {},
                    onConfirmJoin = { slot, _, _ -> confirmedSlot = slot },
                    onAddBalance = {},
                    liveRegistrationsOverride = emptyList()
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_join_match_button").assertIsDisplayed().performClick()
        assertEquals("₹20 balance must allow joining ₹20 match on slot 1", 1, confirmedSlot)
    }

    @Test
    fun repositoryBackendJoin_neverSendsClientWalletOrEntryFee_sendsIdempotencyKey_andMapsErrors() {
        runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = TournamentRepository(context)
        val match = Tournament(
            id = "match_server_auth_1",
            title = "BR Solo ₹20",
            category = "BR Full Map Solo",
            map = "Bermuda",
            entryFee = 20,
            totalSlots = 48,
            status = "upcoming"
        )
        val profile = UserProfile(
            userId = "u_test_backend",
            ffName = "MoinFF",
            mainBalance = 10.0
        )

        var capturedPayload: JSONObject? = null
        var capturedKey = ""

        // 1. Verify server INSUFFICIENT_BALANCE rejection & zero untrusted financial fields in request
        repo.joinTournamentHttpExecutorForTesting = { payload, idemKey ->
            capturedPayload = payload
            capturedKey = idemKey
            400 to JSONObject().apply {
                put("success", false)
                put("code", "INSUFFICIENT_BALANCE")
                put("message", INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE)
            }
        }

        var caughtInsufficient: JoinMatchException? = null
        try {
            repo.callJoinTournamentBackend(
                tournament = match,
                userProfile = profile,
                selectedSlot = 3,
                teamMembers = "",
                idempotencyKey = "idem_key_001"
            )
        } catch (e: JoinMatchException) {
            caughtInsufficient = e
        }

        assertEquals(JoinMatchErrorCode.INSUFFICIENT_BALANCE, caughtInsufficient?.code)
        assertEquals(INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE, caughtInsufficient?.message)
        assertEquals("idem_key_001", capturedKey)
        assertFalse("Request must NEVER send client walletBalance", capturedPayload!!.has("walletBalance"))
        assertFalse("Request must NEVER send client entryFee", capturedPayload!!.has("entryFee"))
        assertFalse("Request must NEVER send client paymentStatus", capturedPayload!!.has("paymentStatus"))
        assertEquals("match_server_auth_1", capturedPayload!!.getString("tournamentId"))
        assertEquals(3, capturedPayload!!.getInt("slotNumber"))
        assertEquals("idem_key_001", capturedPayload!!.getString("idempotencyKey"))

        // 2. Verify server SLOT_TAKEN conflict mapping (HTTP 409)
        repo.joinTournamentHttpExecutorForTesting = { _, _ ->
            409 to JSONObject().apply {
                put("success", false)
                put("code", "SLOT_TAKEN")
                put("message", "Selected slot is already occupied.")
            }
        }
        var caughtSlotTaken: JoinMatchException? = null
        try {
            repo.callJoinTournamentBackend(match, profile, 3, "", "idem_key_002")
        } catch (e: JoinMatchException) {
            caughtSlotTaken = e
        }
        assertEquals(JoinMatchErrorCode.SLOT_TAKEN, caughtSlotTaken?.code)

        // 3. Verify server HTTP 200 success parses trusted server entryFee & remainingBalance
        repo.joinTournamentHttpExecutorForTesting = { _, _ ->
            200 to JSONObject().apply {
                put("success", true)
                put("slotNumber", 3)
                put("entryFee", 20)
                put("remainingBalance", 30.0)
                put("matchTitle", "BR Solo ₹20")
                put("ingameName", "MoinFF")
            }
        }
        val details = repo.callJoinTournamentBackend(match, profile, 3, "", "idem_key_003")
        assertEquals(3, details.slotNumber)
        assertEquals(20, details.entryFee)
        assertEquals(30.0, details.remainingBalance, 0.001)
        }
    }

    @Test
    fun repositoryBackendJoin_mapsDuplicateBlockedRateLimitAndBackendFailuresWithoutFalseRestrictionMessage() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val repo = TournamentRepository(context)
            val match = Tournament(
                id = "match_error_map_1",
                title = "BR Solo ₹20",
                category = "BR Full Map Solo",
                map = "Bermuda",
                entryFee = 20,
                totalSlots = 48,
                status = "upcoming"
            )
            val profile = UserProfile(userId = "u_err_test", ffName = "PlayerErr", mainBalance = 20.0)

            // 1. Duplicate join (HTTP 409 ALREADY_JOINED) -> NEVER falls back
            repo.joinTournamentHttpExecutorForTesting = { _, _ ->
                409 to JSONObject().apply {
                    put("success", false)
                    put("code", "ALREADY_JOINED")
                    put("message", "You have already joined this match (Slot 2).")
                }
            }
            val dupErr = runCatching { repo.callJoinTournamentBackend(match, profile, 2, "", "idem_dup") }
                .exceptionOrNull() as? JoinMatchException
            assertEquals(JoinMatchErrorCode.ALREADY_JOINED, dupErr?.code)
            assertFalse(repo.shouldAttemptFirestoreJoinFallback(dupErr!!, hasTestHttpExecutor = false))

            // 2. Blocked account (HTTP 403 ACCOUNT_BLOCKED) -> NEVER falls back
            repo.joinTournamentHttpExecutorForTesting = { _, _ ->
                403 to JSONObject().apply {
                    put("success", false)
                    put("code", "ACCOUNT_BLOCKED")
                    put("message", "Your account has been blocked by Admin.")
                }
            }
            val blockedErr = runCatching { repo.callJoinTournamentBackend(match, profile, 2, "", "idem_blk") }
                .exceptionOrNull() as? JoinMatchException
            assertEquals(JoinMatchErrorCode.PERMISSION_DENIED, blockedErr?.code)
            assertEquals("Your account has been blocked by Admin.", blockedErr?.message)
            assertFalse(repo.shouldAttemptFirestoreJoinFallback(blockedErr!!, hasTestHttpExecutor = false))

            // 3. Rate limit (HTTP 429 RATE_LIMITED) -> maps to RATE_LIMITED and NEVER falls back
            repo.joinTournamentHttpExecutorForTesting = { _, _ ->
                429 to JSONObject().apply {
                    put("success", false)
                    put("code", "RATE_LIMITED")
                    put("message", "Too many requests. Please wait 30s and try again.")
                }
            }
            val rateErr = runCatching { repo.callJoinTournamentBackend(match, profile, 2, "", "idem_rl") }
                .exceptionOrNull() as? JoinMatchException
            assertEquals(JoinMatchErrorCode.RATE_LIMITED, rateErr?.code)
            assertFalse(repo.shouldAttemptFirestoreJoinFallback(rateErr!!, hasTestHttpExecutor = false))

            // 4. Undeployed Cloud Function (HTTP 404 html/null) -> maps to clean SERVER_ERROR
            repo.joinTournamentHttpExecutorForTesting = { _, _ -> 404 to null }
            val notDeployedErr = runCatching { repo.callJoinTournamentBackend(match, profile, 2, "", "idem_404") }
                .exceptionOrNull() as? JoinMatchException
            assertEquals(JoinMatchErrorCode.SERVER_ERROR, notDeployedErr?.code)
            assertTrue(repo.shouldAttemptFirestoreJoinFallback(notDeployedErr!!, hasTestHttpExecutor = false))
            assertFalse(notDeployedErr.message.contains("temporarily restricted", ignoreCase = true))

            // 5. Internal backend error (HTTP 500) -> maps to clean SERVER_ERROR
            repo.joinTournamentHttpExecutorForTesting = { _, _ ->
                500 to JSONObject().apply {
                    put("success", false)
                    put("code", "INTERNAL_ERROR")
                    put("message", "Unable to join match right now.")
                }
            }
            val serverErr = runCatching { repo.callJoinTournamentBackend(match, profile, 2, "", "idem_500") }
                .exceptionOrNull() as? JoinMatchException
            assertEquals(JoinMatchErrorCode.SERVER_ERROR, serverErr?.code)

            // 6. Fallback PERMISSION_DENIED preserves genuine backendError instead of masking it
            val mappedFromServer = repo.mapMatchJoinFallbackFailure(
                com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED,
                notDeployedErr
            )
            assertEquals(JoinMatchErrorCode.SERVER_ERROR, mappedFromServer.code)
            assertEquals(notDeployedErr.message, mappedFromServer.message)
            assertFalse(mappedFromServer.message.contains("temporarily restricted", ignoreCase = true))

            val netErr = JoinMatchException(
                JoinMatchErrorCode.NETWORK_ERROR,
                "Network connection problem. Please check your internet and try again."
            )
            val mappedFromNet = repo.mapMatchJoinFallbackFailure(
                com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED,
                netErr
            )
            assertEquals(JoinMatchErrorCode.NETWORK_ERROR, mappedFromNet.code)
            assertEquals(netErr.message, mappedFromNet.message)

            // 7. Insufficient balance MUST NEVER trigger Firestore fallback
            val insuffErr = JoinMatchException(
                JoinMatchErrorCode.INSUFFICIENT_BALANCE,
                INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE
            )
            assertFalse(repo.shouldAttemptFirestoreJoinFallback(insuffErr, hasTestHttpExecutor = false))
        }
    }
}
