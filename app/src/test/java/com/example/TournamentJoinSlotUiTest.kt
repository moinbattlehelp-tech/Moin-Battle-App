package com.example

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.model.AppSettings
import com.example.data.model.MatchSlotOccupant
import com.example.data.model.Registration
import com.example.data.model.Tournament
import com.example.data.model.UserProfile
import com.example.data.model.Wallet
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.TournamentJoinDialog
import com.example.ui.theme.MoinBattleTheme
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TournamentJoinSlotUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun joinMatchDialog_showsJoinedAndEmptySlotCountsAndAllowsSelectingEmptySlot() {
        val now = System.currentTimeMillis()
        val match = Tournament(
            id = "m_slot_grid_1",
            title = "CS 4vs4 Slot Check",
            category = "Clash Squad 4vs4",
            map = "Bermuda",
            entryFee = 20,
            prizePool = 140,
            totalSlots = 8,
            joinedSlots = 2,
            status = "upcoming",
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L)),
            occupiedSlots = mapOf(
                "slot_1" to MatchSlotOccupant(
                    slotNumber = 1,
                    userId = "u_other_1",
                    ingameName = "AlphaKing"
                ),
                "Slot 3" to MatchSlotOccupant(
                    slotNumber = 3,
                    userId = "u_other_2",
                    ingameName = "BravoPro"
                )
            )
        )
        var confirmedSlot = -1
        var confirmedIgn = ""

        composeRule.setContent {
            MoinBattleTheme {
                TournamentJoinDialog(
                    tournament = match,
                    wallet = Wallet(userId = "u_me", mainBalance = 100.0),
                    userProfile = UserProfile(userId = "u_me", ffName = "MoinTester", mainBalance = 100.0),
                    serverNowMillis = now,
                    onDismiss = {},
                    onConfirmJoin = { slot, ign, _ ->
                        confirmedSlot = slot
                        confirmedIgn = ign
                    },
                    onAddBalance = {},
                    liveRegistrationsOverride = listOf(
                        Registration(
                            id = "reg_live_4",
                            tournamentId = "m_slot_grid_1",
                            userId = "u_other_3",
                            ingameName = "CharlieLive",
                            selectedSlot = 4
                        )
                    )
                )
            }
        }

        composeRule.waitForIdle()
        // Removed sections (teammate input, match slots summary, layout badge) must not be rendered
        composeRule.onNodeWithTag("input_teammates_names").assertDoesNotExist()
        composeRule.onNodeWithTag("join_slots_summary").assertDoesNotExist()
        composeRule.onNodeWithTag("join_slots_layout_badge").assertDoesNotExist()
        // Auto-selects first empty slot (#2) shown in confirm button
        composeRule.onNodeWithTag("confirm_join_match_button").assertTextContains("Confirm Slot 2 & Pay ₹20")

        // Occupied slots (including live registration slot #4) show joined player names and tapping them cannot select them
        composeRule.onNodeWithTag("slot_option_1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("AlphaKing").assertIsDisplayed()
        composeRule.onNodeWithText("BravoPro").assertIsDisplayed()
        composeRule.onNodeWithTag("slot_option_4").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("CharlieLive").assertIsDisplayed()
        composeRule.onNodeWithTag("slot_option_1").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_join_match_button").assertTextContains("Confirm Slot 2 & Pay ₹20")

        // Tapping an empty slot (#5) selects it and confirms with slot 5
        composeRule.onNodeWithTag("slot_option_5").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_join_match_button").assertTextContains("Confirm Slot 5 & Pay ₹20")

        composeRule.onNodeWithTag("confirm_join_match_button").performClick()
        composeRule.waitForIdle()
        assertEquals(5, confirmedSlot)
        assertEquals("MoinTester", confirmedIgn)
    }

    @Test
    fun homeMatchCard_displaysJoinedAndEmptySlotCounts() {
        val now = System.currentTimeMillis()
        val match = Tournament(
            id = "m_card_slots_1",
            title = "Bermuda Squad Cup",
            category = "Squad",
            map = "Bermuda",
            entryFee = 10,
            prizePool = 300,
            perKillReward = 25,
            booyahPrize = 150,
            booyahPrizeExplicit = true,
            booyahEnabled = true,
            totalSlots = 12,
            joinedSlots = 5,
            status = "upcoming",
            isPublished = true,
            visible = true,
            active = true,
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )

        composeRule.setContent {
            MoinBattleTheme {
                HomeScreen(
                    wallet = Wallet(userId = "u_me", mainBalance = 50.0),
                    tournaments = listOf(match),
                    registrations = emptyList(),
                    selectedCategory = "All",
                    appSettings = AppSettings(),
                    onCategorySelect = {},
                    onAddBalanceClick = {},
                    onWithdrawClick = {},
                    onJoinTournament = { _, _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Joined: 5/12").assertExists()
        composeRule.onNodeWithText("7 Empty").assertExists()
        composeRule.onNodeWithText("ENTRY FEE").assertExists()
        composeRule.onNodeWithText("PRIZE POOL").assertExists()
        composeRule.onNodeWithText("PER KILL").assertExists()
        composeRule.onNodeWithText("BOOYAH").assertExists()
        composeRule.onNodeWithText("₹25").assertExists()
        composeRule.onNodeWithText("₹150").assertExists()
    }

    @Test
    fun homeMatchCard_hidesBooyahWhenDisabledByAdmin() {
        val now = System.currentTimeMillis()
        val match = Tournament(
            id = "m_card_booyah_off_1",
            title = "No Booyah Kill Match",
            category = "Solo",
            map = "Bermuda",
            entryFee = 15,
            prizePool = 400,
            perKillReward = 20,
            booyahPrize = 100,
            booyahPrizeExplicit = true,
            booyahEnabled = false,
            totalSlots = 20,
            joinedSlots = 4,
            status = "upcoming",
            isPublished = true,
            visible = true,
            active = true,
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )

        composeRule.setContent {
            MoinBattleTheme {
                HomeScreen(
                    wallet = Wallet(userId = "u_me", mainBalance = 50.0),
                    tournaments = listOf(match),
                    registrations = emptyList(),
                    selectedCategory = "All",
                    appSettings = AppSettings(),
                    onCategorySelect = {},
                    onAddBalanceClick = {},
                    onWithdrawClick = {},
                    onJoinTournament = { _, _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("ENTRY FEE").assertExists()
        composeRule.onNodeWithText("PRIZE POOL").assertExists()
        composeRule.onNodeWithText("PER KILL").assertExists()
        composeRule.onNodeWithText("₹20").assertExists()
        composeRule.onNodeWithText("BOOYAH").assertDoesNotExist()
    }

    @Test
    fun adminEditTournamentPrizesDialog_updatesEntryFeePrizePoolPerKillAndBooyahToggle() {
        val match = Tournament(
            id = "m_admin_booyah_1",
            title = "Admin Managed Match",
            entryFee = 20,
            prizePool = 500,
            perKillReward = 15,
            booyahPrize = 250,
            booyahPrizeExplicit = true,
            booyahEnabled = true
        )
        var savedFee = -1
        var savedPool = -1
        var savedPerKill = -1
        var savedBooyah = -1
        var savedBooyahEnabled = true

        composeRule.setContent {
            MoinBattleTheme {
                com.example.ui.screens.EditTournamentPrizesDialog(
                    tournament = match,
                    onDismiss = {},
                    onSave = { fee, pool, perKill, booyah, booyahEnabled ->
                        savedFee = fee
                        savedPool = pool
                        savedPerKill = perKill
                        savedBooyah = booyah
                        savedBooyahEnabled = booyahEnabled
                    }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("edit_match_entry_fee").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("edit_match_prize_pool").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("edit_match_per_kill").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("edit_match_booyah_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("edit_match_booyah").performScrollTo().assertIsDisplayed()

        // Toggle Booyah OFF -> hides Booyah input and persists booyahEnabled = false
        composeRule.onNodeWithTag("edit_match_booyah_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("edit_match_booyah").assertDoesNotExist()

        composeRule.onNodeWithTag("admin_save_match_prizes_btn").performClick()
        composeRule.waitForIdle()

        assertEquals(20, savedFee)
        assertEquals(500, savedPool)
        assertEquals(15, savedPerKill)
        assertEquals(250, savedBooyah)
        assertEquals(false, savedBooyahEnabled)
    }

    @Test
    fun randomTenToThirteenDigitFfUid_isAcceptedByValidation() {
        val validUids = listOf("0123456789", "73829104562", "984712309854", "1029384756123")
        validUids.forEach { uid ->
            assertEquals("Expected $uid to be valid", null, com.example.data.repository.AuthValidation.validateFfUid(uid))
        }
        assert(com.example.data.repository.AuthValidation.validateFfUid("123456789") != null)
        assert(com.example.data.repository.AuthValidation.validateFfUid("12345678901234") != null)
    }

    @Test
    fun mergeTournamentWithActiveRegistrations_countsActiveUsersAndDeduplicates() {
        val base = Tournament(
            id = "m_zero_count_1",
            title = "BR Full Map Solo ~ Match #4",
            category = "BR Full Map Solo",
            totalSlots = 48,
            joinedSlots = 0,
            occupiedSlots = emptyMap()
        )
        val regs = listOf(
            Registration(
                id = "m_zero_count_1_u1",
                tournamentId = "m_zero_count_1",
                userId = "u1",
                ingameName = "PlayerOne",
                selectedSlot = 1,
                status = "CONFIRMED"
            ),
            Registration(
                id = "m_zero_count_1_u2",
                tournamentId = "m_zero_count_1",
                userId = "u2",
                ingameName = "PlayerTwo",
                selectedSlot = 2,
                status = "CONFIRMED"
            ),
            Registration(
                id = "m_zero_count_1_u3_cancelled",
                tournamentId = "m_zero_count_1",
                userId = "u3",
                ingameName = "CancelledPlayer",
                selectedSlot = 3,
                status = "cancelled"
            )
        )

        val merged = com.example.data.model.mergeTournamentWithActiveRegistrations(base, regs)
        assertEquals(2, merged.effectiveJoinedSlots)
        assertEquals(46, merged.availableSlots)
        assertEquals(2, merged.occupiedSlots.size)

        // Merging again with the same registrations must NOT double-count
        val mergedAgain = com.example.data.model.mergeTournamentWithActiveRegistrations(merged, regs)
        assertEquals(2, mergedAgain.effectiveJoinedSlots)
        assertEquals(46, mergedAgain.availableSlots)
    }

    @Test
    fun homeMatchCard_whenUserJoinedWithZeroDocCount_showsAtLeastOneJoined() {
        val now = System.currentTimeMillis()
        val match = Tournament(
            id = "m_joined_zero_doc",
            title = "BR Full Map Solo ~ Match #4",
            category = "BR Full Map Solo",
            map = "Bermuda",
            entryFee = 50,
            prizePool = 1200,
            perKillReward = 25,
            booyahPrize = 500,
            booyahPrizeExplicit = true,
            booyahEnabled = true,
            totalSlots = 48,
            joinedSlots = 0,
            status = "upcoming",
            isPublished = true,
            visible = true,
            active = true,
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )
        val userReg = Registration(
            id = "m_joined_zero_doc_u_me",
            tournamentId = "m_joined_zero_doc",
            userId = "u_me",
            ingameName = "MoinPlayer",
            selectedSlot = 1,
            status = "CONFIRMED"
        )

        composeRule.setContent {
            MoinBattleTheme {
                HomeScreen(
                    wallet = Wallet(userId = "u_me", mainBalance = 50.0),
                    tournaments = listOf(match),
                    registrations = listOf(userReg),
                    selectedCategory = "All",
                    appSettings = AppSettings(),
                    onCategorySelect = {},
                    onAddBalanceClick = {},
                    onWithdrawClick = {},
                    onJoinTournament = { _, _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Joined: 1/48").assertExists()
        composeRule.onNodeWithText("47 Empty").assertExists()
        composeRule.onNodeWithText("Joined: 0/48").assertDoesNotExist()
    }

    @Test
    fun profileMatchStats_calculatesMatchesWinsKillsAndWinRate() {
        val profile = UserProfile(
            userId = "u_stat_1",
            ffName = "ProSniper",
            totalKills = 7,
            totalWins = 1,
            matchesPlayed = 2
        )
        val regs = listOf(
            Registration(
                id = "m1_u_stat_1",
                tournamentId = "m1",
                userId = "u_stat_1",
                kills = 5,
                prizeWon = 150.0,
                isPaid = true,
                status = "PAID"
            ),
            Registration(
                id = "m2_u_stat_1",
                tournamentId = "m2",
                userId = "u_stat_1",
                kills = 2,
                prizeWon = 0.0,
                isPaid = false,
                status = "COMPLETED"
            )
        )

        val stats = com.example.data.model.calculateProfileMatchStats(profile, regs)
        assertEquals(2, stats.matches)
        assertEquals(1, stats.wins)
        assertEquals(7, stats.kills)
        assertEquals(50, stats.winRatePercent)
    }

    @Test
    fun profileScreen_displaysAutoUpdatedMatchesWinsKillsAndWinRate() {
        val profile = UserProfile(
            userId = "u_prof_1",
            ffName = "MoinGamer",
            ffUid = "1234567890",
            email = "gamer@gmail.com",
            matchesPlayed = 2,
            totalWins = 1,
            totalKills = 7
        )
        val regs = listOf(
            Registration(
                id = "m1_u_prof_1",
                tournamentId = "m1",
                userId = "u_prof_1",
                kills = 4,
                prizeWon = 200.0,
                isPaid = true,
                status = "PAID"
            ),
            Registration(
                id = "m2_u_prof_1",
                tournamentId = "m2",
                userId = "u_prof_1",
                kills = 3,
                prizeWon = 0.0,
                isPaid = false,
                status = "COMPLETED"
            )
        )

        composeRule.setContent {
            MoinBattleTheme {
                com.example.ui.screens.ProfileScreen(
                    userProfile = profile,
                    appSettings = AppSettings(),
                    isAdmin = false,
                    registrations = regs,
                    onAdminClick = {},
                    onSignOut = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("profile_match_stats_row").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_stat_matches")
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("2")))
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Matches")))
        composeRule.onNodeWithTag("profile_stat_wins")
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("1")))
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Wins")))
        composeRule.onNodeWithTag("profile_stat_kills")
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("7")))
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Kills")))
        composeRule.onNodeWithTag("profile_stat_win_rate")
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("50%")))
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Win Rate")))
        composeRule.onNodeWithTag("profile_ffname_cooldown_badge").assertDoesNotExist()
    }

    @Test
    fun joinMatchDialog_blocksTwentyRupeeMatchWhenWalletHasOnlyTenRupeesEvenWithStaleProfile() {
        val now = System.currentTimeMillis()
        val match = Tournament(
            id = "m_fee_check_20",
            title = "Strict Fee Check Match",
            category = "Solo",
            map = "Bermuda",
            entryFee = 20,
            prizePool = 500,
            totalSlots = 20,
            joinedSlots = 1,
            status = "upcoming",
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )

        // Wallet has ₹10 (₹0 main + ₹10 bonus), while stale UserProfile still says ₹20 mainBalance
        val walletWith10 = Wallet(userId = "u_bal_10", mainBalance = 0.0, bonusBalance = 10.0, winningBalance = 0.0)
        val staleProfileWith20 = UserProfile(userId = "u_bal_10", ffName = "StrictTester", mainBalance = 20.0, balance = 20.0)

        assertEquals(10.0, com.example.data.model.resolveAuthoritativeWalletBalance(walletWith10, staleProfileWith20), 0.001)
        assertEquals(false, com.example.data.model.hasSufficientBalanceForMatch(10.0, 20))
        assertEquals(true, com.example.data.model.hasSufficientBalanceForMatch(20.0, 20))

        composeRule.setContent {
            MoinBattleTheme {
                TournamentJoinDialog(
                    tournament = match,
                    wallet = walletWith10,
                    userProfile = staleProfileWith20,
                    serverNowMillis = now,
                    onDismiss = {},
                    onConfirmJoin = { _, _, _ -> },
                    onAddBalance = {},
                    liveRegistrationsOverride = emptyList()
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("join_insufficient_balance_warning").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("join_add_balance_button").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_join_match_button").assertDoesNotExist()
    }

    @Test
    fun leaderboardAggregation_combinesKillPrizeAndBooyahPrizeAndCountsKills() {
        val now = System.currentTimeMillis()
        val resultWithKillAndBooyah = com.example.data.model.VerifiedWinning(
            id = "res_m1_u1",
            userId = "u_champ",
            ffName = "BooyahKing",
            ffUid = "9876543210",
            tournamentId = "m_rank_1",
            kills = 4,
            perKillRate = 20.0,
            killPrize = 80.0,
            booyahPrize = 150.0,
            isBooyah = true,
            amount = 0.0,
            status = "approved",
            createdAt = Timestamp(Date(now)),
            updatedAt = Timestamp(Date(now))
        )

        val merged = com.example.data.repository.TournamentRepository.mergeAllWinningSources(
            verifiedWinnings = listOf(resultWithKillAndBooyah),
            tournamentPerKillRates = mapOf("m_rank_1" to 20.0)
        )
        assertEquals(1, merged.size)
        // Kill Prize (4 * 20 = 80) + Booyah Prize (150) = 230
        assertEquals(230.0, merged[0].amount, 0.01)
        assertEquals(4, merged[0].kills)

        val leaderboard = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "Daily",
            winnings = merged,
            nowMillis = now
        )
        assertEquals(1, leaderboard.size)
        assertEquals(230.0, leaderboard[0].totalEarnings, 0.01)
        assertEquals(4, leaderboard[0].totalKills)
    }

    @Test
    fun matchResultsDialog_countsTotalAndPerPlayerKillsWithCombinedKillAndBooyahPrize() {
        val match = Tournament(
            id = "m_res_dialog_1",
            title = "Bermuda Grand Finals",
            category = "Solo",
            map = "Bermuda",
            entryFee = 20,
            prizePool = 500,
            perKillReward = 20,
            booyahPrize = 100,
            booyahPrizeExplicit = true,
            booyahEnabled = true,
            status = "completed"
        )
        val winnings = listOf(
            com.example.data.model.VerifiedWinning(
                id = "w1",
                userId = "u1",
                ffName = "AlphaBooyah",
                ffUid = "1111111111",
                tournamentId = "m_res_dialog_1",
                kills = 5,
                perKillRate = 20.0,
                killPrize = 100.0,
                booyahPrize = 100.0,
                isBooyah = true,
                amount = 200.0,
                status = "approved"
            ),
            com.example.data.model.VerifiedWinning(
                id = "w2",
                userId = "u2",
                ffName = "BravoFrag",
                ffUid = "2222222222",
                tournamentId = "m_res_dialog_1",
                kills = 3,
                perKillRate = 20.0,
                killPrize = 60.0,
                booyahPrize = 0.0,
                amount = 60.0,
                status = "approved"
            )
        )

        composeRule.setContent {
            MoinBattleTheme {
                com.example.ui.screens.MatchResultsDialog(
                    tournament = match,
                    winnings = winnings,
                    onDismiss = {},
                    liveRegistrationsOverride = emptyList()
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("match_results_total_kills")
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("8 Kills")))
        composeRule.onNodeWithTag("match_results_total_prizes")
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("₹260 Prize")))
        composeRule.onNodeWithText("5 Kills").assertIsDisplayed()
        composeRule.onNodeWithText("₹200 Won").assertIsDisplayed()
    }

    @Test
    fun profileMatchStats_computesKillsAndWinRateFromMatchResultsEvenWhenRegistrationsUnupdated() {
        val profile = UserProfile(
            userId = "u_res_prof_1",
            ffName = "ResultDrivenPro",
            ffUid = "5555555555",
            matchesPlayed = 0,
            totalWins = 0,
            totalKills = 0
        )
        val regs = listOf(
            Registration(id = "m1_u", tournamentId = "m1", userId = "u_res_prof_1", kills = 0, prizeWon = 0.0, status = "CONFIRMED"),
            Registration(id = "m2_u", tournamentId = "m2", userId = "u_res_prof_1", kills = 0, prizeWon = 0.0, status = "CONFIRMED")
        )
        val matchResults = listOf(
            com.example.data.model.VerifiedWinning(
                id = "m1_u_res_prof_1",
                userId = "u_res_prof_1",
                tournamentId = "m1",
                kills = 6,
                killPrize = 60.0,
                booyahPrize = 100.0,
                isBooyah = true,
                amount = 160.0,
                status = "approved"
            ),
            com.example.data.model.VerifiedWinning(
                id = "m2_u_res_prof_1",
                userId = "u_res_prof_1",
                tournamentId = "m2",
                kills = 3,
                amount = 0.0,
                status = "approved"
            )
        )

        val stats = com.example.data.model.calculateProfileMatchStats(
            userProfile = profile,
            registrations = regs,
            matchResults = matchResults
        )
        assertEquals(2, stats.matches)
        assertEquals(1, stats.wins)
        assertEquals(9, stats.kills)
        assertEquals(50, stats.winRatePercent)
    }

    @Test
    fun cashOnlyAdminResults_deriveAndCountKillsAcrossRanksMatchResultsAndProfile() {
        val now = System.currentTimeMillis()
        val ts = com.google.firebase.Timestamp(java.util.Date(now))
        val match4 = Tournament(
            id = "m_br_4",
            title = "BR Full Map Solo ~ Match #4",
            category = "Solo",
            map = "Bermuda",
            entryFee = 10,
            prizePool = 250,
            perKillReward = 10,
            booyahPrize = 50,
            booyahPrizeExplicit = true,
            booyahEnabled = true,
            status = "completed"
        )
        // Reproduces real Firestore results where Admin/Web Panel saved prize amounts with kills = 0
        val cashOnlyWinnings = listOf(
            com.example.data.model.VerifiedWinning(
                id = "w_joker", userId = "u_joker", ffName = "NG Joker -> M10",
                tournamentId = "m_br_4", kills = 0, amount = 70.0, status = "approved", createdAt = ts
            ),
            com.example.data.model.VerifiedWinning(
                id = "w_salman", userId = "u_salman", ffName = "Salman -> W7X",
                tournamentId = "m_br_4", kills = 0, amount = 70.0, status = "approved", createdAt = ts
            ),
            com.example.data.model.VerifiedWinning(
                id = "w_naim", userId = "u_naim", ffName = "Naim -> W7X",
                tournamentId = "m_br_4", kills = 0, amount = 30.0, status = "approved", createdAt = ts
            ),
            com.example.data.model.VerifiedWinning(
                id = "w_pagl", userId = "u_pagl", ffName = "PaglM10",
                tournamentId = "m_br_4", kills = 0, amount = 30.0, status = "approved", createdAt = ts
            ),
            com.example.data.model.VerifiedWinning(
                id = "w_sheh", userId = "u_sheh", ffName = "Shehzada",
                tournamentId = "m_br_4", kills = 0, amount = 20.0, status = "approved", createdAt = ts
            )
        )

        val merged = com.example.data.repository.TournamentRepository.mergeAllWinningSources(
            verifiedWinnings = cashOnlyWinnings,
            tournamentPerKillRates = mapOf("m_br_4" to 10.0)
        )
        val leaderboard = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "Daily",
            winnings = merged,
            nowMillis = now,
            tournamentPerKillRates = mapOf("m_br_4" to 10.0)
        )
        assertEquals(5, leaderboard.size)
        val jokerRow = leaderboard.first { it.userId == "u_joker" }
        val naimRow = leaderboard.first { it.userId == "u_naim" }
        assertEquals(7, jokerRow.totalKills)
        assertEquals(70.0, jokerRow.totalEarnings, 0.01)
        assertEquals(3, naimRow.totalKills)
        assertEquals(30.0, naimRow.totalEarnings, 0.01)

        // MatchResultsDialog must also display total kills (7+7+3+3+2 = 22 Kills) and per-player kills
        composeRule.setContent {
            MoinBattleTheme {
                com.example.ui.screens.MatchResultsDialog(
                    tournament = match4,
                    winnings = cashOnlyWinnings,
                    onDismiss = {},
                    liveRegistrationsOverride = emptyList()
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("match_results_total_kills")
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("22 Kills")))
        composeRule.onNodeWithTag("match_results_total_prizes")
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("₹220 Prize")))

        // Profile for #3 Naim -> W7X must count 3 Kills and 65% Win Rate (not 0 Kills / 100%!)
        val naimProfile = UserProfile(userId = "u_naim", ffName = "Naim -> W7X")
        val naimStats = com.example.data.model.calculateProfileMatchStats(
            userProfile = naimProfile,
            registrations = listOf(Registration(id = "reg_naim", tournamentId = "m_br_4", userId = "u_naim")),
            matchResults = cashOnlyWinnings,
            tournaments = listOf(match4)
        )
        assertEquals(1, naimStats.matches)
        assertEquals(1, naimStats.wins)
        assertEquals(3, naimStats.kills)
        assertEquals(65, naimStats.winRatePercent)
    }

    @Test
    fun mergeAllWinningSources_preservesNonZeroKillsWhenHigherPrioritySourceHasZeroKills() {
        val regWithKills = com.example.data.model.VerifiedWinning(
            id = "reg_1", userId = "u_1", ffName = "Ace", tournamentId = "m_preserve",
            kills = 4, amount = 40.0, status = "approved", sourcePriority = 1
        )
        val higherPriorityCashOnly = com.example.data.model.VerifiedWinning(
            id = "win_1", userId = "u_1", ffName = "Ace", tournamentId = "m_preserve",
            kills = 0, amount = 40.0, status = "approved", sourcePriority = 3
        )
        val merged = com.example.data.repository.TournamentRepository.mergeAllWinningSources(
            verifiedWinnings = emptyList(),
            paidRegistrations = listOf(regWithKills),
            matchResults = listOf(higherPriorityCashOnly),
            tournamentPerKillRates = emptyMap()
        )
        assertEquals(1, merged.size)
        assertEquals(4, merged[0].kills)
        assertEquals(40.0, merged[0].amount, 0.01)
    }

    @Test
    fun profileWinRate_increasesAndDecreasesByFinishingRankNumber() {
        val player = UserProfile(userId = "u_rank_test", ffName = "RankPlayer")
        // Match A: Player finishes #3 -> 65%
        val matchAResults = listOf(
            com.example.data.model.VerifiedWinning(id = "a1", userId = "u_top1", ffName = "P1", tournamentId = "mA", amount = 100.0, kills = 5),
            com.example.data.model.VerifiedWinning(id = "a2", userId = "u_top2", ffName = "P2", tournamentId = "mA", amount = 60.0, kills = 4),
            com.example.data.model.VerifiedWinning(id = "a3", userId = "u_rank_test", ffName = "RankPlayer", tournamentId = "mA", amount = 30.0, kills = 3)
        )
        val afterRank3 = com.example.data.model.calculateProfileMatchStats(
            userProfile = player,
            registrations = listOf(Registration(id = "rA", tournamentId = "mA", userId = "u_rank_test")),
            matchResults = matchAResults
        )
        assertEquals(65, afterRank3.winRatePercent)

        // Match B: Player finishes #1 -> Win Rate INCREASES from 65% to (65 + 100) / 2 = 83%
        val matchBResults = listOf(
            com.example.data.model.VerifiedWinning(id = "b1", userId = "u_rank_test", ffName = "RankPlayer", tournamentId = "mB", amount = 120.0, kills = 7),
            com.example.data.model.VerifiedWinning(id = "b2", userId = "u_top1", ffName = "P1", tournamentId = "mB", amount = 40.0, kills = 2)
        )
        val afterRank1 = com.example.data.model.calculateProfileMatchStats(
            userProfile = player,
            registrations = listOf(
                Registration(id = "rA", tournamentId = "mA", userId = "u_rank_test"),
                Registration(id = "rB", tournamentId = "mB", userId = "u_rank_test")
            ),
            matchResults = matchAResults + matchBResults
        )
        assertEquals(83, afterRank1.winRatePercent)
        org.junit.Assert.assertTrue(afterRank1.winRatePercent > afterRank3.winRatePercent)

        // Match C: Player finishes #5 (40%) -> Win Rate DECREASES from 83% to (65 + 100 + 40) / 3 = 68%
        val matchCResults = listOf(
            com.example.data.model.VerifiedWinning(id = "c1", userId = "u_1", ffName = "A", tournamentId = "mC", amount = 100.0, kills = 6),
            com.example.data.model.VerifiedWinning(id = "c2", userId = "u_2", ffName = "B", tournamentId = "mC", amount = 80.0, kills = 5),
            com.example.data.model.VerifiedWinning(id = "c3", userId = "u_3", ffName = "C", tournamentId = "mC", amount = 60.0, kills = 4),
            com.example.data.model.VerifiedWinning(id = "c4", userId = "u_4", ffName = "D", tournamentId = "mC", amount = 40.0, kills = 3),
            com.example.data.model.VerifiedWinning(id = "c5", userId = "u_rank_test", ffName = "RankPlayer", tournamentId = "mC", amount = 20.0, kills = 2)
        )
        val afterRank5 = com.example.data.model.calculateProfileMatchStats(
            userProfile = player,
            registrations = listOf(
                Registration(id = "rA", tournamentId = "mA", userId = "u_rank_test"),
                Registration(id = "rB", tournamentId = "mB", userId = "u_rank_test"),
                Registration(id = "rC", tournamentId = "mC", userId = "u_rank_test")
            ),
            matchResults = matchAResults + matchBResults + matchCResults
        )
        assertEquals(68, afterRank5.winRatePercent)
        org.junit.Assert.assertTrue(afterRank5.winRatePercent < afterRank1.winRatePercent)
    }

    @Test
    fun csAndLoneWolfMatches_hidePerKillOnCardAndReturnZeroPerKillReward() {
        val now = System.currentTimeMillis()
        val csMatch = Tournament(
            id = "m_cs_no_per_kill",
            title = "Clash Squad 2vs2 Cup",
            category = "Clash Squad 2vs2",
            map = "Bermuda",
            entryFee = 20,
            prizePool = 70,
            perKillReward = 15,
            booyahPrize = 70,
            booyahPrizeExplicit = true,
            booyahEnabled = true,
            totalSlots = 4,
            joinedSlots = 1,
            status = "upcoming",
            isPublished = true,
            visible = true,
            active = true,
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )
        val loneWolfMatch = Tournament(
            id = "m_lw_no_per_kill",
            title = "Lone Wolf 1vs1 Showdown",
            category = "Lone Wolf 1vs1",
            map = "Iron Cage",
            entryFee = 10,
            prizePool = 18,
            perKillReward = 5,
            booyahPrize = 18,
            booyahPrizeExplicit = true,
            booyahEnabled = false,
            totalSlots = 2,
            joinedSlots = 0,
            status = "upcoming",
            isPublished = true,
            visible = true,
            active = true,
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )

        org.junit.Assert.assertFalse(csMatch.supportsPerKillReward)
        assertEquals(0, csMatch.effectivePerKillReward)
        org.junit.Assert.assertFalse(loneWolfMatch.supportsPerKillReward)
        assertEquals(0, loneWolfMatch.effectivePerKillReward)

        composeRule.setContent {
            MoinBattleTheme {
                HomeScreen(
                    wallet = Wallet(userId = "u_me", mainBalance = 50.0),
                    tournaments = listOf(csMatch, loneWolfMatch),
                    registrations = emptyList(),
                    selectedCategory = "All",
                    appSettings = AppSettings(),
                    onCategorySelect = {},
                    onAddBalanceClick = {},
                    onWithdrawClick = {},
                    onJoinTournament = { _, _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("PER KILL").assertDoesNotExist()
        composeRule.onNodeWithText("Clash Squad 2vs2 Cup").assertExists()
    }

    @Test
    fun tournamentSlotsPerTeamBox_resolvesCorrectGroupingAcrossBrCsAndLoneWolf() {
        assertEquals(1, Tournament(category = "BR Full Map Solo", totalSlots = 48).slotsPerTeamBox)
        assertEquals(1, Tournament(category = "Solo", totalSlots = 48).slotsPerTeamBox)
        assertEquals(2, Tournament(category = "BR Full Map Duos", totalSlots = 48).slotsPerTeamBox)
        assertEquals(2, Tournament(category = "Duo", totalSlots = 48).slotsPerTeamBox)
        assertEquals(4, Tournament(category = "BR Full Map Squads", totalSlots = 48).slotsPerTeamBox)
        assertEquals(4, Tournament(category = "Squad", totalSlots = 48).slotsPerTeamBox)
        assertEquals(1, Tournament(category = "Clash Squad 1vs1", totalSlots = 2).slotsPerTeamBox)
        assertEquals(2, Tournament(category = "Clash Squad 2vs2", totalSlots = 4).slotsPerTeamBox)
        assertEquals(4, Tournament(category = "Clash Squad 4vs4", totalSlots = 8).slotsPerTeamBox)
        assertEquals(1, Tournament(category = "Lone Wolf 1vs1", totalSlots = 2).slotsPerTeamBox)
        assertEquals(2, Tournament(category = "Lone Wolf 2vs2", totalSlots = 4).slotsPerTeamBox)
    }

    @Test
    fun joinMatchDialog_brSolo48_renders48SingleBoxesWithoutTeamWrappers() {
        val now = System.currentTimeMillis()
        val soloMatch = Tournament(
            id = "m_br_solo_48",
            title = "BR Solo 48",
            category = "BR Full Map Solo",
            map = "Bermuda",
            entryFee = 10,
            prizePool = 400,
            totalSlots = 48,
            status = "upcoming",
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )

        composeRule.setContent {
            MoinBattleTheme {
                TournamentJoinDialog(
                    tournament = soloMatch,
                    wallet = Wallet(userId = "u_me", mainBalance = 50.0),
                    userProfile = UserProfile(userId = "u_me", ffName = "SoloPro", mainBalance = 50.0),
                    serverNowMillis = now,
                    onDismiss = {},
                    onConfirmJoin = { _, _, _ -> },
                    onAddBalance = {},
                    liveRegistrationsOverride = emptyList()
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("join_slots_layout_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("slot_team_box_1").assertDoesNotExist()
        composeRule.onNodeWithTag("slot_option_1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("slot_option_48").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun joinMatchDialog_brDuo48_renders24TeamBoxesWith2SlotsEach() {
        val now = System.currentTimeMillis()
        val duoMatch = Tournament(
            id = "m_br_duo_48",
            title = "BR Duo 48",
            category = "BR Full Map Duos",
            map = "Bermuda",
            entryFee = 20,
            prizePool = 800,
            totalSlots = 48,
            status = "upcoming",
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )

        composeRule.setContent {
            MoinBattleTheme {
                TournamentJoinDialog(
                    tournament = duoMatch,
                    wallet = Wallet(userId = "u_me", mainBalance = 100.0),
                    userProfile = UserProfile(userId = "u_me", ffName = "DuoPro", mainBalance = 100.0),
                    serverNowMillis = now,
                    onDismiss = {},
                    onConfirmJoin = { _, _, _ -> },
                    onAddBalance = {},
                    liveRegistrationsOverride = emptyList()
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("join_slots_layout_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("slot_team_box_1")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_1")))
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_2")))
        composeRule.onNodeWithTag("slot_team_box_24")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_47")))
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_48")))
        composeRule.onNodeWithTag("slot_team_box_25").assertDoesNotExist()
    }

    @Test
    fun joinMatchDialog_brSquad48AndLoneWolf2vs2_groupTeamBoxesCorrectly() {
        val now = System.currentTimeMillis()
        val squadMatch = Tournament(
            id = "m_br_squad_48",
            title = "BR Squad 48",
            category = "BR Full Map Squads",
            map = "Bermuda",
            entryFee = 20,
            prizePool = 800,
            totalSlots = 48,
            status = "upcoming",
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )

        composeRule.setContent {
            MoinBattleTheme {
                TournamentJoinDialog(
                    tournament = squadMatch,
                    wallet = Wallet(userId = "u_me", mainBalance = 100.0),
                    userProfile = UserProfile(userId = "u_me", ffName = "SquadPro", mainBalance = 100.0),
                    serverNowMillis = now,
                    onDismiss = {},
                    onConfirmJoin = { _, _, _ -> },
                    onAddBalance = {},
                    liveRegistrationsOverride = emptyList()
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("join_slots_layout_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("slot_team_box_1")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_1")))
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_4")))
        composeRule.onNodeWithTag("slot_team_box_12")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_45")))
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_48")))
        composeRule.onNodeWithTag("slot_team_box_13").assertDoesNotExist()
    }

    @Test
    fun joinMatchDialog_loneWolf2vs2_renders2TeamBoxesWith2SlotsEach() {
        val now = System.currentTimeMillis()
        val lw2v2 = Tournament(
            id = "m_lw_2v2",
            title = "Lone Wolf 2vs2",
            category = "Lone Wolf 2vs2",
            map = "Iron Cage",
            entryFee = 10,
            prizePool = 36,
            totalSlots = 4,
            status = "upcoming",
            scheduledTimestamp = Timestamp(Date(now + 3_600_000L))
        )

        composeRule.setContent {
            MoinBattleTheme {
                TournamentJoinDialog(
                    tournament = lw2v2,
                    wallet = Wallet(userId = "u_me", mainBalance = 100.0),
                    userProfile = UserProfile(userId = "u_me", ffName = "WolfPro", mainBalance = 100.0),
                    serverNowMillis = now,
                    onDismiss = {},
                    onConfirmJoin = { _, _, _ -> },
                    onAddBalance = {},
                    liveRegistrationsOverride = emptyList()
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("join_slots_layout_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("slot_team_box_1")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_1")))
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_2")))
        composeRule.onNodeWithTag("slot_team_box_2")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_3")))
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasTestTag("slot_option_4")))
        composeRule.onNodeWithTag("slot_team_box_3").assertDoesNotExist()
    }
}

