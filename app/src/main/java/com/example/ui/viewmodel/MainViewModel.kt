package com.example.ui.viewmodel

import android.app.Activity
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.*
import com.example.data.repository.AuthActionResult
import com.example.data.repository.AuthErrorField
import com.example.data.repository.AuthManager
import com.example.data.repository.AuthTabTarget
import com.example.data.repository.PrivacyRepository
import com.example.data.repository.ReferralLookupResult
import com.example.data.repository.TournamentRepository
import com.google.firebase.auth.FirebaseUser
import com.example.util.FcmTokenManager
import com.example.util.NetworkMonitor
import com.example.util.NotificationHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import com.example.ads.AdLoadingStage
import com.example.ads.AdMobInterstitialAdController
import com.example.ads.FreeMatchAdJoinPhase
import com.example.ads.FreeMatchAdJoinState
import com.example.ads.InterstitialAdController
import com.example.ads.InterstitialAdShowResult
import com.example.util.MatchTimeHelper
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import com.example.error.AppLogger
import com.example.error.CrashReporter
import com.example.error.ErrorAudience
import com.example.error.ErrorSanitizer
import com.example.error.GlobalCrashHandler
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

sealed class Screen {
    object Home : Screen()
    object Matches : Screen()
    object Wallet : Screen()
    object Leaderboard : Screen()
    object Refer : Screen()
    object Profile : Screen()
    object PrivacyData : Screen()
    object Rules : Screen()
    object SupportChat : Screen()
    object Admin : Screen()
}

sealed class AppStartupState {
    data class Loading(val stage: String) : AppStartupState()
    object NoInternet : AppStartupState()
    data class ServerError(val message: String) : AppStartupState()
    object Ready : AppStartupState()
}

data class UnexpectedErrorUiState(
    val refId: String,
    val screen: String,
    val retryAction: (() -> Unit)? = null
)

data class TopCreditAlert(
    val title: String,
    val message: String,
    val amountText: String,
    val isPositive: Boolean = true,
    val type: String = "CREDIT"
)

data class AuthFeedbackState(
    val errorMessage: String? = null,
    val errorField: AuthErrorField = AuthErrorField.NONE,
    val infoMessage: String? = null,
    val redirectToTab: AuthTabTarget = AuthTabTarget.NONE,
    val prefillEmail: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val authManager = AuthManager(application)
    val repository = TournamentRepository(application)
    val privacyRepository = PrivacyRepository(application)
    private var interstitialAdController: InterstitialAdController = AdMobInterstitialAdController()
    private var boundActivityRef: WeakReference<Activity>? = null
    private val joinExecutionLock = AtomicBoolean(false)

    private val _freeMatchAdJoinState = MutableStateFlow(FreeMatchAdJoinState())
    val freeMatchAdJoinState: StateFlow<FreeMatchAdJoinState> = _freeMatchAdJoinState.asStateFlow()

    internal var joinTournamentExecutorForTesting: (
        suspend (Tournament, UserProfile, Int, String) -> Result<MatchJoinSuccessDetails>
    )? = null
    internal var currentUserIdOverrideForTesting: String? = null
    internal var isOnlineOverrideForTesting: Boolean? = null

    internal fun setInterstitialAdControllerForTesting(controller: InterstitialAdController) {
        interstitialAdController = controller
    }

    internal fun setUserProfileForTesting(profile: UserProfile?) {
        _userProfile.value = profile
    }

    internal fun setUserRegistrationsForTesting(registrations: List<Registration>) {
        _userRegistrations.value = registrations
    }

    fun bindActivity(activity: Activity) {
        boundActivityRef = WeakReference(activity)
    }

    fun unbindActivity(activity: Activity) {
        if (boundActivityRef?.get() === activity) {
            boundActivityRef?.clear()
            boundActivityRef = null
        }
    }

    fun preloadFreeMatchInterstitial() {
        try {
            interstitialAdController.preload(getApplication())
        } catch (t: Throwable) {
            AppLogger.w("MOIN_ADMOB", "Preload interstitial protected", t)
        }
    }

    fun clearFreeMatchAdJoinState() {
        if (!_freeMatchAdJoinState.value.isRunning) {
            _freeMatchAdJoinState.value = FreeMatchAdJoinState()
        }
    }

    private val _currentScreen = MutableStateFlow<Screen>(Screen.Home)
    val currentScreen: StateFlow<Screen> = _currentScreen.asStateFlow()

    private val _focusedMatchId = MutableStateFlow<String?>(null)
    val focusedMatchId: StateFlow<String?> = _focusedMatchId.asStateFlow()
    private var pendingNotificationScreen: Screen? = null

    private val _currentUser = MutableStateFlow<FirebaseUser?>(authManager.currentUser)
    val currentUser: StateFlow<FirebaseUser?> = _currentUser.asStateFlow()

    private val _authFeedback = MutableStateFlow(AuthFeedbackState())
    val authFeedback: StateFlow<AuthFeedbackState> = _authFeedback.asStateFlow()

    private val _userProfile = MutableStateFlow<UserProfile?>(null)
    val userProfile: StateFlow<UserProfile?> = _userProfile.asStateFlow()

    private val _wallet = MutableStateFlow<Wallet?>(null)
    val wallet: StateFlow<Wallet?> = _wallet.asStateFlow()

    private val _tournaments = MutableStateFlow<List<Tournament>>(emptyList())
    val tournaments: StateFlow<List<Tournament>> = _tournaments.asStateFlow()

    private val _selectedCategory = MutableStateFlow("All")
    val selectedCategory: StateFlow<String> = _selectedCategory.asStateFlow()

    private val _selectedMap = MutableStateFlow("All")
    val selectedMap: StateFlow<String> = _selectedMap.asStateFlow()

    private val _userRegistrations = MutableStateFlow<List<Registration>>(emptyList())
    val userRegistrations: StateFlow<List<Registration>> = _userRegistrations.asStateFlow()

    private val _transactions = MutableStateFlow<List<WalletTransaction>>(emptyList())
    val transactions: StateFlow<List<WalletTransaction>> = _transactions.asStateFlow()

    private val _appSettings = MutableStateFlow(AppSettings())
    val appSettings: StateFlow<AppSettings> = _appSettings.asStateFlow()

    private val _paymentGatewayConfig = MutableStateFlow(PaymentGatewayConfig(isLoading = true, isLoaded = false))
    val paymentGatewayConfig: StateFlow<PaymentGatewayConfig> = _paymentGatewayConfig.asStateFlow()

    private val _isSwitchingGateway = MutableStateFlow(false)
    val isSwitchingGateway: StateFlow<Boolean> = _isSwitchingGateway.asStateFlow()

    private val _userDeposits = MutableStateFlow<List<Deposit>>(emptyList())
    val userDeposits: StateFlow<List<Deposit>> = _userDeposits.asStateFlow()

    private val _notifications = MutableStateFlow<List<InAppNotification>>(emptyList())
    val notifications: StateFlow<List<InAppNotification>> = _notifications.asStateFlow()

    private val _unreadNotifications = MutableStateFlow<List<InAppNotification>>(emptyList())
    val unreadNotifications: StateFlow<List<InAppNotification>> = _unreadNotifications.asStateFlow()

    private val inFlightReadNotifIds = mutableSetOf<String>()
    private val inFlightDepositRequestIds = mutableSetOf<String>()

    private val _announcements = MutableStateFlow<List<InAppAnnouncement>>(emptyList())
    val announcements: StateFlow<List<InAppAnnouncement>> = _announcements.asStateFlow()

    private val _activeSliders = MutableStateFlow<List<SliderBanner>>(emptyList())
    val activeSliders: StateFlow<List<SliderBanner>> = _activeSliders.asStateFlow()

    // Admin flows
    private val _adminSliders = MutableStateFlow<List<SliderBanner>>(emptyList())
    val adminSliders: StateFlow<List<SliderBanner>> = _adminSliders.asStateFlow()

    private val _allDeposits = MutableStateFlow<List<Deposit>>(emptyList())
    val allDeposits: StateFlow<List<Deposit>> = _allDeposits.asStateFlow()

    private val _allWithdrawals = MutableStateFlow<List<Withdrawal>>(emptyList())
    val allWithdrawals: StateFlow<List<Withdrawal>> = _allWithdrawals.asStateFlow()

    private val _allKillProofs = MutableStateFlow<List<KillProof>>(emptyList())
    val allKillProofs: StateFlow<List<KillProof>> = _allKillProofs.asStateFlow()

    private val _allKyc = MutableStateFlow<List<KycRecord>>(emptyList())
    val allKyc: StateFlow<List<KycRecord>> = _allKyc.asStateFlow()

    private val _allVerifiedWinnings = MutableStateFlow<List<VerifiedWinning>>(emptyList())
    val allVerifiedWinnings: StateFlow<List<VerifiedWinning>> = _allVerifiedWinnings.asStateFlow()

    private val _topCreditAlert = MutableStateFlow<TopCreditAlert?>(null)
    val topCreditAlert: StateFlow<TopCreditAlert?> = _topCreditAlert.asStateFlow()

    private val _mySupportTickets = MutableStateFlow<List<SupportTicket>>(emptyList())
    val mySupportTickets: StateFlow<List<SupportTicket>> = _mySupportTickets.asStateFlow()

    private val _allSupportTickets = MutableStateFlow<List<SupportTicket>>(emptyList())
    val allSupportTickets: StateFlow<List<SupportTicket>> = _allSupportTickets.asStateFlow()

    private val _supportItems = MutableStateFlow<List<SupportItem>>(emptyList())
    val supportItems: StateFlow<List<SupportItem>> = _supportItems.asStateFlow()

    private val _socialChannels = MutableStateFlow<List<SocialChannel>>(emptyList())
    val socialChannels: StateFlow<List<SocialChannel>> = _socialChannels.asStateFlow()

    private val _legalPolicies = MutableStateFlow<List<LegalPolicy>>(emptyList())
    val legalPolicies: StateFlow<List<LegalPolicy>> = _legalPolicies.asStateFlow()

    private val _allPromoCodes = MutableStateFlow<List<PromoCode>>(emptyList())
    val allPromoCodes: StateFlow<List<PromoCode>> = _allPromoCodes.asStateFlow()

    // DPDP Privacy & Data Control flows
    private val _consentRecord = MutableStateFlow<ConsentRecord?>(null)
    val consentRecord: StateFlow<ConsentRecord?> = _consentRecord.asStateFlow()

    private val _notificationPreferences = MutableStateFlow(UserNotificationPreferences())
    val notificationPreferences: StateFlow<UserNotificationPreferences> = _notificationPreferences.asStateFlow()

    private val _userDataRequests = MutableStateFlow<List<DataRequestRecord>>(emptyList())
    val userDataRequests: StateFlow<List<DataRequestRecord>> = _userDataRequests.asStateFlow()

    private val _privacyActionLoading = MutableStateFlow(false)
    val privacyActionLoading: StateFlow<Boolean> = _privacyActionLoading.asStateFlow()

    private val _privacyActionError = MutableStateFlow<String?>(null)
    val privacyActionError: StateFlow<String?> = _privacyActionError.asStateFlow()

    private var pendingRegistrationMarketingConsent: Boolean = false

    fun setPendingRegistrationMarketingConsent(optIn: Boolean) {
        pendingRegistrationMarketingConsent = optIn
    }

    fun clearPrivacyActionError() {
        _privacyActionError.value = null
    }

    private val alertedRoomTournaments = mutableSetOf<String>()
    private val alertedTxIds = mutableSetOf<String>()
    private var isFirstTxSync = true

    // Feedback
    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _matchJoinSuccess = MutableStateFlow<MatchJoinSuccessDetails?>(null)
    val matchJoinSuccess: StateFlow<MatchJoinSuccessDetails?> = _matchJoinSuccess.asStateFlow()

    fun clearMatchJoinSuccess() {
        _matchJoinSuccess.value = null
    }

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _joiningTournamentId = MutableStateFlow<String?>(null)
    val joiningTournamentId: StateFlow<String?> = _joiningTournamentId.asStateFlow()

    private val _serverTimeSyncVersion = MutableStateFlow(0L)
    val serverTimeSyncVersion: StateFlow<Long> = _serverTimeSyncVersion.asStateFlow()

    val networkMonitor = NetworkMonitor(application)
    val isOnline: StateFlow<Boolean> = networkMonitor.isOnline

    private val _startupState = MutableStateFlow<AppStartupState>(
        AppStartupState.Loading("Initializing MOIN BATTLE...")
    )
    val startupState: StateFlow<AppStartupState> = _startupState.asStateFlow()

    private val _unexpectedErrorState = MutableStateFlow<UnexpectedErrorUiState?>(null)
    val unexpectedErrorState: StateFlow<UnexpectedErrorUiState?> = _unexpectedErrorState.asStateFlow()

    val crashSafeHandler = GlobalCrashHandler.createCoroutineExceptionHandler(
        screenProvider = { _currentScreen.value::class.simpleName ?: "UNKNOWN" },
        isAdminProvider = { isAdmin && _currentScreen.value is Screen.Admin },
        onUnexpectedError = { refId, _ ->
            _unexpectedErrorState.value = UnexpectedErrorUiState(
                refId = refId,
                screen = _currentScreen.value::class.simpleName ?: "UNKNOWN"
            )
        }
    )

    fun reportUnexpectedError(
        throwable: Throwable,
        screen: String = _currentScreen.value::class.simpleName ?: "UNKNOWN",
        action: String = "UNEXPECTED_ERROR",
        onRetry: (() -> Unit)? = null
    ) {
        val audience = if (isAdmin && _currentScreen.value is Screen.Admin) {
            ErrorAudience.ADMIN
        } else {
            ErrorAudience.USER
        }
        val refId = CrashReporter.recordNonFatal(
            throwable = throwable,
            screen = screen,
            action = action,
            audience = audience,
            context = getApplication()
        )
        _unexpectedErrorState.value = UnexpectedErrorUiState(
            refId = refId,
            screen = screen,
            retryAction = onRetry
        )
    }

    fun retryAfterUnexpectedError() {
        val retry = _unexpectedErrorState.value?.retryAction
        _unexpectedErrorState.value = null
        if (retry != null) {
            try {
                retry()
            } catch (t: Throwable) {
                reportUnexpectedError(t, action = "RETRY_RECOVERY")
            }
        } else if (_startupState.value is AppStartupState.ServerError || _startupState.value is AppStartupState.NoInternet) {
            startAppValidation(isManualRetry = true)
        } else {
            refreshAllData()
        }
    }

    fun recoverToHomeFromError() {
        _unexpectedErrorState.value = null
        if (_startupState.value is AppStartupState.ServerError) {
            if (_currentUser.value != null || authManager.currentUser != null) {
                _startupState.value = AppStartupState.Ready
                _currentScreen.value = Screen.Home
                refreshAllData()
            } else {
                startAppValidation(isManualRetry = true)
            }
        } else {
            _currentScreen.value = Screen.Home
            if (_currentUser.value != null) {
                refreshAllData()
            }
        }
    }

    private fun safeErrorMessage(
        throwable: Throwable?,
        fallback: String,
        action: String,
        isAdminAction: Boolean = false
    ): String {
        val screenName = _currentScreen.value::class.simpleName ?: "UNKNOWN"
        val audience = if (isAdminAction) ErrorAudience.ADMIN else ErrorAudience.USER
        val refId = CrashReporter.recordNonFatal(
            throwable = throwable,
            screen = screenName,
            action = action,
            audience = audience,
            context = getApplication()
        )
        return if (isAdminAction) {
            ErrorSanitizer.sanitizeForAdmin(throwable = throwable, fallback = fallback, refId = refId)
        } else {
            ErrorSanitizer.sanitizeForUser(throwable = throwable, fallback = fallback)
        }
    }

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _isRefreshingHomeMatches = MutableStateFlow(false)
    val isRefreshingHomeMatches: StateFlow<Boolean> = _isRefreshingHomeMatches.asStateFlow()

    private val _isRefreshingMyMatches = MutableStateFlow(false)
    val isRefreshingMyMatches: StateFlow<Boolean> = _isRefreshingMyMatches.asStateFlow()

    private val _isRefreshingRanks = MutableStateFlow(false)
    val isRefreshingRanks: StateFlow<Boolean> = _isRefreshingRanks.asStateFlow()

    private val _isRefreshingWallet = MutableStateFlow(false)
    val isRefreshingWallet: StateFlow<Boolean> = _isRefreshingWallet.asStateFlow()

    private val _selectedLeaderboardFilter = MutableStateFlow("Weekly")
    val selectedLeaderboardFilter: StateFlow<String> = _selectedLeaderboardFilter.asStateFlow()

    private val _leaderboardPlayers = MutableStateFlow<List<LeaderboardPlayer>>(emptyList())
    val leaderboardPlayers: StateFlow<List<LeaderboardPlayer>> = _leaderboardPlayers.asStateFlow()

    private val _blockedAccountState = MutableStateFlow<BlockedAccountState?>(null)
    val blockedAccountState: StateFlow<BlockedAccountState?> = _blockedAccountState.asStateFlow()

    private val _allUsers = MutableStateFlow<List<UserProfile>>(emptyList())
    val allUsers: StateFlow<List<UserProfile>> = _allUsers.asStateFlow()

    private var leaderboardJob: Job? = null
    private var adminStreamsJob: Job? = null
    private var tournamentsJob: Job? = null
    private var userSessionJob: Job? = null
    private val inFlightDepositKeys = mutableSetOf<String>()
    private val inFlightWithdrawalKeys = mutableSetOf<String>()
    private val inFlightAdminActions = mutableSetOf<String>()

    private val _isAdminCollectionMember = MutableStateFlow(false)

    val isAdmin: Boolean
        get() {
            val user = _currentUser.value ?: return false
            val email = user.email?.trim().orEmpty()
            val profile = _userProfile.value
            return email.equals("allgaming95110@gmail.com", ignoreCase = true) ||
                email.equals("moinbattlehelp@gmail.com", ignoreCase = true) ||
                profile?.isAdminAccount == true ||
                _isAdminCollectionMember.value
        }

    private fun startTournamentsObserver() {
        if (authManager.currentUser == null) return
        tournamentsJob?.cancel()
        tournamentsJob = viewModelScope.launch {
            try {
                repository.observeTournaments()
                    .retryWhen { cause, attempt ->
                        if (authManager.currentUser != null && attempt < 5) {
                            android.util.Log.w("MOIN_STARTUP", "Retrying observeTournaments (attempt ${attempt + 1}): ${cause.message}")
                            delay(minOf(10_000L, 1_500L * (attempt + 1)))
                            true
                        } else {
                            false
                        }
                    }
                    .catch { e ->
                        android.util.Log.e("MOIN_STARTUP", "Error in observeTournaments: ${e.message}", e)
                        emit(emptyList())
                    }
                    .collect { list ->
                        _tournaments.value = list
                        checkAndNotifyRoomCredentials(list)
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                android.util.Log.e("MOIN_STARTUP", "observeTournaments coroutine protected: ${t.message}", t)
            }
        }
    }

    init {
        android.util.Log.i("MOIN_STARTUP", "MainViewModel initialized. Launching startup validation...")
        // Observe real-time tournaments and leaderboard immediately if already signed in
        if (authManager.currentUser != null) {
            startTournamentsObserver()
            setLeaderboardFilter(_selectedLeaderboardFilter.value)
        }

        // Start online-only validation sequence
        startAppValidation(isManualRetry = false)

        // Real-time network watcher: if disconnected, immediately lock app; if reconnected, re-verify!
        viewModelScope.launch {
            try {
                networkMonitor.isOnline.collect { online ->
                        if (!online) {
                            _startupState.value = AppStartupState.NoInternet
                        } else {
                            val current = _startupState.value
                            if (current is AppStartupState.NoInternet || current is AppStartupState.ServerError) {
                                startAppValidation(isManualRetry = true)
                            }
                            val activeUid = _currentUser.value?.uid ?: authManager.currentUser?.uid
                            if (!activeUid.isNullOrBlank()) {
                                FcmTokenManager.syncCurrentDeviceTokenAsync(getApplication(), activeUid)
                            }
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                android.util.Log.e("MainViewModel", "networkMonitor coroutine protected: ${t.message}", t)
            }
        }
    }

    fun startAppValidation(isManualRetry: Boolean = false) {
        viewModelScope.launch(crashSafeHandler) {
            try {
                AppLogger.i("MOIN_STARTUP", "startAppValidation() started (isManualRetry=$isManualRetry)")
                _startupState.value = AppStartupState.Loading(
                    if (isManualRetry) "Reconnecting to MOIN BATTLE..." else "Initializing Esports Engine..."
                )

                delay(if (isManualRetry) 300L else 900L)

                // 1. Check internet connection
                AppLogger.i("MOIN_STARTUP", "Step 1: Checking internet connection...")
                _startupState.value = AppStartupState.Loading("Checking internet connection...")
                val hasInternet = try { networkMonitor.checkInitialConnectivity() } catch (t: Throwable) {
                    AppLogger.w("MOIN_STARTUP", "Initial connectivity check fallback", t)
                    true
                }
                AppLogger.i("MOIN_STARTUP", "Step 1 Result: hasInternet=$hasInternet")
                if (!hasInternet) {
                    _startupState.value = AppStartupState.NoInternet
                    return@launch
                }

                // 2. Real Firebase online verification via Source.SERVER (bypasses offline cache)
                AppLogger.i("MOIN_STARTUP", "Step 2: Connecting to MOIN BATTLE servers...")
                _startupState.value = AppStartupState.Loading("Connecting to MOIN BATTLE servers...")
                val serverResult = try {
                    withTimeout(8000L) {
                        repository.verifyServerConnection()
                    }
                } catch (e: TimeoutCancellationException) {
                    AppLogger.w("MOIN_STARTUP", "Server check timed out after 8s")
                    Result.failure(Exception("Connection timed out while reaching server."))
                } catch (e: Throwable) {
                    AppLogger.w("MOIN_STARTUP", "Server check error", e)
                    Result.failure(e)
                }

                if (serverResult.isFailure) {
                    val stillOnline = try { networkMonitor.checkInitialConnectivity() } catch (_: Throwable) { false }
                    val refId = CrashReporter.recordNonFatal(
                        throwable = serverResult.exceptionOrNull(),
                        screen = "SPLASH",
                        action = "STARTUP_SERVER_CHECK",
                        context = getApplication()
                    )
                    if (!stillOnline) {
                        _startupState.value = AppStartupState.NoInternet
                    } else {
                        _startupState.value = AppStartupState.ServerError(refId)
                    }
                    return@launch
                }
                AppLogger.i("MOIN_STARTUP", "Step 2 Success: Server verified online")

                // 3. Verify persisted Firebase Authentication session
                AppLogger.i("MOIN_STARTUP", "Step 3: Checking player authentication...")
                _startupState.value = AppStartupState.Loading("Authenticating player session...")
                val activeUser = authManager.reloadCurrentUser()
                if (activeUser != null) {
                    AppLogger.i("MOIN_STARTUP", "Step 3: Active player session verified")
                    val blockedInfo = try {
                        withTimeout(5000L) {
                            repository.fetchFreshAccountBlockState(activeUser.uid, activeUser.email.orEmpty())
                        }
                    } catch (_: Throwable) {
                        null
                    }
                    if (blockedInfo != null) {
                        AppLogger.w("MOIN_BLOCK", "Step 3: Restored session is blocked. Signing out.")
                        handleAccountBlocked(blockedInfo)
                    } else {
                        _blockedAccountState.value = null
                        onUserAuthenticated(activeUser)
                    }
                } else {
                    AppLogger.i("MOIN_STARTUP", "Step 3: No user logged in. Displaying AuthScreen.")
                    _currentUser.value = null
                }

                // 4. Entering Battle
                AppLogger.i("MOIN_STARTUP", "Step 4: Startup validation complete. Setting AppStartupState.Ready.")
                _startupState.value = AppStartupState.Loading("Entering the Battle...")
                delay(300L)
                _startupState.value = AppStartupState.Ready
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                CrashReporter.recordNonFatal(
                    throwable = t,
                    screen = "SPLASH",
                    action = "START_APP_VALIDATION",
                    context = getApplication()
                )
                _startupState.value = AppStartupState.Ready
            }
        }
    }

    fun setLeaderboardFilter(filter: String) {
        _selectedLeaderboardFilter.value = filter
        leaderboardJob?.cancel()
        leaderboardJob = viewModelScope.launch {
            try {
                repository.observeLeaderboard(filter)
                    .catch { e ->
                        android.util.Log.e("MainViewModel", "Error in observeLeaderboard: ${e.message}", e)
                        emit(emptyList())
                    }
                    .collect { list ->
                        _leaderboardPlayers.value = list
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                android.util.Log.e("MainViewModel", "observeLeaderboard coroutine protected: ${t.message}", t)
            }
        }
    }

    fun refreshHomeMatches() {
        if (_isRefreshingHomeMatches.value) return
        if (!networkMonitor.isOnline.value) {
            _snackbarMessage.value = "You are currently offline. Check your internet connection."
            return
        }

        viewModelScope.launch {
            _isRefreshingHomeMatches.value = true
            val startTime = System.currentTimeMillis()
            try {
                val tList = repository.refreshTournaments()
                _tournaments.value = tList
                repository.fetchActiveSlidersFromServer().onSuccess { slidersList ->
                    _activeSliders.value = slidersList
                }
                val uid = _currentUser.value?.uid
                if (uid != null) {
                    repository.syncServerTimeMillis(uid, forceRefresh = true)
                    _serverTimeSyncVersion.value += 1L
                }
            } catch (_: Exception) {
            } finally {
                val elapsed = System.currentTimeMillis() - startTime
                val minShimmerMs = 1100L
                if (elapsed < minShimmerMs) {
                    delay(minShimmerMs - elapsed)
                }
                _isRefreshingHomeMatches.value = false
            }
        }
    }

    fun refreshMyMatches() {
        if (_isRefreshingMyMatches.value) return
        if (!networkMonitor.isOnline.value) {
            _snackbarMessage.value = "You are currently offline. Check your internet connection."
            return
        }

        viewModelScope.launch {
            _isRefreshingMyMatches.value = true
            val startTime = System.currentTimeMillis()
            try {
                val tList = repository.refreshTournaments()
                _tournaments.value = tList
                val uid = _currentUser.value?.uid
                if (uid != null) {
                    repository.syncServerTimeMillis(uid, forceRefresh = true)
                    _serverTimeSyncVersion.value += 1L
                    _userRegistrations.value = repository.refreshRegistrations(uid)
                }
            } catch (_: Exception) {
            } finally {
                val elapsed = System.currentTimeMillis() - startTime
                val minShimmerMs = 1100L
                if (elapsed < minShimmerMs) {
                    delay(minShimmerMs - elapsed)
                }
                _isRefreshingMyMatches.value = false
            }
        }
    }

    fun refreshLeaderboard() {
        if (_isRefreshingRanks.value) return
        if (!networkMonitor.isOnline.value) {
            _snackbarMessage.value = "You are currently offline. Check your internet connection."
            return
        }

        viewModelScope.launch {
            _isRefreshingRanks.value = true
            val startTime = System.currentTimeMillis()
            try {
                val filter = _selectedLeaderboardFilter.value
                val players = repository.refreshLeaderboard(filter)
                _leaderboardPlayers.value = players
            } catch (_: Exception) {
            } finally {
                val elapsed = System.currentTimeMillis() - startTime
                val minShimmerMs = 1100L
                if (elapsed < minShimmerMs) {
                    delay(minShimmerMs - elapsed)
                }
                _isRefreshingRanks.value = false
            }
        }
    }

    fun refreshWallet() {
        if (_isRefreshingWallet.value) return
        if (!networkMonitor.isOnline.value) {
            _snackbarMessage.value = "You are currently offline. Check your internet connection."
            return
        }

        viewModelScope.launch {
            _isRefreshingWallet.value = true
            val startTime = System.currentTimeMillis()
            try {
                val uid = _currentUser.value?.uid
                if (uid != null) {
                    val w = repository.refreshWallet(uid)
                    if (w != null) _wallet.value = w
                    val txs = repository.refreshTransactions(uid)
                    _transactions.value = txs.sortedWith(
                        compareByDescending<WalletTransaction> { it.createdAt?.seconds ?: 0L }
                            .thenByDescending { it.createdAt?.nanoseconds ?: 0 }
                    )
                    repository.refreshPaymentGatewayConfig(forceServer = true).onSuccess { cfg ->
                        _paymentGatewayConfig.value = cfg
                    }
                }
            } catch (_: Exception) {
            } finally {
                val elapsed = System.currentTimeMillis() - startTime
                val minShimmerMs = 1100L
                if (elapsed < minShimmerMs) {
                    delay(minShimmerMs - elapsed)
                }
                _isRefreshingWallet.value = false
            }
        }
    }

    fun refreshAllData() {
        if (_isRefreshing.value) return
        if (!networkMonitor.isOnline.value) {
            _snackbarMessage.value = "You are currently offline. Check your internet connection."
            return
        }

        viewModelScope.launch {
            _isRefreshing.value = true
            val startTime = System.currentTimeMillis()
            try {
                val tList = repository.refreshTournaments()
                _tournaments.value = tList

                val uid = _currentUser.value?.uid
                if (uid != null) {
                    repository.syncServerTimeMillis(uid, forceRefresh = true)
                    _serverTimeSyncVersion.value += 1L

                    val w = repository.refreshWallet(uid)
                    if (w != null) _wallet.value = w

                    val regs = repository.refreshRegistrations(uid)
                    _userRegistrations.value = regs

                    val txs = repository.refreshTransactions(uid)
                    _transactions.value = txs.sortedWith(
                        compareByDescending<WalletTransaction> { it.createdAt?.seconds ?: 0L }
                            .thenByDescending { it.createdAt?.nanoseconds ?: 0 }
                    )
                }
                _leaderboardPlayers.value = repository.refreshLeaderboard(_selectedLeaderboardFilter.value)
                _snackbarMessage.value = "Updated with latest matches & balance!"
            } catch (e: Exception) {
                _snackbarMessage.value = "Refresh completed"
            } finally {
                val elapsed = System.currentTimeMillis() - startTime
                val minSpinMs = 1200L
                if (elapsed < minSpinMs) {
                    delay(minSpinMs - elapsed)
                }
                _isRefreshing.value = false
            }
        }
    }

    fun navigateTo(screen: Screen) {
        if (screen is Screen.Admin) {
            if (!isAdmin) {
                _snackbarMessage.value = "Admin access required."
                return
            }
            loadAdminDataIfNeeded()
        }
        _currentScreen.value = screen
    }

    fun clearFocusedMatch() {
        _focusedMatchId.value = null
    }

    fun handleNotificationNavigation(
        targetScreen: String?,
        targetId: String?,
        type: String?
    ) {
        try {
            val resolvedKey = NotificationHelper.resolveTargetScreenKey(targetScreen, type)
            val cleanTargetId = targetId?.trim()?.takeIf { it.isNotEmpty() }
            android.util.Log.i(
                "MOIN_FCM_MESSAGE",
                "Handling notification navigation: targetScreen=$targetScreen, targetId=$cleanTargetId, type=$type -> resolved=$resolvedKey"
            )

            val destination: Screen? = when (resolvedKey) {
                "MATCHES" -> {
                    if (cleanTargetId != null) {
                        _focusedMatchId.value = cleanTargetId
                    }
                    Screen.Matches
                }
                "WALLET" -> Screen.Wallet
                "HOME" -> Screen.Home
                "LEADERBOARD" -> Screen.Leaderboard
                "REFER" -> Screen.Refer
                "PROFILE" -> Screen.Profile
                "SUPPORT_CHAT" -> Screen.SupportChat
                "RULES" -> Screen.Rules
                else -> {
                    if (cleanTargetId != null && type.equals("MATCH", ignoreCase = true)) {
                        _focusedMatchId.value = cleanTargetId
                        Screen.Matches
                    } else {
                        null
                    }
                }
            }

            if (destination != null) {
                if (_currentUser.value == null) {
                    pendingNotificationScreen = destination
                }
                navigateTo(destination)
            }
        } catch (t: Throwable) {
            android.util.Log.e("MOIN_FCM_MESSAGE", "Notification navigation protected: ${t.message}", t)
        }
    }

    fun setCategory(category: String) {
        _selectedCategory.value = category
    }

    fun setMap(map: String) {
        _selectedMap.value = map
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        val audience = if (isAdmin && _currentScreen.value is Screen.Admin) {
            ErrorAudience.ADMIN
        } else {
            ErrorAudience.USER
        }
        _snackbarMessage.value = ErrorSanitizer.sanitizeDisplayMessage(msg, audience = audience)
    }

    fun clearAuthFeedback() {
        _authFeedback.value = AuthFeedbackState()
    }

    fun registerWithEmail(
        ffName: String,
        ffUid: String,
        mobileNumber: String,
        email: String,
        password: String,
        referralCode: String = ""
    ) {
        if (_isLoading.value) return
        _isLoading.value = true
        _authFeedback.value = AuthFeedbackState()
        viewModelScope.launch {
            try {
                var verifiedReferrerName: String? = null
                val result = authManager.registerWithEmail(
                    ffName = ffName,
                    ffUid = ffUid,
                    mobileNumber = mobileNumber,
                    email = email,
                    password = password,
                    referralCode = referralCode,
                    isFfUidTaken = { cleanUid, excludeUid ->
                        repository.isFfUidAlreadyRegistered(cleanUid, excludeUid)
                    },
                    isMobileNumberTaken = { cleanMobile, excludeUid ->
                        repository.isMobileNumberAlreadyRegistered(cleanMobile, excludeUid)
                    },
                    isEmailTaken = { cleanEmail ->
                        repository.isEmailRegisteredInRegistry(cleanEmail)
                    },
                    isReferralCodeValid = { cleanCode ->
                        var lookup = repository.lookupReferralOwnerDetailed(cleanCode)
                        if (lookup is ReferralLookupResult.Unavailable) {
                            try {
                                authManager.currentUser?.getIdToken(true)?.await()
                            } catch (_: Throwable) {}
                            delay(350L)
                            lookup = repository.lookupReferralOwnerDetailed(cleanCode)
                        }
                        when (val finalLookup = lookup) {
                            is ReferralLookupResult.Valid -> {
                                verifiedReferrerName = finalLookup.ownerName.trim().takeIf { it.isNotBlank() }
                                true
                            }
                            is ReferralLookupResult.Invalid -> false
                            is ReferralLookupResult.Unavailable -> {
                                throw com.example.data.repository.ReferralVerificationUnavailableException(
                                    message = finalLookup.reason,
                                    isPermissionDenied = finalLookup.isPermissionDenied
                                )
                            }
                        }
                    },
                    saveUserProfile = { userId, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode ->
                        repository.createRegisteredUserProfile(
                            userId = userId,
                            email = cleanEmail,
                            ffName = cleanName,
                            ffUid = cleanUid,
                            mobileNumber = cleanMobile,
                            appliedReferralCode = cleanRefCode
                        )
                    }
                )
                when (result) {
                    is AuthActionResult.LoginSuccess -> {
                        val marketingOptIn = pendingRegistrationMarketingConsent
                        pendingRegistrationMarketingConsent = false
                        // Persist auditable initial DPDP consent record immediately after signup
                        try {
                            privacyRepository.recordRegistrationConsent(
                                privacyPolicyAccepted = true,
                                termsAccepted = true,
                                marketingConsent = marketingOptIn,
                                notificationConsent = true
                            )
                        } catch (t: Throwable) {
                            android.util.Log.w("MainViewModel", "Initial consent record notice: ${t.message}")
                        }
                        _authFeedback.value = AuthFeedbackState()
                        _snackbarMessage.value = if (!verifiedReferrerName.isNullOrBlank()) {
                            "Registration successful! Code by $verifiedReferrerName applied & ₹5 Bonus credited."
                        } else {
                            "Registration successful! ₹5 Sign-up Bonus credited."
                        }
                        onUserAuthenticated(result.user)
                    }
                    is AuthActionResult.Error -> {
                        _authFeedback.value = AuthFeedbackState(
                            errorMessage = result.message,
                            errorField = result.field,
                            redirectToTab = result.redirectToTab,
                            prefillEmail = result.prefillEmail
                        )
                    }
                    is AuthActionResult.PasswordResetSent -> {
                        _authFeedback.value = AuthFeedbackState(infoMessage = result.message)
                    }
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun loginWithEmail(email: String, password: String) {
        if (_isLoading.value) return
        _isLoading.value = true
        _authFeedback.value = AuthFeedbackState()
        viewModelScope.launch {
            try {
                when (
                    val result = authManager.loginWithEmail(
                        email = email,
                        password = password,
                        isEmailRegistered = { cleanEmail ->
                            repository.isEmailRegisteredInRegistry(cleanEmail)
                        }
                    )
                ) {
                    is AuthActionResult.LoginSuccess -> {
                        // Block access if the account has been marked deleted by the server/admin workflow
                        val isDeleted = try {
                            privacyRepository.isAccountMarkedDeleted(result.user.uid)
                        } catch (_: Throwable) {
                            false
                        }
                        if (isDeleted) {
                            performDeletedAccountSignOut()
                        } else {
                            // Fresh server check for Admin block status on login
                            val blockedInfo = try {
                                repository.fetchFreshAccountBlockState(result.user.uid, result.user.email.orEmpty())
                            } catch (_: Throwable) {
                                null
                            }
                            if (blockedInfo != null) {
                                handleAccountBlocked(blockedInfo)
                            } else {
                                _blockedAccountState.value = null
                                _authFeedback.value = AuthFeedbackState()
                                onUserAuthenticated(result.user)
                            }
                        }
                    }
                    is AuthActionResult.Error -> {
                        _authFeedback.value = AuthFeedbackState(
                            errorMessage = result.message,
                            errorField = result.field,
                            redirectToTab = result.redirectToTab,
                            prefillEmail = result.prefillEmail
                        )
                    }
                    is AuthActionResult.PasswordResetSent -> {
                        _authFeedback.value = AuthFeedbackState(infoMessage = result.message)
                    }
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun sendPasswordResetEmail(email: String) {
        if (_isLoading.value) return
        _isLoading.value = true
        _authFeedback.value = AuthFeedbackState()
        viewModelScope.launch {
            try {
                when (
                    val result = authManager.sendPasswordResetEmail(
                        email = email,
                        isEmailRegistered = { cleanEmail ->
                            repository.isEmailRegisteredInRegistry(cleanEmail)
                        }
                    )
                ) {
                    is AuthActionResult.PasswordResetSent -> {
                        _authFeedback.value = AuthFeedbackState(infoMessage = result.message)
                    }
                    is AuthActionResult.Error -> {
                        _authFeedback.value = AuthFeedbackState(
                            errorMessage = result.message,
                            errorField = result.field,
                            redirectToTab = result.redirectToTab,
                            prefillEmail = result.prefillEmail
                        )
                    }
                    is AuthActionResult.LoginSuccess -> {
                        onUserAuthenticated(result.user)
                    }
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun signOut(
        clearLocalCache: Boolean = false,
        deletedAccountMessage: String? = null,
        preserveBlockedState: Boolean = false
    ) {
        val logoutUid = _currentUser.value?.uid ?: authManager.currentUser?.uid
        userSessionJob?.cancel()
        userSessionJob = null
        leaderboardJob?.cancel()
        leaderboardJob = null
        adminStreamsJob?.cancel()
        adminStreamsJob = null
        tournamentsJob?.cancel()
        tournamentsJob = null
        isFirstTxSync = true
        alertedTxIds.clear()
        alertedRoomTournaments.clear()
        inFlightDepositKeys.clear()
        inFlightWithdrawalKeys.clear()
        inFlightAdminActions.clear()
        pendingNotificationScreen = null
        _focusedMatchId.value = null
        _freeMatchAdJoinState.value = FreeMatchAdJoinState()
        joinExecutionLock.set(false)
        interstitialAdController.clear()
        if (!preserveBlockedState) {
            _blockedAccountState.value = null
        }

        viewModelScope.launch {
            if (!logoutUid.isNullOrBlank()) {
                try {
                    FcmTokenManager.deactivateCurrentDeviceTokenForLogout(getApplication(), logoutUid)
                } catch (t: Throwable) {
                    android.util.Log.w("MOIN_FCM_TOKEN", "SignOut token deactivation protected: ${t.message}")
                }
            }
            if (clearLocalCache) {
                authManager.clearLocalPersonalData()
            }
            authManager.signOut {
                _currentUser.value = null
                _userProfile.value = null
                _wallet.value = null
                _tournaments.value = emptyList()
                _userRegistrations.value = emptyList()
                _transactions.value = emptyList()
                _userDeposits.value = emptyList()
                _mySupportTickets.value = emptyList()
                _notifications.value = emptyList()
                _unreadNotifications.value = emptyList()
                inFlightReadNotifIds.clear()
                _announcements.value = emptyList()
                _activeSliders.value = emptyList()
                _adminSliders.value = emptyList()
                _allVerifiedWinnings.value = emptyList()
                _allDeposits.value = emptyList()
                _allWithdrawals.value = emptyList()
                _allUsers.value = emptyList()
                _isAdminCollectionMember.value = false
                _allKillProofs.value = emptyList()
                _allKyc.value = emptyList()
                _allSupportTickets.value = emptyList()
                _allPromoCodes.value = emptyList()
                _consentRecord.value = null
                _notificationPreferences.value = UserNotificationPreferences()
                _userDataRequests.value = emptyList()
                _privacyActionLoading.value = false
                _privacyActionError.value = null
                _authFeedback.value = if (!deletedAccountMessage.isNullOrBlank()) {
                    AuthFeedbackState(errorMessage = deletedAccountMessage)
                } else {
                    AuthFeedbackState()
                }
                _currentScreen.value = Screen.Home
            }
        }
    }

    fun signOutAndClearLocalData() {
        signOut(clearLocalCache = true, deletedAccountMessage = null)
    }

    fun dismissBlockedAccountScreen() {
        _blockedAccountState.value = null
        _authFeedback.value = AuthFeedbackState()
    }

    fun verifyActiveSessionNotBlocked() {
        val activeUser = _currentUser.value ?: authManager.currentUser ?: return
        viewModelScope.launch {
            val blockedInfo = try {
                repository.fetchFreshAccountBlockState(activeUser.uid, activeUser.email.orEmpty())
            } catch (_: Throwable) {
                null
            }
            if (blockedInfo != null) {
                handleAccountBlocked(blockedInfo)
            }
        }
    }

    private fun buildBlockedStateFromProfile(profile: UserProfile): BlockedAccountState {
        return BlockedAccountState(
            userId = profile.userId.ifBlank { profile.id },
            email = profile.email.ifBlank { _currentUser.value?.email.orEmpty() },
            reason = profile.blockReason.trim().ifBlank {
                "Policy violation or suspicious activity detected by Admin."
            },
            blockedBy = profile.blockedBy,
            blockedAtMillis = profile.blockedAt?.toDate()?.time,
            supportEmail = "moinbattlehelp@gmail.com"
        )
    }

    private fun handleAccountBlocked(info: BlockedAccountState) {
        if (_blockedAccountState.value?.userId == info.userId && _currentUser.value == null) {
            _blockedAccountState.value = info
            return
        }
        android.util.Log.w("MOIN_BLOCK", "Enforcing immediate logout for blocked user uid=${info.userId}")
        _blockedAccountState.value = info
        _currentUser.value = null
        _userProfile.value = null
        signOut(
            clearLocalCache = true,
            deletedAccountMessage = null,
            preserveBlockedState = true
        )
    }

    private fun performDeletedAccountSignOut() {
        signOut(
            clearLocalCache = true,
            deletedAccountMessage = "This account has been deleted and can no longer be accessed."
        )
    }

    fun onUserAuthenticated(user: FirebaseUser) {
        userSessionJob?.cancel()
        isFirstTxSync = true
        alertedTxIds.clear()
        _currentUser.value = user
        val uid = user.uid
        pendingNotificationScreen?.let { target ->
            _currentScreen.value = target
            pendingNotificationScreen = null
        }
        startTournamentsObserver()
        setLeaderboardFilter(_selectedLeaderboardFilter.value)

        userSessionJob = viewModelScope.launch {
            // Ensure user and wallet documents exist, sync server clock, and register FCM token
            launch {
                try {
                    repository.ensureUserInitialized(
                        userId = uid,
                        email = user.email ?: "",
                        displayName = user.displayName ?: ""
                    )
                    if (user.isEmailVerified) {
                        repository.markEmailVerifiedIfNeeded(uid)
                    }
                    user.email?.takeIf { it.isNotBlank() }?.let { verifiedEmail ->
                        repository.recordEmailRegistered(verifiedEmail)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w("MainViewModel", "ensureUserInitialized caught: ${t.message}")
                }
                try {
                    FcmTokenManager.syncCurrentDeviceToken(getApplication(), uid)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w("MOIN_FCM_TOKEN", "FCM token sync on auth protected: ${t.message}")
                }
                try {
                    repository.syncServerTimeMillis(uid, forceRefresh = true)
                    _serverTimeSyncVersion.value += 1L
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w("MainViewModel", "syncServerTimeMillis caught: ${t.message}")
                }
            }

            // Observe verified winnings for completed tournament results & standings
            launch {
                try {
                    repository.observeAllVerifiedWinnings()
                        .catch { emit(emptyList()) }
                        .collect { list ->
                            _allVerifiedWinnings.value = list
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observeAllVerifiedWinnings protected: ${t.message}", t)
                }
            }

            // Observe Dynamic Content (requires signed-in session per Firestore rules)
            launch {
                try {
                    repository.observeSupportItems().catch { emit(emptyList()) }.collect {
                        _supportItems.value = it
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
            }
            launch {
                try {
                    repository.observeSocialChannels().catch { emit(emptyList()) }.collect {
                        _socialChannels.value = it
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
            }
            launch {
                try {
                    repository.observeLegalPolicies().catch { emit(emptyList()) }.collect {
                        _legalPolicies.value = it
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
            }
            launch {
                try {
                    repository.seedDefaultContentIfEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
            }

            // Observe profile (self-healing retry on transient permission/auth hiccup)
            launch {
                try {
                    var lastSyncedReferralKey = ""
                    var lastSyncedMobileKey = ""
                    var lastSyncedFfUidKey = ""
                    repository.observeUserProfile(uid)
                        .retryWhen { cause, attempt ->
                            val activeUser = authManager.currentUser
                            if (activeUser != null && activeUser.uid == uid && attempt < 5) {
                                android.util.Log.w("MainViewModel", "Retrying observeUserProfile (attempt ${attempt + 1}): ${cause.message}")
                                try { activeUser.getIdToken(true).await() } catch (_: Throwable) {}
                                delay(minOf(10_000L, 1_500L * (attempt + 1)))
                                true
                            } else {
                                false
                            }
                        }
                        .catch { err ->
                            android.util.Log.e("MainViewModel", "observeUserProfile stream error: ${err.message}", err)
                        }
                        .collect { profile ->
                            if (profile != null && profile.isAccountBlocked) {
                                handleAccountBlocked(buildBlockedStateFromProfile(profile))
                            } else {
                                _userProfile.value = profile
                                if (profile != null && !profile.isTestUser && profile.referralCode.isNotBlank()) {
                                    val ownerName = profile.ffName.trim().ifBlank {
                                        profile.fullName.trim().ifBlank {
                                            profile.email.substringBefore("@").trim().ifBlank { "Player" }
                                        }
                                    }
                                    val syncKey = "${uid}_${profile.referralCode.trim().uppercase()}_$ownerName"
                                    if (syncKey != lastSyncedReferralKey) {
                                        lastSyncedReferralKey = syncKey
                                        launch {
                                            repository.syncReferralCodeIndex(uid, profile.referralCode, ownerName)
                                        }
                                    }
                                }
                                if (profile != null && profile.mobileNumber.isNotBlank()) {
                                    val cleanMobile = com.example.data.repository.AuthValidation.sanitizeMobileInput(profile.mobileNumber)
                                    val mobileSyncKey = "${uid}_$cleanMobile"
                                    if (cleanMobile.length == 10 && mobileSyncKey != lastSyncedMobileKey) {
                                        lastSyncedMobileKey = mobileSyncKey
                                        authManager.markMobileKnownLocally(cleanMobile, uid)
                                        launch {
                                            repository.recordMobileRegistered(cleanMobile, uid, throwOnConflict = false)
                                        }
                                    }
                                }
                                if (profile != null && profile.ffUid.isNotBlank()) {
                                    val cleanFfUid = profile.ffUid.trim().filter { it.isDigit() }
                                    val ffUidSyncKey = "${uid}_$cleanFfUid"
                                    if (cleanFfUid.length in 10..13 && ffUidSyncKey != lastSyncedFfUidKey) {
                                        lastSyncedFfUidKey = ffUidSyncKey
                                        authManager.markFfUidKnownLocally(cleanFfUid, uid)
                                        launch {
                                            repository.recordFfUidRegistered(cleanFfUid, uid, throwOnConflict = false)
                                        }
                                    }
                                }
                            }
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observeUserProfile protected: ${t.message}", t)
                }
            }

            // Observe wallet (self-healing retry; never wipes existing balance to ₹0 on transient error)
            launch {
                try {
                    repository.observeWallet(uid)
                        .retryWhen { cause, attempt ->
                            val activeUser = authManager.currentUser
                            if (activeUser != null && activeUser.uid == uid && attempt < 5) {
                                android.util.Log.w("MainViewModel", "Retrying observeWallet (attempt ${attempt + 1}): ${cause.message}")
                                try { activeUser.getIdToken(true).await() } catch (_: Throwable) {}
                                delay(minOf(10_000L, 1_500L * (attempt + 1)))
                                true
                            } else {
                                false
                            }
                        }
                        .catch { err ->
                            android.util.Log.e("MainViewModel", "observeWallet stream error: ${err.message}", err)
                        }
                        .collect { wallet ->
                            _wallet.value = wallet
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observeWallet protected: ${t.message}", t)
                }
            }

            // Observe registrations (My Matches)
            launch {
                try {
                    repository.observeUserRegistrations(uid)
                        .retryWhen { cause, attempt ->
                            val activeUser = authManager.currentUser
                            if (activeUser != null && activeUser.uid == uid && attempt < 5) {
                                android.util.Log.w("MainViewModel", "Retrying observeUserRegistrations (attempt ${attempt + 1}): ${cause.message}")
                                try { activeUser.getIdToken(true).await() } catch (_: Throwable) {}
                                delay(minOf(10_000L, 1_500L * (attempt + 1)))
                                true
                            } else {
                                false
                            }
                        }
                        .catch { err ->
                            android.util.Log.e("MainViewModel", "observeUserRegistrations stream error: ${err.message}", err)
                        }
                        .collect { list ->
                            _userRegistrations.value = list
                            checkAndNotifyRoomCredentials(_tournaments.value)
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observeUserRegistrations protected: ${t.message}", t)
                }
            }

            // Observe transactions & trigger animated balance credit toast/notification (self-healing retry)
            launch {
                try {
                    repository.observeTransactions(uid)
                        .retryWhen { cause, attempt ->
                            val activeUser = authManager.currentUser
                            if (activeUser != null && activeUser.uid == uid && attempt < 5) {
                                android.util.Log.w("MainViewModel", "Retrying observeTransactions (attempt ${attempt + 1}): ${cause.message}")
                                try { activeUser.getIdToken(true).await() } catch (_: Throwable) {}
                                delay(minOf(10_000L, 1_500L * (attempt + 1)))
                                true
                            } else {
                                false
                            }
                        }
                        .catch { err ->
                            android.util.Log.e("MainViewModel", "Error in observeTransactions stream for uid=$uid: ${err.message}", err)
                        }
                        .collect { list ->
                            _transactions.value = list
                            if (isFirstTxSync) {
                                list.forEach { tx ->
                                    alertedTxIds.add(tx.id)
                                    val txKey = "TX_ALERT_${tx.id}"
                                    NotificationHelper.markNotificationDelivered(getApplication(), txKey)
                                }
                                isFirstTxSync = false
                            } else {
                                for (tx in list) {
                                    val txKey = "TX_ALERT_${tx.id}"
                                    if (!alertedTxIds.contains(tx.id) && !NotificationHelper.isNotificationDelivered(getApplication(), txKey)) {
                                        alertedTxIds.add(tx.id)
                                        NotificationHelper.markNotificationDelivered(getApplication(), txKey)
                                        if (tx.status.equals("SUCCESS", ignoreCase = true)) {
                                            val alert = when (tx.type) {
                                                "MATCH_WINNING" -> TopCreditAlert(
                                                    title = "Match Winnings Credited!",
                                                    message = tx.description.ifBlank { "Prize money credited to Winning Balance!" },
                                                    amountText = "+₹${tx.amount.toInt()}",
                                                    isPositive = true,
                                                    type = "WINNING"
                                                )
                                                "DEPOSIT" -> TopCreditAlert(
                                                    title = "Deposit Added!",
                                                    message = "₹${tx.amount.toInt()} added to Main Balance",
                                                    amountText = "+₹${tx.amount.toInt()}",
                                                    isPositive = true,
                                                    type = "DEPOSIT"
                                                )
                                                "REFUND", "WITHDRAWAL_REFUND" -> TopCreditAlert(
                                                    title = "Withdrawal Refunded!",
                                                    message = tx.description.ifBlank { "Refund credited back to Winning Balance" },
                                                    amountText = "+₹${tx.amount.toInt()}",
                                                    isPositive = true,
                                                    type = "REFUND"
                                                )
                                                "MATCH_REFUND" -> TopCreditAlert(
                                                    title = "Match Refund Credited!",
                                                    message = tx.description.ifBlank { "Entry fee refunded for match" },
                                                    amountText = "+₹${tx.amount.toInt()}",
                                                    isPositive = true,
                                                    type = "REFUND"
                                                )
                                                else -> null
                                            }
                                            if (alert != null) {
                                                // In-app top banner only; system tray push is delivered once via FCM
                                                showTopAlert(alert)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observeTransactions protected: ${t.message}", t)
                }
            }

            // Observe support tickets
            launch {
                try {
                    repository.observeMySupportTickets(uid)
                        .catch { emit(emptyList()) }
                        .collect { tickets ->
                            _mySupportTickets.value = tickets
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observeMySupportTickets: ${t.message}")
                }
            }

            // Observe user deposits (self-healing retry)
            launch {
                try {
                    repository.observeUserDeposits(uid)
                        .retryWhen { cause, attempt ->
                            val activeUser = authManager.currentUser
                            if (activeUser != null && activeUser.uid == uid && attempt < 5) {
                                android.util.Log.w("MainViewModel", "Retrying observeUserDeposits (attempt ${attempt + 1}): ${cause.message}")
                                try { activeUser.getIdToken(true).await() } catch (_: Throwable) {}
                                delay(minOf(10_000L, 1_500L * (attempt + 1)))
                                true
                            } else {
                                false
                            }
                        }
                        .catch { err ->
                            android.util.Log.e("MainViewModel", "observeUserDeposits stream error: ${err.message}", err)
                        }
                        .collect { deposits ->
                            _userDeposits.value = deposits
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observeUserDeposits: ${t.message}")
                }
            }

            // Observe authoritative Manual UPI payment configuration
            launch {
                try {
                    repository.observePaymentGatewayConfig()
                        .catch { _ ->
                            emit(
                                PaymentGatewayConfig(
                                    isLoading = false,
                                    isLoaded = true,
                                    errorMessage = "Unable to load Manual UPI settings. Please tap Retry."
                                )
                            )
                        }
                        .collect { cfg ->
                            _paymentGatewayConfig.value = cfg
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observePaymentGatewayConfig: ${t.message}")
                }
            }
            launch {
                refreshPaymentGatewayConfig(forceServer = true)
            }
            launch {
                try {
                    val member = repository.isAdminMember(uid)
                    _isAdminCollectionMember.value = member
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
            }

            // Observe settings
            launch {
                try {
                    repository.observeAppSettings()
                        .catch { emit(AppSettings()) }
                        .collect { s ->
                            _appSettings.value = s
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observeAppSettings protected: ${t.message}", t)
                }
            }

            // Observe in-app announcements
            launch {
                try {
                    repository.observeAnnouncements()
                        .catch { emit(emptyList()) }
                        .collect { list ->
                            _announcements.value = list
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observeAnnouncements protected: ${t.message}", t)
                }
            }

            // Observe active Home sliders in real time (isActive == true, sorted by sortOrder)
            launch {
                try {
                    repository.observeActiveSliders()
                        .retryWhen { cause, attempt ->
                            if (authManager.currentUser != null && attempt < 5) {
                                android.util.Log.w("MainViewModel", "Retrying observeActiveSliders (attempt ${attempt + 1}): ${cause.message}")
                                delay(minOf(10_000L, 1_500L * (attempt + 1)))
                                true
                            } else {
                                false
                            }
                        }
                        .catch { emit(emptyList()) }
                        .collect { list ->
                            _activeSliders.value = list
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observeActiveSliders protected: ${t.message}", t)
                }
            }

            // Observe notifications (Firestore is the single source of truth for Notification Center & unread badge).
            // System tray push notifications are delivered exclusively by FCM to prevent duplicate Android notifications.
            inFlightReadNotifIds.clear()
            launch {
                try {
                    repository.observeNotifications(uid)
                        .catch { emit(emptyList()) }
                        .collect { notifs ->
                            _notifications.value = notifs
                            _unreadNotifications.value = NotificationReadPolicy.filterUnreadNotifications(notifs)
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.e("MainViewModel", "observeNotifications protected: ${t.message}", t)
                }
            }

            // Verify deleted-account guard on restored sessions
            launch {
                try {
                    if (privacyRepository.isAccountMarkedDeleted(uid)) {
                        performDeletedAccountSignOut()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
            }

            // Observe DPDP Consent, Notification Preferences, and User Data Requests
            launch {
                try {
                    privacyRepository.observeConsent(uid)
                        .catch { emit(null) }
                        .collect { _consentRecord.value = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
            }
            launch {
                try {
                    privacyRepository.observeNotificationPreferences(uid)
                        .catch { emit(UserNotificationPreferences(userId = uid)) }
                        .collect { _notificationPreferences.value = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
            }
            launch {
                try {
                    privacyRepository.observeUserDataRequests(uid)
                        .catch { emit(emptyList()) }
                        .collect { requests ->
                            _userDataRequests.value = requests
                            val deletionCompleted = requests.any {
                                it.parsedType == DataRequestType.DELETION &&
                                    it.parsedStatus == DataRequestStatus.COMPLETED
                            }
                            if (deletionCompleted) {
                                performDeletedAccountSignOut()
                            }
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
            }
        }
    }

    fun loadAdminDataIfNeeded() {
        if (!isAdmin) return
        if (adminStreamsJob != null) return
        adminStreamsJob = viewModelScope.launch {
            launch {
                try {
                    repository.observeAllDeposits().catch { emit(emptyList()) }.collect { list ->
                        _allDeposits.value = list.filterNot { it.isFromTestUser && it.isPending }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w("MainViewModel", "observeAllDeposits: ${t.message}")
                }
            }
            launch {
                try {
                    repository.observeAllWithdrawals().catch { emit(emptyList()) }.collect { list ->
                        _allWithdrawals.value = list.filterNot { it.isFromTestUser && (it.isPending || it.isProcessing) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w("MainViewModel", "observeAllWithdrawals: ${t.message}")
                }
            }
            launch {
                try {
                    repository.observeAllKillProofs().catch { emit(emptyList()) }.collect { _allKillProofs.value = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w("MainViewModel", "observeAllKillProofs: ${t.message}")
                }
            }
            launch {
                try {
                    repository.observeAllKyc().catch { emit(emptyList()) }.collect { _allKyc.value = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w("MainViewModel", "observeAllKyc: ${t.message}")
                }
            }
            launch {
                try {
                    repository.observeAllSupportTickets().catch { emit(emptyList()) }.collect { _allSupportTickets.value = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w("MainViewModel", "observeAllSupportTickets: ${t.message}")
                }
            }
            launch {
                try {
                    repository.observePromoCodes().catch { emit(emptyList()) }.collect { _allPromoCodes.value = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w("MainViewModel", "observePromoCodes: ${t.message}")
                }
            }
            launch {
                try {
                    repository.observeAllSliders().catch { emit(emptyList()) }.collect { _adminSliders.value = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w("MainViewModel", "observeAllSliders: ${t.message}")
                }
            }
            launch {
                try {
                    repository.observeAllUsers().catch { emit(emptyList()) }.collect { _allUsers.value = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w("MainViewModel", "observeAllUsers: ${t.message}")
                }
            }
        }
    }

    fun adminBlockUser(targetUser: UserProfile, reason: String) {
        if (!isAdmin) {
            _snackbarMessage.value = "Admin authorization required."
            return
        }
        val adminUid = _currentUser.value?.uid ?: authManager.currentUser?.uid ?: return
        val adminEmail = _currentUser.value?.email ?: authManager.currentUser?.email ?: ""
        val targetUid = targetUser.id.ifBlank { targetUser.userId }
        val actionKey = "block_user_$targetUid"
        if (!inFlightAdminActions.add(actionKey)) return
        viewModelScope.launch {
            try {
                val res = repository.adminBlockUser(
                    targetUserId = targetUid,
                    reason = reason,
                    adminUid = adminUid,
                    adminEmail = adminEmail
                )
                res.fold(
                    onSuccess = {
                        val display = targetUser.ffName.ifBlank { targetUser.fullName.ifBlank { targetUser.email } }
                        _snackbarMessage.value = "Blocked user $display successfully."
                    },
                    onFailure = { err ->
                        _snackbarMessage.value = safeErrorMessage(err, "Failed to block user.", "ADMIN_BLOCK_USER", isAdminAction = true)
                    }
                )
            } finally {
                inFlightAdminActions.remove(actionKey)
            }
        }
    }

    fun adminUnblockUser(targetUser: UserProfile) {
        if (!isAdmin) {
            _snackbarMessage.value = "Admin authorization required."
            return
        }
        val adminUid = _currentUser.value?.uid ?: authManager.currentUser?.uid ?: return
        val adminEmail = _currentUser.value?.email ?: authManager.currentUser?.email ?: ""
        val targetUid = targetUser.id.ifBlank { targetUser.userId }
        val actionKey = "unblock_user_$targetUid"
        if (!inFlightAdminActions.add(actionKey)) return
        viewModelScope.launch {
            try {
                val res = repository.adminUnblockUser(
                    targetUserId = targetUid,
                    adminUid = adminUid,
                    adminEmail = adminEmail
                )
                res.fold(
                    onSuccess = {
                        val display = targetUser.ffName.ifBlank { targetUser.fullName.ifBlank { targetUser.email } }
                        _snackbarMessage.value = "Unblocked user $display. Access restored."
                    },
                    onFailure = { err ->
                        _snackbarMessage.value = safeErrorMessage(err, "Failed to unblock user.", "ADMIN_UNBLOCK_USER", isAdminAction = true)
                    }
                )
            } finally {
                inFlightAdminActions.remove(actionKey)
            }
        }
    }

    fun adminSetUserAccountType(targetUser: UserProfile, isTestUser: Boolean) {
        if (!isAdmin) {
            _snackbarMessage.value = "Admin authorization required."
            return
        }
        val adminUid = _currentUser.value?.uid ?: authManager.currentUser?.uid ?: return
        val adminEmail = _currentUser.value?.email ?: authManager.currentUser?.email ?: ""
        val targetUid = targetUser.id.ifBlank { targetUser.userId }
        val actionKey = "account_type_$targetUid"
        if (!inFlightAdminActions.add(actionKey)) return
        viewModelScope.launch {
            try {
                val res = repository.adminSetUserAccountType(
                    targetUserId = targetUid,
                    isTestUser = isTestUser,
                    adminUid = adminUid,
                    adminEmail = adminEmail
                )
                res.fold(
                    onSuccess = {
                        val display = targetUser.ffName.ifBlank { targetUser.fullName.ifBlank { targetUser.email } }
                        _snackbarMessage.value = if (isTestUser) {
                            "Marked $display as Test User (financial actions blocked)."
                        } else {
                            "Marked $display as Real User."
                        }
                    },
                    onFailure = { err ->
                        _snackbarMessage.value = safeErrorMessage(err, "Failed to update account type.", "ADMIN_ACCOUNT_TYPE", isAdminAction = true)
                    }
                )
            } finally {
                inFlightAdminActions.remove(actionKey)
            }
        }
    }

    fun saveUserProfile(
        fullName: String,
        ffName: String,
        ffUid: String,
        mobileNumber: String,
        referredBy: String = ""
    ) {
        val user = _currentUser.value ?: return
        val currentProfile = _userProfile.value
        if (currentProfile != null && currentProfile.isAccountBlocked) {
            handleAccountBlocked(buildBlockedStateFromProfile(currentProfile))
            return
        }
        viewModelScope.launch {
            _isLoading.value = true
            try {
                repository.createOrUpdateUserProfile(
                    userId = user.uid,
                    email = user.email ?: "",
                    fullName = fullName,
                    ffName = ffName,
                    ffUid = ffUid,
                    mobileNumber = mobileNumber,
                    referredBy = referredBy
                )
                repository.refreshUserProfile(user.uid)?.let { _userProfile.value = it }
                _snackbarMessage.value = "Player Profile Updated!"
            } catch (e: Exception) {
                _snackbarMessage.value = safeErrorMessage(e, "Failed to update profile. Please try again.", "SAVE_PROFILE")
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun uploadAndSaveProfilePicture(
        imageBytes: ByteArray,
        onResult: (Result<String>) -> Unit = {}
    ) {
        val user = _currentUser.value
        val currentProfile = _userProfile.value
        if (currentProfile != null && currentProfile.isAccountBlocked) {
            handleAccountBlocked(buildBlockedStateFromProfile(currentProfile))
            onResult(Result.failure(IllegalStateException("ACCOUNT_BLOCKED: Your account has been blocked by Admin.")))
            return
        }
        if (user == null) {
            val err = IllegalStateException("Please sign in to update profile picture.")
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }
        if (!networkMonitor.isOnline.value) {
            val err = IllegalStateException("Cannot update profile picture while offline.")
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val res = repository.uploadAndSaveProfileAvatar(imageBytes)
                res.fold(
                    onSuccess = { url ->
                        _userProfile.value = _userProfile.value?.copy(avatarUrl = url)
                        repository.refreshUserProfile(user.uid)?.let { _userProfile.value = it }
                        _snackbarMessage.value = "Profile picture updated!"
                        onResult(Result.success(url))
                    },
                    onFailure = { err ->
                        val msg = safeErrorMessage(err, "Failed to update profile picture.", "UPLOAD_AVATAR")
                        _snackbarMessage.value = msg
                        onResult(Result.failure(Exception(msg)))
                    }
                )
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun updateFreeFireName(
        newFfName: String,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        val user = _currentUser.value
        if (user == null) {
            val err = IllegalStateException("Please sign in to update Free Fire Name.")
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }
        if (!networkMonitor.isOnline.value) {
            val err = IllegalStateException("Cannot update Free Fire Name while offline.")
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val res = repository.updateFreeFireName(newFfName)
                res.fold(
                    onSuccess = {
                        repository.refreshUserProfile(user.uid)?.let { _userProfile.value = it }
                        _snackbarMessage.value = "Free Fire Name updated! Next change available in 60 days."
                        onResult(Result.success(Unit))
                    },
                    onFailure = { err ->
                        val msg = safeErrorMessage(err, "Failed to update Free Fire Name.", "UPDATE_FF_NAME")
                        _snackbarMessage.value = msg
                        onResult(Result.failure(Exception(msg)))
                    }
                )
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun joinTournament(
        tournament: Tournament,
        selectedSlot: Int = 1,
        ingameName: String = "",
        teamMembers: String = ""
    ) {
        if (!joinExecutionLock.compareAndSet(false, true)) {
            return
        }

        if (_joiningTournamentId.value != null || _freeMatchAdJoinState.value.isRunning) {
            joinExecutionLock.set(false)
            return
        }

        val isCurrentlyOnline = isOnlineOverrideForTesting ?: networkMonitor.isOnline.value
        if (!isCurrentlyOnline) {
            _snackbarMessage.value = "Network connection problem. Please check your internet and try again."
            joinExecutionLock.set(false)
            return
        }

        val effectiveUid = currentUserIdOverrideForTesting ?: authManager.currentUser?.uid
        if (effectiveUid.isNullOrBlank()) {
            _snackbarMessage.value = "Please login again."
            joinExecutionLock.set(false)
            return
        }

        val profile = _userProfile.value
        if (profile != null && profile.isAccountBlocked) {
            joinExecutionLock.set(false)
            handleAccountBlocked(buildBlockedStateFromProfile(profile))
            return
        }
        val effectiveName = ingameName.trim()
        if (effectiveName.isBlank()) {
            _snackbarMessage.value = "Please input name"
            joinExecutionLock.set(false)
            return
        }

        // Pre-validate BEFORE showing any ad: already joined, closed/expired, full, or occupied slot
        val alreadyJoined = _userRegistrations.value.any { it.tournamentId == tournament.id } ||
            tournament.isUserJoined(effectiveUid)
        if (alreadyJoined) {
            _snackbarMessage.value = "You have already joined this match."
            joinExecutionLock.set(false)
            return
        }

        val effectiveBalance = resolveAuthoritativeWalletBalance(_wallet.value, profile)
        val joinability = MatchTimeHelper.canJoinMatch(
            match = tournament,
            user = profile,
            currentServerTimeMillis = MatchTimeHelper.currentServerTimeMillis(),
            currentUserId = effectiveUid,
            walletBalance = effectiveBalance,
            logDecision = false
        ).toJoinabilityResult()
        if (!joinability.joinable) {
            _snackbarMessage.value = joinability.userMessage
            joinExecutionLock.set(false)
            return
        }

        if (!tournament.isFreeMatch && !hasSufficientBalanceForMatch(effectiveBalance, tournament.entryFee)) {
            _snackbarMessage.value = INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE
            joinExecutionLock.set(false)
            return
        }

        if (tournament.isSlotOccupied(selectedSlot)) {
            _snackbarMessage.value = "This slot has already been taken. Please select another available slot."
            joinExecutionLock.set(false)
            return
        }

        val effectiveProfile = (profile ?: UserProfile(userId = effectiveUid)).copy(ffName = effectiveName)

        // PAID MATCH: preserve existing join flow with ZERO AdMob ads
        if (!tournament.isFreeMatch) {
            _freeMatchAdJoinState.value = FreeMatchAdJoinState()
            _joiningTournamentId.value = tournament.id
            viewModelScope.launch {
                try {
                    executeJoinTournamentOnce(
                        tournament = tournament,
                        effectiveUid = effectiveUid,
                        effectiveProfile = effectiveProfile,
                        selectedSlot = selectedSlot,
                        teamMembers = teamMembers,
                        isFreeMatch = false
                    )
                } finally {
                    _isLoading.value = false
                    _joiningTournamentId.value = null
                    joinExecutionLock.set(false)
                }
            }
            return
        }

        // FREE MATCH (entryFee <= 0): 2 sequential REAL AdMob Interstitial ads from a single tap
        val currentActivity = boundActivityRef?.get()
        if (currentActivity == null || currentActivity.isFinishing || currentActivity.isDestroyed) {
            _freeMatchAdJoinState.value = FreeMatchAdJoinState(
                tournamentId = tournament.id,
                phase = FreeMatchAdJoinPhase.FAILED,
                progressPercent = 0,
                statusLabel = "Ad unavailable",
                errorMessage = "Ad is currently unavailable. Please retry in a moment.",
                retrySlot = selectedSlot,
                retryIngameName = effectiveName,
                retryTeamMembers = teamMembers
            )
            _snackbarMessage.value = "Ad is currently unavailable. Please retry in a moment."
            joinExecutionLock.set(false)
            return
        }

        val previousState = _freeMatchAdJoinState.value
        val resumeFromAd2 = previousState.tournamentId == tournament.id &&
            previousState.phase == FreeMatchAdJoinPhase.FAILED &&
            previousState.progressPercent == 50

        _joiningTournamentId.value = tournament.id
        viewModelScope.launch {
            try {
                // STEP 1: Load & show 1st REAL Interstitial Ad (unless genuinely completed 50% on same match retry)
                if (!resumeFromAd2) {
                    _freeMatchAdJoinState.value = FreeMatchAdJoinState(
                        tournamentId = tournament.id,
                        phase = FreeMatchAdJoinPhase.LOADING_AD_1,
                        progressPercent = 0,
                        statusLabel = "Loading Ad 1/2...",
                        errorMessage = null,
                        retrySlot = selectedSlot,
                        retryIngameName = effectiveName,
                        retryTeamMembers = teamMembers
                    )

                    val ad1Result = interstitialAdController.showInterstitialAd(
                        activity = boundActivityRef?.get() ?: currentActivity,
                        onStageChange = { stage ->
                            if (_freeMatchAdJoinState.value.tournamentId == tournament.id) {
                                when (stage) {
                                    AdLoadingStage.LOADING -> {
                                        _freeMatchAdJoinState.value = _freeMatchAdJoinState.value.copy(
                                            phase = FreeMatchAdJoinPhase.LOADING_AD_1,
                                            progressPercent = 0,
                                            statusLabel = "Loading Ad 1/2..."
                                        )
                                    }
                                    AdLoadingStage.SHOWING -> {
                                        _freeMatchAdJoinState.value = _freeMatchAdJoinState.value.copy(
                                            phase = FreeMatchAdJoinPhase.SHOWING_AD_1,
                                            progressPercent = 0,
                                            statusLabel = "Showing Ad 1/2..."
                                        )
                                    }
                                    AdLoadingStage.IDLE -> Unit
                                }
                            }
                        }
                    )

                    if (ad1Result !is InterstitialAdShowResult.Completed) {
                        val failMsg = when (ad1Result) {
                            is InterstitialAdShowResult.FailedToLoad -> ad1Result.message
                            is InterstitialAdShowResult.FailedToShow -> ad1Result.message
                            is InterstitialAdShowResult.ClosedUnexpectedly -> ad1Result.message
                            InterstitialAdShowResult.Completed -> ""
                        }.ifBlank { "Ad is currently unavailable. Please retry in a moment." }

                        // NEVER fake 50%/100% and NEVER join match on Ad 1 failure
                        _freeMatchAdJoinState.value = FreeMatchAdJoinState(
                            tournamentId = tournament.id,
                            phase = FreeMatchAdJoinPhase.FAILED,
                            progressPercent = 0,
                            statusLabel = "Ad 1 unavailable",
                            errorMessage = failMsg,
                            retrySlot = selectedSlot,
                            retryIngameName = effectiveName,
                            retryTeamMembers = teamMembers
                        )
                        _snackbarMessage.value = failMsg
                        return@launch
                    }

                    // Ad 1 genuinely dismissed -> progress = 50%, automatically continue to Ad 2 (no second tap needed)
                    _freeMatchAdJoinState.value = FreeMatchAdJoinState(
                        tournamentId = tournament.id,
                        phase = FreeMatchAdJoinPhase.AD_1_COMPLETED_50,
                        progressPercent = 50,
                        statusLabel = "50% • Loading Ad 2/2...",
                        errorMessage = null,
                        retrySlot = selectedSlot,
                        retryIngameName = effectiveName,
                        retryTeamMembers = teamMembers
                    )
                    delay(200L)
                }

                // STEP 2: Automatically load & show 2nd REAL Interstitial Ad
                val activeForAd2 = boundActivityRef?.get() ?: currentActivity
                if (activeForAd2.isFinishing || activeForAd2.isDestroyed) {
                    val failMsg = "Second ad could not be displayed. Tap Retry to finish joining."
                    _freeMatchAdJoinState.value = FreeMatchAdJoinState(
                        tournamentId = tournament.id,
                        phase = FreeMatchAdJoinPhase.FAILED,
                        progressPercent = 50,
                        statusLabel = "50% • Retry Ad 2",
                        errorMessage = failMsg,
                        retrySlot = selectedSlot,
                        retryIngameName = effectiveName,
                        retryTeamMembers = teamMembers
                    )
                    _snackbarMessage.value = failMsg
                    return@launch
                }

                _freeMatchAdJoinState.value = FreeMatchAdJoinState(
                    tournamentId = tournament.id,
                    phase = FreeMatchAdJoinPhase.LOADING_AD_2,
                    progressPercent = 50,
                    statusLabel = "50% • Loading Ad 2/2...",
                    errorMessage = null,
                    retrySlot = selectedSlot,
                    retryIngameName = effectiveName,
                    retryTeamMembers = teamMembers
                )

                val ad2Result = interstitialAdController.showInterstitialAd(
                    activity = activeForAd2,
                    onStageChange = { stage ->
                        if (_freeMatchAdJoinState.value.tournamentId == tournament.id) {
                            when (stage) {
                                AdLoadingStage.LOADING -> {
                                    _freeMatchAdJoinState.value = _freeMatchAdJoinState.value.copy(
                                        phase = FreeMatchAdJoinPhase.LOADING_AD_2,
                                        progressPercent = 50,
                                        statusLabel = "50% • Loading Ad 2/2..."
                                    )
                                }
                                AdLoadingStage.SHOWING -> {
                                    _freeMatchAdJoinState.value = _freeMatchAdJoinState.value.copy(
                                        phase = FreeMatchAdJoinPhase.SHOWING_AD_2,
                                        progressPercent = 50,
                                        statusLabel = "50% • Showing Ad 2/2..."
                                    )
                                }
                                AdLoadingStage.IDLE -> Unit
                            }
                        }
                    }
                )

                if (ad2Result !is InterstitialAdShowResult.Completed) {
                    val failMsg = when (ad2Result) {
                        is InterstitialAdShowResult.FailedToLoad ->
                            "Second ad is currently unavailable. Tap Retry to complete joining."
                        is InterstitialAdShowResult.FailedToShow -> ad2Result.message
                        is InterstitialAdShowResult.ClosedUnexpectedly -> ad2Result.message
                        InterstitialAdShowResult.Completed -> ""
                    }.ifBlank { "Second ad could not be shown. Tap Retry to complete joining." }

                    // NEVER fake 100% and NEVER join match on Ad 2 failure
                    _freeMatchAdJoinState.value = FreeMatchAdJoinState(
                        tournamentId = tournament.id,
                        phase = FreeMatchAdJoinPhase.FAILED,
                        progressPercent = 50,
                        statusLabel = "50% • Retry Ad 2",
                        errorMessage = failMsg,
                        retrySlot = selectedSlot,
                        retryIngameName = effectiveName,
                        retryTeamMembers = teamMembers
                    )
                    _snackbarMessage.value = failMsg
                    return@launch
                }

                // Ad 2 genuinely dismissed -> progress = 100%, execute existing Firestore join EXACTLY ONCE
                _freeMatchAdJoinState.value = FreeMatchAdJoinState(
                    tournamentId = tournament.id,
                    phase = FreeMatchAdJoinPhase.AD_2_COMPLETED_100,
                    progressPercent = 100,
                    statusLabel = "100% • Joining Match...",
                    errorMessage = null,
                    retrySlot = selectedSlot,
                    retryIngameName = effectiveName,
                    retryTeamMembers = teamMembers
                )

                val joinedOk = executeJoinTournamentOnce(
                    tournament = tournament,
                    effectiveUid = effectiveUid,
                    effectiveProfile = effectiveProfile,
                    selectedSlot = selectedSlot,
                    teamMembers = teamMembers,
                    isFreeMatch = true
                )

                if (joinedOk) {
                    _freeMatchAdJoinState.value = FreeMatchAdJoinState()
                } else {
                    _freeMatchAdJoinState.value = FreeMatchAdJoinState(
                        tournamentId = tournament.id,
                        phase = FreeMatchAdJoinPhase.FAILED,
                        progressPercent = 100,
                        statusLabel = "Join failed",
                        errorMessage = _snackbarMessage.value ?: "Unable to join match. Please try again.",
                        retrySlot = selectedSlot,
                        retryIngameName = effectiveName,
                        retryTeamMembers = teamMembers
                    )
                }

                // Safely preload next interstitial for future Free Match joins
                preloadFreeMatchInterstitial()
            } finally {
                _isLoading.value = false
                _joiningTournamentId.value = null
                joinExecutionLock.set(false)
            }
        }
    }

    fun retryFreeMatchJoin(tournament: Tournament) {
        val state = _freeMatchAdJoinState.value
        if (state.isRunning || _joiningTournamentId.value != null) return
        val slot = if (state.tournamentId == tournament.id) state.retrySlot else 1
        val ign = if (state.tournamentId == tournament.id && state.retryIngameName.isNotBlank()) {
            state.retryIngameName
        } else {
            resolveDefaultIngameName(_userProfile.value)
        }
        val teammates = if (state.tournamentId == tournament.id) state.retryTeamMembers else ""
        joinTournament(
            tournament = tournament,
            selectedSlot = slot,
            ingameName = ign,
            teamMembers = teammates
        )
    }

    private suspend fun executeJoinTournamentOnce(
        tournament: Tournament,
        effectiveUid: String,
        effectiveProfile: UserProfile,
        selectedSlot: Int,
        teamMembers: String,
        isFreeMatch: Boolean
    ): Boolean {
        _isLoading.value = true
        val joinIdempotencyKey = "join_${tournament.id}_${effectiveUid}_${selectedSlot}_${java.util.UUID.randomUUID()}"
        val res = joinTournamentExecutorForTesting?.invoke(
            tournament,
            effectiveProfile,
            selectedSlot,
            teamMembers
        ) ?: repository.joinTournament(
            tournament = tournament,
            userProfile = effectiveProfile,
            selectedSlot = selectedSlot,
            teamMembers = teamMembers,
            idempotencyKey = joinIdempotencyKey
        )
        _serverTimeSyncVersion.value += 1L
        return res.fold(
            onSuccess = { details ->
                if (joinTournamentExecutorForTesting == null) {
                    try {
                        repository.refreshWallet(effectiveUid)?.let { _wallet.value = it }
                        val refreshedRegs = repository.refreshRegistrations(effectiveUid)
                        _userRegistrations.value = refreshedRegs
                        val regsByMatch = refreshedRegs.groupBy { it.tournamentId.ifBlank { it.matchId } }
                        _tournaments.value = repository.refreshTournaments().map { t ->
                            mergeTournamentWithActiveRegistrations(t, regsByMatch[t.id].orEmpty())
                        }
                        val txs = repository.refreshTransactions(effectiveUid)
                        _transactions.value = txs.sortedWith(
                            compareByDescending<WalletTransaction> { it.createdAt?.seconds ?: 0L }
                                .thenByDescending { it.createdAt?.nanoseconds ?: 0 }
                        )
                    } catch (refreshErr: Exception) {
                        AppLogger.w("JOIN_MATCH", "Post-join refresh warning", refreshErr)
                    }
                }
                _matchJoinSuccess.value = details
                _snackbarMessage.value = if (isFreeMatch) {
                    "Match Joined Successfully"
                } else {
                    "Match joined successfully!"
                }
                true
            },
            onFailure = { err ->
                val safeMessage = if (err is JoinMatchException) {
                    ErrorSanitizer.sanitizeDisplayMessage(
                        err.message,
                        fallback = "Temporary server error. Please try again."
                    )
                } else {
                    safeErrorMessage(
                        throwable = err,
                        fallback = "Temporary server error. Please try again.",
                        action = "JOIN_MATCH"
                    )
                }
                _snackbarMessage.value = safeMessage
                false
            }
        )
    }

    fun joinTournament(tournament: Tournament, teamMembers: String) {
        val fallbackName = _userProfile.value?.ffName?.trim() ?: ""
        joinTournament(tournament, 1, fallbackName, teamMembers)
    }

    fun markDisplayedNotificationsAsRead(displayedNotifications: List<InAppNotification>) {
        val uid = authManager.currentUser?.uid
        if (uid.isNullOrBlank() || displayedNotifications.isEmpty()) return

        val pendingToMark = displayedNotifications.filter { n ->
            !n.read && n.id.isNotBlank() && n.id !in inFlightReadNotifIds
        }
        if (pendingToMark.isEmpty()) return

        val batchIds = pendingToMark.map { it.id }
        inFlightReadNotifIds.addAll(batchIds)

        viewModelScope.launch {
            try {
                val result = repository.markNotificationsAsRead(uid, pendingToMark)
                result.fold(
                    onSuccess = { persistedIds ->
                        if (persistedIds.isNotEmpty() && authManager.currentUser?.uid == uid) {
                            val updated = _notifications.value.map { n ->
                                if (n.id in persistedIds) n.copy(read = true) else n
                            }
                            _notifications.value = updated
                            _unreadNotifications.value = NotificationReadPolicy.filterUnreadNotifications(updated)
                        }
                    },
                    onFailure = { err ->
                        AppLogger.w("MainViewModel", "Failed to persist notification read status", err)
                    }
                )
            } finally {
                inFlightReadNotifIds.removeAll(batchIds.toSet())
            }
        }
    }

    fun markNotificationsAsRead() {
        markDisplayedNotificationsAsRead(_unreadNotifications.value)
    }

    fun adminSetActivePaymentGateway(target: ActivePaymentGateway) {
        if (_isSwitchingGateway.value) return
        viewModelScope.launch {
            _isSwitchingGateway.value = true
            try {
                val res = repository.adminSetActivePaymentGateway(target)
                res.fold(
                    onSuccess = { cfg ->
                        _paymentGatewayConfig.value = cfg
                        _snackbarMessage.value = if (cfg.activePaymentGateway == ActivePaymentGateway.NONE) {
                            "Deposits temporarily disabled."
                        } else {
                            "${cfg.activeGatewayDisplayName} activated for deposits."
                        }
                    },
                    onFailure = {
                        _snackbarMessage.value = safeErrorMessage(it, "Failed to update payment settings.", "ADMIN_PAYMENT_GATEWAY", isAdminAction = true)
                    }
                )
            } finally {
                _isSwitchingGateway.value = false
            }
        }
    }

    fun adminSaveGatewayConfig(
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
        statusEndpoint: String = "",
        onResult: (Result<String>) -> Unit = {}
    ) {
        if (_isSwitchingGateway.value) return
        viewModelScope.launch {
            _isSwitchingGateway.value = true
            try {
                val res = repository.adminSaveGatewayConfig(
                    gateway = gateway,
                    mode = mode,
                    enabled = enabled,
                    minimumAmount = minimumAmount,
                    maximumAmount = maximumAmount,
                    publicKeyOrId = publicKeyOrId,
                    secretKey = secretKey,
                    webhookSecret = webhookSecret,
                    instructions = instructions,
                    createOrderEndpoint = createOrderEndpoint,
                    statusEndpoint = statusEndpoint
                )
                res.fold(
                    onSuccess = { msg ->
                        _snackbarMessage.value = msg
                        refreshPaymentGatewayConfig(forceServer = true)
                        onResult(Result.success(msg))
                    },
                    onFailure = { err ->
                        val clean = safeErrorMessage(err, "Failed to save ${gateway.displayName} configuration.", "ADMIN_GW_SAVE", isAdminAction = true)
                        _snackbarMessage.value = clean
                        onResult(Result.failure(Exception(clean)))
                    }
                )
            } finally {
                _isSwitchingGateway.value = false
            }
        }
    }

    fun adminTestGatewayConnection(
        gateway: ActivePaymentGateway,
        mode: GatewayMode,
        publicKeyOrId: String,
        secretKey: String,
        createOrderEndpoint: String = "",
        onResult: (Result<GatewayConnectionTestResult>) -> Unit = {}
    ) {
        if (_isSwitchingGateway.value) return
        viewModelScope.launch {
            _isSwitchingGateway.value = true
            try {
                val res = repository.adminTestGatewayConnection(
                    gateway = gateway,
                    mode = mode,
                    publicKeyOrId = publicKeyOrId,
                    secretKey = secretKey,
                    createOrderEndpoint = createOrderEndpoint
                )
                res.fold(
                    onSuccess = { testRes ->
                        _snackbarMessage.value = testRes.message
                        refreshPaymentGatewayConfig(forceServer = true)
                        onResult(Result.success(testRes))
                    },
                    onFailure = { err ->
                        val clean = safeErrorMessage(err, "Connection test failed.", "ADMIN_GW_TEST", isAdminAction = true)
                        _snackbarMessage.value = clean
                        onResult(Result.failure(Exception(clean)))
                    }
                )
            } finally {
                _isSwitchingGateway.value = false
            }
        }
    }

    fun updateManualUpiSettings(settings: ManualUpiSettings) {
        if (_isSwitchingGateway.value) return
        viewModelScope.launch {
            _isSwitchingGateway.value = true
            try {
                val res = repository.saveManualUpiSettings(settings)
                res.fold(
                    onSuccess = {
                        _snackbarMessage.value = "Manual UPI settings updated successfully!"
                        refreshPaymentGatewayConfig(forceServer = true)
                    },
                    onFailure = {
                        _snackbarMessage.value = safeErrorMessage(it, "Failed to update Manual UPI settings.", "ADMIN_UPI_SETTINGS", isAdminAction = true)
                    }
                )
            } finally {
                _isSwitchingGateway.value = false
            }
        }
    }

    fun createLumoupiDepositOrder(
        amount: Int,
        clientRequestId: String,
        onResult: (Result<LumoupiOrderResponse>) -> Unit
    ) {
        viewModelScope.launch {
            val res = repository.createLumoupiDepositOrder(
                amount = amount,
                clientRequestId = clientRequestId,
                lumoupiSettings = _paymentGatewayConfig.value.lumoupi
            )
            onResult(res)
        }
    }

    fun checkLumoupiPaymentStatus(
        orderId: String,
        onResult: (Result<LumoupiStatusResponse>) -> Unit
    ) {
        viewModelScope.launch {
            val res = repository.checkLumoupiPaymentStatus(
                orderId = orderId,
                lumoupiSettings = _paymentGatewayConfig.value.lumoupi
            )
            res.onSuccess { statusResp ->
                if (statusResp.isSuccess) {
                    _snackbarMessage.value = "₹${statusResp.amount.toInt()} added to your Main Balance!"
                }
            }
            onResult(res)
        }
    }

    fun refreshPaymentGatewayConfig(forceServer: Boolean = true) {
        val current = _paymentGatewayConfig.value
        if (!current.manualUpi.isConfigured && !current.isOnlineGatewayActive) {
            _paymentGatewayConfig.value = current.copy(isLoading = true, errorMessage = null)
        }
        viewModelScope.launch {
            val res = repository.refreshPaymentGatewayConfig(forceServer = forceServer)
            res.fold(
                onSuccess = { cfg ->
                    _paymentGatewayConfig.value = cfg
                },
                onFailure = {
                    val latest = _paymentGatewayConfig.value
                    _paymentGatewayConfig.value = latest.copy(
                        isLoading = false,
                        isLoaded = true,
                        errorMessage = if (!latest.manualUpi.isConfigured && !latest.isOnlineGatewayActive) {
                            "Unable to load payment settings. Please tap Retry."
                        } else null
                    )
                }
            )
        }
    }

    fun submitManualUpiDeposit(
        amount: Int,
        utr: String,
        screenshotBytes: ByteArray,
        screenshotMimeType: String?,
        clientRequestId: String,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        if (!networkMonitor.isOnline.value) {
            val err = IllegalStateException("Internet connection required. Please try again.")
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }
        val currentUser = authManager.currentUser
        if (currentUser == null) {
            val err = IllegalStateException("Please sign in to submit a deposit.")
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }
        val currentProfile = _userProfile.value
        if (currentProfile != null && currentProfile.isAccountBlocked) {
            val err = IllegalStateException("ACCOUNT_BLOCKED: Your account has been blocked by Admin.")
            onResult(Result.failure(err))
            handleAccountBlocked(buildBlockedStateFromProfile(currentProfile))
            return
        }
        if (currentProfile?.isTestAccount == true) {
            val err = IllegalStateException("Test accounts cannot submit real deposit requests.")
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }
        val currentCfg = _paymentGatewayConfig.value
        val manualUpi = currentCfg.manualUpi
        if (!currentCfg.isManualUpiActive || !manualUpi.isConfigured) {
            val err = IllegalStateException("Manual UPI payment is currently unavailable. Please try again later.")
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }
        val minAmount = manualUpi.minimumAmount.coerceAtLeast(1)
        val maxAmount = manualUpi.maximumAmount.coerceAtLeast(minAmount)
        if (amount < minAmount || amount > maxAmount) {
            val err = IllegalArgumentException("Enter an amount between ₹$minAmount and ₹$maxAmount.")
            onResult(Result.failure(err))
            return
        }
        DepositConfig.validateUtr(utr)?.let { msg ->
            onResult(Result.failure(IllegalArgumentException(msg)))
            return
        }
        val screenshotValidation = ManualUpiScreenshotValidator.validate(screenshotBytes, screenshotMimeType)
        if (!screenshotValidation.isValid) {
            onResult(Result.failure(IllegalArgumentException(screenshotValidation.errorMessage ?: "Only PNG, JPG/JPEG, and WEBP screenshots are allowed.")))
            return
        }

        val reqKey = clientRequestId.trim().ifBlank { "manual_upi_${amount}_${DepositConfig.normalizeUtr(utr)}" }
        if (!inFlightDepositRequestIds.add(reqKey)) {
            return
        }

        val profile = _userProfile.value ?: UserProfile(
            userId = currentUser.uid,
            email = currentUser.email ?: "",
            fullName = currentUser.displayName ?: "Player"
        )

        viewModelScope.launch {
            try {
                val uploadRes = repository.uploadDepositScreenshot(
                    imageBytes = screenshotBytes,
                    utr = utr.trim(),
                    mimeType = screenshotMimeType
                )
                val screenshotUrl = uploadRes.getOrElse { uploadErr ->
                    val safeMsg = when {
                        uploadErr is IllegalArgumentException && !uploadErr.message.isNullOrBlank() -> uploadErr.message!!
                        !networkMonitor.isOnline.value -> "Internet connection required. Please try again."
                        else -> "Unable to submit deposit. Please try again."
                    }
                    onResult(Result.failure(Exception(safeMsg)))
                    return@launch
                }

                val submitRes = repository.submitDepositRequest(
                    amount = amount,
                    utr = utr.trim(),
                    paymentMethod = "MANUAL_UPI",
                    screenshotUrl = screenshotUrl,
                    userProfile = profile,
                    clientRequestId = reqKey,
                    minAmount = minAmount,
                    maxAmount = maxAmount
                )
                submitRes.fold(
                    onSuccess = {
                        _snackbarMessage.value = "Payment submitted successfully. Your deposit is pending verification."
                        onResult(Result.success(Unit))
                    },
                    onFailure = { submitErr ->
                        val rawMsg = submitErr.message.orEmpty()
                        val safeMsg = when {
                            rawMsg.contains("Internet connection required", ignoreCase = true) ||
                                !networkMonitor.isOnline.value -> "Internet connection required. Please try again."
                            rawMsg.contains("already been submitted", ignoreCase = true) ||
                                rawMsg.contains("Enter an amount between", ignoreCase = true) ||
                                rawMsg.contains("UTR", ignoreCase = true) ||
                                rawMsg.contains("screenshot", ignoreCase = true) ||
                                rawMsg.contains("Session expired", ignoreCase = true) ||
                                rawMsg.contains("sign in", ignoreCase = true) ||
                                rawMsg.contains("Test account", ignoreCase = true) ||
                                rawMsg.contains("Permission denied", ignoreCase = true) -> rawMsg
                            else -> "Unable to submit deposit. Please try again."
                        }
                        onResult(Result.failure(Exception(safeMsg)))
                    }
                )
            } finally {
                inFlightDepositRequestIds.remove(reqKey)
            }
        }
    }

    fun submitWithdrawal(
        amount: Int,
        upiId: String,
        holderName: String,
        bankAcc: String,
        ifsc: String,
        clientRequestId: String = "",
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        if (!networkMonitor.isOnline.value) {
            val err = IllegalStateException("Cannot submit withdrawal while offline. Please check your connection.")
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }

        if (authManager.currentUser == null) {
            val err = IllegalStateException("Please sign in to submit withdrawal.")
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }
        val currentProfile = _userProfile.value
        if (currentProfile != null && currentProfile.isAccountBlocked) {
            val err = IllegalStateException("ACCOUNT_BLOCKED: Your account has been blocked by Admin.")
            onResult(Result.failure(err))
            handleAccountBlocked(buildBlockedStateFromProfile(currentProfile))
            return
        }
        if (currentProfile?.isTestAccount == true) {
            val err = IllegalStateException("Test accounts cannot submit real withdrawal requests.")
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }

        val minRequired = _appSettings.value.minWithdrawal.coerceAtLeast(WithdrawalConfig.MIN_WITHDRAWAL_RUPEES)
        val maxAllowed = WithdrawalConfig.effectiveMaxWithdrawalRupees(_appSettings.value.maxWithdrawal)
        if (!WithdrawalConfig.isValidAmount(amount, minRequired = minRequired, maxAllowed = maxAllowed)) {
            val err = IllegalArgumentException(
                if (amount < minRequired) "Minimum withdrawal is ₹$minRequired."
                else "Maximum withdrawal per request is ₹$maxAllowed."
            )
            _snackbarMessage.value = err.message
            onResult(Result.failure(err))
            return
        }

        val uidKey = "w_active_${authManager.currentUser?.uid}"
        val reqKey = if (clientRequestId.isNotBlank()) "w_${clientRequestId.trim()}" else uidKey
        if (uidKey in inFlightWithdrawalKeys || reqKey in inFlightWithdrawalKeys) {
            onResult(Result.failure(IllegalStateException("Withdrawal request is already being processed. Please wait.")))
            return
        }

        inFlightWithdrawalKeys.add(uidKey)
        inFlightWithdrawalKeys.add(reqKey)
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val res = repository.submitWithdrawalRequest(
                    amount = amount,
                    upiId = upiId,
                    accountHolderName = holderName,
                    bankAccount = bankAcc,
                    ifscCode = ifsc,
                    clientRequestId = clientRequestId,
                    maxWithdrawal = maxAllowed
                )
                res.fold(
                    onSuccess = {
                        _snackbarMessage.value = "Withdrawal request of ₹$amount submitted successfully! Payout is processing."
                        onResult(Result.success(Unit))
                    },
                    onFailure = { err ->
                        val msg = safeErrorMessage(err, "Withdrawal request could not be completed. Please try again.", "REQUEST_WITHDRAWAL")
                        _snackbarMessage.value = msg
                        onResult(Result.failure(Exception(msg)))
                    }
                )
            } finally {
                _isLoading.value = false
                inFlightWithdrawalKeys.remove(reqKey)
                inFlightWithdrawalKeys.remove(uidKey)
            }
        }
    }

    fun submitKyc(fullName: String, dob: String, idType: String, idNumber: String, onDone: () -> Unit) {
        viewModelScope.launch {
            _isLoading.value = true
            val res = repository.submitKyc(fullName, dob, idType, idNumber)
            _isLoading.value = false
            res.fold(
                onSuccess = {
                    _snackbarMessage.value = "KYC documents submitted for admin verification!"
                    onDone()
                },
                onFailure = { _snackbarMessage.value = safeErrorMessage(it, "KYC submission failed. Please try again.", "SUBMIT_KYC") }
            )
        }
    }

    // Admin commands
    fun adminApproveDeposit(deposit: Deposit) {
        val actionKey = "dep_action_${deposit.id}"
        if (!inFlightAdminActions.add(actionKey)) return
        viewModelScope.launch {
            try {
                val res = repository.adminApproveDeposit(deposit)
                res.fold(
                    onSuccess = { _snackbarMessage.value = "Deposit of ₹${deposit.amount.toInt()} approved & wallet credited!" },
                    onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Failed to approve deposit.", "ADMIN_APPROVE_DEPOSIT", isAdminAction = true) }
                )
            } finally {
                inFlightAdminActions.remove(actionKey)
            }
        }
    }

    fun adminRejectDeposit(deposit: Deposit, reason: String) {
        val actionKey = "dep_action_${deposit.id}"
        if (!inFlightAdminActions.add(actionKey)) return
        viewModelScope.launch {
            try {
                val res = repository.adminRejectDeposit(deposit, reason)
                res.fold(
                    onSuccess = { _snackbarMessage.value = "Deposit rejected." },
                    onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Failed to reject deposit.", "ADMIN_REJECT_DEPOSIT", isAdminAction = true) }
                )
            } finally {
                inFlightAdminActions.remove(actionKey)
            }
        }
    }

    fun adminMarkWithdrawalProcessing(withdrawal: Withdrawal) {
        val actionKey = "w_action_${withdrawal.id}"
        if (!inFlightAdminActions.add(actionKey)) return
        viewModelScope.launch {
            try {
                val res = repository.adminMarkWithdrawalProcessing(withdrawal)
                res.fold(
                    onSuccess = { _snackbarMessage.value = "Withdrawal status updated to PROCESSING." },
                    onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Failed to update withdrawal status.", "ADMIN_WITHDRAWAL_PROCESSING", isAdminAction = true) }
                )
            } finally {
                inFlightAdminActions.remove(actionKey)
            }
        }
    }

    fun adminApproveWithdrawal(withdrawal: Withdrawal, reference: String) {
        val actionKey = "w_action_${withdrawal.id}"
        if (!inFlightAdminActions.add(actionKey)) return
        viewModelScope.launch {
            try {
                val res = repository.adminApproveWithdrawal(withdrawal, reference)
                res.fold(
                    onSuccess = { _snackbarMessage.value = "Withdrawal status updated to SUCCESS (Ref: $reference)" },
                    onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Failed to approve withdrawal.", "ADMIN_APPROVE_WITHDRAWAL", isAdminAction = true) }
                )
            } finally {
                inFlightAdminActions.remove(actionKey)
            }
        }
    }

    fun adminRejectWithdrawal(withdrawal: Withdrawal, reason: String) {
        val actionKey = "w_action_${withdrawal.id}"
        if (!inFlightAdminActions.add(actionKey)) return
        viewModelScope.launch {
            try {
                val res = repository.adminRejectWithdrawal(withdrawal, reason)
                res.fold(
                    onSuccess = { _snackbarMessage.value = "Withdrawal REJECTED & ₹${withdrawal.amount.toInt()} refunded." },
                    onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Failed to reject withdrawal.", "ADMIN_REJECT_WITHDRAWAL", isAdminAction = true) }
                )
            } finally {
                inFlightAdminActions.remove(actionKey)
            }
        }
    }

    fun adminApproveKillProof(proof: KillProof, kills: Int, reward: Int) {
        viewModelScope.launch {
            val res = repository.adminApproveKillProof(proof, kills, reward)
            res.fold(
                onSuccess = { _snackbarMessage.value = "Kill proof approved! ₹$reward added to winning balance." },
                onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Approval failed.", "ADMIN_APPROVE_KILL_PROOF", isAdminAction = true) }
            )
        }
    }

    fun adminCreateTournament(t: Tournament, onDone: () -> Unit) {
        viewModelScope.launch {
            val res = repository.adminCreateTournament(t)
            res.fold(
                onSuccess = {
                    _snackbarMessage.value = "Tournament '${t.title}' created successfully!"
                    onDone()
                },
                onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Tournament creation failed.", "ADMIN_CREATE_TOURNAMENT", isAdminAction = true) }
            )
        }
    }

    fun adminUpdateTournamentPrizes(
        tournamentId: String,
        entryFee: Int,
        prizePool: Int,
        perKillReward: Int,
        booyahPrize: Int,
        booyahEnabled: Boolean,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val res = repository.adminUpdateTournamentPrizes(
                tournamentId = tournamentId,
                entryFee = entryFee,
                prizePool = prizePool,
                perKillReward = perKillReward,
                booyahPrize = booyahPrize,
                booyahEnabled = booyahEnabled
            )
            res.fold(
                onSuccess = {
                    val booyahSummary = if (booyahEnabled) "Booyah: ₹$booyahPrize" else "Booyah: Disabled"
                    _snackbarMessage.value = "Match updated (Fee: ₹$entryFee • Pool: ₹$prizePool • Per Kill: ₹$perKillReward • $booyahSummary)"
                    onDone()
                },
                onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Failed to update match prizes.", "ADMIN_UPDATE_PRIZES", isAdminAction = true) }
            )
        }
    }

    fun adminReleaseRoom(tournamentId: String, roomId: String, pass: String, onDone: () -> Unit) {
        viewModelScope.launch {
            val res = repository.adminReleaseRoomDetails(tournamentId, roomId, pass)
            res.fold(
                onSuccess = {
                    _snackbarMessage.value = "Room ID & Password released to joined players!"
                    onDone()
                },
                onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Failed to release room details.", "ADMIN_RELEASE_ROOM", isAdminAction = true) }
            )
        }
    }

    fun adminCompleteTournament(tournamentId: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            val res = repository.adminUpdateTournamentStatus(tournamentId, "completed")
            res.fold(
                onSuccess = {
                    _snackbarMessage.value = "Match marked as COMPLETED! Results are now visible to everyone."
                    onDone()
                },
                onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Failed to update match status.", "ADMIN_COMPLETE_MATCH", isAdminAction = true) }
            )
        }
    }

    fun adminSaveSettings(settings: AppSettings, onDone: () -> Unit) {
        viewModelScope.launch {
            val res = repository.adminUpdateSettings(settings)
            res.fold(
                onSuccess = {
                    _snackbarMessage.value = "App Settings Updated!"
                    onDone()
                },
                onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Settings update failed.", "ADMIN_SAVE_SETTINGS", isAdminAction = true) }
            )
        }
    }

    fun adminUpdateAnnouncement(message: String) {
        viewModelScope.launch {
            val res = repository.adminUpdateAnnouncement(message)
            res.fold(
                onSuccess = { _snackbarMessage.value = "In-App Announcement published to all users!" },
                onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Failed to update announcement.", "ADMIN_ANNOUNCEMENT", isAdminAction = true) }
            )
        }
    }

    fun adminSendBroadcastNotification(title: String, message: String) {
        viewModelScope.launch {
            val res = repository.adminSendBroadcastNotification(title, message)
            res.fold(
                onSuccess = { _snackbarMessage.value = "Broadcast notification sent to all users!" },
                onFailure = { _snackbarMessage.value = safeErrorMessage(it, "Failed to send broadcast notification.", "ADMIN_BROADCAST", isAdminAction = true) }
            )
        }
    }

    suspend fun lookupReferralOwner(code: String): String? {
        return repository.lookupReferralOwner(code)
    }

    suspend fun lookupReferralOwnerDetailed(code: String): ReferralLookupResult {
        return repository.lookupReferralOwnerDetailed(code)
    }

    fun applyReferralCode(code: String, onResult: (Boolean, String) -> Unit) {
        val user = _currentUser.value ?: run {
            onResult(false, "User not authenticated")
            return
        }
        val currentProfile = _userProfile.value
        if (currentProfile != null && currentProfile.isAccountBlocked) {
            handleAccountBlocked(buildBlockedStateFromProfile(currentProfile))
            onResult(false, "Your account has been blocked by Admin.")
            return
        }
        viewModelScope.launch {
            _isLoading.value = true
            val res = repository.applyReferralCode(user.uid, code)
            _isLoading.value = false
            res.fold(
                onSuccess = { ownerName ->
                    _snackbarMessage.value = "Referral code applied! Code belongs to $ownerName"
                    onResult(true, ownerName)
                },
                onFailure = { error ->
                    val msg = safeErrorMessage(error, "Failed to apply referral code.", "APPLY_REFERRAL")
                    _snackbarMessage.value = msg
                    onResult(false, msg)
                }
            )
        }
    }

    fun observeTournamentRegistrations(tournamentId: String): kotlinx.coroutines.flow.Flow<List<Registration>> {
        return repository.observeTournamentRegistrations(tournamentId)
    }

    fun observeTournamentParticipantScores(tournamentId: String): kotlinx.coroutines.flow.Flow<List<com.example.data.model.TournamentParticipantScore>> {
        return repository.observeTournamentParticipantScores(tournamentId)
    }

    suspend fun getTournamentRegistrations(tournamentId: String): List<Registration> {
        return repository.getTournamentRegistrations(tournamentId)
    }

    private fun checkAndNotifyRoomCredentials(tournamentList: List<Tournament>) {
        val joinedIds = _userRegistrations.value.map { it.tournamentId }.toSet()
        if (joinedIds.isEmpty()) return

        // Hydrate private Room ID & Password from /room_credentials/{tournamentId} for joined matches
        val missingCredMatches = tournamentList.filter { t ->
            joinedIds.contains(t.id) && t.roomReleased && t.roomId.isBlank()
        }
        if (missingCredMatches.isNotEmpty()) {
            viewModelScope.launch {
                val fetchedCreds = mutableMapOf<String, Pair<String, String>>()
                for (match in missingCredMatches) {
                    val creds = repository.fetchJoinedMatchRoomCredentials(match.id)
                    if (creds != null && creds.first.isNotBlank()) {
                        fetchedCreds[match.id] = creds
                    }
                }
                if (fetchedCreds.isNotEmpty()) {
                    val updatedList = _tournaments.value.map { item ->
                        val cred = fetchedCreds[item.id]
                        if (cred != null) {
                            item.copy(roomId = cred.first, roomPassword = cred.second)
                        } else {
                            item
                        }
                    }
                    _tournaments.value = updatedList
                    notifyReleasedRooms(updatedList, joinedIds)
                }
            }
        }

        notifyReleasedRooms(tournamentList, joinedIds)
    }

    private fun notifyReleasedRooms(tournamentList: List<Tournament>, joinedIds: Set<String>) {
        for (t in tournamentList) {
            val status = t.status.lowercase(java.util.Locale.US).trim()
            val isMatchActive = status !in listOf("completed", "cancelled", "finished")
            if (joinedIds.contains(t.id) && t.roomReleased && t.roomId.isNotBlank() && isMatchActive) {
                val updateTs = t.updatedAt?.seconds ?: 0L
                val alertKey = "ROOM_${t.id}_${t.roomId.trim()}_${t.roomPassword.trim()}_${updateTs}"
                if (!NotificationHelper.isNotificationDelivered(getApplication(), alertKey) && !alertedRoomTournaments.contains(alertKey)) {
                    alertedRoomTournaments.add(alertKey)
                    NotificationHelper.markNotificationDelivered(getApplication(), alertKey)
                    // In-app top banner only; system tray push is delivered once via FCM
                    showTopAlert(
                        TopCreditAlert(
                            title = "🎮 Room ID & Pass Released!",
                            message = "${t.title} • Room: ${t.roomId} | Pass: ${t.roomPassword}",
                            amountText = "ROOM ID",
                            isPositive = true,
                            type = "ROOM"
                        )
                    )
                }
            }
        }
    }

    fun showTopAlert(alert: TopCreditAlert) {
        viewModelScope.launch {
            _topCreditAlert.value = alert
            delay(3000)
            if (_topCreditAlert.value == alert) {
                _topCreditAlert.value = null
            }
        }
    }

    fun dismissTopAlert() {
        _topCreditAlert.value = null
    }

    fun submitSupportTicket(category: String, subject: String, message: String) {
        val userName = _userProfile.value?.ffName?.ifBlank { _userProfile.value?.fullName } ?: "Player"
        viewModelScope.launch {
            _isLoading.value = true
            val res = repository.submitSupportTicket(category, subject, message, userName)
            _isLoading.value = false
            if (res.isSuccess) {
                _snackbarMessage.value = "Support ticket submitted successfully!"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Unable to submit support ticket. Please try again.", "SUBMIT_TICKET")
            }
        }
    }

    fun observeSupportTicketMessages(ticketId: String): kotlinx.coroutines.flow.Flow<List<SupportMessage>> {
        return repository.observeSupportTicketMessages(ticketId)
    }

    fun sendSupportTicketMessage(
        ticketId: String,
        message: String,
        isAdminSender: Boolean = false,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val currentProfile = _userProfile.value
        if (!isAdminSender && currentProfile != null && currentProfile.isAccountBlocked) {
            handleAccountBlocked(buildBlockedStateFromProfile(currentProfile))
            onDone(false, "Your account has been blocked by Admin.")
            return
        }
        val senderName = if (isAdminSender) {
            "Admin Support"
        } else {
            currentProfile?.ffName?.ifBlank { currentProfile.fullName } ?: "Player"
        }
        viewModelScope.launch {
            val res = repository.sendSupportTicketMessage(
                ticketId = ticketId,
                message = message,
                isAdminSender = isAdminSender,
                senderName = senderName
            )
            res.fold(
                onSuccess = {
                    onDone(true, "Message sent")
                },
                onFailure = { err ->
                    val errMsg = safeErrorMessage(err, "Unable to send message right now.", "SEND_TICKET_MESSAGE", isAdminAction = isAdminSender)
                    _snackbarMessage.value = errMsg
                    onDone(false, errMsg)
                }
            )
        }
    }

    fun adminReplySupportTicket(ticketId: String, reply: String) {
        viewModelScope.launch {
            val res = repository.adminReplySupportTicket(ticketId, reply, markResolved = true)
            if (res.isSuccess) {
                _snackbarMessage.value = "Reply sent & ticket marked resolved!"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to reply to ticket.", "ADMIN_REPLY_TICKET", isAdminAction = true)
            }
        }
    }

    fun adminDeclareTournamentResults(
        tournament: Tournament,
        results: List<Pair<Registration, Pair<Int, Double>>>
    ) {
        viewModelScope.launch {
            _isLoading.value = true
            val res = repository.adminDeclareTournamentResults(tournament, results)
            _isLoading.value = false
            if (res.isSuccess) {
                _snackbarMessage.value = "Match results published & prizes credited!"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to publish match results.", "ADMIN_DECLARE_RESULTS", isAdminAction = true)
            }
        }
    }

    fun adminCancelTournamentAndRefund(tournament: Tournament) {
        viewModelScope.launch {
            _isLoading.value = true
            val res = repository.adminCancelTournamentAndRefund(tournament)
            _isLoading.value = false
            if (res.isSuccess) {
                _snackbarMessage.value = "Match cancelled & entry fees refunded to players!"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to cancel match.", "ADMIN_CANCEL_MATCH", isAdminAction = true)
            }
        }
    }

    // -------------------------------------------------------------
    // SLIDER / BANNER MANAGEMENT ACTIONS (ADMIN)
    // -------------------------------------------------------------
    fun adminUploadAndSaveSlider(
        sliderId: String?,
        imageBytes: ByteArray?,
        existingImageUrl: String,
        title: String,
        subtitle: String,
        isActive: Boolean,
        sortOrder: Int,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        if (!networkMonitor.isOnline.value) {
            val msg = "You are offline. Connect to the internet to upload a slider."
            _snackbarMessage.value = msg
            onResult(false, msg)
            return
        }
        viewModelScope.launch {
            try {
                val resolvedId = sliderId?.trim()?.takeIf { it.isNotBlank() } ?: repository.generateNewSliderId()
                val finalImageUrl = if (imageBytes != null && imageBytes.isNotEmpty()) {
                    val uploadRes = repository.uploadSliderImage(
                        sliderId = resolvedId,
                        imageBytes = imageBytes
                    )
                    if (uploadRes.isFailure) {
                        val err = safeErrorMessage(uploadRes.exceptionOrNull(), "Image upload failed.", "ADMIN_UPLOAD_SLIDER", isAdminAction = true)
                        _snackbarMessage.value = err
                        onResult(false, err)
                        return@launch
                    }
                    uploadRes.getOrThrow()
                } else {
                    SliderImageUrlValidator.normalizeUrl(existingImageUrl)
                }

                if (!SliderImageUrlValidator.isValidRemoteImageUrl(finalImageUrl)) {
                    val msg = "Please select a banner image to upload (Recommended Size: 1920 × 1080)."
                    _snackbarMessage.value = msg
                    onResult(false, msg)
                    return@launch
                }

                val preservedLink = _adminSliders.value
                    .firstOrNull { it.id == resolvedId }
                    ?.link
                    .orEmpty()
                val saveRes = repository.saveSlider(
                    SliderBanner(
                        id = resolvedId,
                        imageUrl = finalImageUrl,
                        title = title.trim(),
                        subtitle = subtitle.trim(),
                        link = preservedLink,
                        isActive = isActive,
                        sortOrder = sortOrder
                    )
                )
                if (saveRes.isSuccess) {
                    val msg = if (sliderId.isNullOrBlank()) {
                        "Slider uploaded and saved successfully!"
                    } else {
                        "Slider updated successfully!"
                    }
                    _snackbarMessage.value = msg
                    onResult(true, msg)
                } else {
                    val err = safeErrorMessage(saveRes.exceptionOrNull(), "Failed to save slider.", "ADMIN_SAVE_SLIDER", isAdminAction = true)
                    _snackbarMessage.value = err
                    onResult(false, err)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val err = safeErrorMessage(t, "Unexpected error saving slider.", "ADMIN_SAVE_SLIDER", isAdminAction = true)
                _snackbarMessage.value = err
                onResult(false, err)
            }
        }
    }

    fun adminToggleSliderActive(slider: SliderBanner) {
        viewModelScope.launch {
            val nextActive = !slider.isActive
            val res = repository.toggleSliderActive(slider.id, nextActive)
            if (res.isSuccess) {
                _snackbarMessage.value = if (nextActive) "Slider activated — live on User App" else "Slider deactivated"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to update slider.", "ADMIN_TOGGLE_SLIDER", isAdminAction = true)
            }
        }
    }

    fun adminDeleteSlider(sliderId: String) {
        viewModelScope.launch {
            val res = repository.deleteSlider(sliderId)
            if (res.isSuccess) {
                _snackbarMessage.value = "Slider deleted"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to delete slider.", "ADMIN_DELETE_SLIDER", isAdminAction = true)
            }
        }
    }

    // -------------------------------------------------------------
    // CONTENT MANAGEMENT ACTIONS (ADMIN)
    // -------------------------------------------------------------
    fun adminSaveSupportItem(item: SupportItem) {
        viewModelScope.launch {
            val res = repository.adminSaveSupportItem(item)
            if (res.isSuccess) {
                _snackbarMessage.value = "Support option saved successfully"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to save support option.", "ADMIN_SAVE_SUPPORT_ITEM", isAdminAction = true)
            }
        }
    }

    fun adminDeleteSupportItem(itemId: String) {
        viewModelScope.launch {
            val res = repository.adminDeleteSupportItem(itemId)
            if (res.isSuccess) {
                _snackbarMessage.value = "Support option deleted"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to delete support option.", "ADMIN_DELETE_SUPPORT_ITEM", isAdminAction = true)
            }
        }
    }

    fun adminToggleSupportItem(item: SupportItem) {
        adminSaveSupportItem(item.copy(enabled = !item.enabled))
    }

    fun adminMoveSupportItem(item: SupportItem, up: Boolean) {
        val currentList = _supportItems.value.sortedBy { it.displayOrder }
        val index = currentList.indexOfFirst { it.id == item.id }
        if (index == -1) return
        val targetIndex = if (up) index - 1 else index + 1
        if (targetIndex in currentList.indices) {
            val other = currentList[targetIndex]
            adminSaveSupportItem(item.copy(displayOrder = other.displayOrder))
            adminSaveSupportItem(other.copy(displayOrder = item.displayOrder))
        }
    }

    fun adminSaveSocialChannel(channel: SocialChannel) {
        viewModelScope.launch {
            val res = repository.adminSaveSocialChannel(channel)
            if (res.isSuccess) {
                _snackbarMessage.value = "Social channel saved successfully"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to save social channel.", "ADMIN_SAVE_SOCIAL", isAdminAction = true)
            }
        }
    }

    fun adminDeleteSocialChannel(channelId: String) {
        viewModelScope.launch {
            val res = repository.adminDeleteSocialChannel(channelId)
            if (res.isSuccess) {
                _snackbarMessage.value = "Social channel deleted"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to delete social channel.", "ADMIN_DELETE_SOCIAL", isAdminAction = true)
            }
        }
    }

    fun adminToggleSocialChannel(channel: SocialChannel) {
        adminSaveSocialChannel(channel.copy(enabled = !channel.enabled))
    }

    fun adminMoveSocialChannel(channel: SocialChannel, up: Boolean) {
        val currentList = _socialChannels.value.sortedBy { it.displayOrder }
        val index = currentList.indexOfFirst { it.id == channel.id }
        if (index == -1) return
        val targetIndex = if (up) index - 1 else index + 1
        if (targetIndex in currentList.indices) {
            val other = currentList[targetIndex]
            adminSaveSocialChannel(channel.copy(displayOrder = other.displayOrder))
            adminSaveSocialChannel(other.copy(displayOrder = channel.displayOrder))
        }
    }

    fun adminSaveLegalPolicy(policy: LegalPolicy) {
        viewModelScope.launch {
            val res = repository.adminSaveLegalPolicy(policy)
            if (res.isSuccess) {
                _snackbarMessage.value = "Policy page saved successfully"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to save policy page.", "ADMIN_SAVE_POLICY", isAdminAction = true)
            }
        }
    }

    fun adminDeleteLegalPolicy(policyId: String) {
        viewModelScope.launch {
            val res = repository.adminDeleteLegalPolicy(policyId)
            if (res.isSuccess) {
                _snackbarMessage.value = "Policy page deleted"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to delete policy page.", "ADMIN_DELETE_POLICY", isAdminAction = true)
            }
        }
    }

    fun adminToggleLegalPolicy(policy: LegalPolicy) {
        adminSaveLegalPolicy(policy.copy(enabled = !policy.enabled))
    }

    fun adminMoveLegalPolicy(policy: LegalPolicy, up: Boolean) {
        val currentList = _legalPolicies.value.sortedBy { it.displayOrder }
        val index = currentList.indexOfFirst { it.id == policy.id }
        if (index == -1) return
        val targetIndex = if (up) index - 1 else index + 1
        if (targetIndex in currentList.indices) {
            val other = currentList[targetIndex]
            adminSaveLegalPolicy(policy.copy(displayOrder = other.displayOrder))
            adminSaveLegalPolicy(other.copy(displayOrder = policy.displayOrder))
        }
    }

    fun adminUpdateSupportTicket(ticketId: String, status: String, adminReply: String) {
        viewModelScope.launch {
            val res = repository.adminUpdateSupportTicketStatus(ticketId, status, adminReply)
            if (res.isSuccess) {
                _snackbarMessage.value = "Ticket updated ($status)"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to update support ticket.", "ADMIN_UPDATE_TICKET", isAdminAction = true)
            }
        }
    }

    // -------------------------------------------------------------
    // PROMO CODES & TELEGRAM PROMOTION
    // -------------------------------------------------------------
    private var isRedeemingPromoCode = false

    fun redeemPromoCode(code: String, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        val user = _currentUser.value ?: run {
            onDone(false, "Please sign in to redeem promo code.")
            return
        }
        val currentProfile = _userProfile.value
        if (currentProfile != null && currentProfile.isAccountBlocked) {
            handleAccountBlocked(buildBlockedStateFromProfile(currentProfile))
            onDone(false, "Your account has been blocked by Admin.")
            return
        }
        val cleanCode = code.trim().uppercase(java.util.Locale.US)
        if (cleanCode.isBlank()) {
            onDone(false, "Invalid Promo Code")
            return
        }
        if (isRedeemingPromoCode) return
        viewModelScope.launch {
            isRedeemingPromoCode = true
            _isLoading.value = true
            try {
                val res = repository.redeemPromoCode(user.uid, cleanCode)
                if (res.isSuccess) {
                    val result = res.getOrThrow()
                    try {
                        repository.refreshWallet(user.uid)?.let { _wallet.value = it }
                        val txs = repository.refreshTransactions(user.uid)
                        _transactions.value = txs.sortedWith(
                            compareByDescending<WalletTransaction> { it.createdAt?.seconds ?: 0L }
                                .thenByDescending { it.createdAt?.nanoseconds ?: 0 }
                        )
                    } catch (_: Exception) {
                        // Live snapshot listeners will also catch up
                    }
                    _isLoading.value = false
                    val formattedAmount = PromoCodeFormatUtils.formatAmount(result.amount)
                    val balanceLabel = result.balanceType.lowercase(java.util.Locale.US)
                        .replaceFirstChar { it.uppercase() }
                    val alert = TopCreditAlert(
                        title = "🎁 Promo Code Applied Successfully",
                        message = "₹$formattedAmount added to $balanceLabel Balance! (${result.code})",
                        amountText = "+₹$formattedAmount",
                        isPositive = true,
                        type = if (result.balanceType == "BONUS") "BONUS" else "DEPOSIT"
                    )
                    showTopAlert(alert)
                    NotificationHelper.sendBalanceCreditedNotification(
                        getApplication(),
                        alert.title,
                        "${alert.amountText} • ${alert.message}",
                        notifKey = "PROMO_${result.code}_${System.currentTimeMillis()}"
                    )
                    _snackbarMessage.value = "Promo Code Applied Successfully! ₹$formattedAmount credited."
                    onDone(true, "Promo Code Applied Successfully! Reward: ₹$formattedAmount (${result.balanceType})")
                } else {
                    _isLoading.value = false
                    val errorMsg = safeErrorMessage(res.exceptionOrNull(), "Server Temporarily Unavailable. Please try again.", "REDEEM_PROMO")
                    _snackbarMessage.value = errorMsg
                    onDone(false, errorMsg)
                }
            } catch (e: Exception) {
                _isLoading.value = false
                val err = safeErrorMessage(e, "Server Temporarily Unavailable. Please try again.", "REDEEM_PROMO")
                _snackbarMessage.value = err
                onDone(false, err)
            } finally {
                isRedeemingPromoCode = false
            }
        }
    }

    fun adminSavePromoCode(promo: PromoCode, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            _isLoading.value = true
            val res = repository.adminSavePromoCode(promo)
            _isLoading.value = false
            if (res.isSuccess) {
                _snackbarMessage.value = "Promo code '${promo.code}' saved successfully."
                onDone(true, "Saved")
            } else {
                val err = safeErrorMessage(res.exceptionOrNull(), "Failed to save promo code.", "ADMIN_SAVE_PROMO", isAdminAction = true)
                _snackbarMessage.value = err
                onDone(false, err)
            }
        }
    }

    fun adminDeletePromoCode(id: String, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            _isLoading.value = true
            val res = repository.adminDeletePromoCode(id)
            _isLoading.value = false
            if (res.isSuccess) {
                _snackbarMessage.value = "Promo code deleted."
                onDone(true, "Deleted")
            } else {
                val err = safeErrorMessage(res.exceptionOrNull(), "Failed to delete promo code.", "ADMIN_DELETE_PROMO", isAdminAction = true)
                _snackbarMessage.value = err
                onDone(false, err)
            }
        }
    }

    fun adminTogglePromoCode(id: String, enabled: Boolean) {
        viewModelScope.launch {
            val res = repository.adminTogglePromoCode(id, enabled)
            if (res.isSuccess) {
                _snackbarMessage.value = if (enabled) "Promo code enabled" else "Promo code disabled"
            } else {
                _snackbarMessage.value = safeErrorMessage(res.exceptionOrNull(), "Failed to update promo code.", "ADMIN_TOGGLE_PROMO", isAdminAction = true)
            }
        }
    }

    fun adminUpdateTelegramPromotion(
        channelName: String,
        channelLink: String,
        announcement: String,
        enabled: Boolean,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            _isLoading.value = true
            val res = repository.adminUpdateTelegramPromotion(channelName, channelLink, announcement, enabled)
            _isLoading.value = false
            if (res.isSuccess) {
                _snackbarMessage.value = "Telegram promotion settings updated."
                onDone(true, "Updated")
            } else {
                val err = safeErrorMessage(res.exceptionOrNull(), "Failed to update Telegram settings.", "ADMIN_UPDATE_TELEGRAM", isAdminAction = true)
                _snackbarMessage.value = err
                onDone(false, err)
            }
        }
    }

    // -------------------------------------------------------------
    // DPDP PRIVACY & DATA CONTROL ACTIONS
    // -------------------------------------------------------------
    fun updateOptionalConsents(
        marketingConsent: Boolean,
        notificationConsent: Boolean,
        onDone: (Boolean, String) -> Unit
    ) {
        if (_privacyActionLoading.value) return
        if (!networkMonitor.isOnline.value) {
            val msg = "You are offline. Connect to the internet and tap Retry."
            _privacyActionError.value = msg
            onDone(false, msg)
            return
        }
        viewModelScope.launch {
            _privacyActionLoading.value = true
            _privacyActionError.value = null
            val res = privacyRepository.updateOptionalConsents(
                marketingConsent = marketingConsent,
                notificationConsent = notificationConsent,
                existing = _consentRecord.value
            )
            _privacyActionLoading.value = false
            res.fold(
                onSuccess = {
                    val msg = if (!marketingConsent) {
                        "Consent updated. Promotional marketing consent withdrawn without affecting your account."
                    } else {
                        "Consent preferences saved."
                    }
                    _snackbarMessage.value = msg
                    onDone(true, msg)
                },
                onFailure = { err ->
                    val msg = safeErrorMessage(err, "Failed to update consent preferences. Please retry.", "UPDATE_CONSENTS")
                    _privacyActionError.value = msg
                    onDone(false, msg)
                }
            )
        }
    }

    fun saveNotificationPreferences(
        prefs: UserNotificationPreferences,
        onDone: (Boolean, String) -> Unit
    ) {
        if (_privacyActionLoading.value) return
        if (!networkMonitor.isOnline.value) {
            val msg = "You are offline. Connect to the internet and tap Retry."
            _privacyActionError.value = msg
            onDone(false, msg)
            return
        }
        viewModelScope.launch {
            _privacyActionLoading.value = true
            _privacyActionError.value = null
            val res = privacyRepository.saveNotificationPreferences(
                prefs = prefs.copy(securityNotifications = true),
                existingConsent = _consentRecord.value
            )
            _privacyActionLoading.value = false
            res.fold(
                onSuccess = {
                    val msg = "Notification preferences saved."
                    _snackbarMessage.value = msg
                    onDone(true, msg)
                },
                onFailure = { err ->
                    val msg = safeErrorMessage(err, "Failed to save notification preferences. Please retry.", "SAVE_NOTIF_PREFS")
                    _privacyActionError.value = msg
                    onDone(false, msg)
                }
            )
        }
    }

    fun submitDataAccessRequest(onDone: (Boolean, String) -> Unit) {
        if (_privacyActionLoading.value) return
        if (!networkMonitor.isOnline.value) {
            val msg = "You are offline. Connect to the internet and tap Retry."
            _privacyActionError.value = msg
            onDone(false, msg)
            return
        }
        viewModelScope.launch {
            _privacyActionLoading.value = true
            _privacyActionError.value = null
            val res = privacyRepository.submitDataAccessRequest()
            _privacyActionLoading.value = false
            res.fold(
                onSuccess = {
                    val msg = "Request submitted! Status: Pending."
                    _snackbarMessage.value = msg
                    onDone(true, msg)
                },
                onFailure = { err ->
                    val msg = safeErrorMessage(err, "Could not submit data request. Please retry.", "DATA_ACCESS_REQUEST")
                    _privacyActionError.value = msg
                    onDone(false, msg)
                }
            )
        }
    }

    fun submitDataCorrectionRequest(
        field: CorrectableProfileField,
        currentValue: String,
        requestedValue: String,
        reason: String,
        onDone: (Boolean, String) -> Unit
    ) {
        if (_privacyActionLoading.value) return
        if (!networkMonitor.isOnline.value) {
            val msg = "You are offline. Connect to the internet and tap Retry."
            _privacyActionError.value = msg
            onDone(false, msg)
            return
        }
        viewModelScope.launch {
            _privacyActionLoading.value = true
            _privacyActionError.value = null
            val res = privacyRepository.submitDataCorrectionRequest(
                field = field,
                currentValue = currentValue,
                requestedValue = requestedValue,
                reason = reason
            )
            _privacyActionLoading.value = false
            res.fold(
                onSuccess = {
                    val msg = "Correction request submitted for ${field.displayLabel}. Status: Pending."
                    _snackbarMessage.value = msg
                    onDone(true, msg)
                },
                onFailure = { err ->
                    val msg = safeErrorMessage(err, "Could not submit correction request. Please retry.", "DATA_CORRECTION_REQUEST")
                    _privacyActionError.value = msg
                    onDone(false, msg)
                }
            )
        }
    }

    fun submitAccountDeletionRequest(
        password: String,
        reason: String,
        onDone: (Boolean, String) -> Unit
    ) {
        if (_privacyActionLoading.value) return
        if (!networkMonitor.isOnline.value) {
            val msg = "You are offline. Connect to the internet and tap Retry."
            _privacyActionError.value = msg
            onDone(false, msg)
            return
        }
        viewModelScope.launch {
            _privacyActionLoading.value = true
            _privacyActionError.value = null

            // Mandatory real Firebase Auth re-authentication before queuing account deletion
            val reauthRes = authManager.reauthenticateWithPassword(password)
            if (reauthRes.isFailure) {
                _privacyActionLoading.value = false
                val msg = safeErrorMessage(
                    reauthRes.exceptionOrNull(),
                    "Password verification failed. Please enter your current account password.",
                    "REAUTH_ACCOUNT_DELETION"
                )
                _privacyActionError.value = msg
                onDone(false, msg)
                return@launch
            }

            val res = privacyRepository.submitAccountDeletionRequest(reason)
            _privacyActionLoading.value = false
            res.fold(
                onSuccess = {
                    val msg = "Account deletion request submitted (Status: Pending). You may sign out now."
                    _snackbarMessage.value = msg
                    onDone(true, msg)
                },
                onFailure = { err ->
                    val msg = safeErrorMessage(err, "Could not submit account deletion request. Please retry.", "ACCOUNT_DELETION_REQUEST")
                    _privacyActionError.value = msg
                    onDone(false, msg)
                }
            )
        }
    }

    override fun onCleared() {
        boundActivityRef?.clear()
        boundActivityRef = null
        interstitialAdController.clear()
        super.onCleared()
    }
}


