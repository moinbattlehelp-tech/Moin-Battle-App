package com.example

import com.example.util.FcmTokenManager
import com.example.util.NotificationHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FcmIntegrationUnitTest {

    @Test
    fun computeTokenId_generatesDeterministic40CharHash_andDistinguishesDevices() {
        val tokenA = "fcm_token_device_A_1234567890_abcdef"
        val tokenB = "fcm_token_device_B_0987654321_fedcba"

        val idA1 = FcmTokenManager.computeTokenId(tokenA)
        val idA2 = FcmTokenManager.computeTokenId("  $tokenA  ")
        val idB = FcmTokenManager.computeTokenId(tokenB)

        assertEquals(40, idA1.length)
        assertEquals(idA1, idA2)
        assertNotEquals(idA1, idB)
        assertEquals("", FcmTokenManager.computeTokenId("   "))
    }

    @Test
    fun parseFcmPayload_supportsNotificationAndDataFields() {
        val data = mapOf(
            "title" to "🔴 Room ID Released!",
            "message" to "Free Fire Solo Match #42 is LIVE. Enter room now.",
            "type" to "match",
            "targetScreen" to "MATCHES",
            "targetId" to "tourney_42",
            "notificationId" to "notif_999",
            "userId" to "user_abc"
        )

        val payload = NotificationHelper.parseFcmPayload(
            notificationTitle = "Fallback Title",
            notificationBody = "Fallback Body",
            data = data,
            messageId = "msg_1"
        )

        assertEquals("🔴 Room ID Released!", payload.title)
        assertEquals("Free Fire Solo Match #42 is LIVE. Enter room now.", payload.body)
        assertEquals("MATCH", payload.type)
        assertEquals("MATCHES", payload.targetScreen)
        assertEquals("tourney_42", payload.targetId)
        assertEquals("notif_999", payload.notificationId)
        assertEquals("user_abc", payload.targetUserId)
        assertEquals("notif_999", payload.dedupKey())
    }

    @Test
    fun parseFcmPayload_fallsBackToNotificationPayloadAndBodyKey() {
        val payload = NotificationHelper.parseFcmPayload(
            notificationTitle = "Mega Tournament Announcement",
            notificationBody = null,
            data = mapOf("body" to "Join Sunday Grand Finale at 8 PM IST!"),
            messageId = "fcm_msg_777"
        )

        assertEquals("Mega Tournament Announcement", payload.title)
        assertEquals("Join Sunday Grand Finale at 8 PM IST!", payload.body)
        assertEquals("SYSTEM", payload.type)
        assertEquals("", payload.targetScreen)
        assertEquals("fcm_msg_777", payload.notificationId)
    }

    @Test
    fun resolveTargetScreenKey_mapsTargetScreenAndTypeCorrectly() {
        assertEquals("MATCHES", NotificationHelper.resolveTargetScreenKey("MATCHES", "MATCH"))
        assertEquals("MATCHES", NotificationHelper.resolveTargetScreenKey("my_matches", "SYSTEM"))
        assertEquals("MATCHES", NotificationHelper.resolveTargetScreenKey("", "MATCH"))
        assertEquals("WALLET", NotificationHelper.resolveTargetScreenKey("WALLET", "WALLET"))
        assertEquals("WALLET", NotificationHelper.resolveTargetScreenKey("", "WALLET"))
        assertEquals("HOME", NotificationHelper.resolveTargetScreenKey("HOME", "BROADCAST"))
        assertEquals("", NotificationHelper.resolveTargetScreenKey("", "BROADCAST"))
        assertEquals("", NotificationHelper.resolveTargetScreenKey("", "SYSTEM"))
    }

    @Test
    fun shouldDisplayForUser_preventsCrossAccountLeakageAfterLogoutOrSwitch() {
        // Broadcasts allowed
        assertTrue(NotificationHelper.shouldDisplayForUser("", "user_1"))
        assertTrue(NotificationHelper.shouldDisplayForUser("all", "user_1"))
        assertTrue(NotificationHelper.shouldDisplayForUser("ALL", null))

        // Account-specific notification only shown to matching logged-in UID
        assertTrue(NotificationHelper.shouldDisplayForUser("user_1", "user_1"))
        assertFalse(NotificationHelper.shouldDisplayForUser("user_1", "user_2"))
        assertFalse(NotificationHelper.shouldDisplayForUser("user_1", null))
    }
}
