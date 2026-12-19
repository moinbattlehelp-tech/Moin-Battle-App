package com.example.data.model

/**
 * Pure domain helpers for Notification Center read/seen semantics.
 *
 * - Personal notifications (`userId == currentUid`, not broadcast) persist `read: true`
 *   directly on `/notifications/{notifId}`.
 * - Shared broadcast notifications (`isBroadcast == true` or `userId == "all"` / `"ALL"`)
 *   persist per-user read IDs in `/users/{uid}/meta/read_notifications` so marking a
 *   broadcast read never hides it for other users and survives restarts and logout/login.
 */
object NotificationReadPolicy {

    const val USER_READ_NOTIFICATIONS_META_DOC = "read_notifications"
    const val FIELD_READ_IDS = "readIds"

    data class ReadTargets(
        val personalIds: List<String>,
        val broadcastIds: List<String>
    ) {
        val allIds: Set<String>
            get() = (personalIds + broadcastIds).toSet()

        fun isEmpty(): Boolean = personalIds.isEmpty() && broadcastIds.isEmpty()
    }

    fun isBroadcastNotification(notification: InAppNotification): Boolean {
        return notification.isBroadcast || notification.userId.equals("all", ignoreCase = true)
    }

    fun isPersonalNotificationOwnedBy(notification: InAppNotification, userId: String): Boolean {
        if (userId.isBlank()) return false
        return !isBroadcastNotification(notification) && notification.userId == userId
    }

    /**
     * Resolves effective read status for a notification from Firestore data.
     * - For shared broadcasts, read status comes strictly from the signed-in user's
     *   Firestore `users/{uid}/meta/read_notifications.readIds` set.
     * - For personal notifications, read status comes directly from the document's `read` field.
     */
    fun resolveReadState(
        notification: InAppNotification,
        userReadBroadcastIds: Set<String>
    ): InAppNotification {
        return if (isBroadcastNotification(notification)) {
            val isReadForUser = notification.id.isNotBlank() && notification.id in userReadBroadcastIds
            if (notification.read == isReadForUser) notification else notification.copy(read = isReadForUser)
        } else {
            notification
        }
    }

    fun filterUnreadNotifications(notifications: List<InAppNotification>): List<InAppNotification> {
        return notifications.filter { !it.read }
    }

    /**
     * Partitions displayed unread notifications into ownership-verified personal document IDs
     * and shared broadcast IDs for the signed-in [userId].
     * Any notification belonging to a different user is strictly excluded.
     */
    fun partitionNotificationsToMarkRead(
        userId: String,
        displayedNotifications: List<InAppNotification>
    ): ReadTargets {
        if (userId.isBlank() || displayedNotifications.isEmpty()) {
            return ReadTargets(emptyList(), emptyList())
        }

        val personalIds = LinkedHashSet<String>()
        val broadcastIds = LinkedHashSet<String>()

        for (notification in displayedNotifications) {
            val cleanId = notification.id.trim()
            if (cleanId.isBlank() || notification.read) continue

            when {
                isBroadcastNotification(notification) -> broadcastIds.add(cleanId)
                isPersonalNotificationOwnedBy(notification, userId) -> personalIds.add(cleanId)
                // Strictly ignore notifications belonging to any other userId
            }
        }

        return ReadTargets(
            personalIds = personalIds.toList(),
            broadcastIds = broadcastIds.toList()
        )
    }
}
