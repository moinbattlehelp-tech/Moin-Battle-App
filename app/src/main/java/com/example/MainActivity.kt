package com.example

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.MoinBattleBottomNav
import com.example.ui.components.MoinBattleHeader
import com.example.ui.components.NotificationCenterDialog
import com.example.ui.components.OnlineStatusBanner
import com.example.ui.screens.*
import com.example.ui.theme.*
import com.example.ui.viewmodel.AppStartupState
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.Screen
import com.example.ui.viewmodel.SupportChatViewModel
import com.example.util.NotificationHelper
import com.example.util.configureAppCheck

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private val chatViewModel: SupportChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.example.error.AppLogger.i("MOIN_STARTUP", "MainActivity.onCreate() started")
        try {
            configureAppCheck(this, intent)
        } catch (t: Throwable) {
            com.example.error.CrashReporter.recordNonFatal(
                throwable = t,
                screen = "MAIN_ACTIVITY",
                action = "APP_CHECK_INIT",
                context = applicationContext
            )
        }
        handleNotificationIntent(intent)
        enableEdgeToEdge()

        setContent {
            MoinBattleTheme {
                MainApp(viewModel = viewModel, chatViewModel = chatViewModel)
            }
        }
        com.example.error.AppLogger.i("MOIN_STARTUP", "MainActivity.onCreate() completed")
    }

    override fun onResume() {
        super.onResume()
        viewModel.bindActivity(this)
        viewModel.verifyActiveSessionNotBlocked()
    }

    override fun onDestroy() {
        viewModel.unbindActivity(this)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    private fun handleNotificationIntent(incomingIntent: Intent?) {
        if (incomingIntent == null) return
        try {
            val extras = incomingIntent.extras ?: return
            val rawTargetScreen = (
                incomingIntent.getStringExtra(NotificationHelper.EXTRA_TARGET_SCREEN)
                    ?: incomingIntent.getStringExtra("target_screen")
                    ?: incomingIntent.getStringExtra(NotificationHelper.EXTRA_LEGACY_NAVIGATE_TO)
                    ?: ""
                ).trim()
            val rawTargetId = (
                incomingIntent.getStringExtra(NotificationHelper.EXTRA_TARGET_ID)
                    ?: incomingIntent.getStringExtra("target_id")
                    ?: incomingIntent.getStringExtra("tournamentId")
                    ?: incomingIntent.getStringExtra("matchId")
                    ?: incomingIntent.getStringExtra(NotificationHelper.EXTRA_LEGACY_TOURNAMENT_ID)
                    ?: ""
                ).trim()
            val rawNotifType = (
                incomingIntent.getStringExtra(NotificationHelper.EXTRA_NOTIFICATION_TYPE)
                    ?: ""
                ).trim()
            val notifId = com.example.security.IntentSecuritySanitizer.sanitizeTargetId(
                incomingIntent.getStringExtra(NotificationHelper.EXTRA_NOTIFICATION_ID)
                    ?: incomingIntent.getStringExtra("google.message_id")
                    ?: ""
            )

            val targetScreen = com.example.security.IntentSecuritySanitizer.sanitizeTargetScreen(rawTargetScreen)
            val targetId = com.example.security.IntentSecuritySanitizer.sanitizeTargetId(rawTargetId)
            val notifType = com.example.security.IntentSecuritySanitizer.sanitizeNotificationType(rawNotifType)

            if (notifId.isNotEmpty()) {
                NotificationHelper.markNotificationDelivered(applicationContext, notifId)
            }

            if (targetScreen.isNotEmpty() || targetId.isNotEmpty() || notifType.isNotEmpty()) {
                viewModel.handleNotificationNavigation(
                    targetScreen = targetScreen,
                    targetId = targetId,
                    type = notifType
                )
                // Remove consumed navigation extras so configuration changes do not re-trigger navigation
                incomingIntent.removeExtra(NotificationHelper.EXTRA_TARGET_SCREEN)
                incomingIntent.removeExtra("target_screen")
                incomingIntent.removeExtra(NotificationHelper.EXTRA_LEGACY_NAVIGATE_TO)
                incomingIntent.removeExtra(NotificationHelper.EXTRA_TARGET_ID)
                incomingIntent.removeExtra("target_id")
                incomingIntent.removeExtra("tournamentId")
                incomingIntent.removeExtra("matchId")
                incomingIntent.removeExtra(NotificationHelper.EXTRA_LEGACY_TOURNAMENT_ID)
                incomingIntent.removeExtra(NotificationHelper.EXTRA_NOTIFICATION_TYPE)
            }
        } catch (t: Throwable) {
            com.example.error.CrashReporter.recordNonFatal(
                throwable = t,
                screen = "MAIN_ACTIVITY",
                action = "HANDLE_NOTIFICATION_INTENT",
                context = applicationContext
            )
        }
    }
}

@Composable
fun MainApp(viewModel: MainViewModel, chatViewModel: SupportChatViewModel) {
    val startupState by viewModel.startupState.collectAsStateWithLifecycle()
    val unexpectedError by viewModel.unexpectedErrorState.collectAsStateWithLifecycle()
    var showNotificationDialog by remember { mutableStateOf(false) }

    val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()
    val userProfile by viewModel.userProfile.collectAsStateWithLifecycle()
    val wallet by viewModel.wallet.collectAsStateWithLifecycle()
    val tournaments by viewModel.tournaments.collectAsStateWithLifecycle()
    val registrations by viewModel.userRegistrations.collectAsStateWithLifecycle()
    val transactions by viewModel.transactions.collectAsStateWithLifecycle()
    val userDeposits by viewModel.userDeposits.collectAsStateWithLifecycle()
    val paymentGatewayConfig by viewModel.paymentGatewayConfig.collectAsStateWithLifecycle()
    val isSwitchingGateway by viewModel.isSwitchingGateway.collectAsStateWithLifecycle()
    val appSettings by viewModel.appSettings.collectAsStateWithLifecycle()
    val consentRecord by viewModel.consentRecord.collectAsStateWithLifecycle()
    val notificationPreferences by viewModel.notificationPreferences.collectAsStateWithLifecycle()
    val userDataRequests by viewModel.userDataRequests.collectAsStateWithLifecycle()
    val privacyActionLoading by viewModel.privacyActionLoading.collectAsStateWithLifecycle()
    val privacyActionError by viewModel.privacyActionError.collectAsStateWithLifecycle()
    val unreadNotifications by viewModel.unreadNotifications.collectAsStateWithLifecycle()
    val announcements by viewModel.announcements.collectAsStateWithLifecycle()
    val activeSliders by viewModel.activeSliders.collectAsStateWithLifecycle()
    val adminSliders by viewModel.adminSliders.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val selectedMap by viewModel.selectedMap.collectAsStateWithLifecycle()
    val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val focusedMatchId by viewModel.focusedMatchId.collectAsStateWithLifecycle()
    val snackbarMsg by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val authFeedback by viewModel.authFeedback.collectAsStateWithLifecycle()
    val joiningTournamentId by viewModel.joiningTournamentId.collectAsStateWithLifecycle()
    val freeMatchAdJoinState by viewModel.freeMatchAdJoinState.collectAsStateWithLifecycle()
    val serverTimeSyncVersion by viewModel.serverTimeSyncVersion.collectAsStateWithLifecycle()

    val deposits by viewModel.allDeposits.collectAsStateWithLifecycle()
    val withdrawals by viewModel.allWithdrawals.collectAsStateWithLifecycle()
    val killProofs by viewModel.allKillProofs.collectAsStateWithLifecycle()
    val kycRecords by viewModel.allKyc.collectAsStateWithLifecycle()
    val allUsers by viewModel.allUsers.collectAsStateWithLifecycle()
    val blockedAccountState by viewModel.blockedAccountState.collectAsStateWithLifecycle()

    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val isRefreshingHomeMatches by viewModel.isRefreshingHomeMatches.collectAsStateWithLifecycle()
    val isRefreshingMyMatches by viewModel.isRefreshingMyMatches.collectAsStateWithLifecycle()
    val isRefreshingRanks by viewModel.isRefreshingRanks.collectAsStateWithLifecycle()
    val isRefreshingWallet by viewModel.isRefreshingWallet.collectAsStateWithLifecycle()
    val leaderboardPlayers by viewModel.leaderboardPlayers.collectAsStateWithLifecycle()
    val selectedLeaderboardFilter by viewModel.selectedLeaderboardFilter.collectAsStateWithLifecycle()
    val allVerifiedWinnings by viewModel.allVerifiedWinnings.collectAsStateWithLifecycle()
    val topCreditAlert by viewModel.topCreditAlert.collectAsStateWithLifecycle()
    val mySupportTickets by viewModel.mySupportTickets.collectAsStateWithLifecycle()
    val allSupportTickets by viewModel.allSupportTickets.collectAsStateWithLifecycle()
    val supportItems by viewModel.supportItems.collectAsStateWithLifecycle()
    val socialChannels by viewModel.socialChannels.collectAsStateWithLifecycle()
    val legalPolicies by viewModel.legalPolicies.collectAsStateWithLifecycle()
    val promoCodes by viewModel.allPromoCodes.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val textToolbar = androidx.compose.ui.platform.LocalTextToolbar.current

    LaunchedEffect(currentScreen, currentUser, showNotificationDialog) {
        textToolbar.hide()
        focusManager.clearFocus(force = true)
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(currentUser) {
        if (currentUser != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notifPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(snackbarMsg) {
        snackbarMsg?.let { rawMsg ->
            val safeText = com.example.error.ErrorSanitizer.sanitizeDisplayMessage(
                rawMessage = rawMsg,
                audience = if (viewModel.isAdmin && currentScreen is Screen.Admin) {
                    com.example.error.ErrorAudience.ADMIN
                } else {
                    com.example.error.ErrorAudience.USER
                }
            )
            snackbarHostState.showSnackbar(safeText)
            viewModel.clearSnackbar()
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) {
        val activity = context as? Activity
        val nav = com.example.security.IntentSecuritySanitizer.sanitizeTargetScreen(
            activity?.intent?.getStringExtra("NAVIGATE_TO")
        )
        if (nav == "HOME") {
            viewModel.navigateTo(Screen.Home)
        } else if (nav == "MATCHES" || nav == "MY_MATCHES") {
            viewModel.navigateTo(Screen.Matches)
        } else if (nav == "WALLET") {
            viewModel.navigateTo(Screen.Wallet)
        }
        activity?.intent?.removeExtra("NAVIGATE_TO")
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val activeUnexpectedError = unexpectedError
        if (activeUnexpectedError != null) {
            ProfessionalErrorScreen(
                errorRefId = activeUnexpectedError.refId,
                onTryAgain = { viewModel.retryAfterUnexpectedError() },
                onGoHome = { viewModel.recoverToHomeFromError() }
            )
        } else when (val state = startupState) {
            is AppStartupState.Loading -> {
                SplashScreen(statusText = state.stage)
            }
            is AppStartupState.NoInternet -> {
                OfflineConnectionScreen(
                    onRetry = { viewModel.startAppValidation(isManualRetry = true) }
                )
            }
            is AppStartupState.ServerError -> {
                ServerConnectionErrorScreen(
                    errorMessage = state.message,
                    onRetry = { viewModel.startAppValidation(isManualRetry = true) },
                    onGoHome = { viewModel.recoverToHomeFromError() }
                )
            }
            is AppStartupState.Ready -> {
                val activeBlockedState = blockedAccountState
                if (activeBlockedState != null) {
                    BlockedAccountScreen(
                        blockedState = activeBlockedState,
                        onBackToLogin = { viewModel.dismissBlockedAccountScreen() }
                    )
                } else if (currentUser == null) {
                    AuthScreen(
                        isLoading = isLoading,
                        authFeedback = authFeedback,
                        onRegisterClick = { ffName, ffUid, mobileNumber, email, password, referralCode ->
                            viewModel.registerWithEmail(ffName, ffUid, mobileNumber, email, password, referralCode)
                        },
                        onLoginClick = { email, password ->
                            viewModel.loginWithEmail(email, password)
                        },
                        onForgotPasswordClick = { email ->
                            viewModel.sendPasswordResetEmail(email)
                        },
                        onLookupReferralOwner = { code ->
                            viewModel.lookupReferralOwner(code)
                        },
                        onLookupReferralDetailed = { code ->
                            viewModel.lookupReferralOwnerDetailed(code)
                        },
                        onRegisterMarketingConsentSelected = { optIn ->
                            viewModel.setPendingRegistrationMarketingConsent(optIn)
                        },
                        supportEmail = appSettings.supportEmail,
                        onClearFeedback = { viewModel.clearAuthFeedback() }
                    )
                } else {
                    // Handle back button on sub-screens (PrivacyData manages its own BackHandler)
                    if (currentScreen !is Screen.Home && currentScreen !is Screen.PrivacyData) {
                        BackHandler {
                            viewModel.navigateTo(Screen.Home)
                        }
                    }

                    val isCurrentScreenRefreshing = when (currentScreen) {
                        is Screen.Home -> isRefreshingHomeMatches || isRefreshing
                        is Screen.Matches -> isRefreshingMyMatches || isRefreshing
                        is Screen.Leaderboard -> isRefreshingRanks || isRefreshing
                        else -> false
                    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            if (currentScreen !is Screen.Admin && currentScreen !is Screen.Rules && currentScreen !is Screen.SupportChat && currentScreen !is Screen.PrivacyData) {
                val liveBalance = wallet?.totalBalance ?: (userProfile?.effectiveBalance ?: 0.0)
                MoinBattleHeader(
                    appName = appSettings.appName,
                    isAdmin = viewModel.isAdmin,
                    walletBalance = liveBalance,
                    isLoading = isCurrentScreenRefreshing,
                    onWalletClick = { viewModel.navigateTo(Screen.Wallet) },
                    onAdminClick = { viewModel.navigateTo(Screen.Admin) },
                    onNotificationClick = {
                        showNotificationDialog = true
                    },
                    notificationCount = unreadNotifications.size
                )
            }
        },
        bottomBar = {
            if (currentScreen !is Screen.Admin && currentScreen !is Screen.SupportChat && currentScreen !is Screen.PrivacyData) {
                MoinBattleBottomNav(
                    currentScreen = currentScreen,
                    onNavigate = { viewModel.navigateTo(it) },
                    isLoading = isCurrentScreenRefreshing
                )
            }
        },
        snackbarHost = {}
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            OnlineStatusBanner(
                isOnline = isOnline,
                onRetry = { viewModel.refreshAllData() }
            )

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (currentScreen) {
                    is Screen.Home -> {
                        HomeScreen(
                            wallet = wallet,
                            tournaments = tournaments,
                            registrations = registrations,
                            verifiedWinnings = allVerifiedWinnings,
                            userProfile = userProfile,
                            announcements = announcements,
                            sliders = activeSliders,
                            selectedCategory = selectedCategory,
                            selectedMap = selectedMap,
                            appSettings = appSettings,
                            isRefreshing = isRefreshingHomeMatches || isRefreshing,
                            joiningTournamentId = joiningTournamentId,
                            freeMatchAdJoinState = freeMatchAdJoinState,
                            serverTimeSyncVersion = serverTimeSyncVersion,
                            onRefresh = { viewModel.refreshHomeMatches() },
                            onCategorySelect = { viewModel.setCategory(it) },
                            onMapSelect = { viewModel.setMap(it) },
                            onAddBalanceClick = { viewModel.navigateTo(Screen.Wallet) },
                            onWithdrawClick = { viewModel.navigateTo(Screen.Wallet) },
                            onLeaderboardClick = { viewModel.navigateTo(Screen.Leaderboard) },
                            onViewRulesClick = { viewModel.navigateTo(Screen.Rules) },
                            onSupportChatClick = { viewModel.navigateTo(Screen.SupportChat) },
                            onJoinTournament = { t, slot, ingameName, teamMembers ->
                                viewModel.joinTournament(t, slot, ingameName, teamMembers)
                            },
                            onRetryFreeMatchJoin = { t ->
                                viewModel.retryFreeMatchJoin(t)
                            }
                        )
                    }

                    is Screen.Matches -> {
                        MatchesScreen(
                            registrations = registrations,
                            tournaments = tournaments,
                            verifiedWinnings = allVerifiedWinnings,
                            isRefreshing = isRefreshingMyMatches || isRefreshing,
                            serverTimeSyncVersion = serverTimeSyncVersion,
                            focusedMatchId = focusedMatchId,
                            onClearFocusedMatch = { viewModel.clearFocusedMatch() },
                            onRefresh = { viewModel.refreshMyMatches() }
                        )
                    }

                    is Screen.Wallet -> {
                        WalletScreen(
                            wallet = wallet,
                            transactions = transactions,
                            userDeposits = userDeposits,
                            paymentGatewayConfig = paymentGatewayConfig,
                            appSettings = appSettings,
                            isRefreshing = false,
                            onRefresh = {},
                            onRefreshPaymentConfig = { viewModel.refreshPaymentGatewayConfig(forceServer = true) },
                            onSubmitManualUpiDeposit = { amt, utr, bytes, mime, clientReqId, onResult ->
                                viewModel.submitManualUpiDeposit(amt, utr, bytes, mime, clientReqId, onResult)
                            },
                            onCreateLumoupiOrder = { amt, clientReqId, onResult ->
                                viewModel.createLumoupiDepositOrder(amt, clientReqId, onResult)
                            },
                            onCheckLumoupiStatus = { orderId, onResult ->
                                viewModel.checkLumoupiPaymentStatus(orderId, onResult)
                            },
                            onSubmitWithdrawal = { amt, upi, holder, bank, ifsc, clientRequestId, onResult ->
                                viewModel.submitWithdrawal(amt, upi, holder, bank, ifsc, clientRequestId, onResult)
                            },
                            isTestUser = userProfile?.isTestAccount == true
                        )
                    }

                    is Screen.Leaderboard -> {
                        LeaderboardScreen(
                            userProfile = userProfile,
                            leaderboardPlayers = leaderboardPlayers,
                            selectedFilter = selectedLeaderboardFilter,
                            onFilterChange = { viewModel.setLeaderboardFilter(it) },
                            tournaments = tournaments,
                            isRefreshing = isRefreshingRanks || isRefreshing,
                            onRefresh = { viewModel.refreshLeaderboard() }
                        )
                    }

                    is Screen.Refer -> {
                        ReferScreen(
                            userProfile = userProfile,
                            appSettings = appSettings
                        )
                    }

                    is Screen.Profile -> {
                        ProfileScreen(
                            userProfile = userProfile,
                            appSettings = appSettings,
                            isAdmin = viewModel.isAdmin,
                            registrations = registrations,
                            matchResults = allVerifiedWinnings,
                            tournaments = tournaments,
                            supportTickets = mySupportTickets,
                            supportItems = supportItems,
                            socialChannels = socialChannels,
                            legalPolicies = legalPolicies,
                            isRefreshing = false,
                            onRefresh = {},
                            onUploadProfilePicture = { bytes, cb ->
                                viewModel.uploadAndSaveProfilePicture(bytes, cb)
                            },
                            onUpdateFreeFireName = { name, cb ->
                                viewModel.updateFreeFireName(name, cb)
                            },
                            onSubmitSupportTicket = { cat, sub, msg -> viewModel.submitSupportTicket(cat, sub, msg) },
                            observeSupportTicketMessages = { ticketId -> viewModel.observeSupportTicketMessages(ticketId) },
                            onSendSupportTicketMessage = { ticketId, msg, cb ->
                                viewModel.sendSupportTicketMessage(ticketId, msg, isAdminSender = false, onDone = cb)
                            },
                            onAdminClick = { viewModel.navigateTo(Screen.Admin) },
                            onSupportChatClick = { viewModel.navigateTo(Screen.SupportChat) },
                            onPrivacyDataClick = { viewModel.navigateTo(Screen.PrivacyData) },
                            onRedeemPromoCode = { code, cb -> viewModel.redeemPromoCode(code, cb) },
                            onSignOut = { viewModel.signOut() }
                        )
                    }

                    is Screen.PrivacyData -> {
                        PrivacyDataScreen(
                            userProfile = userProfile,
                            wallet = wallet,
                            registrationsCount = registrations.size,
                            appSettings = appSettings,
                            consentRecord = consentRecord,
                            notificationPreferences = notificationPreferences,
                            dataRequests = userDataRequests,
                            isActionLoading = privacyActionLoading,
                            actionError = privacyActionError,
                            isOnline = isOnline,
                            onBackClick = { viewModel.navigateTo(Screen.Profile) },
                            onSupportChatClick = { viewModel.navigateTo(Screen.SupportChat) },
                            onSignOutNow = { viewModel.signOutAndClearLocalData() },
                            onClearError = { viewModel.clearPrivacyActionError() },
                            onUpdateConsent = { marketing, notifications, cb ->
                                viewModel.updateOptionalConsents(marketing, notifications, cb)
                            },
                            onSaveNotificationPreferences = { prefs, cb ->
                                viewModel.saveNotificationPreferences(prefs, cb)
                            },
                            onSubmitDataAccessRequest = { cb ->
                                viewModel.submitDataAccessRequest(cb)
                            },
                            onSubmitDataCorrectionRequest = { field, currentVal, newVal, reason, cb ->
                                viewModel.submitDataCorrectionRequest(field, currentVal, newVal, reason, cb)
                            },
                            onSubmitAccountDeletionRequest = { password, reason, cb ->
                                viewModel.submitAccountDeletionRequest(password, reason, cb)
                            }
                        )
                    }

                    is Screen.Rules -> {
                        RulesScreen(
                            onBackClick = { viewModel.navigateTo(Screen.Home) },
                            onContactSupportClick = { viewModel.navigateTo(Screen.SupportChat) }
                        )
                    }

                is Screen.SupportChat -> {
                    SupportChatScreen(
                        chatViewModel = chatViewModel,
                        onBackClick = { viewModel.navigateTo(Screen.Home) }
                    )
                }

                is Screen.Admin -> {
                    if (!viewModel.isAdmin) {
                        LaunchedEffect(Unit) { viewModel.navigateTo(Screen.Home) }
                    } else {
                    AdminScreen(
                        tournaments = tournaments,
                        deposits = deposits,
                        withdrawals = withdrawals,
                        killProofs = killProofs,
                        kycRecords = kycRecords,
                        supportTickets = allSupportTickets,
                        supportItems = supportItems,
                        socialChannels = socialChannels,
                        legalPolicies = legalPolicies,
                        promoCodes = promoCodes,
                        sliders = adminSliders,
                        appSettings = appSettings,
                        paymentGatewayConfig = paymentGatewayConfig,
                        isSwitchingGateway = isSwitchingGateway,
                        users = allUsers,
                        onBlockUser = { target, reason -> viewModel.adminBlockUser(target, reason) },
                        onUnblockUser = { target -> viewModel.adminUnblockUser(target) },
                        onSetUserAccountType = { target, isTest -> viewModel.adminSetUserAccountType(target, isTest) },
                        onBackToUser = { viewModel.navigateTo(Screen.Home) },
                        onApproveDeposit = { viewModel.adminApproveDeposit(it) },
                        onRejectDeposit = { dep, reason -> viewModel.adminRejectDeposit(dep, reason) },
                        onApproveWithdrawal = { w, ref -> viewModel.adminApproveWithdrawal(w, ref) },
                        onRejectWithdrawal = { w, reason -> viewModel.adminRejectWithdrawal(w, reason) },
                        onMarkWithdrawalProcessing = { w -> viewModel.adminMarkWithdrawalProcessing(w) },
                        onApproveKillProof = { p, kills, reward -> viewModel.adminApproveKillProof(p, kills, reward) },
                        onCreateTournament = { newT -> viewModel.adminCreateTournament(newT) {} },
                        onUpdateTournamentPrizes = { tId, fee, pool, perKill, booyah, booyahEnabled ->
                            viewModel.adminUpdateTournamentPrizes(tId, fee, pool, perKill, booyah, booyahEnabled)
                        },
                        onReleaseRoom = { tId, roomId, pass -> viewModel.adminReleaseRoom(tId, roomId, pass) {} },
                        onCompleteTournament = { tId -> viewModel.adminCompleteTournament(tId) },
                        onDeclareResults = { t, res -> viewModel.adminDeclareTournamentResults(t, res) },
                        onCancelTournament = { t -> viewModel.adminCancelTournamentAndRefund(t) },
                        onReplySupportTicket = { ticketId, reply -> viewModel.adminReplySupportTicket(ticketId, reply) },
                        onUpdateSupportTicket = { ticketId, status, reply -> viewModel.adminUpdateSupportTicket(ticketId, status, reply) },
                        observeSupportTicketMessages = { ticketId -> viewModel.observeSupportTicketMessages(ticketId) },
                        onSendAdminSupportTicketMessage = { ticketId, msg, cb ->
                            viewModel.sendSupportTicketMessage(ticketId, msg, isAdminSender = true, onDone = cb)
                        },
                        onSaveSupportItem = { viewModel.adminSaveSupportItem(it) },
                        onDeleteSupportItem = { viewModel.adminDeleteSupportItem(it) },
                        onToggleSupportItem = { viewModel.adminToggleSupportItem(it) },
                        onMoveSupportItem = { item, up -> viewModel.adminMoveSupportItem(item, up) },
                        onSaveSocialChannel = { viewModel.adminSaveSocialChannel(it) },
                        onDeleteSocialChannel = { viewModel.adminDeleteSocialChannel(it) },
                        onToggleSocialChannel = { viewModel.adminToggleSocialChannel(it) },
                        onMoveSocialChannel = { item, up -> viewModel.adminMoveSocialChannel(item, up) },
                        onSaveLegalPolicy = { viewModel.adminSaveLegalPolicy(it) },
                        onDeleteLegalPolicy = { viewModel.adminDeleteLegalPolicy(it) },
                        onToggleLegalPolicy = { viewModel.adminToggleLegalPolicy(it) },
                        onMoveLegalPolicy = { item, up -> viewModel.adminMoveLegalPolicy(item, up) },
                        onSavePromoCode = { viewModel.adminSavePromoCode(it) },
                        onDeletePromoCode = { viewModel.adminDeletePromoCode(it) },
                        onTogglePromoCode = { id, en -> viewModel.adminTogglePromoCode(id, en) },
                        onUploadAndSaveSlider = { sliderId, bytes, existingUrl, title, subtitle, isActive, sortOrder, cb ->
                            viewModel.adminUploadAndSaveSlider(
                                sliderId = sliderId,
                                imageBytes = bytes,
                                existingImageUrl = existingUrl,
                                title = title,
                                subtitle = subtitle,
                                isActive = isActive,
                                sortOrder = sortOrder,
                                onResult = cb
                            )
                        },
                        onToggleSliderActive = { slider -> viewModel.adminToggleSliderActive(slider) },
                        onDeleteSlider = { sliderId -> viewModel.adminDeleteSlider(sliderId) },
                        onUpdateTelegramPromotion = { name, link, ann, en -> viewModel.adminUpdateTelegramPromotion(name, link, ann, en) },
                        onUpdateAnnouncement = { msg -> viewModel.adminUpdateAnnouncement(msg) },
                        onSendBroadcastNotification = { title, msg -> viewModel.adminSendBroadcastNotification(title, msg) },
                        onSetActivePaymentGateway = { target -> viewModel.adminSetActivePaymentGateway(target) },
                        onSaveManualUpiSettings = { settings -> viewModel.updateManualUpiSettings(settings) },
                        onSaveGatewayConfig = { gw, mode, enabled, min, max, pub, sec, whSec, inst, createEp, statusEp, cb ->
                            viewModel.adminSaveGatewayConfig(
                                gateway = gw,
                                mode = mode,
                                enabled = enabled,
                                minimumAmount = min,
                                maximumAmount = max,
                                publicKeyOrId = pub,
                                secretKey = sec,
                                webhookSecret = whSec,
                                instructions = inst,
                                createOrderEndpoint = createEp,
                                statusEndpoint = statusEp,
                                onResult = cb
                            )
                        },
                        onTestGatewayConnection = { gw, mode, pub, sec, createEp, cb ->
                            viewModel.adminTestGatewayConnection(
                                gateway = gw,
                                mode = mode,
                                publicKeyOrId = pub,
                                secretKey = sec,
                                createOrderEndpoint = createEp,
                                onResult = cb
                            )
                        },
                        onSaveSettings = { s -> viewModel.adminSaveSettings(s) {} }
                    )
                    }
                }
            }
        }
    }
}

    // In-App Notifications Dialog (Moin Battle Vibrant Esports Theme)
    if (showNotificationDialog) {
        NotificationCenterDialog(
            unreadNotifications = unreadNotifications,
            onMarkDisplayedRead = { displayedUnread ->
                viewModel.markDisplayedNotificationsAsRead(displayedUnread)
            },
            onNotificationClick = { n ->
                showNotificationDialog = false
                viewModel.handleNotificationNavigation(
                    targetScreen = n.targetScreen,
                    targetId = n.targetId,
                    type = n.type
                )
            },
            onDismiss = {
                showNotificationDialog = false
            }
        )
    }
                }
            }
        }

        // Floating Animated Top Balance / Alert Banner (2.5 - 3 seconds)
        AnimatedVisibility(
            visible = topCreditAlert != null,
            enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .zIndex(99f)
        ) {
            topCreditAlert?.let { alert ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { viewModel.dismissTopAlert() },
                    color = DarkSurface,
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, NeonGreen),
                    shadowElevation = 10.dp
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(NeonGreen.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = when (alert.type) {
                                    "ROOM" -> Icons.Default.SportsEsports
                                    "BROADCAST" -> Icons.Default.Campaign
                                    else -> Icons.Default.AccountBalanceWallet
                                },
                                contentDescription = null,
                                tint = NeonGreen,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(alert.title, fontWeight = FontWeight.Black, fontSize = 13.sp, color = TextPrimary)
                            Text(alert.message, fontSize = 11.sp, color = com.example.ui.theme.TextSecondary, maxLines = 2)
                        }
                        Text(alert.amountText, fontWeight = FontWeight.Black, fontSize = 14.sp, color = NeonGreen)
                    }
                }
            }
        }

        // Top-positioned notification banner for all settings, updates & actions
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 10.dp, start = 16.dp, end = 16.dp)
                .zIndex(999f)
        ) { data ->
            Card(
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, NeonGreen),
                shape = RoundedCornerShape(12.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("top_notification_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = NeonGreen,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = data.visuals.message,
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

