package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.example.data.repository.AuthErrorField
import com.example.data.repository.AuthTabTarget
import com.example.ui.screens.AuthScreen
import com.example.ui.theme.MoinBattleTheme
import com.example.ui.viewmodel.AuthFeedbackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h860dp-xxhdpi")
class AuthScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun registrationForm_hidesTenDigitsAndZeroCounters_displaysReferralAnd18PlusCheckbox_andIsBalanced() {
        composeRule.setContent {
            MoinBattleTheme {
                AuthScreen(
                    isLoading = false,
                    authFeedback = AuthFeedbackState(),
                    onRegisterClick = { _, _, _, _, _, _ -> },
                    onLoginClick = { _, _ -> },
                    onForgotPasswordClick = {},
                    onClearFeedback = {}
                )
            }
        }

        // Header, Tabs, Form Card, and Bottom Policy Text are all visible
        composeRule.onNodeWithTag("auth_brand_header").assertIsDisplayed()
        composeRule.onNodeWithTag("auth_tab_register").assertIsDisplayed()
        composeRule.onNodeWithTag("auth_tab_login").assertIsDisplayed()
        composeRule.onNodeWithTag("auth_form_card").assertIsDisplayed()
        composeRule.onNodeWithTag("auth_policy_footer").assertIsDisplayed()
        composeRule.onNodeWithText("18+ Responsible Gaming & Fair Play Policy").assertIsDisplayed()

        // Must NOT show "(10 Digits)" or "0/10" counter text
        composeRule.onNodeWithText("FF UID (10 Digits)", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("10 Digits", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("0/10", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("FF UID").assertIsDisplayed()
        composeRule.onNodeWithText("Gmail Address").assertIsDisplayed()
        composeRule.onNodeWithText("Gmail Address (example@gmail.com)").assertDoesNotExist()
        composeRule.onNodeWithText("New Password").assertIsDisplayed()
        composeRule.onNodeWithText("Password (Min 8 Characters)").assertDoesNotExist()
        composeRule.onNodeWithTag("register_apply_referral_button").assertIsNotEnabled()

        // Verify vertically balanced middle positioning
        val containerBounds = composeRule.onNodeWithTag("auth_scrollable_container").getUnclippedBoundsInRoot()
        val centeredBlockBounds = composeRule.onNodeWithTag("auth_centered_content").getUnclippedBoundsInRoot()
        val topSpace = centeredBlockBounds.top - containerBounds.top
        val bottomSpace = containerBounds.bottom - centeredBlockBounds.bottom
        assertTrue("Auth section must not be stuck at top (topSpace=$topSpace)", topSpace > 20.dp)
        assertTrue("Auth section must not be pushed to bottom (bottomSpace=$bottomSpace)", bottomSpace > 20.dp)
        assertTrue(
            "Top and bottom spacing should be vertically balanced (top=$topSpace, bottom=$bottomSpace)",
            (topSpace - bottomSpace).value.let { kotlin.math.abs(it) } < 40f
        )

        // All registration elements including Referral Code + Apply + 18+ Checkbox + REGISTER NOW
        val orderedTags = listOf(
            "register_ff_name_input",
            "register_ff_uid_input",
            "register_mobile_input",
            "register_email_input",
            "register_password_input",
            "register_referral_input",
            "register_apply_referral_button",
            "register_18plus_checkbox",
            "register_submit_button"
        )
        orderedTags.forEach { tag ->
            composeRule.onNodeWithTag(tag).assertIsDisplayed()
        }

        // Verify no OTP or Confirm Password UI exists on Registration
        composeRule.onNodeWithTag("register_send_otp_button").assertDoesNotExist()
        composeRule.onNodeWithTag("register_otp_input").assertDoesNotExist()
        composeRule.onNodeWithTag("register_verify_otp_button").assertDoesNotExist()
        composeRule.onNodeWithTag("register_confirm_password_input").assertDoesNotExist()

        // Verify exact vertical order
        val yHeader = composeRule.onNodeWithTag("auth_brand_header").getUnclippedBoundsInRoot().top
        val yTabs = composeRule.onNodeWithTag("auth_tab_register").getUnclippedBoundsInRoot().top
        val yName = composeRule.onNodeWithTag("register_ff_name_input").getUnclippedBoundsInRoot().top
        val yUid = composeRule.onNodeWithTag("register_ff_uid_input").getUnclippedBoundsInRoot().top
        val yMobile = composeRule.onNodeWithTag("register_mobile_input").getUnclippedBoundsInRoot().top
        val yEmail = composeRule.onNodeWithTag("register_email_input").getUnclippedBoundsInRoot().top
        val yPass = composeRule.onNodeWithTag("register_password_input").getUnclippedBoundsInRoot().top
        val yRef = composeRule.onNodeWithTag("register_referral_input").getUnclippedBoundsInRoot().top
        val y18Plus = composeRule.onNodeWithTag("register_18plus_checkbox").getUnclippedBoundsInRoot().top
        val ySubmit = composeRule.onNodeWithTag("register_submit_button").getUnclippedBoundsInRoot().top
        val yFooter = composeRule.onNodeWithTag("auth_policy_footer").getUnclippedBoundsInRoot().top

        assertTrue("Header must appear above Tabs", yHeader < yTabs)
        assertTrue("Tabs must appear above Registration Card", yTabs < yName)
        assertTrue("FF Name must appear above FF UID", yName < yUid)
        assertTrue("FF UID must appear above Mobile Number", yUid < yMobile)
        assertTrue("Mobile Number must appear above Gmail Address", yMobile < yEmail)
        assertTrue("Gmail Address must appear above Password", yEmail < yPass)
        assertTrue("Password must appear above Referral Code", yPass < yRef)
        assertTrue("Referral Code must appear above 18+ Checkbox", yRef < y18Plus)
        assertTrue("18+ Checkbox must appear above REGISTER NOW button", y18Plus < ySubmit)
        assertTrue("REGISTER NOW button must appear above Policy Footer", ySubmit < yFooter)
    }

    @Test
    fun directRegistrationValidatesAndSubmits_andLoginPlusForgotPasswordAndTabRedirectsWork() {
        var registerSubmitted = false
        var loginSubmittedEmail = ""
        var loginSubmittedPassword = ""
        var resetEmailRequested = ""
        var feedbackState by mutableStateOf(AuthFeedbackState())

        composeRule.setContent {
            MoinBattleTheme {
                AuthScreen(
                    isLoading = false,
                    authFeedback = feedbackState,
                    onRegisterClick = { _, _, _, _, _, _ ->
                        registerSubmitted = true
                    },
                    onLoginClick = { email, pass ->
                        loginSubmittedEmail = email
                        loginSubmittedPassword = pass
                    },
                    onForgotPasswordClick = { email ->
                        resetEmailRequested = email
                    },
                    onClearFeedback = { feedbackState = AuthFeedbackState() }
                )
            }
        }

        // Invalid mobile number and unchecked 18+ checkbox block submission with inline errors
        composeRule.onNodeWithTag("register_ff_name_input").performTextInput("MoinSniper")
        composeRule.onNodeWithTag("register_ff_uid_input").performTextInput("1234567890")
        composeRule.onNodeWithTag("register_mobile_input").performTextInput("12345")
        composeRule.onNodeWithTag("register_email_input").performTextInput("sniper@gmail.com")
        composeRule.onNodeWithTag("register_password_input").performTextInput("BattlePass123")
        composeRule.onNodeWithTag("register_submit_button").performScrollTo().performClick()

        assertFalse("Invalid mobile number and unticked 18+ must block registration", registerSubmitted)
        composeRule.onNodeWithTag("register_mobile_input_error").assertIsDisplayed()
        composeRule.onNodeWithTag("register_18plus_error").assertIsDisplayed()

        // Simulate duplicate email on Register -> auto-switches to LOG IN tab & preserves email
        composeRule.runOnUiThread {
            feedbackState = AuthFeedbackState(
                errorMessage = "This email is already registered. Please Log In.",
                errorField = AuthErrorField.EMAIL,
                redirectToTab = AuthTabTarget.LOGIN,
                prefillEmail = "already@gmail.com"
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("This email is already registered. Please Log In.").assertIsDisplayed()
        composeRule.onNodeWithTag("login_email_input").assertIsDisplayed().assertTextEquals("already@gmail.com")
        composeRule.onNodeWithTag("login_password_input").assertIsDisplayed()

        // Submit login
        composeRule.onNodeWithTag("login_password_input").performTextInput("BattlePass123")
        composeRule.onNodeWithTag("login_submit_button").performClick()
        assertEquals("already@gmail.com", loginSubmittedEmail)
        assertEquals("BattlePass123", loginSubmittedPassword)

        // Forgot Password opens reset dialog without "via Firebase email" subtitle
        Thread.sleep(550) // allow duplicate-tap guard cooldown
        composeRule.onNodeWithTag("login_forgot_password_button").performClick()
        composeRule.onNodeWithTag("forgot_password_email_input").assertIsDisplayed()
        composeRule.onNodeWithText("Receive a password reset link via Firebase email", substring = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("forgot_password_submit_button").performClick()
        assertEquals("already@gmail.com", resetEmailRequested)

        // Simulate unregistered email on Login/Reset -> auto-switches back to REGISTER tab & preserves email
        composeRule.runOnUiThread {
            feedbackState = AuthFeedbackState(
                errorMessage = "Account not found. Please register first.",
                errorField = AuthErrorField.EMAIL,
                redirectToTab = AuthTabTarget.REGISTER,
                prefillEmail = "newuser@gmail.com"
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Account not found. Please register first.").assertIsDisplayed()
        composeRule.onNodeWithTag("register_email_input").assertIsDisplayed().assertTextEquals("newuser@gmail.com")
    }

    @Test
    fun directRegistration_requires18PlusCheckbox_displaysReferrerOwnerName_andBlocksRapidDoubleTap() {
        var submitCount = 0
        var captured = listOf<String>()

        composeRule.setContent {
            MoinBattleTheme {
                AuthScreen(
                    isLoading = false,
                    authFeedback = AuthFeedbackState(),
                    onRegisterClick = { ffName, ffUid, mobile, email, password, referralCode ->
                        submitCount++
                        captured = listOf(ffName, ffUid, mobile, email, password, referralCode)
                    },
                    onLoginClick = { _, _ -> },
                    onForgotPasswordClick = {},
                    onLookupReferralOwner = { code ->
                        if (code == "MB772910") "Moin King" else null
                    },
                    onClearFeedback = {}
                )
            }
        }

        composeRule.onNodeWithTag("register_ff_name_input").performTextInput("MoinSniper")
        composeRule.onNodeWithTag("register_ff_uid_input").performTextInput("9876543210")
        composeRule.onNodeWithTag("register_mobile_input").performTextInput("9876543210")
        composeRule.onNodeWithTag("register_email_input").performTextInput("sniper@gmail.com")
        composeRule.onNodeWithTag("register_password_input").performTextInput("123456")
        composeRule.onNodeWithTag("register_referral_input").performTextInput("mb772")
        composeRule.onNodeWithTag("register_apply_referral_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("register_referral_input").performTextInput("910")
        composeRule.onNodeWithTag("register_apply_referral_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("register_referral_applied_badge").assertIsDisplayed()
        composeRule.onNodeWithText("Code by Moin King • ₹5 Refer & ₹5 Sign-up Bonus").assertIsDisplayed()

        // First attempt WITHOUT ticking 18+ checkbox must be blocked
        composeRule.onNodeWithTag("register_submit_button").performScrollTo().performClick()
        assertEquals("Registration must not submit while 18+ checkbox is unticked", 0, submitCount)
        composeRule.onNodeWithTag("register_18plus_error").assertIsDisplayed()

        // Tick 18+ checkbox, then submit twice rapidly -> only 1 submission with sanitized referral code
        composeRule.onNodeWithTag("register_18plus_checkbox").performScrollTo().performClick()
        composeRule.onNodeWithTag("register_submit_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("register_submit_button").performClick()

        assertEquals("Rapid double tap must only dispatch 1 registration request", 1, submitCount)
        assertEquals(
            listOf("MoinSniper", "9876543210", "9876543210", "sniper@gmail.com", "123456", "MB772910"),
            captured
        )
    }

    @Test
    fun registration_rejectsInvalidReferralCodeOnApplyAndSubmit() {
        var submitCount = 0

        composeRule.setContent {
            MoinBattleTheme {
                AuthScreen(
                    isLoading = false,
                    authFeedback = AuthFeedbackState(),
                    onRegisterClick = { _, _, _, _, _, _ -> submitCount++ },
                    onLoginClick = { _, _ -> },
                    onForgotPasswordClick = {},
                    onLookupReferralOwner = { code ->
                        if (code == "MB772910") "Moin King" else null
                    },
                    onClearFeedback = {}
                )
            }
        }

        composeRule.onNodeWithTag("register_ff_name_input").performTextInput("MoinSniper")
        composeRule.onNodeWithTag("register_ff_uid_input").performTextInput("9876543210")
        composeRule.onNodeWithTag("register_mobile_input").performTextInput("9876543210")
        composeRule.onNodeWithTag("register_email_input").performTextInput("sniper@gmail.com")
        composeRule.onNodeWithTag("register_password_input").performTextInput("123456")
        composeRule.onNodeWithTag("register_referral_input").performTextInput("MB999999")
        composeRule.onNodeWithTag("register_apply_referral_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("register_referral_applied_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("register_referral_input_error").assertIsDisplayed()

        // Even with 18+ checked, REGISTER NOW must block invalid referral code
        composeRule.onNodeWithTag("register_18plus_checkbox").performScrollTo().performClick()
        composeRule.onNodeWithTag("register_submit_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("Invalid referral code must block registration submission", 0, submitCount)
    }

    @Test
    fun registration_rejectsUnverifiedReferralCodeAndNeverShowsSavedMessage() {
        var submitCount = 0

        composeRule.setContent {
            MoinBattleTheme {
                AuthScreen(
                    isLoading = false,
                    authFeedback = AuthFeedbackState(),
                    onRegisterClick = { _, _, _, _, _, _ -> submitCount++ },
                    onLoginClick = { _, _ -> },
                    onForgotPasswordClick = {},
                    onLookupReferralDetailed = {
                        com.example.data.repository.ReferralLookupResult.Unavailable("Network error")
                    },
                    onClearFeedback = {}
                )
            }
        }

        composeRule.onNodeWithTag("register_ff_name_input").performTextInput("MoinSniper")
        composeRule.onNodeWithTag("register_ff_uid_input").performTextInput("9876543210")
        composeRule.onNodeWithTag("register_mobile_input").performTextInput("9876543210")
        composeRule.onNodeWithTag("register_email_input").performTextInput("sniper@gmail.com")
        composeRule.onNodeWithTag("register_password_input").performTextInput("123456")
        composeRule.onNodeWithTag("register_referral_input").performTextInput("MB999999")
        composeRule.onNodeWithTag("register_apply_referral_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("register_referral_applied_badge").assertDoesNotExist()
        composeRule.onNodeWithText("Referral code saved • Will verify on Register").assertDoesNotExist()
        composeRule.onNodeWithTag("register_referral_input_error").assertIsDisplayed()

        composeRule.onNodeWithTag("register_18plus_checkbox").performScrollTo().performClick()
        composeRule.onNodeWithTag("register_submit_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("Unverified referral code must block registration submission", 0, submitCount)
    }

    @Test
    fun authManager_blocksDuplicateFfUidAndDuplicateMobileBeforeSignup() = kotlinx.coroutines.runBlocking {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val authManager = com.example.data.repository.AuthManager(context)
        var savedProfileCount = 0

        val dupUidRes = authManager.registerWithEmail(
            ffName = "MoinSniper",
            ffUid = "9876543210",
            mobileNumber = "9876543210",
            email = "newplayer1@gmail.com",
            password = "password123",
            isFfUidTaken = { cleanUid, _ -> cleanUid == "9876543210" },
            isMobileNumberTaken = { _, _ -> false },
            saveUserProfile = { _, _, _, _, _, _ -> savedProfileCount++ }
        )
        assert(dupUidRes is com.example.data.repository.AuthActionResult.Error)
        val dupUidErr = dupUidRes as com.example.data.repository.AuthActionResult.Error
        assertEquals(AuthErrorField.FF_UID, dupUidErr.field)
        assert(dupUidErr.message.contains("already registered", ignoreCase = true))

        val dupMobileRes = authManager.registerWithEmail(
            ffName = "MoinSniper",
            ffUid = "1234567890",
            mobileNumber = "+91 98765-43210",
            email = "newplayer2@gmail.com",
            password = "password123",
            isFfUidTaken = { _, _ -> false },
            isMobileNumberTaken = { cleanMobile, _ -> cleanMobile == "9876543210" },
            saveUserProfile = { _, _, _, _, _, _ -> savedProfileCount++ }
        )
        assert(dupMobileRes is com.example.data.repository.AuthActionResult.Error)
        val dupMobileErr = dupMobileRes as com.example.data.repository.AuthActionResult.Error
        assertEquals(AuthErrorField.MOBILE_NUMBER, dupMobileErr.field)
        assert(dupMobileErr.message.contains("already registered", ignoreCase = true))
        assertEquals(0, savedProfileCount)

        // Local device mobile cache also blocks a second account with the same mobile even if cloud check returns false
        authManager.markMobileKnownLocally("+91 88888-77777", "existing_uid_1")
        val localDupMobileRes = authManager.registerWithEmail(
            ffName = "MoinSniper",
            ffUid = "2234567890",
            mobileNumber = "8888877777",
            email = "newplayer3@gmail.com",
            password = "password123",
            isFfUidTaken = { _, _ -> false },
            isMobileNumberTaken = { _, _ -> false },
            saveUserProfile = { _, _, _, _, _, _ -> savedProfileCount++ }
        )
        assert(localDupMobileRes is com.example.data.repository.AuthActionResult.Error)
        val localDupErr = localDupMobileRes as com.example.data.repository.AuthActionResult.Error
        assertEquals(AuthErrorField.MOBILE_NUMBER, localDupErr.field)
        assert(localDupErr.message.contains("already registered", ignoreCase = true))
        assertEquals(0, savedProfileCount)

        // Local device FF UID cache also blocks a second account with the same Free Fire UID
        authManager.markFfUidKnownLocally("5566778899", "existing_uid_1")
        val localDupUidRes = authManager.registerWithEmail(
            ffName = "MoinSniper",
            ffUid = "5566778899",
            mobileNumber = "7777766666",
            email = "newplayer4@gmail.com",
            password = "password123",
            isFfUidTaken = { _, _ -> false },
            isMobileNumberTaken = { _, _ -> false },
            saveUserProfile = { _, _, _, _, _, _ -> savedProfileCount++ }
        )
        assert(localDupUidRes is com.example.data.repository.AuthActionResult.Error)
        val localDupUidErr = localDupUidRes as com.example.data.repository.AuthActionResult.Error
        assertEquals(AuthErrorField.FF_UID, localDupUidErr.field)
        assert(localDupUidErr.message.contains("already registered", ignoreCase = true))
        assertEquals(0, savedProfileCount)
        authManager.clearLocalPersonalData()
    }

    @Test
    fun registration_handsOffPreLoginPermissionDeniedReferralToAuthenticatedRegisterWithoutSavedBadge() {
        var submittedRefCode = ""
        var submitCount = 0

        composeRule.setContent {
            MoinBattleTheme {
                AuthScreen(
                    isLoading = false,
                    authFeedback = AuthFeedbackState(),
                    onRegisterClick = { _, _, _, _, _, refCode ->
                        submitCount++
                        submittedRefCode = refCode
                    },
                    onLoginClick = { _, _ -> },
                    onForgotPasswordClick = {},
                    onLookupReferralDetailed = {
                        com.example.data.repository.ReferralLookupResult.Unavailable(
                            reason = "PERMISSION_DENIED",
                            isPermissionDenied = true
                        )
                    },
                    onClearFeedback = {}
                )
            }
        }

        composeRule.onNodeWithTag("register_ff_name_input").performTextInput("MoinSniper")
        composeRule.onNodeWithTag("register_ff_uid_input").performTextInput("9876543210")
        composeRule.onNodeWithTag("register_mobile_input").performTextInput("9876543210")
        composeRule.onNodeWithTag("register_email_input").performTextInput("sniper@gmail.com")
        composeRule.onNodeWithTag("register_password_input").performTextInput("123456")
        composeRule.onNodeWithTag("register_referral_input").performTextInput("MB555111")
        composeRule.onNodeWithTag("register_apply_referral_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("register_referral_applied_badge").assertDoesNotExist()
        composeRule.onNodeWithText("Referral code saved • Will verify on Register").assertDoesNotExist()

        composeRule.onNodeWithTag("register_18plus_checkbox").performScrollTo().performClick()
        composeRule.onNodeWithTag("register_submit_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) { submitCount == 1 }
        assertEquals(1, submitCount)
        assertEquals("MB555111", submittedRefCode)
    }
}
