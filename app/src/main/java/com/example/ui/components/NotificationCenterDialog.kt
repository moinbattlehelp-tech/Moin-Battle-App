package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.InAppNotification
import com.example.ui.theme.*

/**
 * Existing Moin Battle Notification Center dialog with race-condition-safe unread display
 * and Firestore read persistence.
 *
 * Behavior:
 * 1. Captures the currently loaded unread notifications into this dialog session so they
 *    remain visible while the user reads them (not prematurely cleared when Firestore
 *    updates them to `read: true`).
 * 2. If new unread notifications arrive while the dialog is open, appends them so the user
 *    actually sees them and they are also persisted as read.
 * 3. Triggers [onMarkDisplayedRead] only for the unread notifications actually shown on
 *    screen, deduplicating repeated calls across recompositions.
 * 4. Displays the clean empty state ("No new notifications" / "You're all caught up.")
 *    when opened with no unread notifications.
 */
@Composable
fun NotificationCenterDialog(
    unreadNotifications: List<InAppNotification>,
    onMarkDisplayedRead: (List<InAppNotification>) -> Unit,
    onNotificationClick: (InAppNotification) -> Unit,
    onDismiss: () -> Unit
) {
    var displayedNotifications by remember { mutableStateOf(unreadNotifications) }
    val requestedReadIds = remember { mutableStateListOf<String>() }

    // Append any newly arrived unread notifications while the dialog is open
    // without removing notifications already captured for this viewing session.
    LaunchedEffect(unreadNotifications) {
        if (unreadNotifications.isNotEmpty()) {
            val existingIds = displayedNotifications.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }.toSet()
            val newlyArrived = unreadNotifications.filter { n ->
                n.id.isBlank() || n.id !in existingIds
            }
            if (newlyArrived.isNotEmpty()) {
                displayedNotifications = newlyArrived + displayedNotifications
            }
        }
    }

    // Persist read status in Firestore only after unread notifications are actually displayed.
    LaunchedEffect(displayedNotifications) {
        val pendingToMark = displayedNotifications.filter { n ->
            !n.read && n.id.isNotBlank() && n.id !in requestedReadIds
        }
        if (pendingToMark.isNotEmpty()) {
            requestedReadIds.addAll(pendingToMark.map { it.id })
            onMarkDisplayedRead(pendingToMark)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("notifications_dialog"),
        containerColor = DarkSurface,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        NeonGreen.copy(alpha = 0.25f),
                                        ElectricCyan.copy(alpha = 0.20f)
                                    )
                                )
                            )
                            .border(1.dp, NeonGreen.copy(alpha = 0.65f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = NeonGreen,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "NOTIFICATION CENTER",
                            fontWeight = FontWeight.Black,
                            fontSize = 15.sp,
                            color = TextPrimary,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = "Match Alerts, Room IDs & Wallet Updates",
                            fontSize = 10.5.sp,
                            color = ElectricCyan,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeonGreen.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "${displayedNotifications.size}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        color = NeonGreen,
                        modifier = Modifier
                            .testTag("notifications_dialog_count")
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        },
        text = {
            if (displayedNotifications.isEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("notifications_empty_state"),
                    shape = RoundedCornerShape(12.dp),
                    color = CardSurface,
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = "No new notifications",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "You're all caught up.",
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .testTag("notifications_list")
                ) {
                    items(
                        items = displayedNotifications,
                        key = { it.id.ifBlank { "${it.title}_${it.message}_${it.createdAt?.seconds ?: 0L}" } }
                    ) { n ->
                        val isMatchNotif = n.type == "MATCH" || n.title.contains("LIVE", ignoreCase = true) || n.title.contains("ROOM", ignoreCase = true)
                        val accentColor = when {
                            isMatchNotif -> NeonGreen
                            n.type == "WALLET" || n.title.contains("Deposit", ignoreCase = true) || n.title.contains("Balance", ignoreCase = true) -> ElectricCyan
                            else -> AmberGold
                        }
                        Surface(
                            onClick = { onNotificationClick(n) },
                            shape = RoundedCornerShape(12.dp),
                            color = CardSurface,
                            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("notification_item_${n.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(
                                                accentColor.copy(alpha = 0.12f),
                                                CardSurface
                                            )
                                        )
                                    )
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(accentColor.copy(alpha = 0.18f))
                                        .border(1.dp, accentColor.copy(alpha = 0.5f), RoundedCornerShape(9.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isMatchNotif) Icons.Default.SportsEsports else Icons.Default.AccountBalanceWallet,
                                        contentDescription = null,
                                        tint = accentColor,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = n.title,
                                            fontWeight = FontWeight.Black,
                                            fontSize = 13.sp,
                                            color = TextPrimary,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (isMatchNotif) {
                                            Surface(
                                                color = NeonGreen.copy(alpha = 0.18f),
                                                shape = RoundedCornerShape(4.dp),
                                                border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.55f))
                                            ) {
                                                Text(
                                                    "TAP TO VIEW",
                                                    color = NeonGreen,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Black,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = n.message,
                                        fontSize = 11.5.sp,
                                        color = TextSecondary,
                                        lineHeight = 16.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeonGreen,
                    contentColor = ObsidianBg
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("notifications_close_btn")
            ) {
                Text("Close", fontWeight = FontWeight.Black)
            }
        }
    )
}
