package com.example.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

data class FcmNotificationPayload(
    val title: String,
    val body: String,
    val type: String = "SYSTEM",
    val targetScreen: String = "",
    val targetId: String = "",
    val notificationId: String = "",
    val targetUserId: String = "",
    val messageId: String = ""
) {
    fun dedupKey(): String {
        if (notificationId.isNotBlank()) return notificationId.trim()
        if (messageId.isNotBlank()) return messageId.trim()
        return "${type.trim().uppercase()}_${targetScreen.trim().uppercase()}_${targetId.trim()}_${title.trim()}_${body.trim().hashCode()}"
    }
}

object NotificationHelper {
    private val fcmDisplayLock = Any()
    const val CHANNEL_ID = "moin_battle_room_alerts"
    private const val CHANNEL_NAME = "Room Credentials & Alerts"
    private const val CHANNEL_DESC = "Notifications for match room ID, passwords and prize credits"
    private const val TAG_FCM_MESSAGE = "MOIN_FCM_MESSAGE"

    private const val PREFS_NAME = "moin_battle_delivered_notifs"
    private const val KEY_DELIVERED_IDS = "delivered_notification_ids"
    private const val KEY_READ_PREFIX = "locally_read_notifs_"
    private const val MAX_DELIVERED_CACHE = 400

    const val EXTRA_TARGET_SCREEN = "targetScreen"
    const val EXTRA_TARGET_ID = "targetId"
    const val EXTRA_NOTIFICATION_TYPE = "type"
    const val EXTRA_NOTIFICATION_ID = "notificationId"
    const val EXTRA_LEGACY_NAVIGATE_TO = "NAVIGATE_TO"
    const val EXTRA_LEGACY_TOURNAMENT_ID = "TOURNAMENT_ID"

    fun getLocallyReadNotificationIds(context: Context, userId: String): Set<String> {
        if (userId.isBlank()) return emptySet()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_READ_PREFIX + userId, emptySet()) ?: emptySet()
    }

    fun markNotificationsLocallyRead(context: Context, userId: String, notifIds: Collection<String>) {
        if (userId.isBlank() || notifIds.isEmpty()) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getStringSet(KEY_READ_PREFIX + userId, emptySet())?.toMutableSet() ?: mutableSetOf()
        var changed = false
        for (id in notifIds) {
            if (id.isNotBlank() && existing.add(id)) {
                changed = true
            }
        }
        if (changed) {
            prefs.edit().putStringSet(KEY_READ_PREFIX + userId, existing).apply()
        }
    }

    @Synchronized
    fun isNotificationDelivered(context: Context, notifKey: String): Boolean {
        val cleanKey = notifKey.trim()
        if (cleanKey.isBlank()) return false
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val set = prefs.getStringSet(KEY_DELIVERED_IDS, emptySet()) ?: emptySet()
            set.contains(cleanKey)
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized
    fun markNotificationDelivered(context: Context, notifKey: String) {
        val cleanKey = notifKey.trim()
        if (cleanKey.isBlank()) return
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getStringSet(KEY_DELIVERED_IDS, emptySet()) ?: emptySet()
            val set = LinkedHashSet<String>(existing)
            set.add(cleanKey)
            while (set.size > MAX_DELIVERED_CACHE) {
                val first = set.iterator().next()
                set.remove(first)
            }
            prefs.edit().putStringSet(KEY_DELIVERED_IDS, set).apply()
        } catch (_: Throwable) {}
    }

    fun createNotificationChannel(context: Context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val importance = NotificationManager.IMPORTANCE_HIGH
                val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, importance).apply {
                    description = CHANNEL_DESC
                    enableVibration(true)
                }
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                notificationManager?.createNotificationChannel(channel)
            }
        } catch (t: Throwable) {
            Log.e("MOIN_FCM", "Failed to create notification channel: ${t.message}", t)
        }
    }

    @Volatile
    private var cachedLargeIconBitmap: Bitmap? = null

    /**
     * Loads the full-color Moin Battle logo (`ic_notif_large_moin_battle` / `app_logo`) centered
     * on a square transparent canvas with safe padding and preserved 1:1 aspect ratio so Android
     * notification shades never crop, stretch, or clip the Crown, MOIN BATTLE text, or controller.
     */
    fun getNotificationLargeIconBitmap(context: Context): Bitmap? {
        cachedLargeIconBitmap?.takeIf { !it.isRecycled }?.let { return it }
        return synchronized(this) {
            cachedLargeIconBitmap?.takeIf { !it.isRecycled }?.let { return@synchronized it }
            try {
                // ic_notif_large_moin_battle is already the exact uploaded logo centered on a 256x256
                // transparent canvas (192x192 logo + 32px transparent padding on all 4 sides).
                val padded = BitmapFactory.decodeResource(context.resources, R.drawable.ic_notif_large_moin_battle)
                if (padded != null) {
                    cachedLargeIconBitmap = padded
                    return@synchronized padded
                }
                val source = BitmapFactory.decodeResource(context.resources, R.drawable.app_logo)
                    ?: return@synchronized null
                val canvasSize = 256
                val output = Bitmap.createBitmap(canvasSize, canvasSize, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(output)
                canvas.drawColor(Color.TRANSPARENT)

                // Preserve exact aspect ratio inside a 192x192 centered bounding box (32px padding on each side)
                val maxInner = 192f
                val srcW = source.width.coerceAtLeast(1).toFloat()
                val srcH = source.height.coerceAtLeast(1).toFloat()
                val scale = minOf(maxInner / srcW, maxInner / srcH)
                val dstW = srcW * scale
                val dstH = srcH * scale
                val left = (canvasSize - dstW) / 2f
                val top = (canvasSize - dstH) / 2f
                val dstRect = RectF(left, top, left + dstW, top + dstH)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(source, Rect(0, 0, source.width, source.height), dstRect, paint)
                cachedLargeIconBitmap = output
                output
            } catch (t: Throwable) {
                Log.w("MOIN_FCM", "Failed to decode notification large icon bitmap: ${t.message}")
                null
            }
        }
    }

    /**
     * Parses an incoming FCM notification and/or data payload into a normalized [FcmNotificationPayload].
     */
    fun parseFcmPayload(
        notificationTitle: String?,
        notificationBody: String?,
        data: Map<String, String>?,
        messageId: String? = null
    ): FcmNotificationPayload {
        val safeData = data ?: emptyMap()
        val dataTitle = safeData["title"]?.trim().orEmpty()
        val dataBody = safeData["message"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: safeData["body"]?.trim().orEmpty()

        val resolvedTitle = when {
            dataTitle.isNotEmpty() -> dataTitle
            !notificationTitle.isNullOrBlank() -> notificationTitle.trim()
            else -> "MOIN BATTLE"
        }

        val resolvedBody = when {
            dataBody.isNotEmpty() -> dataBody
            !notificationBody.isNullOrBlank() -> notificationBody.trim()
            else -> ""
        }

        val resolvedType = (safeData["type"] ?: "SYSTEM").trim().uppercase().ifEmpty { "SYSTEM" }
        val resolvedTargetScreen = (
            safeData["targetScreen"]
                ?: safeData["target_screen"]
                ?: safeData[EXTRA_LEGACY_NAVIGATE_TO]
                ?: ""
            ).trim()
        val resolvedTargetId = (
            safeData["targetId"]
                ?: safeData["target_id"]
                ?: safeData["tournamentId"]
                ?: safeData["matchId"]
                ?: safeData[EXTRA_LEGACY_TOURNAMENT_ID]
                ?: ""
            ).trim()
        val resolvedNotificationId = (
            safeData["notificationId"]
                ?: safeData["notification_id"]
                ?: safeData["id"]
                ?: messageId
                ?: ""
            ).trim()
        val resolvedTargetUserId = (
            safeData["userId"]
                ?: safeData["uid"]
                ?: safeData["recipientId"]
                ?: ""
            ).trim()

        return FcmNotificationPayload(
            title = resolvedTitle,
            body = resolvedBody,
            type = resolvedType,
            targetScreen = resolvedTargetScreen,
            targetId = resolvedTargetId,
            notificationId = resolvedNotificationId,
            targetUserId = resolvedTargetUserId,
            messageId = messageId?.trim().orEmpty()
        )
    }

    /**
     * Normalizes `targetScreen` and `type` into a canonical screen destination key:
     * `"MATCHES"`, `"WALLET"`, `"HOME"`, `"LEADERBOARD"`, `"REFER"`, `"PROFILE"`, `"SUPPORT_CHAT"`, or `""`.
     */
    fun resolveTargetScreenKey(targetScreen: String?, type: String?): String {
        val screenNorm = targetScreen?.trim()?.uppercase().orEmpty()
        val typeNorm = type?.trim()?.uppercase().orEmpty()

        return when (screenNorm) {
            "MATCHES", "MATCH", "MY_MATCHES", "MYMATCHES", "TOURNAMENT", "TOURNAMENTS" -> "MATCHES"
            "WALLET", "DEPOSIT", "DEPOSITS", "WITHDRAWAL", "WITHDRAWALS", "TRANSACTIONS" -> "WALLET"
            "HOME", "DASHBOARD" -> "HOME"
            "LEADERBOARD", "RANKS", "RANKING" -> "LEADERBOARD"
            "REFER", "REFERRAL" -> "REFER"
            "PROFILE", "ACCOUNT" -> "PROFILE"
            "SUPPORT", "SUPPORT_CHAT", "CHAT" -> "SUPPORT_CHAT"
            "RULES" -> "RULES"
            else -> when (typeNorm) {
                "MATCH", "ROOM", "TOURNAMENT" -> "MATCHES"
                "WALLET", "DEPOSIT", "WITHDRAWAL", "WINNING", "REFUND" -> "WALLET"
                else -> ""
            }
        }
    }

    /**
     * Ensures user-targeted notifications are only displayed if that same user is currently signed in.
     * Broadcast notifications (`targetUserId` empty or `"all"`) are allowed for signed-in users.
     */
    fun shouldDisplayForUser(targetUserId: String, currentAuthUid: String?): Boolean {
        val cleanTarget = targetUserId.trim()
        if (cleanTarget.isEmpty() ||
            cleanTarget.equals("all", ignoreCase = true) ||
            cleanTarget.equals("broadcast", ignoreCase = true)
        ) {
            return true
        }
        return !currentAuthUid.isNullOrBlank() && currentAuthUid.trim() == cleanTarget
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    /**
     * Displays a system tray notification from an incoming FCM message.
     * Deduplicates against Firestore in-app notifications using [FcmNotificationPayload.dedupKey].
     */
    fun showFcmNotification(
        context: Context,
        payload: FcmNotificationPayload
    ): Boolean {
        return synchronized(fcmDisplayLock) {
            try {
                if (payload.title.isBlank() && payload.body.isBlank()) {
                    Log.w(TAG_FCM_MESSAGE, "Skipping empty FCM notification payload")
                    return@synchronized false
                }

                val dedupKey = payload.dedupKey()
                if (isNotificationDelivered(context, dedupKey)) {
                    Log.d(TAG_FCM_MESSAGE, "Duplicate notification suppressed (key=$dedupKey)")
                    return@synchronized false
                }
                if (payload.notificationId.isNotBlank() && isNotificationDelivered(context, payload.notificationId)) {
                    Log.d(TAG_FCM_MESSAGE, "Duplicate notificationId suppressed (id=${payload.notificationId})")
                    return@synchronized false
                }
                if (payload.messageId.isNotBlank() && isNotificationDelivered(context, payload.messageId)) {
                    Log.d(TAG_FCM_MESSAGE, "Duplicate messageId suppressed (messageId=${payload.messageId})")
                    return@synchronized false
                }

                if (!hasNotificationPermission(context)) {
                    Log.w(TAG_FCM_MESSAGE, "POST_NOTIFICATIONS permission not granted; skipping tray notification")
                    return@synchronized false
                }

                createNotificationChannel(context)

                val resolvedScreenKey = resolveTargetScreenKey(payload.targetScreen, payload.type)
                val intent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(EXTRA_TARGET_SCREEN, payload.targetScreen.ifBlank { resolvedScreenKey })
                    putExtra(EXTRA_TARGET_ID, payload.targetId)
                    putExtra(EXTRA_NOTIFICATION_TYPE, payload.type)
                    putExtra(EXTRA_NOTIFICATION_ID, payload.notificationId)
                    if (resolvedScreenKey.isNotEmpty()) {
                        putExtra(EXTRA_LEGACY_NAVIGATE_TO, resolvedScreenKey)
                    }
                    if (payload.targetId.isNotEmpty()) {
                        putExtra(EXTRA_LEGACY_TOURNAMENT_ID, payload.targetId)
                    }
                }

                val requestCode = dedupKey.hashCode()
                val pendingIntent = PendingIntent.getActivity(
                    context,
                    requestCode,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val displayTitle = payload.title.ifBlank { "Moin Battle" }
                val displayBody = payload.body.ifBlank { "Tap to open Moin Battle" }

                val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_moin_battle)
                    .setLargeIcon(getNotificationLargeIconBitmap(context))
                    .setContentTitle(displayTitle)
                    .setContentText(displayBody)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(displayBody))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setContentIntent(pendingIntent)
                    .setAutoCancel(true)

                if (!postNotificationSafely(context, requestCode, builder.build())) {
                    return false
                }
                markNotificationDelivered(context, dedupKey)
                if (payload.notificationId.isNotBlank()) {
                    markNotificationDelivered(context, payload.notificationId)
                }
                if (payload.messageId.isNotBlank()) {
                    markNotificationDelivered(context, payload.messageId)
                }
                Log.i(TAG_FCM_MESSAGE, "Displayed FCM notification (key=$dedupKey, screen=$resolvedScreenKey, targetId=${payload.targetId})")
                true
            } catch (t: Throwable) {
                Log.e(TAG_FCM_MESSAGE, "Failed to display FCM notification: ${t.message}", t)
                false
            }
        }
    }

    fun sendRoomCredentialsNotification(
        context: Context,
        tournamentTitle: String,
        roomId: String,
        roomPassword: String,
        notifKey: String = ""
    ) {
        try {
            val effectiveKey = notifKey.ifBlank { "${tournamentTitle}_${roomId}_${roomPassword}" }
            if (isNotificationDelivered(context, effectiveKey)) {
                return
            }
            markNotificationDelivered(context, effectiveKey)

            if (!hasNotificationPermission(context)) {
                return
            }
            createNotificationChannel(context)

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_TARGET_SCREEN, "MATCHES")
                putExtra(EXTRA_LEGACY_NAVIGATE_TO, "MATCHES")
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                roomId.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_moin_battle)
                .setLargeIcon(getNotificationLargeIconBitmap(context))
                .setContentTitle("🎮 Room ID & Pass Released!")
                .setContentText("$tournamentTitle: Room ID: $roomId | Pass: $roomPassword")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("$tournamentTitle\n\nRoom ID: $roomId\nPassword: $roomPassword\n\nOpen Free Fire and enter Room now!")
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)

            postNotificationSafely(context, tournamentTitle.hashCode(), builder.build())
        } catch (e: Exception) {
            Log.e("NotificationHelper", "Failed to show room notification: ${e.message}")
        }
    }

    fun sendBalanceCreditedNotification(
        context: Context,
        title: String,
        message: String,
        notifKey: String = "",
        targetScreen: String = "",
        targetId: String = "",
        type: String = ""
    ) {
        try {
            val effectiveKey = notifKey.ifBlank { "${title}_${message.hashCode()}" }
            if (isNotificationDelivered(context, effectiveKey)) {
                return
            }
            markNotificationDelivered(context, effectiveKey)

            if (!hasNotificationPermission(context)) {
                return
            }
            createNotificationChannel(context)

            val resolvedScreenKey = resolveTargetScreenKey(targetScreen, type)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (resolvedScreenKey.isNotEmpty()) {
                    putExtra(EXTRA_TARGET_SCREEN, resolvedScreenKey)
                    putExtra(EXTRA_LEGACY_NAVIGATE_TO, resolvedScreenKey)
                }
                if (targetId.isNotEmpty()) {
                    putExtra(EXTRA_TARGET_ID, targetId)
                    putExtra(EXTRA_LEGACY_TOURNAMENT_ID, targetId)
                }
                if (type.isNotEmpty()) {
                    putExtra(EXTRA_NOTIFICATION_TYPE, type)
                }
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                effectiveKey.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_moin_battle)
                .setLargeIcon(getNotificationLargeIconBitmap(context))
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)

            postNotificationSafely(context, effectiveKey.hashCode(), builder.build())
        } catch (_: Exception) {}
    }

    fun sendLiveMatchNotification(
        context: Context,
        tournamentTitle: String,
        tournamentId: String,
        notifKey: String = ""
    ) {
        try {
            val effectiveKey = notifKey.ifBlank { "${tournamentId}_LIVE" }
            if (isNotificationDelivered(context, effectiveKey)) {
                Log.d("NotificationHelper", "Live notification $effectiveKey already delivered. Skipping duplicate.")
                return
            }

            if (!hasNotificationPermission(context)) {
                return
            }
            createNotificationChannel(context)

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_TARGET_SCREEN, "MATCHES")
                putExtra(EXTRA_TARGET_ID, tournamentId)
                putExtra(EXTRA_NOTIFICATION_TYPE, "MATCH")
                putExtra(EXTRA_LEGACY_NAVIGATE_TO, "MATCHES")
                putExtra(EXTRA_LEGACY_TOURNAMENT_ID, tournamentId)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                tournamentId.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_moin_battle)
                .setLargeIcon(getNotificationLargeIconBitmap(context))
                .setContentTitle("🔴 Match is LIVE!")
                .setContentText("Your match is now LIVE! Tap to view Room ID & Password.")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("$tournamentTitle\n\nYour match is now LIVE! Tap to view Room ID & Password.")
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)

            if (postNotificationSafely(context, tournamentId.hashCode(), builder.build())) {
                markNotificationDelivered(context, effectiveKey)
            }
        } catch (e: Exception) {
            Log.e("NotificationHelper", "Failed to show live match notification: ${e.message}")
        }
    }

    private fun postNotificationSafely(
        context: Context,
        notificationId: Int,
        notification: android.app.Notification
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
            true
        } catch (se: SecurityException) {
            Log.w("NotificationHelper", "Notification blocked by OS permission: ${se.message}")
            false
        }
    }
}
