package com.example

import com.example.data.repository.AuthErrorField
import com.example.data.repository.AuthManager
import com.example.data.repository.AuthValidation
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AuthValidationUnitTest {

    @Test
    fun ffNameValidation_requiresNonBlankAndReasonableLength() {
        assertNotNull(AuthValidation.validateFfName(""))
        assertNotNull(AuthValidation.validateFfName("   "))
        assertNotNull(AuthValidation.validateFfName("A"))
        assertNull(AuthValidation.validateFfName("MoinPro"))
        assertNull(AuthValidation.validateFfName("  Shadow King  "))
    }

    @Test
    fun ffUidValidation_requiresTenToThirteenNumericDigits() {
        assertNotNull(AuthValidation.validateFfUid(""))
        assertNotNull(AuthValidation.validateFfUid("123456789")) // 9 digits (< min 10)
        assertNotNull(AuthValidation.validateFfUid("12345678901234")) // 14 digits (> max 13)
        assertNotNull(AuthValidation.validateFfUid("12345abcde")) // letters
        assertNotNull(AuthValidation.validateFfUid("12345-6789")) // special char
        assertNull(AuthValidation.validateFfUid("1234567890")) // 10 digits (min)
        assertNull(AuthValidation.validateFfUid("0098765432")) // 10 digits
        assertNull(AuthValidation.validateFfUid("12345678901")) // 11 digits
        assertNull(AuthValidation.validateFfUid("123456789012")) // 12 digits
        assertNull(AuthValidation.validateFfUid("1234567890123")) // 13 digits (max)
    }

    @Test
    fun mobileNumberValidation_requiresValidTenDigitNumber() {
        assertNotNull(AuthValidation.validateMobileNumber(""))
        assertNotNull(AuthValidation.validateMobileNumber("987654321")) // 9 digits
        assertNotNull(AuthValidation.validateMobileNumber("98765432100")) // 11 digits
        assertNotNull(AuthValidation.validateMobileNumber("98765abcde")) // letters
        assertNotNull(AuthValidation.validateMobileNumber("1234567890")) // invalid prefix
        assertNull(AuthValidation.validateMobileNumber("9876543210"))
        assertNull(AuthValidation.validateMobileNumber("6001234567"))
        org.junit.Assert.assertEquals("9876543210", AuthValidation.sanitizeMobileInput("+91 98765-43210"))
        org.junit.Assert.assertEquals("9876543210", AuthValidation.sanitizeMobileInput("09876543210"))
        org.junit.Assert.assertEquals("9123456789", AuthValidation.sanitizeMobileInput("9123456789"))
        val rawHash = AuthValidation.hashMobileForRegistry("9876543210")
        org.junit.Assert.assertEquals(64, rawHash.length)
        org.junit.Assert.assertEquals(rawHash, AuthValidation.hashMobileForRegistry("+91 98765-43210"))
        org.junit.Assert.assertEquals(rawHash, AuthValidation.hashMobileForRegistry("09876543210"))
        val fallbackMobileHash = AuthValidation.hashMobileFallbackForEmailRegistry("9876543210")
        org.junit.Assert.assertEquals(64, fallbackMobileHash.length)
        org.junit.Assert.assertEquals(fallbackMobileHash, AuthValidation.hashMobileFallbackForEmailRegistry("+91 98765-43210"))
        org.junit.Assert.assertNotEquals(rawHash, fallbackMobileHash)
        val fallbackRefHash = AuthValidation.hashReferralFallbackForEmailRegistry("mb-123456")
        org.junit.Assert.assertEquals(64, fallbackRefHash.length)
        org.junit.Assert.assertEquals(fallbackRefHash, AuthValidation.hashReferralFallbackForEmailRegistry("MB123456"))
    }

    @Test
    fun registerGmailValidation_acceptsOnlyValidGmailAddresses() {
        assertNotNull(AuthValidation.validateRegisterGmail(""))
        assertNotNull(AuthValidation.validateRegisterGmail("not-an-email"))
        assertNotNull(AuthValidation.validateRegisterGmail("player@yahoo.com"))
        assertNotNull(AuthValidation.validateRegisterGmail("player@outlook.com"))
        assertNull(AuthValidation.validateRegisterGmail("moinplayer@gmail.com"))
        assertNull(AuthValidation.validateRegisterGmail("  Moin.Player+1@GMAIL.COM  "))
    }

    @Test
    fun loginEmailAndPasswordValidation_checksRequiredAndMinSixChars() {
        assertNotNull(AuthValidation.validateLoginEmail(""))
        assertNotNull(AuthValidation.validateLoginEmail("invalid"))
        val nonGmailErr = AuthValidation.validateLoginEmail("player@yahoo.com")
        assertNotNull(nonGmailErr)
        assert(nonGmailErr!!.contains("Invalid email", ignoreCase = true))
        assertNull(AuthValidation.validateLoginEmail("player@gmail.com"))
        assert(AuthValidation.hashEmailForRegistry("  Player@Gmail.com ").length == 64)

        assertNotNull(AuthValidation.validateRegisterPassword(""))
        assertNotNull(AuthValidation.validateRegisterPassword("12345")) // 5 chars (< 6)
        assertNull(AuthValidation.validateRegisterPassword("123456")) // 6 chars (min)
        assertNull(AuthValidation.validateRegisterPassword("12345678")) // 8 chars

        assertNotNull(AuthValidation.validateLoginPassword(""))
        assertNull(AuthValidation.validateLoginPassword("anypass"))
    }

    @Test
    fun resolveInvalidCredentialError_neverFalselyBlamesEmailWhenAmbiguous() {
        val knownEmailErr = AuthManager.resolveInvalidCredentialError(true)
        assert(knownEmailErr.field == AuthErrorField.PASSWORD)
        assert(knownEmailErr.message == "Incorrect email or password.")

        val ambiguousErr = AuthManager.resolveInvalidCredentialError(false)
        assert(ambiguousErr.field == AuthErrorField.NONE)
        assert(!ambiguousErr.message.contains("not registered", ignoreCase = true))
        assert(ambiguousErr.message == "Incorrect email or password.")
    }

    @Test
    fun referralCodeValidation_sanitizesAndValidatesOptionalCode() {
        org.junit.Assert.assertEquals("MB123456", AuthValidation.sanitizeReferralCode("  mb-123456  "))
        org.junit.Assert.assertEquals("MB12345678901234", AuthValidation.sanitizeReferralCode("mb123456789012345678"))
        org.junit.Assert.assertFalse(AuthValidation.isCompleteReferralCode(""))
        org.junit.Assert.assertFalse(AuthValidation.isCompleteReferralCode("MB123"))
        org.junit.Assert.assertFalse(AuthValidation.isCompleteReferralCode("MB12345")) // 7 chars
        org.junit.Assert.assertTrue(AuthValidation.isCompleteReferralCode("MB123456")) // 8 chars (full code)
        assertNull(AuthValidation.validateOptionalReferralCode(""))
        assertNull(AuthValidation.validateOptionalReferralCode("   "))
        assertNull(AuthValidation.validateOptionalReferralCode("MB123456"))
        assertNotNull(AuthValidation.validateOptionalReferralCode("AB1")) // too short (<4)
    }
}
