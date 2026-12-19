package com.example.util

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Firebase Cloud Messaging (FCM) receiver service for MOIN BATTLE.
 *
 * Handles:
 * 1. Device token generation & refresh via [onNewToken], persisting locally and syncing to Firestore.
 * 2. Foreground, background (data payload), and woken push messages via [onMessageReceived],
 *    supporting both `notification` and `data` payloads (`title`, `message`/`body`, `type`,
 *    `targetScreen`, `targetId`, `notificationId`) without duplicates.
 */
class MoinBattleFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        try {
            Log.i(TAG_TOKEN, "FCM onNewToken triggered")
            FcmTokenManager.onNewTokenReceived(applicationContext, token)
        } catch (t: Throwable) {
            Log.e(TAG_TOKEN, "Protected exception in onNewToken: ${t.message}", t)
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        try {
            val dataMap = remoteMessage.data
            val notif = remoteMessage.notification
            Log.i(
                TAG_MESSAGE,
                "FCM onMessageReceived: messageId=${remoteMessage.messageId}, " +
                    "hasNotification=${notif != null}, dataKeys=${dataMap.keys}"
            )

            val payload = NotificationHelper.parseFcmPayload(
                notificationTitle = notif?.title,
                notificationBody = notif?.body,
                data = dataMap,
                messageId = remoteMessage.messageId
            )

            val authUid = try {
                FirebaseAuth.getInstance().currentUser?.uid
            } catch (_: Throwable) {
                null
            }
            val currentUid = authUid?.takeIf { it.isNotBlank() }
                ?: FcmTokenManager.getActiveUserId(applicationContext)

            if (!NotificationHelper.shouldDisplayForUser(payload.targetUserId, currentUid)) {
                Log.w(
                    TAG_MESSAGE,
                    "Ignoring FCM message intended for userId=${payload.targetUserId} (currentUid=$currentUid)"
                )
                return
            }

            NotificationHelper.showFcmNotification(
                context = applicationContext,
                payload = payload
            )
        } catch (t: Throwable) {
            Log.e(TAG_MESSAGE, "Protected exception in onMessageReceived: ${t.message}", t)
        }
    }

    companion object {
        const val TAG_FCM = "MOIN_FCM"
        const val TAG_TOKEN = "MOIN_FCM_TOKEN"
        const val TAG_MESSAGE = "MOIN_FCM_MESSAGE"
    }
}
