package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.data.model.InAppNotification
import com.example.data.model.NotificationReadPolicy
import com.example.ui.components.NotificationCenterDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NotificationCenterReadTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun policy_filtersOnlyUnreadAndResolvesPerUserBroadcastReadState() {
        val personalUnread = InAppNotification(
            id = "p_unread",
            userId = "user_a",
            title = "Room ID Live",
            message = "Room 12345 Pass 999",
            type = "MATCH",
            read = false,
            isBroadcast = false
        )
        val personalRead = InAppNotification(
            id = "p_read",
            userId = "user_a",
            title = "Wallet Credited",
            message = "₹100 added",
            type = "WALLET",
            read = true,
            isBroadcast = false
        )
        val broadcast1 = InAppNotification(
            id = "b_seen",
            userId = "all",
            title = "Admin Announcement",
            message = "Weekend Cup Live",
            type = "BROADCAST",
            read = false,
            isBroadcast = true
        )
        val broadcast2 = InAppNotification(
            id = "b_new",
            userId = "ALL",
            title = "New Giveaway",
            message = "Join at 8 PM",
            type = "BROADCAST",
            read = false,
            isBroadcast = false // userId == "ALL" still counts as broadcast
        )

        val userAReadBroadcastIds = setOf("b_seen")
        val userBReadBroadcastIds = emptySet<String>()

        val resolvedForUserA = listOf(personalUnread, personalRead, broadcast1, broadcast2)
            .map { NotificationReadPolicy.resolveReadState(it, userAReadBroadcastIds) }
        val unreadForUserA = NotificationReadPolicy.filterUnreadNotifications(resolvedForUserA)

        assertEquals(listOf("p_unread", "b_new"), unreadForUserA.map { it.id })
        assertTrue(resolvedForUserA.first { it.id == "b_seen" }.read)

        // Broadcast read by User A must still remain unread for User B
        val resolvedBroadcastForUserB = NotificationReadPolicy.resolveReadState(broadcast1, userBReadBroadcastIds)
        assertFalse(resolvedBroadcastForUserB.read)
    }

    @Test
    fun policy_partitionEnforcesOwnershipAndDeduplicatesTargets() {
        val ownPersonal1 = InAppNotification(id = "own_1", userId = "uid_1", read = false)
        val ownPersonalDuplicate = InAppNotification(id = "own_1", userId = "uid_1", read = false)
        val ownAlreadyRead = InAppNotification(id = "own_read", userId = "uid_1", read = true)
        val otherUserPersonal = InAppNotification(id = "other_1", userId = "uid_2", read = false)
        val broadcast = InAppNotification(id = "bcast_1", userId = "all", read = false, isBroadcast = true)
        val blankId = InAppNotification(id = "   ", userId = "uid_1", read = false)

        val targets = NotificationReadPolicy.partitionNotificationsToMarkRead(
            userId = "uid_1",
            displayedNotifications = listOf(
                ownPersonal1,
                ownPersonalDuplicate,
                ownAlreadyRead,
                otherUserPersonal,
                broadcast,
                blankId
            )
        )

        assertEquals(listOf("own_1"), targets.personalIds)
        assertEquals(listOf("bcast_1"), targets.broadcastIds)
        assertFalse("other_1" in targets.allIds)
        assertFalse("own_read" in targets.allIds)
    }

    @Test
    fun dialog_displaysUnreadWithoutPrematureClear_thenShowsEmptyStateOnReopen() {
        val notif1 = InAppNotification(
            id = "n1",
            userId = "u1",
            title = "ROOM ID LIVE",
            message = "ID: 778899 Pass: 1234",
            type = "MATCH",
            read = false
        )
        val notif2 = InAppNotification(
            id = "n2",
            userId = "all",
            title = "Tournament Bonus",
            message = "Win double rewards tonight",
            type = "BROADCAST",
            read = false,
            isBroadcast = true
        )

        var unreadState by mutableStateOf(listOf(notif1, notif2))
        var dialogOpen by mutableStateOf(true)
        val markedBatches = mutableListOf<List<String>>()

        composeTestRule.setContent {
            if (dialogOpen) {
                NotificationCenterDialog(
                    unreadNotifications = unreadState,
                    onMarkDisplayedRead = { displayed ->
                        markedBatches.add(displayed.map { it.id })
                        // Simulate Firestore immediately persisting read=true and removing them from unreadState
                        unreadState = emptyList()
                    },
                    onNotificationClick = { dialogOpen = false },
                    onDismiss = { dialogOpen = false }
                )
            }
        }

        composeTestRule.waitForIdle()

        // 1. Mark-read persisted once with both displayed unread notifications (no duplicate calls)
        assertEquals(1, markedBatches.size)
        assertEquals(listOf("n1", "n2"), markedBatches.first())
        assertTrue(unreadState.isEmpty())

        // 2. Race-condition check: even though Firestore already cleared unreadState,
        // the currently open dialog MUST keep displaying both items until the user closes it.
        composeTestRule.onNodeWithText("ROOM ID LIVE").assertIsDisplayed()
        composeTestRule.onNodeWithText("Tournament Bonus").assertIsDisplayed()
        composeTestRule.onNodeWithTag("notifications_dialog_count").assertIsDisplayed()

        // 3. Close and reopen dialog -> read notifications must NOT reappear; clean empty state shown
        dialogOpen = false
        composeTestRule.waitForIdle()

        dialogOpen = true
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("notifications_empty_state").assertIsDisplayed()
        composeTestRule.onNodeWithText("No new notifications").assertIsDisplayed()
        composeTestRule.onNodeWithText("You're all caught up.").assertIsDisplayed()
        // No extra mark-read calls when empty
        assertEquals(1, markedBatches.size)
    }

    @Test
    fun dialog_whenFirestoreWriteFails_notificationsRemainUnreadOnReopen() {
        val notif1 = InAppNotification(
            id = "n_fail",
            userId = "u1",
            title = "Deposit Verified",
            message = "₹200 credited to wallet",
            type = "WALLET",
            read = false
        )

        var unreadState by mutableStateOf(listOf(notif1))
        var dialogOpen by mutableStateOf(true)
        var markAttempts = 0

        composeTestRule.setContent {
            if (dialogOpen) {
                NotificationCenterDialog(
                    unreadNotifications = unreadState,
                    onMarkDisplayedRead = {
                        markAttempts += 1
                        // Simulate Firestore write failure -> unreadState is NOT cleared
                    },
                    onNotificationClick = { dialogOpen = false },
                    onDismiss = { dialogOpen = false }
                )
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(1, markAttempts)
        composeTestRule.onNodeWithText("Deposit Verified").assertIsDisplayed()

        // Close and reopen -> notification was NOT falsely marked read and retries cleanly
        dialogOpen = false
        composeTestRule.waitForIdle()

        dialogOpen = true
        composeTestRule.waitForIdle()

        assertEquals(2, markAttempts)
        composeTestRule.onNodeWithText("Deposit Verified").assertIsDisplayed()
    }

    @Test
    fun dialog_appendsNewIncomingNotificationWhileOpenAndMarksOnlyNewOne() {
        val initial = InAppNotification(
            id = "n_initial",
            userId = "u1",
            title = "Match Starting Soon",
            message = "Be ready in 5 minutes",
            type = "MATCH",
            read = false
        )
        val arrivingLater = InAppNotification(
            id = "n_arriving",
            userId = "u1",
            title = "Room Password Updated",
            message = "Pass: 5678",
            type = "MATCH",
            read = false
        )

        var unreadState by mutableStateOf(listOf(initial))
        val markedBatches = mutableListOf<List<String>>()

        composeTestRule.setContent {
            NotificationCenterDialog(
                unreadNotifications = unreadState,
                onMarkDisplayedRead = { displayed ->
                    markedBatches.add(displayed.map { it.id })
                    val markedIds = displayed.map { it.id }.toSet()
                    unreadState = unreadState.filterNot { it.id in markedIds }
                },
                onNotificationClick = {},
                onDismiss = {}
            )
        }

        composeTestRule.waitForIdle()
        assertEquals(listOf(listOf("n_initial")), markedBatches)
        composeTestRule.onNodeWithText("Match Starting Soon").assertIsDisplayed()

        // New notification arrives via Firestore while Notification Center is still open
        unreadState = listOf(arrivingLater)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Match Starting Soon").assertIsDisplayed()
        composeTestRule.onNodeWithText("Room Password Updated").assertIsDisplayed()
        assertEquals(listOf(listOf("n_initial"), listOf("n_arriving")), markedBatches)
    }
}
