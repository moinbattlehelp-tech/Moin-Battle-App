package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.util.FcmNotificationPayload
import com.example.util.FcmTokenManager
import com.example.util.NotificationHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FcmTerminatedDeliveryTest {

    @Test
    fun manifestMetadataAndService_areConfiguredForTerminatedStateFcmDelivery() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager

        val appInfo = pm.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        val metaData = appInfo.metaData
        assertNotNull("Manifest application meta-data must exist", metaData)

        assertEquals(
            NotificationHelper.CHANNEL_ID,
            metaData.getString("com.google.firebase.messaging.default_notification_channel_id")
        )
        assertEquals(
            R.drawable.ic_stat_moin_battle,
            metaData.getInt("com.google.firebase.messaging.default_notification_icon")
        )

        val messagingIntent = Intent("com.google.firebase.MESSAGING_EVENT").setPackage(context.packageName)
        val services = pm.queryIntentServices(messagingIntent, PackageManager.GET_RESOLVED_FILTER)
        val appService = services.firstOrNull {
            it.serviceInfo.name == "com.example.util.MoinBattleFirebaseMessagingService"
        }
        assertNotNull("MoinBattleFirebaseMessagingService must be registered for MESSAGING_EVENT", appService)
        assertFalse("MoinBattleFirebaseMessagingService must have android:exported=false", appService!!.serviceInfo.exported)
    }

    @Test
    fun applicationStartup_createsHighImportanceNotificationChannel() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        NotificationHelper.createNotificationChannel(context)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = nm.getNotificationChannel(NotificationHelper.CHANNEL_ID)
        assertNotNull("Default FCM notification channel must exist", channel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
    }

    @Test
    fun fcmTokenManager_persistsAndClearsActiveUserIdForColdStartWake() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        FcmTokenManager.setActiveUserId(context, "player_uid_777")
        assertEquals("player_uid_777", FcmTokenManager.getActiveUserId(context))
        assertTrue(NotificationHelper.shouldDisplayForUser("player_uid_777", FcmTokenManager.getActiveUserId(context)))
        assertFalse(NotificationHelper.shouldDisplayForUser("other_uid_999", FcmTokenManager.getActiveUserId(context)))

        FcmTokenManager.setActiveUserId(context, null)
        assertNull(FcmTokenManager.getActiveUserId(context))
        assertFalse(NotificationHelper.shouldDisplayForUser("player_uid_777", FcmTokenManager.getActiveUserId(context)))
    }

    @Test
    fun showFcmNotification_doesNotMarkDeliveredWhenPermissionDenied_andPostsOnceWhenGranted() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val payload = FcmNotificationPayload(
            title = "Match Starting Soon",
            body = "Room ID & Password released in Matches tab",
            type = "MATCH",
            targetScreen = "MATCHES",
            targetId = "match_101",
            notificationId = "fcm_notif_terminated_101",
            targetUserId = "player_uid_777"
        )

        // Without POST_NOTIFICATIONS permission, posting returns false and does NOT permanently suppress retries
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(NotificationHelper.showFcmNotification(app, payload))
        assertFalse(NotificationHelper.isNotificationDelivered(app, payload.notificationId))

        // Once granted, posting succeeds, creates tray notification, and deduplicates subsequent deliveries
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(NotificationHelper.showFcmNotification(app, payload))
        assertTrue(NotificationHelper.isNotificationDelivered(app, payload.notificationId))

        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertEquals(1, shadowOf(nm).size())

        // Duplicate suppressed
        assertFalse(NotificationHelper.showFcmNotification(app, payload))
        assertEquals(1, shadowOf(nm).size())
    }

    @Test
    fun allNotificationBuilders_useMoinBattleMonochromeSmallIcon_withoutTrophyPath() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancelAll()

        NotificationHelper.showFcmNotification(
            app,
            FcmNotificationPayload(
                title = "FCM Alert",
                body = "New announcement",
                notificationId = "icon_test_fcm"
            )
        )
        NotificationHelper.sendRoomCredentialsNotification(
            context = app,
            tournamentTitle = "Solo Match #1",
            roomId = "998877",
            roomPassword = "55",
            notifKey = "icon_test_room"
        )
        NotificationHelper.sendBalanceCreditedNotification(
            context = app,
            title = "Deposit Added",
            message = "+₹50 credited",
            notifKey = "icon_test_balance"
        )
        NotificationHelper.sendLiveMatchNotification(
            context = app,
            tournamentTitle = "Squad Match #2",
            tournamentId = "tourney_2",
            notifKey = "icon_test_live"
        )

        val largeBitmap = NotificationHelper.getNotificationLargeIconBitmap(app)
        assertNotNull("Large notification logo bitmap must decode successfully", largeBitmap)
        assertEquals(largeBitmap!!.width, largeBitmap.height)

        val posted = shadowOf(nm).allNotifications
        assertEquals(4, posted.size)
        for (notification in posted) {
            assertEquals(R.drawable.ic_stat_moin_battle, notification.smallIcon.resId)
            assertNotNull("Every notification must include the full-color Moin Battle largeIcon", notification.getLargeIcon())
        }
    }

    @Test
    fun oneAdminSendProducesOneNotification_andTwoAdminSendsProduceTwoNotifications() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancelAll()

        // Admin Send #1 (notification + data payload)
        val send1 = NotificationHelper.parseFcmPayload(
            notificationTitle = "Solo Match Update",
            notificationBody = "Room ID is live now!",
            data = mapOf(
                "title" to "Solo Match Update",
                "message" to "Room ID is live now!",
                "type" to "MATCH",
                "targetScreen" to "MATCHES",
                "targetId" to "match_500",
                "notificationId" to "admin_send_1"
            ),
            messageId = "fcm_msg_1001"
        )

        assertTrue("First admin send must post 1 notification", NotificationHelper.showFcmNotification(app, send1))
        assertEquals(1, shadowOf(nm).allNotifications.size)

        // Same admin send replayed with same notificationId (even different messageId) -> MUST NOT duplicate
        val send1Duplicate = NotificationHelper.parseFcmPayload(
            notificationTitle = "Solo Match Update",
            notificationBody = "Room ID is live now!",
            data = mapOf(
                "title" to "Solo Match Update",
                "message" to "Room ID is live now!",
                "type" to "MATCH",
                "targetScreen" to "MATCHES",
                "targetId" to "match_500",
                "notificationId" to "admin_send_1"
            ),
            messageId = "fcm_msg_1001_retry"
        )
        assertFalse("Duplicate of same notificationId must be suppressed", NotificationHelper.showFcmNotification(app, send1Duplicate))
        assertEquals(1, shadowOf(nm).allNotifications.size)

        // Same messageId replayed without notificationId -> MUST NOT duplicate
        val send1SameMsgId = NotificationHelper.parseFcmPayload(
            notificationTitle = "Solo Match Update",
            notificationBody = "Room ID is live now!",
            data = mapOf("type" to "MATCH"),
            messageId = "fcm_msg_1001"
        )
        assertFalse("Duplicate of same messageId must be suppressed", NotificationHelper.showFcmNotification(app, send1SameMsgId))
        assertEquals(1, shadowOf(nm).allNotifications.size)

        // Admin Send #2 (even with identical title/body/targetId, distinct send ID) -> MUST produce 2nd notification
        val send2 = NotificationHelper.parseFcmPayload(
            notificationTitle = "Solo Match Update",
            notificationBody = "Room ID is live now!",
            data = mapOf(
                "title" to "Solo Match Update",
                "message" to "Room ID is live now!",
                "type" to "MATCH",
                "targetScreen" to "MATCHES",
                "targetId" to "match_500",
                "notificationId" to "admin_send_2"
            ),
            messageId = "fcm_msg_1002"
        )
        assertTrue("Second distinct admin send must post a 2nd notification", NotificationHelper.showFcmNotification(app, send2))
        assertEquals(2, shadowOf(nm).allNotifications.size)

        // Verify icons, channel, and tap PendingIntent preserved on every posted notification
        for (notification in shadowOf(nm).allNotifications) {
            assertEquals(NotificationHelper.CHANNEL_ID, notification.channelId)
            assertEquals(R.drawable.ic_stat_moin_battle, notification.smallIcon.resId)
            assertNotNull(notification.getLargeIcon())
            assertNotNull("Notification tap contentIntent must be preserved", notification.contentIntent)
        }
    }
}
