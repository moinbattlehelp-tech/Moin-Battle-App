package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.error.CrashReporter
import com.example.error.ErrorAudience
import com.example.error.ErrorSanitizer
import com.example.error.SensitiveDataRedactor
import com.example.ui.screens.ProfessionalErrorScreen
import com.example.ui.screens.ServerConnectionErrorScreen
import com.example.ui.theme.MoinBattleTheme
import com.google.firebase.firestore.FirebaseFirestoreException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CrashAndErrorProtectionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun sanitizeForUser_blocksRawExceptionsStackTracesAndSecrets() {
        val stackTraceLeak = RuntimeException(
            "java.lang.NullPointerException: Attempt to invoke virtual method\n" +
                "\tat com.example.ui.viewmodel.MainViewModel.joinTournament(MainViewModel.kt:2412)\n" +
                "Caused by: FirebaseFirestoreException: PERMISSION_DENIED"
        )
        val userMsg1 = ErrorSanitizer.sanitizeForUser(stackTraceLeak)
        assertFalse(userMsg1.contains("NullPointerException", ignoreCase = true))
        assertFalse(userMsg1.contains("MainViewModel.kt", ignoreCase = true))
        assertFalse(userMsg1.contains("PERMISSION_DENIED", ignoreCase = true))
        assertEquals(ErrorSanitizer.GENERIC_USER_ERROR, userMsg1)

        val firestorePerm = FirebaseFirestoreException(
            "PERMISSION_DENIED: Missing or insufficient permissions at firestore.rules:42",
            FirebaseFirestoreException.Code.PERMISSION_DENIED
        )
        val userMsg2 = ErrorSanitizer.sanitizeForUser(firestorePerm)
        assertEquals(ErrorSanitizer.PERMISSION_USER_ERROR, userMsg2)
        assertFalse(userMsg2.contains("firestore", ignoreCase = true))

        val firestoreUnavailable = FirebaseFirestoreException(
            "UNAVAILABLE: Unable to resolve host firestore.googleapis.com",
            FirebaseFirestoreException.Code.UNAVAILABLE
        )
        assertEquals(ErrorSanitizer.NETWORK_USER_ERROR, ErrorSanitizer.sanitizeForUser(firestoreUnavailable))

        val networkErr = UnknownHostException("Unable to resolve host asia-south1-moinbattle.cloudfunctions.net")
        val userMsg3 = ErrorSanitizer.sanitizeForUser(networkErr)
        assertEquals(ErrorSanitizer.NETWORK_USER_ERROR, userMsg3)
        assertFalse(userMsg3.contains("cloudfunctions", ignoreCase = true))

        val apiKeyLeak = Exception("HTTP 500 from https://api.example.com?key=AIzaSyD1234567890ABCDEFGHIJKLMNOPQRS")
        val userMsg4 = ErrorSanitizer.sanitizeForUser(apiKeyLeak)
        assertFalse(userMsg4.contains("AIza"))
        assertFalse(userMsg4.contains("HTTP 500"))
        assertEquals(ErrorSanitizer.GENERIC_USER_ERROR, userMsg4)

        val htmlLeak = Exception("<!DOCTYPE html><html><body>502 Bad Gateway</body></html>")
        assertEquals(ErrorSanitizer.GENERIC_USER_ERROR, ErrorSanitizer.sanitizeForUser(htmlLeak))
    }

    @Test
    fun sanitizeForUser_preservesLegitimateBusinessMessages() {
        val validMessages = listOf(
            "Insufficient Wallet Balance. Please Add Money to Join This Match.",
            "Incorrect email or password.",
            "Minimum withdrawal is ₹100",
            "This slot has already been taken. Please select another slot.",
            "Invalid Promo Code"
        )
        validMessages.forEach { expected ->
            val actual = ErrorSanitizer.sanitizeForUser(IllegalStateException(expected))
            assertEquals("Business message should be preserved", expected, actual)
        }
    }

    @Test
    fun sanitizeForAdmin_separatesAdminMessagingAndIncludesRefIdWithoutLeakingSecrets() {
        val firestorePerm = FirebaseFirestoreException(
            "PERMISSION_DENIED: secretKey=sk_live_9876543210abcdef at com.example.AdminRepo.kt:99",
            FirebaseFirestoreException.Code.PERMISSION_DENIED
        )
        val adminMsg = ErrorSanitizer.sanitizeForAdmin(firestorePerm, refId = "MB-A1B2C3")
        assertTrue(adminMsg.contains("Admin authorization check failed"))
        assertTrue(adminMsg.contains("(Ref: MB-A1B2C3)"))
        assertFalse(adminMsg.contains("sk_live"))
        assertFalse(adminMsg.contains("AdminRepo.kt"))
        assertFalse(adminMsg.contains("PERMISSION_DENIED"))
    }

    @Test
    fun sensitiveDataRedactorAndCrashReporter_stripAllSecretsAndPaymentInfo() {
        val sensitivePayload =
            "password=MySuperSecret123 otp=482910 Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcDEF123456 " +
                "apiKey=AIzaSyD1234567890ABCDEFGHIJKLMNOPQRS utr=412345678901 upiId=player@okaxis " +
                "bankAccount=1234567890123456 SBIN0001234 mobile=9876543210"

        val redacted = SensitiveDataRedactor.redact(sensitivePayload)
        assertFalse(redacted.contains("MySuperSecret123"))
        assertFalse(redacted.contains("482910"))
        assertFalse(redacted.contains("eyJhbGci"))
        assertFalse(redacted.contains("AIzaSyD"))
        assertFalse(redacted.contains("412345678901"))
        assertFalse(redacted.contains("player@okaxis"))
        assertFalse(redacted.contains("1234567890123456"))
        assertFalse(redacted.contains("SBIN0001234"))
        assertFalse(redacted.contains("9876543210"))

        val report = CrashReporter.buildSanitizedReport(
            throwable = RuntimeException(sensitivePayload),
            isFatal = false,
            screen = "WALLET",
            action = "SUBMIT_DEPOSIT",
            audience = ErrorAudience.USER,
            metadata = mapOf(
                "password" to "Pass1234!",
                "otp" to "998877",
                "idToken" to "eyJsecret.token.value",
                "utr" to "123456789012",
                "upiId" to "user@ybl",
                "step" to "verify_deposit"
            ),
            refId = "MB-12AB34"
        )
        assertEquals("MB-12AB34", report.refId)
        assertFalse(report.sanitizedMessage.contains("MySuperSecret123"))
        assertFalse(report.sanitizedMessage.contains("482910"))
        assertFalse(report.sanitizedMessage.contains("AIzaSyD"))
        assertFalse(report.sanitizedMessage.contains("player@okaxis"))

        val joinedFrames = report.sanitizedFrames.joinToString("\n")
        assertFalse(joinedFrames.contains("Pass1234!"))
        assertFalse(joinedFrames.contains("998877"))
        assertFalse(joinedFrames.contains("eyJsecret"))
        assertFalse(joinedFrames.contains("123456789012"))
        assertFalse(joinedFrames.contains("user@ybl"))
        assertTrue(joinedFrames.contains("step=verify_deposit"))
    }

    @Test
    fun professionalErrorScreen_displaysHindiMessageSafeRefIdAndTriggersCallbacks() {
        var tryAgainClicks = 0
        var goHomeClicks = 0

        composeTestRule.setContent {
            MoinBattleTheme {
                ProfessionalErrorScreen(
                    errorRefId = "MB-A1B2C3",
                    onTryAgain = { tryAgainClicks++ },
                    onGoHome = { goHomeClicks++ }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Oops! Something Went Wrong").assertIsDisplayed()
        composeTestRule.onNodeWithText(
            "हमारे सिस्टम में कुछ तकनीकी समस्या आई है। कृपया थोड़ी देर बाद दोबारा कोशिश करें।"
        ).assertIsDisplayed()
        composeTestRule.onNodeWithText("Ref ID: MB-A1B2C3").assertIsDisplayed()

        composeTestRule.onNodeWithTag("error_try_again_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("error_go_home_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertEquals(1, tryAgainClicks)
        assertEquals(1, goHomeClicks)
    }

    @Test
    fun serverConnectionErrorScreen_neverDisplaysRawFirestoreErrorText() {
        var retryClicked = false
        var homeClicked = false
        val rawFirestoreLeak = "FirebaseFirestoreException: PERMISSION_DENIED at MainViewModel.kt:563"

        composeTestRule.setContent {
            MoinBattleTheme {
                ServerConnectionErrorScreen(
                    errorMessage = rawFirestoreLeak,
                    onRetry = { retryClicked = true },
                    onGoHome = { homeClicked = true }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Oops! Something Went Wrong").assertIsDisplayed()
        composeTestRule.onNodeWithText(rawFirestoreLeak, substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag("error_screen_ref_id").assertDoesNotExist()

        composeTestRule.onNodeWithTag("error_try_again_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("error_go_home_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertTrue(retryClicked)
        assertTrue(homeClicked)
    }
}
