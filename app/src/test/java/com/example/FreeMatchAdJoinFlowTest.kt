package com.example

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.ads.AdLoadingStage
import com.example.ads.AdMobConfig
import com.example.ads.FreeMatchAdJoinPhase
import com.example.ads.InterstitialAdController
import com.example.ads.InterstitialAdShowResult
import com.example.data.model.AppSettings
import com.example.data.model.MatchJoinSuccessDetails
import com.example.data.model.Registration
import com.example.data.model.SliderBanner
import com.example.data.model.Tournament
import com.example.data.model.UserProfile
import com.example.data.model.Wallet
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ReferScreen
import com.example.ui.screens.resolveSliderClickUrl
import com.example.ui.theme.MoinBattleTheme
import com.example.ui.viewmodel.AuthFeedbackState
import com.example.ui.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger

private class FakeInterstitialAdController(
    results: List<InterstitialAdShowResult>,
    private val delayMs: Long = 0L
) : InterstitialAdController {
    private val queue = ArrayDeque(results)
    val showCalls = AtomicInteger(0)
    val preloadCalls = AtomicInteger(0)

    override fun preload(context: Context) {
        preloadCalls.incrementAndGet()
    }

    override fun hasLoadedAd(): Boolean = queue.isNotEmpty()

    override suspend fun showInterstitialAd(
        activity: Activity?,
        onStageChange: (AdLoadingStage) -> Unit
    ): InterstitialAdShowResult {
        showCalls.incrementAndGet()
        onStageChange(AdLoadingStage.LOADING)
        if (delayMs > 0L) delay(delayMs)
        onStageChange(AdLoadingStage.SHOWING)
        val result = if (queue.isNotEmpty()) queue.removeFirst() else InterstitialAdShowResult.FailedToLoad()
        onStageChange(AdLoadingStage.IDLE)
        return result
    }

    override fun clear() {
        queue.clear()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h860dp-xxhdpi")
class FreeMatchAdJoinFlowTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createUpcomingMatch(id: String, entryFee: Int): Tournament {
        return Tournament(
            id = id,
            title = if (entryFee == 0) "Free Fire Free Cup" else "Paid Pro Scrim",
            category = "Solo",
            map = "Bermuda",
            matchDate = "2099-12-31",
            matchTime = "18:00",
            entryFee = entryFee,
            prizePool = 500,
            totalSlots = 48,
            joinedSlots = 1,
            status = "upcoming",
            isPublished = true,
            visible = true,
            active = true
        )
    }

    private fun drainMainLooper(steps: Int = 8, stepMs: Long = 250L) {
        repeat(steps) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(stepMs))
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun realAdMobIds_areConfiguredWithoutSampleIds() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("ca-app-pub-1744134325934819~9124231766", context.getString(R.string.admob_app_id))
        assertEquals(
            "ca-app-pub-1744134325934819/3098326574",
            context.getString(R.string.moin_battle_interstitial_ad_unit_id)
        )
        assertEquals(
            "ca-app-pub-1744134325934819/3098326574",
            AdMobConfig.resolveInterstitialAdUnitId(context)
        )
        assertFalse(AdMobConfig.isSampleAdUnitId(AdMobConfig.REAL_INTERSTITIAL_AD_UNIT_ID))
        assertFalse(AdMobConfig.isSampleAdUnitId(AdMobConfig.REAL_ADMOB_APP_ID))
    }

    @Test
    fun freeMatchJoin_showsExactly2InterstitialAdsAndExecutesJoinOnce() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val activity = Robolectric.buildActivity(Activity::class.java).create().resume().get()
        val vm = MainViewModel(app)
        val fakeAds = FakeInterstitialAdController(
            listOf(InterstitialAdShowResult.Completed, InterstitialAdShowResult.Completed)
        )
        val joinCalls = AtomicInteger(0)

        vm.bindActivity(activity)
        vm.setInterstitialAdControllerForTesting(fakeAds)
        vm.currentUserIdOverrideForTesting = "user_free_1"
        vm.isOnlineOverrideForTesting = true
        vm.setUserProfileForTesting(UserProfile(userId = "user_free_1", ffName = "MoinPro", mainBalance = 0.0))
        vm.joinTournamentExecutorForTesting = { t, _, slot, _ ->
            joinCalls.incrementAndGet()
            Result.success(
                MatchJoinSuccessDetails(
                    tournamentId = t.id,
                    matchTitle = t.displayTitle,
                    slotNumber = slot,
                    ingameName = "MoinPro",
                    entryFee = 0,
                    remainingBalance = 0.0
                )
            )
        }

        val freeMatch = createUpcomingMatch("free_match_1", entryFee = 0)
        // Rapid triple tap should only trigger ONE 2-ad flow and ONE Firestore join
        vm.joinTournament(freeMatch, selectedSlot = 2, ingameName = "MoinPro")
        vm.joinTournament(freeMatch, selectedSlot = 2, ingameName = "MoinPro")
        vm.joinTournament(freeMatch, selectedSlot = 2, ingameName = "MoinPro")

        drainMainLooper()

        assertEquals("Free match must display exactly 2 interstitial ads", 2, fakeAds.showCalls.get())
        assertEquals("Match join must execute strictly once", 1, joinCalls.get())
        assertEquals("Match Joined Successfully", vm.snackbarMessage.value)
        assertEquals(FreeMatchAdJoinPhase.IDLE, vm.freeMatchAdJoinState.value.phase)
        assertTrue("Next interstitial should be preloaded after completion", fakeAds.preloadCalls.get() >= 1)
    }

    @Test
    fun paidMatchJoin_skipsAllAdsAndJoinsDirectly() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val activity = Robolectric.buildActivity(Activity::class.java).create().resume().get()
        val vm = MainViewModel(app)
        val fakeAds = FakeInterstitialAdController(
            listOf(InterstitialAdShowResult.Completed, InterstitialAdShowResult.Completed)
        )
        val joinCalls = AtomicInteger(0)

        vm.bindActivity(activity)
        vm.setInterstitialAdControllerForTesting(fakeAds)
        vm.currentUserIdOverrideForTesting = "user_paid_1"
        vm.isOnlineOverrideForTesting = true
        vm.setUserProfileForTesting(UserProfile(userId = "user_paid_1", ffName = "PaidPro", mainBalance = 100.0))
        vm.joinTournamentExecutorForTesting = { t, _, slot, _ ->
            joinCalls.incrementAndGet()
            Result.success(
                MatchJoinSuccessDetails(
                    tournamentId = t.id,
                    matchTitle = t.displayTitle,
                    slotNumber = slot,
                    ingameName = "PaidPro",
                    entryFee = t.entryFee,
                    remainingBalance = 50.0
                )
            )
        }

        val paidMatch = createUpcomingMatch("paid_match_1", entryFee = 50)
        vm.joinTournament(paidMatch, selectedSlot = 1, ingameName = "PaidPro")

        drainMainLooper()

        assertEquals("Paid match must NEVER show any interstitial ad", 0, fakeAds.showCalls.get())
        assertEquals("Paid match join must execute once", 1, joinCalls.get())
    }

    @Test
    fun freeMatchJoin_ad1Failure_doesNotFakeProgressAndDoesNotJoin() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val activity = Robolectric.buildActivity(Activity::class.java).create().resume().get()
        val vm = MainViewModel(app)
        val fakeAds = FakeInterstitialAdController(
            listOf(InterstitialAdShowResult.FailedToLoad("Ad is currently unavailable. Please retry."))
        )
        val joinCalls = AtomicInteger(0)

        vm.bindActivity(activity)
        vm.setInterstitialAdControllerForTesting(fakeAds)
        vm.currentUserIdOverrideForTesting = "user_fail_1"
        vm.isOnlineOverrideForTesting = true
        vm.setUserProfileForTesting(UserProfile(userId = "user_fail_1", ffName = "Player1"))
        vm.joinTournamentExecutorForTesting = { _, _, _, _ ->
            joinCalls.incrementAndGet()
            Result.failure(Exception("Should never be called"))
        }

        val freeMatch = createUpcomingMatch("free_match_fail1", entryFee = 0)
        vm.joinTournament(freeMatch, selectedSlot = 1, ingameName = "Player1")
        drainMainLooper()

        assertEquals(1, fakeAds.showCalls.get())
        assertEquals(0, joinCalls.get())
        assertEquals(FreeMatchAdJoinPhase.FAILED, vm.freeMatchAdJoinState.value.phase)
        assertEquals("Must NOT fake 50% progress on Ad 1 failure", 0, vm.freeMatchAdJoinState.value.progressPercent)
        assertTrue(vm.freeMatchAdJoinState.value.errorMessage?.isNotBlank() == true)
    }

    @Test
    fun freeMatchJoin_ad2Failure_stopsAt50AndRetryCompletesJoin() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val activity = Robolectric.buildActivity(Activity::class.java).create().resume().get()
        val vm = MainViewModel(app)
        val fakeAds = FakeInterstitialAdController(
            listOf(
                InterstitialAdShowResult.Completed, // Ad 1 succeeds -> 50%
                InterstitialAdShowResult.FailedToLoad(), // Ad 2 fails -> stays 50%, no join
                InterstitialAdShowResult.Completed // Retry Ad 2 succeeds -> 100% -> joins once
            )
        )
        val joinCalls = AtomicInteger(0)

        vm.bindActivity(activity)
        vm.setInterstitialAdControllerForTesting(fakeAds)
        vm.currentUserIdOverrideForTesting = "user_fail_2"
        vm.isOnlineOverrideForTesting = true
        vm.setUserProfileForTesting(UserProfile(userId = "user_fail_2", ffName = "Player2"))
        vm.joinTournamentExecutorForTesting = { t, _, slot, _ ->
            joinCalls.incrementAndGet()
            Result.success(
                MatchJoinSuccessDetails(
                    tournamentId = t.id,
                    matchTitle = t.displayTitle,
                    slotNumber = slot,
                    ingameName = "Player2",
                    entryFee = 0,
                    remainingBalance = 0.0
                )
            )
        }

        val freeMatch = createUpcomingMatch("free_match_fail2", entryFee = 0)
        vm.joinTournament(freeMatch, selectedSlot = 3, ingameName = "Player2")
        drainMainLooper()

        assertEquals(2, fakeAds.showCalls.get())
        assertEquals("Must NOT join when Ad 2 fails", 0, joinCalls.get())
        assertEquals(FreeMatchAdJoinPhase.FAILED, vm.freeMatchAdJoinState.value.phase)
        assertEquals("Progress remains at 50% on Ad 2 failure (no fake 100%)", 50, vm.freeMatchAdJoinState.value.progressPercent)

        // Safe retry completes Ad 2 and executes join strictly once
        vm.retryFreeMatchJoin(freeMatch)
        drainMainLooper()

        assertEquals(3, fakeAds.showCalls.get())
        assertEquals(1, joinCalls.get())
        assertEquals("Match Joined Successfully", vm.snackbarMessage.value)
    }

    @Test
    fun alreadyJoinedFreeMatch_blocksBeforeShowingAnyAd() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val activity = Robolectric.buildActivity(Activity::class.java).create().resume().get()
        val vm = MainViewModel(app)
        val fakeAds = FakeInterstitialAdController(listOf(InterstitialAdShowResult.Completed))

        vm.bindActivity(activity)
        vm.setInterstitialAdControllerForTesting(fakeAds)
        vm.currentUserIdOverrideForTesting = "user_joined"
        vm.isOnlineOverrideForTesting = true
        vm.setUserProfileForTesting(UserProfile(userId = "user_joined", ffName = "JoinedPro"))
        vm.setUserRegistrationsForTesting(listOf(Registration(tournamentId = "free_joined", userId = "user_joined")))

        val freeMatch = createUpcomingMatch("free_joined", entryFee = 0)
        vm.joinTournament(freeMatch, selectedSlot = 1, ingameName = "JoinedPro")
        drainMainLooper(steps = 5, stepMs = 30L)

        assertEquals("Already joined user must see 0 ads", 0, fakeAds.showCalls.get())
    }

    @Test
    fun bannerTapAnywhere_opensNormalizedAdminLink() {
        assertEquals("https://t.me/moinbattle", resolveSliderClickUrl("t.me/moinbattle"))
        assertEquals("https://youtube.com/@moin", resolveSliderClickUrl("https://youtube.com/@moin"))
        assertEquals(null, resolveSliderClickUrl("   "))

        var openedUrl: String? = null
        val banner = SliderBanner(
            id = "s_link",
            imageUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/sliders%2Fs_link%2Fimage?alt=media",
            title = "Join Telegram",
            subtitle = "Daily Free Matches",
            link = "t.me/moinbattle",
            isActive = true,
            sortOrder = 1
        )

        composeRule.setContent {
            MoinBattleTheme {
                HomeScreen(
                    wallet = Wallet(userId = "u1"),
                    tournaments = emptyList(),
                    registrations = emptyList(),
                    selectedCategory = "All",
                    appSettings = AppSettings(),
                    sliders = listOf(banner),
                    onCategorySelect = {},
                    onAddBalanceClick = {},
                    onWithdrawClick = {},
                    onJoinTournament = { _, _, _, _ -> },
                    onOpenBannerLink = { openedUrl = it }
                )
            }
        }

        composeRule.onNodeWithTag("home_slide_banner_tap_area_0").performClick()
        assertEquals("https://t.me/moinbattle", openedUrl)
    }

    @Test
    fun referScreen_hidesApplyReferralCodeCard() {
        composeRule.setContent {
            MoinBattleTheme {
                ReferScreen(
                    userProfile = UserProfile(userId = "u1", referralCode = "MB123456"),
                    appSettings = AppSettings()
                )
            }
        }

        composeRule.onNodeWithText("MB123456").assertIsDisplayed()
        composeRule.onNodeWithTag("copy_referral_code_button").assertIsDisplayed()
        composeRule.onNodeWithTag("share_referral_button").assertIsDisplayed()
        composeRule.onNodeWithText("APPLY REFERRAL CODE").assertDoesNotExist()
        composeRule.onNodeWithTag("refer_apply_code_input").assertDoesNotExist()
        composeRule.onNodeWithTag("refer_apply_code_button").assertDoesNotExist()
    }

    @Test
    fun authScreen_showsReferralOwnerNameOnApply_andDisplaysResetAndErrorMessagesAboveMoinBattleHeader() {
        composeRule.setContent {
            MoinBattleTheme {
                AuthScreen(
                    isLoading = false,
                    authFeedback = AuthFeedbackState(
                        infoMessage = "Password reset link has been sent to your email."
                    ),
                    onRegisterClick = { _, _, _, _, _, _ -> },
                    onLoginClick = { _, _ -> },
                    onForgotPasswordClick = {},
                    onLookupReferralOwner = { code ->
                        if (code == "MB772910") "Moin Gaming" else null
                    },
                    onClearFeedback = {}
                )
            }
        }

        // Password reset info banner must appear ABOVE "MOIN BATTLE" brand header
        val infoBounds = composeRule.onNodeWithTag("auth_info_banner").assertIsDisplayed().getUnclippedBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("auth_brand_header").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Reset password message must appear above MOIN BATTLE title (infoBottom=${infoBounds.bottom}, headerTop=${headerBounds.top})",
            infoBounds.bottom <= headerBounds.top
        )
        composeRule.onNodeWithText("Password reset link has been sent to your email.").assertIsDisplayed()

        // Apply referral code during Register shows the referrer's name
        composeRule.onNodeWithTag("register_referral_input").performTextInput("mb772910")
        composeRule.onNodeWithTag("register_apply_referral_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("register_referral_applied_badge").assertIsDisplayed()
        composeRule.onNodeWithText("Code by Moin Gaming", substring = true).assertIsDisplayed()
    }

    @Test
    fun liveAndJoinedMatches_showClearRoomIdAndPasswordOnlyToJoinedUsers() {
        val liveMatch = Tournament(
            id = "m_live_room",
            title = "Bermuda Pro Live",
            category = "BR SOLO",
            map = "Bermuda",
            entryFee = 10,
            prizePool = 200,
            totalSlots = 48,
            joinedSlots = 20,
            status = "live",
            roomId = "9876543210",
            roomPassword = "MOIN77",
            roomReleased = true
        )
        var joinedState by mutableStateOf(false)

        composeRule.setContent {
            MoinBattleTheme {
                com.example.ui.screens.TournamentCard(
                    tournament = liveMatch,
                    isJoined = joinedState,
                    onJoinClick = {},
                    onRoomClick = {}
                )
            }
        }

        // Non-joined user MUST NOT see Room ID or Password
        composeRule.onNodeWithTag("live_room_card_m_live_room").assertDoesNotExist()
        composeRule.onNodeWithText("9876543210").assertDoesNotExist()
        composeRule.onNodeWithText("MOIN77").assertDoesNotExist()

        // Joined user MUST clearly see Room ID and Password with dedicated copy rows
        composeRule.runOnUiThread { joinedState = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("live_room_card_m_live_room").assertIsDisplayed()
        composeRule.onNodeWithTag("room_id_copy_row_m_live_room").assertIsDisplayed()
        composeRule.onNodeWithTag("room_password_copy_row_m_live_room").assertIsDisplayed()
        composeRule.onNodeWithText("9876543210").assertIsDisplayed()
        composeRule.onNodeWithText("MOIN77").assertIsDisplayed()
    }

    @Test
    fun matchesScreen_showsSingleRoomCredentialsCardForJoinedMatch_andHidesForUnjoinedFocus() {
        val joinedMatch = Tournament(
            id = "m_joined_1",
            title = "Squad Clash Live",
            category = "CLASH SQUAD",
            map = "Bermuda",
            entryFee = 20,
            prizePool = 100,
            totalSlots = 8,
            joinedSlots = 4,
            status = "live",
            roomId = "5544332211",
            roomPassword = "PASS99",
            roomReleased = true
        )
        val unjoinedMatch = Tournament(
            id = "m_unjoined_2",
            title = "Other Live Match",
            category = "BR SOLO",
            map = "Purgatory",
            entryFee = 10,
            prizePool = 100,
            totalSlots = 48,
            joinedSlots = 12,
            status = "live",
            roomId = "1111222233",
            roomPassword = "SECRET00",
            roomReleased = true
        )

        composeRule.setContent {
            MoinBattleTheme {
                com.example.ui.screens.MatchesScreen(
                    registrations = listOf(
                        com.example.data.model.Registration(
                            id = "reg_1",
                            tournamentId = "m_joined_1",
                            userId = "u_1"
                        )
                    ),
                    tournaments = listOf(joinedMatch, unjoinedMatch),
                    focusedMatchId = "m_unjoined_2"
                )
            }
        }

        composeRule.waitForIdle()
        // Joined match displays a single RoomCredentialsCard with clear Room ID & Password
        composeRule.onNodeWithTag("live_room_card_m_joined_1").assertIsDisplayed()
        composeRule.onNodeWithText("5544332211").assertIsDisplayed()
        composeRule.onNodeWithText("PASS99").assertIsDisplayed()

        // Unjoined match credentials MUST NEVER be revealed even when focused via deep link
        composeRule.onNodeWithText("1111222233").assertDoesNotExist()
        composeRule.onNodeWithText("SECRET00").assertDoesNotExist()
    }
}
