package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.PrivacyConstants
import com.example.data.model.PrivacyPolicyContent
import com.example.data.repository.AuthErrorField
import com.example.data.repository.AuthTabTarget
import com.example.data.repository.AuthValidation
import com.example.data.repository.ReferralLookupResult
import com.example.ui.theme.*
import com.example.ui.viewmodel.AuthFeedbackState
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

private enum class AuthTab(val label: String) {
    REGISTER("REGISTER"),
    LOGIN("LOG IN")
}

@Composable
fun AuthScreen(
    isLoading: Boolean,
    authFeedback: AuthFeedbackState,
    onRegisterClick: (
        ffName: String,
        ffUid: String,
        mobileNumber: String,
        email: String,
        password: String,
        referralCode: String
    ) -> Unit,
    onLoginClick: (email: String, password: String) -> Unit,
    onForgotPasswordClick: (email: String) -> Unit,
    onLookupReferralOwner: (suspend (String) -> String?)? = null,
    onLookupReferralDetailed: (suspend (String) -> ReferralLookupResult)? = null,
    onRegisterMarketingConsentSelected: (Boolean) -> Unit = {},
    supportEmail: String = PrivacyConstants.DEFAULT_GRIEVANCE_EMAIL,
    onClearFeedback: () -> Unit
) {
    val scrollState = rememberScrollState()
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()
    var selectedTab by remember { mutableStateOf(AuthTab.REGISTER) }
    var lastSubmitTimestampMs by remember { mutableLongStateOf(0L) }

    // Register form fields (no Mobile OTP)
    var regFfName by remember { mutableStateOf("") }
    var regFfUid by remember { mutableStateOf("") }
    var regMobile by remember { mutableStateOf("") }
    var regEmail by remember { mutableStateOf("") }
    var regPassword by remember { mutableStateOf("") }
    var showRegPassword by remember { mutableStateOf(false) }
    var regReferralCode by remember { mutableStateOf("") }
    var isReferralApplied by remember { mutableStateOf(false) }
    var appliedReferralOwnerName by remember { mutableStateOf<String?>(null) }
    var isCheckingReferral by remember { mutableStateOf(false) }
    var localTopActivityInfo by remember { mutableStateOf<String?>(null) }
    var agreedTo18Plus by remember { mutableStateOf(false) }
    // Optional promotional/marketing consent MUST NEVER be pre-selected
    var optionalMarketingConsent by remember { mutableStateOf(false) }

    // Login form fields
    var loginEmail by remember { mutableStateOf("") }
    var loginPassword by remember { mutableStateOf("") }
    var showLoginPassword by remember { mutableStateOf(false) }

    // Inline field-level validation errors
    var localFfNameError by remember { mutableStateOf<String?>(null) }
    var localFfUidError by remember { mutableStateOf<String?>(null) }
    var localMobileError by remember { mutableStateOf<String?>(null) }
    var localEmailError by remember { mutableStateOf<String?>(null) }
    var localPasswordError by remember { mutableStateOf<String?>(null) }
    var localReferralError by remember { mutableStateOf<String?>(null) }
    var localTermsError by remember { mutableStateOf<String?>(null) }

    var showForgotDialog by remember { mutableStateOf(false) }
    var showPrivacyNoticeDialog by remember { mutableStateOf(false) }

    fun clearLocalErrors() {
        localFfNameError = null
        localFfUidError = null
        localMobileError = null
        localEmailError = null
        localPasswordError = null
        localReferralError = null
        localTermsError = null
    }

    val latestLookupReferralOwner by rememberUpdatedState(onLookupReferralOwner)
    val latestLookupReferralDetailed by rememberUpdatedState(onLookupReferralDetailed)

    // Automatic live lookup of referral code owner name once full referral code is entered
    LaunchedEffect(regReferralCode) {
        val clean = AuthValidation.sanitizeReferralCode(regReferralCode)
        val hasLookup = latestLookupReferralDetailed != null || latestLookupReferralOwner != null
        if (AuthValidation.isCompleteReferralCode(clean) && hasLookup && !isReferralApplied) {
            kotlinx.coroutines.delay(350L)
            if (AuthValidation.sanitizeReferralCode(regReferralCode) != clean) return@LaunchedEffect
            isCheckingReferral = true
            val lookupResult = try {
                val detailed = latestLookupReferralDetailed
                if (detailed != null) {
                    detailed(clean)
                } else {
                    val owner = latestLookupReferralOwner?.invoke(clean)
                    if (!owner.isNullOrBlank()) ReferralLookupResult.Valid(owner.trim()) else ReferralLookupResult.Invalid
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                ReferralLookupResult.Unavailable("Pre-login lookup unavailable")
            } finally {
                isCheckingReferral = false
            }
            if (AuthValidation.sanitizeReferralCode(regReferralCode) == clean) {
                when (lookupResult) {
                    is ReferralLookupResult.Valid -> {
                        isReferralApplied = true
                        appliedReferralOwnerName = lookupResult.ownerName.trim()
                        localReferralError = null
                        localTopActivityInfo = "Referral code applied! Code by ${lookupResult.ownerName.trim()}"
                    }
                    is ReferralLookupResult.Invalid -> {
                        isReferralApplied = false
                        appliedReferralOwnerName = null
                        localTopActivityInfo = null
                        localReferralError = "Invalid referral code. Please check and enter a valid code."
                    }
                    is ReferralLookupResult.Unavailable -> {
                        isReferralApplied = false
                        appliedReferralOwnerName = null
                        localTopActivityInfo = null
                        if (!lookupResult.isPermissionDenied) {
                            localReferralError = "Unable to verify referral code right now. Please check your internet connection and try again."
                        }
                    }
                }
            }
        }
    }

    fun canDispatchSubmit(): Boolean {
        if (isLoading) return false
        val now = System.currentTimeMillis()
        if (now - lastSubmitTimestampMs < 500L) return false
        lastSubmitTimestampMs = now
        return true
    }

    // Automatically redirect between REGISTER and LOG IN tabs and preserve entered Gmail
    LaunchedEffect(authFeedback.redirectToTab, authFeedback.prefillEmail, authFeedback.errorMessage) {
        when (authFeedback.redirectToTab) {
            AuthTabTarget.LOGIN -> {
                clearLocalErrors()
                authFeedback.prefillEmail?.takeIf { it.isNotBlank() }?.let { email ->
                    loginEmail = email
                }
                selectedTab = AuthTab.LOGIN
            }
            AuthTabTarget.REGISTER -> {
                clearLocalErrors()
                authFeedback.prefillEmail?.takeIf { it.isNotBlank() }?.let { email ->
                    regEmail = email
                }
                selectedTab = AuthTab.REGISTER
            }
            AuthTabTarget.NONE -> Unit
        }
    }

    val textToolbar = androidx.compose.ui.platform.LocalTextToolbar.current

    LaunchedEffect(selectedTab, showForgotDialog) {
        textToolbar.hide()
        focusManager.clearFocus(force = true)
    }

    LaunchedEffect(selectedTab) {
        scrollState.scrollTo(0)
    }

    val isRedirectNotice = authFeedback.redirectToTab != AuthTabTarget.NONE
    val ffNameError = localFfNameError
    val ffUidError = localFfUidError
    val mobileError = localMobileError
    val emailError = localEmailError
    val passwordError = localPasswordError
    val referralError = localReferralError

    // Display ALL reset password, login, register, and referral activity notices ABOVE "MOIN BATTLE"
    val topBannerError = authFeedback.errorMessage?.takeIf { it.isNotBlank() }
    val activeInfo = authFeedback.infoMessage?.takeIf { it.isNotBlank() }
        ?: localTopActivityInfo?.takeIf { it.isNotBlank() }

    LaunchedEffect(activeInfo, topBannerError) {
        if (activeInfo != null || topBannerError != null) {
            try {
                scrollState.animateScrollTo(0)
            } catch (_: Throwable) {}
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(DarkSurface, ObsidianBg, ObsidianBg)
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        val viewportHeight = maxHeight
        val isCompactHeight = viewportHeight < 680.dp
        val fieldGap = if (isCompactHeight) 8.dp else 10.dp
        val cardVerticalPad = if (isCompactHeight) 12.dp else 15.dp
        val headerToTabsGap = if (isCompactHeight) 12.dp else 16.dp
        val tabsToCardGap = if (isCompactHeight) 10.dp else 12.dp
        val cardToPolicyGap = if (isCompactHeight) 10.dp else 14.dp

        // Vertically centered & balanced middle container that smoothly scrolls when keyboard opens
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .heightIn(min = viewportHeight)
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .testTag("auth_scrollable_container"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 480.dp)
                    .testTag("auth_centered_content"),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 0. Activity / Status Banners ABOVE "MOIN BATTLE" Brand Header
                if (activeInfo != null) {
                    Surface(
                        color = NeonGreen.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, NeonGreen.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                            .testTag("auth_info_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.MarkEmailRead,
                                contentDescription = "Authentication info",
                                tint = NeonGreen,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = activeInfo,
                                color = TextPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 17.sp
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (topBannerError != null) {
                    Surface(
                        color = CrimsonRed.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, CrimsonRed.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                            .testTag("auth_error_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = "Authentication error",
                                tint = CrimsonRed,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = topBannerError,
                                color = Color(0xFFFCA5A5),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 17.sp
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                // 1. Logo/Header (Compact MOIN BATTLE Esports Brand Header)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .testTag("auth_brand_header"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(NeonGreen, ElectricCyan)))
                            .padding(1.5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.app_logo),
                            contentDescription = "MOIN BATTLE Logo",
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(8.5.dp))
                                .background(ObsidianBg)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "MOIN BATTLE",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.4.sp,
                            color = TextPrimary,
                            lineHeight = 21.sp
                        )
                        Text(
                            text = "FREE FIRE ESPORTS ARENA",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.2.sp,
                            color = NeonGreen,
                            lineHeight = 12.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(headerToTabsGap))

                // 2. Always-visible 2-Tab Bar: REGISTER and LOG IN
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DarkSurface)
                        .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AuthTab.entries.forEach { tab ->
                        val isSelected = selectedTab == tab
                        val tag = if (tab == AuthTab.REGISTER) "auth_tab_register" else "auth_tab_login"
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isSelected) {
                                        Brush.horizontalGradient(listOf(NeonGreen, NeonGreenGlow))
                                    } else {
                                        Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                                    }
                                )
                                .border(
                                    width = if (isSelected) 1.dp else 0.dp,
                                    color = if (isSelected) NeonGreenGlow else Color.Transparent,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable(enabled = !isLoading) {
                                    if (selectedTab == AuthTab.REGISTER && regEmail.isNotBlank() && loginEmail.isBlank()) {
                                        loginEmail = regEmail
                                    } else if (selectedTab == AuthTab.LOGIN && loginEmail.isNotBlank() && regEmail.isBlank()) {
                                        regEmail = loginEmail
                                    }
                                    selectedTab = tab
                                    clearLocalErrors()
                                    localTopActivityInfo = null
                                    onClearFeedback()
                                }
                                .testTag(tag),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tab.label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 1.sp,
                                color = if (isSelected) ObsidianBg else TextSecondary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(tabsToCardGap))

                // 3. Registration / Login Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardSurface)
                        .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                        .testTag("auth_form_card")
                ) {
                    // Home screen NeonGreen-to-ElectricCyan top accent stripe
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .background(Brush.horizontalGradient(listOf(NeonGreen, ElectricCyan, NeonGreen)))
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = cardVerticalPad),
                        verticalArrangement = Arrangement.spacedBy(fieldGap)
                    ) {
                        if (selectedTab == AuthTab.REGISTER) {
                            val moveNext = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) })

                            // 1. FF Name
                            CompactAuthField(
                                value = regFfName,
                                onValueChange = {
                                    regFfName = it.take(30)
                                    localFfNameError = null
                                    if (authFeedback.errorField == AuthErrorField.FF_NAME) onClearFeedback()
                                },
                                placeholder = "FF Name",
                                leadingIcon = Icons.Default.SportsEsports,
                                errorText = ffNameError,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Words,
                                    imeAction = ImeAction.Next
                                ),
                                keyboardActions = moveNext,
                                enabled = !isLoading,
                                testTag = "register_ff_name_input"
                            )

                            // 2. FF UID
                            CompactAuthField(
                                value = regFfUid,
                                onValueChange = { input ->
                                    regFfUid = input.filter { it.isDigit() }.take(13)
                                    localFfUidError = null
                                    if (authFeedback.errorField == AuthErrorField.FF_UID) onClearFeedback()
                                },
                                placeholder = "FF UID",
                                leadingIcon = Icons.Default.Badge,
                                errorText = ffUidError,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Next
                                ),
                                keyboardActions = moveNext,
                                enabled = !isLoading,
                                testTag = "register_ff_uid_input"
                            )

                            // 3. Mobile Number (no OTP)
                            CompactAuthField(
                                value = regMobile,
                                onValueChange = { input ->
                                    regMobile = AuthValidation.sanitizeMobileInput(input)
                                    localMobileError = null
                                    if (authFeedback.errorField == AuthErrorField.MOBILE_NUMBER) onClearFeedback()
                                },
                                placeholder = "Mobile Number",
                                leadingIcon = Icons.Default.Phone,
                                errorText = mobileError,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Phone,
                                    imeAction = ImeAction.Next
                                ),
                                keyboardActions = moveNext,
                                enabled = !isLoading,
                                testTag = "register_mobile_input"
                            )

                            // 4. Gmail Address
                            CompactAuthField(
                                value = regEmail,
                                onValueChange = {
                                    regEmail = it.trim()
                                    localEmailError = null
                                    if (authFeedback.errorField == AuthErrorField.EMAIL || isRedirectNotice) {
                                        onClearFeedback()
                                    }
                                },
                                placeholder = "Gmail Address",
                                leadingIcon = Icons.Default.Email,
                                errorText = emailError,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Email,
                                    imeAction = ImeAction.Next
                                ),
                                keyboardActions = moveNext,
                                enabled = !isLoading,
                                testTag = "register_email_input"
                            )

                            // 5. New Password (minimum 6 characters, Show/Hide eye toggle)
                            CompactAuthPasswordField(
                                value = regPassword,
                                onValueChange = {
                                    regPassword = it
                                    localPasswordError = null
                                    if (authFeedback.errorField == AuthErrorField.PASSWORD) onClearFeedback()
                                },
                                placeholder = "New Password",
                                errorText = passwordError,
                                visible = showRegPassword,
                                onToggleVisibility = { showRegPassword = !showRegPassword },
                                imeAction = ImeAction.Next,
                                keyboardActions = moveNext,
                                enabled = !isLoading,
                                fieldTag = "register_password_input",
                                toggleTag = "register_password_toggle"
                            )

                            // 6. Referral Code (Optional) + Apply button + Automatic Owner Name Display
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    CompactAuthField(
                                        value = regReferralCode,
                                        onValueChange = { input ->
                                            regReferralCode = AuthValidation.sanitizeReferralCode(input)
                                            isReferralApplied = false
                                            appliedReferralOwnerName = null
                                            localReferralError = null
                                            localTopActivityInfo = null
                                            if (authFeedback.errorField == AuthErrorField.REFERRAL_CODE) onClearFeedback()
                                        },
                                        placeholder = "Referral Code (Optional)",
                                        leadingIcon = Icons.Default.CardGiftcard,
                                        errorText = referralError,
                                        keyboardOptions = KeyboardOptions(
                                            capitalization = KeyboardCapitalization.Characters,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                        enabled = !isLoading,
                                        testTag = "register_referral_input",
                                        modifier = Modifier.weight(1f)
                                    )

                                    val isReferralCodeComplete = AuthValidation.isCompleteReferralCode(regReferralCode)
                                    val canApplyReferral = !isLoading && !isCheckingReferral && isReferralCodeComplete

                                    OutlinedButton(
                                        onClick = {
                                            focusManager.clearFocus()
                                            val clean = AuthValidation.sanitizeReferralCode(regReferralCode)
                                            regReferralCode = clean
                                            if (!AuthValidation.isCompleteReferralCode(clean)) {
                                                localReferralError = "Please enter the full referral code to apply."
                                                isReferralApplied = false
                                                appliedReferralOwnerName = null
                                                localTopActivityInfo = null
                                            } else {
                                                val err = AuthValidation.validateOptionalReferralCode(clean)
                                                if (err != null) {
                                                    localReferralError = err
                                                    isReferralApplied = false
                                                    appliedReferralOwnerName = null
                                                    localTopActivityInfo = null
                                                } else if (onLookupReferralDetailed != null || onLookupReferralOwner != null) {
                                                    localReferralError = null
                                                    isReferralApplied = false
                                                    appliedReferralOwnerName = null
                                                    localTopActivityInfo = null
                                                    isCheckingReferral = true
                                                    if (authFeedback.errorField == AuthErrorField.REFERRAL_CODE) {
                                                        onClearFeedback()
                                                    }
                                                    coroutineScope.launch {
                                                        val lookupResult = try {
                                                            val detailed = latestLookupReferralDetailed
                                                            if (detailed != null) {
                                                                detailed(clean)
                                                            } else {
                                                                val owner = latestLookupReferralOwner?.invoke(clean)
                                                                if (!owner.isNullOrBlank()) {
                                                                    ReferralLookupResult.Valid(owner.trim())
                                                                } else {
                                                                    ReferralLookupResult.Invalid
                                                                }
                                                            }
                                                        } catch (e: kotlinx.coroutines.CancellationException) {
                                                            throw e
                                                        } catch (_: Throwable) {
                                                            ReferralLookupResult.Unavailable("Pre-login lookup unavailable")
                                                        } finally {
                                                            isCheckingReferral = false
                                                        }
                                                        if (AuthValidation.sanitizeReferralCode(regReferralCode) != clean) return@launch
                                                        when (lookupResult) {
                                                            is ReferralLookupResult.Valid -> {
                                                                isReferralApplied = true
                                                                appliedReferralOwnerName = lookupResult.ownerName.trim()
                                                                localReferralError = null
                                                                localTopActivityInfo = "Referral code applied! Code by ${lookupResult.ownerName.trim()}"
                                                            }
                                                            is ReferralLookupResult.Unavailable -> {
                                                                isReferralApplied = false
                                                                appliedReferralOwnerName = null
                                                                localTopActivityInfo = null
                                                                localReferralError = if (lookupResult.isPermissionDenied) {
                                                                    "Tap REGISTER NOW to verify this referral code after sign-in."
                                                                } else {
                                                                    "Unable to verify referral code right now. Please check your internet connection and try again."
                                                                }
                                                            }
                                                            is ReferralLookupResult.Invalid -> {
                                                                isReferralApplied = false
                                                                appliedReferralOwnerName = null
                                                                localTopActivityInfo = null
                                                                localReferralError = "Invalid referral code. Please check and try again."
                                                            }
                                                        }
                                                    }
                                                } else {
                                                    isReferralApplied = true
                                                    appliedReferralOwnerName = null
                                                    localReferralError = null
                                                    localTopActivityInfo = "Referral code applied!"
                                                }
                                            }
                                        },
                                        enabled = canApplyReferral,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            when {
                                                isReferralApplied -> NeonGreen
                                                canApplyReferral -> ElectricCyan.copy(alpha = 0.75f)
                                                else -> ElectricCyan.copy(alpha = 0.25f)
                                            }
                                        ),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = if (isReferralApplied) {
                                                NeonGreen.copy(alpha = 0.16f)
                                            } else {
                                                DarkSurface
                                            },
                                            contentColor = if (isReferralApplied) NeonGreen else ElectricCyan,
                                            disabledContainerColor = DarkSurface.copy(alpha = 0.55f),
                                            disabledContentColor = TextSecondary.copy(alpha = 0.45f)
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("register_apply_referral_button")
                                    ) {
                                        if (isCheckingReferral) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                color = ElectricCyan,
                                                strokeWidth = 2.dp
                                            )
                                        } else if (isReferralApplied) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = "Referral Applied",
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "APPLIED",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Black,
                                                letterSpacing = 0.6.sp
                                            )
                                        } else {
                                            Text(
                                                text = "APPLY",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Black,
                                                letterSpacing = 0.8.sp
                                            )
                                        }
                                    }
                                }

                                if (isReferralApplied && referralError == null && regReferralCode.isNotBlank()) {
                                    val appliedBadgeText = if (!appliedReferralOwnerName.isNullOrBlank()) {
                                        "Code by $appliedReferralOwnerName • ₹5 Refer & ₹5 Sign-up Bonus"
                                    } else {
                                        "Referral code applied • ₹5 Refer & ₹5 Sign-up Bonus"
                                    }
                                    Surface(
                                        color = NeonGreen.copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.5f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("register_referral_applied_badge")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = "Valid referral code",
                                                tint = NeonGreen,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = appliedBadgeText,
                                                color = NeonGreen,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }

                            // 7. Required 18+, Privacy Policy & Terms Consent + Separate Optional Marketing Consent
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                // Clear DPDP Privacy Notice banner (required account/service processing)
                                Surface(
                                    color = DarkSurface,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, CardBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("auth_privacy_notice")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PrivacyTip,
                                            contentDescription = "Privacy Notice",
                                            tint = ElectricCyan,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "We process your account, gameplay & wallet details to operate tournaments securely.",
                                                color = TextSecondary,
                                                fontSize = 10.5.sp,
                                                lineHeight = 14.sp
                                            )
                                            Text(
                                                text = "Read Privacy Policy",
                                                color = ElectricCyan,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .padding(top = 2.dp)
                                                    .clickable { showPrivacyNoticeDialog = true }
                                                    .testTag("auth_read_privacy_policy_link")
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = !isLoading) {
                                            agreedTo18Plus = !agreedTo18Plus
                                            if (agreedTo18Plus) localTermsError = null
                                        }
                                        .padding(horizontal = 2.dp, vertical = 2.dp)
                                        .testTag("register_18plus_row"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = agreedTo18Plus,
                                        onCheckedChange = { checked ->
                                            agreedTo18Plus = checked
                                            if (checked) localTermsError = null
                                        },
                                        enabled = !isLoading,
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = NeonGreen,
                                            checkmarkColor = ObsidianBg,
                                            uncheckedColor = if (localTermsError != null) CrimsonRed else TextSecondary
                                        ),
                                        modifier = Modifier.testTag("register_18plus_checkbox")
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "I am 18+ and accept the Privacy Policy, Fair Play & Terms (Required)",
                                        color = if (localTermsError != null) Color(0xFFFCA5A5) else TextPrimary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        lineHeight = 15.5.sp
                                    )
                                }
                                if (localTermsError != null) {
                                    Text(
                                        text = localTermsError!!,
                                        color = Color(0xFFFCA5A5),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        lineHeight = 14.sp,
                                        modifier = Modifier
                                            .padding(start = 8.dp, top = 1.dp)
                                            .testTag("register_18plus_error")
                                    )
                                }

                                // Separate Optional Promotional/Marketing Consent (strictly unchecked by default)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = !isLoading) {
                                            optionalMarketingConsent = !optionalMarketingConsent
                                        }
                                        .padding(horizontal = 2.dp, vertical = 2.dp)
                                        .testTag("register_marketing_consent_row"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = optionalMarketingConsent,
                                        onCheckedChange = { checked ->
                                            optionalMarketingConsent = checked
                                        },
                                        enabled = !isLoading,
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = ElectricCyan,
                                            checkmarkColor = ObsidianBg,
                                            uncheckedColor = TextSecondary
                                        ),
                                        modifier = Modifier.testTag("register_marketing_consent_checkbox")
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Optional: Receive promotional offers & marketing alerts (can withdraw anytime)",
                                        color = TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Normal,
                                        lineHeight = 15.sp
                                    )
                                }
                            }

                            // 8. REGISTER NOW button
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    clearLocalErrors()
                                    val nameErr = AuthValidation.validateFfName(regFfName)
                                    val uidErr = AuthValidation.validateFfUid(regFfUid)
                                    val mobileErr = AuthValidation.validateMobileNumber(regMobile)
                                    val mailErr = AuthValidation.validateRegisterGmail(regEmail)
                                    val passErr = AuthValidation.validateRegisterPassword(regPassword)
                                    val cleanRefCode = AuthValidation.sanitizeReferralCode(regReferralCode)
                                    val refErr = if (cleanRefCode.isBlank()) {
                                        null
                                    } else if (!AuthValidation.isCompleteReferralCode(cleanRefCode)) {
                                        "Please enter a valid 8-character referral code or leave it blank."
                                    } else {
                                        AuthValidation.validateOptionalReferralCode(cleanRefCode)
                                    }
                                    val termsErr = if (!agreedTo18Plus) {
                                        "Please tick the 18+ agreement checkbox to register."
                                    } else {
                                        null
                                    }

                                    localFfNameError = nameErr
                                    localFfUidError = uidErr
                                    localMobileError = mobileErr
                                    localEmailError = mailErr
                                    localPasswordError = passErr
                                    localReferralError = refErr
                                    localTermsError = termsErr

                                    if (nameErr == null && uidErr == null && mobileErr == null &&
                                        mailErr == null && passErr == null && refErr == null &&
                                        termsErr == null
                                    ) {
                                        val needsReferralVerification = cleanRefCode.isNotBlank() &&
                                            !isReferralApplied &&
                                            (latestLookupReferralDetailed != null || latestLookupReferralOwner != null)
                                        if (needsReferralVerification) {
                                            if (!isCheckingReferral) {
                                                isCheckingReferral = true
                                                coroutineScope.launch {
                                                    val lookupResult = try {
                                                        val detailed = latestLookupReferralDetailed
                                                        if (detailed != null) {
                                                            detailed(cleanRefCode)
                                                        } else {
                                                            val owner = latestLookupReferralOwner?.invoke(cleanRefCode)
                                                            if (!owner.isNullOrBlank()) {
                                                                ReferralLookupResult.Valid(owner.trim())
                                                            } else {
                                                                ReferralLookupResult.Invalid
                                                            }
                                                        }
                                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                                        throw e
                                                    } catch (_: Throwable) {
                                                        ReferralLookupResult.Unavailable("Pre-login lookup unavailable")
                                                    } finally {
                                                        isCheckingReferral = false
                                                    }
                                                    when (lookupResult) {
                                                        is ReferralLookupResult.Valid -> {
                                                            isReferralApplied = true
                                                            appliedReferralOwnerName = lookupResult.ownerName.trim()
                                                            localReferralError = null
                                                            if (canDispatchSubmit()) {
                                                                onRegisterMarketingConsentSelected(optionalMarketingConsent)
                                                                onRegisterClick(
                                                                    regFfName.trim(),
                                                                    regFfUid.trim(),
                                                                    regMobile.trim(),
                                                                    regEmail.trim(),
                                                                    regPassword,
                                                                    cleanRefCode
                                                                )
                                                            }
                                                        }
                                                        is ReferralLookupResult.Invalid -> {
                                                            isReferralApplied = false
                                                            appliedReferralOwnerName = null
                                                            localTopActivityInfo = null
                                                            localReferralError = "Invalid referral code. Please enter a valid referral code or leave it blank."
                                                        }
                                                        is ReferralLookupResult.Unavailable -> {
                                                            // Retry once after a brief delay in case of a transient network blip
                                                            isCheckingReferral = true
                                                            val retryResult = try {
                                                                kotlinx.coroutines.delay(350L)
                                                                val detailed = latestLookupReferralDetailed
                                                                if (detailed != null) {
                                                                    detailed(cleanRefCode)
                                                                } else {
                                                                    val owner = latestLookupReferralOwner?.invoke(cleanRefCode)
                                                                    if (!owner.isNullOrBlank()) {
                                                                        ReferralLookupResult.Valid(owner.trim())
                                                                    } else {
                                                                        ReferralLookupResult.Invalid
                                                                    }
                                                                }
                                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                                throw e
                                                            } catch (_: Throwable) {
                                                                ReferralLookupResult.Unavailable("Pre-login lookup unavailable")
                                                            } finally {
                                                                isCheckingReferral = false
                                                            }
                                                            when (retryResult) {
                                                                is ReferralLookupResult.Valid -> {
                                                                    isReferralApplied = true
                                                                    appliedReferralOwnerName = retryResult.ownerName.trim()
                                                                    localReferralError = null
                                                                    if (canDispatchSubmit()) {
                                                                        onRegisterMarketingConsentSelected(optionalMarketingConsent)
                                                                        onRegisterClick(
                                                                            regFfName.trim(),
                                                                            regFfUid.trim(),
                                                                            regMobile.trim(),
                                                                            regEmail.trim(),
                                                                            regPassword,
                                                                            cleanRefCode
                                                                        )
                                                                    }
                                                                }
                                                                is ReferralLookupResult.Invalid -> {
                                                                    isReferralApplied = false
                                                                    appliedReferralOwnerName = null
                                                                    localTopActivityInfo = null
                                                                    localReferralError = "Invalid referral code. Please enter a valid referral code or leave it blank."
                                                                }
                                                                is ReferralLookupResult.Unavailable -> {
                                                                    if (retryResult.isPermissionDenied) {
                                                                        localReferralError = null
                                                                        if (canDispatchSubmit()) {
                                                                            onRegisterMarketingConsentSelected(optionalMarketingConsent)
                                                                            onRegisterClick(
                                                                                regFfName.trim(),
                                                                                regFfUid.trim(),
                                                                                regMobile.trim(),
                                                                                regEmail.trim(),
                                                                                regPassword,
                                                                                cleanRefCode
                                                                            )
                                                                        }
                                                                    } else {
                                                                        isReferralApplied = false
                                                                        appliedReferralOwnerName = null
                                                                        localTopActivityInfo = null
                                                                        localReferralError = "Unable to verify referral code right now. Please check your internet connection and try again."
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        } else if (canDispatchSubmit()) {
                                            onRegisterMarketingConsentSelected(optionalMarketingConsent)
                                            onRegisterClick(
                                                regFfName.trim(),
                                                regFfUid.trim(),
                                                regMobile.trim(),
                                                regEmail.trim(),
                                                regPassword,
                                                cleanRefCode
                                            )
                                        }
                                    }
                                },
                                enabled = !isLoading,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NeonGreen,
                                    contentColor = ObsidianBg,
                                    disabledContainerColor = NeonGreen.copy(alpha = 0.35f),
                                    disabledContentColor = ObsidianBg.copy(alpha = 0.65f)
                                ),
                                border = BorderStroke(1.dp, NeonGreenGlow.copy(alpha = 0.65f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("register_submit_button")
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        color = ObsidianBg,
                                        strokeWidth = 2.5.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.PersonAdd,
                                        contentDescription = "Register Now",
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "REGISTER NOW",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Black,
                                        letterSpacing = 1.sp
                                    )
                                }
                            }
                        } else {
                            // LOGIN FORM
                            Text(
                                text = "PLAYER LOGIN",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 1.sp,
                                color = NeonGreen
                            )
                            Text(
                                text = "Sign in with your registered Gmail and password.",
                                fontSize = 11.5.sp,
                                color = TextSecondary
                            )

                            // Gmail Address
                            CompactAuthField(
                                value = loginEmail,
                                onValueChange = {
                                    loginEmail = it.trim()
                                    localEmailError = null
                                    if (authFeedback.errorField == AuthErrorField.EMAIL || isRedirectNotice) {
                                        onClearFeedback()
                                    }
                                },
                                placeholder = "Gmail Address",
                                leadingIcon = Icons.Default.Email,
                                errorText = emailError,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Email,
                                    imeAction = ImeAction.Next
                                ),
                                keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                                enabled = !isLoading,
                                testTag = "login_email_input"
                            )

                            // Password (+ Show/Hide Eye Icon)
                            CompactAuthPasswordField(
                                value = loginPassword,
                                onValueChange = {
                                    loginPassword = it
                                    localPasswordError = null
                                    if (authFeedback.errorField == AuthErrorField.PASSWORD) onClearFeedback()
                                },
                                placeholder = "Password",
                                errorText = passwordError,
                                visible = showLoginPassword,
                                onToggleVisibility = { showLoginPassword = !showLoginPassword },
                                imeAction = ImeAction.Done,
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                enabled = !isLoading,
                                fieldTag = "login_password_input",
                                toggleTag = "login_password_toggle"
                            )

                            // Forgot Password (Firebase password reset email)
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                TextButton(
                                    onClick = { showForgotDialog = true },
                                    enabled = !isLoading,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("login_forgot_password_button")
                                ) {
                                    Text(
                                        text = "Forgot Password?",
                                        color = ElectricCyan,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            // Login Button
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    clearLocalErrors()
                                    val mailErr = AuthValidation.validateLoginEmail(loginEmail)
                                    val passErr = AuthValidation.validateLoginPassword(loginPassword)

                                    localEmailError = mailErr
                                    localPasswordError = passErr

                                    if (mailErr == null && passErr == null && canDispatchSubmit()) {
                                        onLoginClick(loginEmail.trim(), loginPassword)
                                    }
                                },
                                enabled = !isLoading,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NeonGreen,
                                    contentColor = ObsidianBg,
                                    disabledContainerColor = NeonGreen.copy(alpha = 0.35f),
                                    disabledContentColor = ObsidianBg.copy(alpha = 0.65f)
                                ),
                                border = BorderStroke(1.dp, NeonGreenGlow.copy(alpha = 0.65f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("login_submit_button")
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        color = ObsidianBg,
                                        strokeWidth = 2.5.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Login,
                                        contentDescription = "Log In",
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "LOG IN",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Black,
                                        letterSpacing = 1.sp
                                    )
                                }
                            }

                            // Switch to Register link
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "New to MOIN BATTLE?",
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                                TextButton(
                                    onClick = {
                                        if (loginEmail.isNotBlank() && regEmail.isBlank()) {
                                            regEmail = loginEmail
                                        }
                                        selectedTab = AuthTab.REGISTER
                                        clearLocalErrors()
                                        localTopActivityInfo = null
                                        onClearFeedback()
                                    },
                                    enabled = !isLoading,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("login_switch_to_register_link")
                                ) {
                                    Text(
                                        text = "Register Now",
                                        color = NeonGreen,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(cardToPolicyGap))

                // 4. Bottom Policy Text + Privacy Policy quick link (always visible below the card)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "18+ Responsible Gaming & Fair Play Policy",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_policy_footer")
                    )
                    Text(
                        text = "Privacy Policy & Your Data Rights",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ElectricCyan,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .clickable { showPrivacyNoticeDialog = true }
                            .padding(vertical = 4.dp)
                            .testTag("auth_footer_privacy_link")
                    )
                }
            }
        }

        if (showForgotDialog) {
            ForgotPasswordDialog(
                initialEmail = loginEmail.trim(),
                isLoading = isLoading,
                onSendResetLink = { email ->
                    if (canDispatchSubmit()) {
                        onForgotPasswordClick(email)
                    }
                },
                onDismiss = { showForgotDialog = false }
            )
        }

        if (showPrivacyNoticeDialog) {
            val policySections = remember(supportEmail) {
                PrivacyPolicyContent.buildPrivacyPolicySections(supportEmail)
            }
            AlertDialog(
                onDismissRequest = { showPrivacyNoticeDialog = false },
                containerColor = DarkSurface,
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PrivacyTip,
                            contentDescription = "Privacy Policy",
                            tint = ElectricCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "MOIN BATTLE PRIVACY POLICY",
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        policySections.forEach { (heading, body) ->
                            Text(
                                text = heading,
                                color = NeonGreen,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = body,
                                color = TextSecondary,
                                fontSize = 11.5.sp,
                                lineHeight = 16.5.sp
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { showPrivacyNoticeDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
                    ) {
                        Text("Close", fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
    }
}

private tailrec fun android.content.Context.findActivity(): android.app.Activity? {
    return when (this) {
        is android.app.Activity -> this
        is android.content.ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}

