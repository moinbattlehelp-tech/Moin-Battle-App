package com.example.data.repository

import com.example.base.FirestoreEmulatorTestBase
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class EmailAuthFlowRuleTest : FirestoreEmulatorTestBase() {

    @Test
    fun directRegister_savesProfileWithMobile_blocksDuplicates_loginAndForgotPassword_endToEnd() = runBlocking {
        val (userFs, userAuth) = getOrCreateEmulatorApp("emulator-direct-auth-${UUID.randomUUID()}")
        val authManager = AuthManager(appContext, injectedAuth = userAuth)
        val repo = TournamentRepository(appContext, userFs, userAuth)

        val suffix = UUID.randomUUID().toString().replace("-", "").take(6)
        val email = "moinplayer_$suffix@gmail.com"
        val ffUid = "${(1000000000L..9999999999L).random()}"
        val mobileNumber = "98${(10000000..99999999).random()}"
        val password = "BattlePass123"

        // 1. Direct registration with FF Name, FF UID, Mobile Number, Gmail, Password (no OTP)
        val regResult = withTimeout(TIMEOUT_MS) {
            authManager.registerWithEmail(
                ffName = "MoinWarrior",
                ffUid = ffUid,
                mobileNumber = mobileNumber,
                email = email,
                password = password,
                isFfUidTaken = { cleanUid, excludeUid ->
                    repo.isFfUidAlreadyRegistered(cleanUid, excludeUid)
                },
                saveUserProfile = { uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode ->
                    repo.createRegisteredUserProfile(uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode)
                }
            )
        }
        assertTrue(
            "Expected direct registration LoginSuccess without OTP, got: $regResult",
            regResult is AuthActionResult.LoginSuccess
        )
        val registeredUser = (regResult as AuthActionResult.LoginSuccess).user
        assertNotNull("Registered user should be signed in immediately", authManager.currentUser)

        // 2. Verify Firestore user profile saved FF Name, FF UID, Mobile Number, Gmail, and active status
        val profileSnap = withTimeout(TIMEOUT_MS) {
            userFs.collection("users").document(registeredUser.uid).get().await()
        }
        assertTrue("Player profile must exist in Firestore", profileSnap.exists())
        assertEquals("MoinWarrior", profileSnap.getString("ffName"))
        assertEquals(ffUid, profileSnap.getString("ffUid"))
        assertEquals(mobileNumber, profileSnap.getString("mobileNumber"))
        assertEquals(email, profileSnap.getString("email"))
        assertEquals("active", profileSnap.getString("accountStatus"))
        val referrerCode = profileSnap.getString("referralCode")!!
        assertTrue("Generated referral code must be non-blank", referrerCode.isNotBlank())

        // Verify initial wallet created with ₹5 Sign-up Bonus and repeated createRegisteredUserProfile is idempotent
        val walletSnap = withTimeout(TIMEOUT_MS) {
            userFs.collection("wallets").document(registeredUser.uid).get().await()
        }
        assertTrue(walletSnap.exists())
        assertEquals(5.0, walletSnap.getDouble("bonusBalance")!!, 0.01)

        withTimeout(TIMEOUT_MS) {
            repo.createRegisteredUserProfile(registeredUser.uid, email, "OverwriteAttempt", "0000000000", "9000000000")
        }
        val profileAfterRetry = withTimeout(TIMEOUT_MS) {
            userFs.collection("users").document(registeredUser.uid).get().await()
        }
        assertEquals("MoinWarrior", profileAfterRetry.getString("ffName"))
        assertEquals(mobileNumber, profileAfterRetry.getString("mobileNumber"))

        // 3. Startup session reload keeps registered user signed in cleanly
        val reloaded = withTimeout(TIMEOUT_MS) { authManager.reloadCurrentUser() }
        assertNotNull("Direct-registered session must persist across app restarts", reloaded)
        assertEquals(registeredUser.uid, reloaded!!.uid)

        // Sign out before testing duplicate registrations & login flows
        authManager.signOut()
        assertNull(authManager.currentUser)

        // 4. Duplicate Gmail registration must fail with "This email is already registered. Please Log In." and redirect to LOGIN
        val dupEmailResult = withTimeout(TIMEOUT_MS) {
            authManager.registerWithEmail(
                ffName = "AnotherPlayer",
                ffUid = "${(1000000000L..9999999999L).random()}",
                mobileNumber = "9876543210",
                email = email,
                password = password,
                isFfUidTaken = { cleanUid, excludeUid ->
                    repo.isFfUidAlreadyRegistered(cleanUid, excludeUid)
                },
                saveUserProfile = { uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode ->
                    repo.createRegisteredUserProfile(uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode)
                }
            )
        }
        assertTrue("Duplicate Gmail must fail", dupEmailResult is AuthActionResult.Error)
        val dupErr = dupEmailResult as AuthActionResult.Error
        assertEquals(AuthErrorField.EMAIL, dupErr.field)
        assertEquals("This email is already registered. Please Log In.", dupErr.message)
        assertEquals(AuthTabTarget.LOGIN, dupErr.redirectToTab)
        assertEquals(email, dupErr.prefillEmail)

        // 5. Duplicate FF UID registration with a DIFFERENT Gmail and Mobile must fail
        val secondEmail = "second_$suffix@gmail.com"
        val dupUidResult = withTimeout(TIMEOUT_MS) {
            authManager.registerWithEmail(
                ffName = "ClonePlayer",
                ffUid = ffUid,
                mobileNumber = "9876543211",
                email = secondEmail,
                password = password,
                isFfUidTaken = { cleanUid, excludeUid ->
                    repo.isFfUidAlreadyRegistered(cleanUid, excludeUid)
                },
                isMobileNumberTaken = { cleanMobile, excludeUid ->
                    repo.isMobileNumberAlreadyRegistered(cleanMobile, excludeUid)
                },
                saveUserProfile = { uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode ->
                    repo.createRegisteredUserProfile(uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode)
                }
            )
        }
        assertTrue("Duplicate FF UID must fail, got: $dupUidResult", dupUidResult is AuthActionResult.Error)
        assertEquals(AuthErrorField.FF_UID, (dupUidResult as AuthActionResult.Error).field)
        assertNull("Duplicate FF UID attempt must not remain signed in", authManager.currentUser)

        // 5a. Duplicate Mobile Number registration with a DIFFERENT Gmail and FF UID must fail
        val dupMobileEmail = "dupmobile_$suffix@gmail.com"
        val dupMobileResult = withTimeout(TIMEOUT_MS) {
            authManager.registerWithEmail(
                ffName = "CloneMobilePlayer",
                ffUid = "${(1000000000L..9999999999L).random()}",
                mobileNumber = mobileNumber,
                email = dupMobileEmail,
                password = password,
                isFfUidTaken = { cleanUid, excludeUid ->
                    repo.isFfUidAlreadyRegistered(cleanUid, excludeUid)
                },
                isMobileNumberTaken = { cleanMobile, excludeUid ->
                    repo.isMobileNumberAlreadyRegistered(cleanMobile, excludeUid)
                },
                saveUserProfile = { uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode ->
                    repo.createRegisteredUserProfile(uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode)
                }
            )
        }
        assertTrue("Duplicate Mobile Number must fail, got: $dupMobileResult", dupMobileResult is AuthActionResult.Error)
        assertEquals(AuthErrorField.MOBILE_NUMBER, (dupMobileResult as AuthActionResult.Error).field)
        assertNull("Duplicate Mobile Number attempt must not remain signed in", authManager.currentUser)

        // 5b. Registration with an INVALID referral code must fail and roll back auth account
        val invalidRefEmail = "badref_$suffix@gmail.com"
        val invalidRefRes = withTimeout(TIMEOUT_MS) {
            authManager.registerWithEmail(
                ffName = "BadRefPlayer",
                ffUid = "${(1000000000L..9999999999L).random()}",
                mobileNumber = "9876543212",
                email = invalidRefEmail,
                password = password,
                referralCode = "NOPE9999",
                isFfUidTaken = { cleanUid, excludeUid ->
                    repo.isFfUidAlreadyRegistered(cleanUid, excludeUid)
                },
                isReferralCodeValid = { code -> repo.lookupReferralOwner(code) != null },
                saveUserProfile = { uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode ->
                    repo.createRegisteredUserProfile(uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode)
                }
            )
        }
        assertTrue("Invalid referral code must fail", invalidRefRes is AuthActionResult.Error)
        assertEquals(AuthErrorField.REFERRAL_CODE, (invalidRefRes as AuthActionResult.Error).field)
        assertNull("Rolled-back invalid referral attempt must not remain signed in", authManager.currentUser)

        // 5c. Registration of a friend with Player 1's valid referral code credits ₹5 Sign-up Bonus to friend
        //     AND ₹5 Per Refer Bonus to Player 1's wallet under real Firestore security rules
        val friendEmail = "friend_$suffix@gmail.com"
        val friendUid = "${(1000000000L..9999999999L).random()}"
        val friendRegRes = withTimeout(TIMEOUT_MS) {
            authManager.registerWithEmail(
                ffName = "ReferredSquad",
                ffUid = friendUid,
                mobileNumber = "9876543213",
                email = friendEmail,
                password = password,
                referralCode = referrerCode,
                isFfUidTaken = { cleanUid, excludeUid ->
                    repo.isFfUidAlreadyRegistered(cleanUid, excludeUid)
                },
                isReferralCodeValid = { code -> repo.lookupReferralOwner(code) != null },
                saveUserProfile = { uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode ->
                    repo.createRegisteredUserProfile(uid, cleanEmail, cleanName, cleanUid, cleanMobile, cleanRefCode)
                }
            )
        }
        assertTrue("Friend registration with valid referral code must succeed, got: $friendRegRes", friendRegRes is AuthActionResult.LoginSuccess)
        val friendUser = (friendRegRes as AuthActionResult.LoginSuccess).user

        val friendProfileSnap = withTimeout(TIMEOUT_MS) {
            userFs.collection("users").document(friendUser.uid).get().await()
        }
        assertEquals(referrerCode, friendProfileSnap.getString("referredBy"))
        val friendWalletSnap = withTimeout(TIMEOUT_MS) {
            userFs.collection("wallets").document(friendUser.uid).get().await()
        }
        assertEquals(5.0, friendWalletSnap.getDouble("bonusBalance")!!, 0.01)

        val referralClaimSnap = withTimeout(TIMEOUT_MS) {
            userFs.collection("referrals").document(friendUser.uid).get().await()
        }
        assertTrue("Referral claim document must exist", referralClaimSnap.exists())
        assertEquals(registeredUser.uid, referralClaimSnap.getString("referrerId"))
        assertEquals(5L, referralClaimSnap.getLong("rewardAmount"))

        authManager.signOut()

        // 6. Login checks:
        //    (a) Registered Gmail + wrong password -> "Incorrect email or password."
        assertTrue(
            "Registered Gmail must be indexed in email_registry",
            withTimeout(TIMEOUT_MS) { repo.isEmailRegisteredInRegistry(email) }
        )
        val wrongPass = withTimeout(TIMEOUT_MS) {
            authManager.loginWithEmail(
                email = email,
                password = "WrongPassword99",
                isEmailRegistered = { repo.isEmailRegisteredInRegistry(it) }
            )
        }
        assertTrue("Wrong password must fail", wrongPass is AuthActionResult.Error)
        val wrongPassErr = wrongPass as AuthActionResult.Error
        assertEquals(AuthErrorField.PASSWORD, wrongPassErr.field)
        assertEquals("Incorrect email or password.", wrongPassErr.message)

        //    (b) Unregistered Gmail -> "Account not found. Please register first." + redirect to REGISTER tab
        val unknownEmail = "nobody_$suffix@gmail.com"
        val unknownUser = withTimeout(TIMEOUT_MS) {
            authManager.loginWithEmail(
                email = unknownEmail,
                password = password,
                isEmailRegistered = { repo.isEmailRegisteredInRegistry(it) }
            )
        }
        assertTrue("Unknown account must fail", unknownUser is AuthActionResult.Error)
        val unknownUserErr = unknownUser as AuthActionResult.Error
        assertEquals(AuthErrorField.EMAIL, unknownUserErr.field)
        assertEquals("Account not found. Please register first.", unknownUserErr.message)
        assertEquals(AuthTabTarget.REGISTER, unknownUserErr.redirectToTab)
        assertEquals(unknownEmail, unknownUserErr.prefillEmail)

        // 7. Valid login succeeds directly AND Player 1's wallet now has ₹10.0 bonus (₹5 signup + ₹5 referral)
        val loginRes = withTimeout(TIMEOUT_MS) {
            authManager.loginWithEmail(
                email = email,
                password = password,
                isEmailRegistered = { repo.isEmailRegisteredInRegistry(it) }
            )
        }
        assertTrue("Valid login must succeed directly, got: $loginRes", loginRes is AuthActionResult.LoginSuccess)
        assertEquals(registeredUser.uid, (loginRes as AuthActionResult.LoginSuccess).user.uid)

        val referrerWalletAfter = withTimeout(TIMEOUT_MS) {
            userFs.collection("wallets").document(registeredUser.uid).get().await()
        }
        assertEquals(
            "Referrer wallet must have ₹5 Sign-up + ₹5 Per Refer = ₹10.0 bonusBalance",
            10.0,
            referrerWalletAfter.getDouble("bonusBalance")!!,
            0.01
        )
        val referralTxSnap = withTimeout(TIMEOUT_MS) {
            userFs.collection("transactions").document("referral_${friendUser.uid}").get().await()
        }
        assertTrue("Referrer bonus transaction must exist", referralTxSnap.exists())
        assertEquals(5.0, referralTxSnap.getDouble("amount")!!, 0.01)

        // 8. Forgot Password sends Firebase password reset email for registered user,
        //    and returns "Account not found. Please register first." + REGISTER redirect for unregistered user
        val resetRes = withTimeout(TIMEOUT_MS) {
            authManager.sendPasswordResetEmail(
                email = email,
                isEmailRegistered = { repo.isEmailRegisteredInRegistry(it) }
            )
        }
        assertTrue(
            "Forgot password must send Firebase reset link, got: $resetRes",
            resetRes is AuthActionResult.PasswordResetSent
        )
        assertEquals(
            "Password reset link has been sent to your email.",
            (resetRes as AuthActionResult.PasswordResetSent).message
        )

        val unknownResetRes = withTimeout(TIMEOUT_MS) {
            authManager.sendPasswordResetEmail(
                email = unknownEmail,
                isEmailRegistered = { repo.isEmailRegisteredInRegistry(it) }
            )
        }
        assertTrue("Unregistered reset must return Error", unknownResetRes is AuthActionResult.Error)
        val unknownResetErr = unknownResetRes as AuthActionResult.Error
        assertEquals("Account not found. Please register first.", unknownResetErr.message)
        assertEquals(AuthTabTarget.REGISTER, unknownResetErr.redirectToTab)
        assertEquals(unknownEmail, unknownResetErr.prefillEmail)

        authManager.signOut()
        assertNull(authManager.currentUser)
    }

    companion object {
        private const val TIMEOUT_MS = 15_000L
    }
}
