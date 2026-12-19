package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.*
import com.example.ui.viewmodel.Screen


@Composable
fun MoinBattleHeader(
    appName: String = "MOIN BATTLE",
    isAdmin: Boolean = false,
    walletBalance: Double = 0.0,
    isLoading: Boolean = false,
    onWalletClick: () -> Unit = {},
    onAdminClick: () -> Unit = {},
    onNotificationClick: () -> Unit = {},
    notificationCount: Int = 0
) {
    val shimmerBrush = if (isLoading) rememberGamingShimmerBrush() else null

    Surface(
        color = DarkSurface,
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding(),
        tonalElevation = 4.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Logo & Title
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isLoading && shimmerBrush != null) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(shimmerBrush)
                            .border(1.dp, NeonGreen.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                            .testTag("header_logo_shimmer")
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        ShimmerBlock(
                            brush = shimmerBrush,
                            cornerRadius = 6.dp,
                            modifier = Modifier.width(116.dp).height(16.dp)
                        )
                        ShimmerBlock(
                            brush = shimmerBrush,
                            cornerRadius = 4.dp,
                            modifier = Modifier.width(84.dp).height(9.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, NeonGreen.copy(alpha = 0.5f), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.app_logo),
                            contentDescription = "MOIN BATTLE Logo",
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(8.dp))
                        )
                    }
                    Column {
                        Text(
                            text = appName,
                            fontWeight = FontWeight.Black,
                            fontSize = 18.sp,
                            letterSpacing = 1.sp,
                            color = TextPrimary
                        )
                        Text(
                            text = "FREE FIRE ESPORTS",
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp,
                            letterSpacing = 1.5.sp,
                            color = NeonGreen
                        )
                    }
                }
            }

            // Right Action Icons: Wallet, Admin (if admin), Notification
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isLoading && shimmerBrush != null) {
                    Box(
                        modifier = Modifier
                            .width(78.dp)
                            .height(32.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(shimmerBrush)
                            .clickable { onWalletClick() }
                            .testTag("header_wallet_button")
                    )
                    if (isAdmin) {
                        Box(
                            modifier = Modifier
                                .width(88.dp)
                                .height(34.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(shimmerBrush)
                                .clickable { onAdminClick() }
                                .testTag("admin_panel_button")
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(shimmerBrush)
                            .clickable { onNotificationClick() }
                            .testTag("notifications_button")
                    )
                } else {
                    // Header Wallet Pill (Right by Notifications)
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onWalletClick() }
                            .testTag("header_wallet_button"),
                        color = Color.Transparent,
                        border = androidx.compose.foundation.BorderStroke(1.2.dp, NeonGreen.copy(alpha = 0.75f))
                    ) {
                        Row(
                            modifier = Modifier
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            NeonGreen.copy(alpha = 0.22f),
                                            CardSurface,
                                            ElectricCyan.copy(alpha = 0.18f)
                                        )
                                    )
                                )
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(NeonGreen.copy(alpha = 0.24f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AccountBalanceWallet,
                                    contentDescription = "Wallet",
                                    tint = NeonGreen,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Text(
                                text = "₹${String.format("%.0f", walletBalance)}",
                                color = NeonGreen,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }

                    if (isAdmin) {
                        FilledTonalButton(
                            onClick = onAdminClick,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = VioletAccent.copy(alpha = 0.25f),
                                contentColor = VioletAccent
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .height(34.dp)
                                .testTag("admin_panel_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("ORGANIZER", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // Notification Bell with Vibrant Moin Battle Theme & Badge
                    Box {
                        IconButton(
                            onClick = onNotificationClick,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            ElectricCyan.copy(alpha = 0.22f),
                                            CardSurface,
                                            NeonGreen.copy(alpha = 0.18f)
                                        )
                                    )
                                )
                                .border(
                                    1.2.dp,
                                    if (notificationCount > 0) NeonGreen else ElectricCyan.copy(alpha = 0.65f),
                                    CircleShape
                                )
                                .testTag("notifications_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.NotificationsActive,
                                contentDescription = "Notifications",
                                tint = if (notificationCount > 0) NeonGreen else ElectricCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        if (notificationCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 2.dp, y = (-2).dp)
                                    .size(17.dp)
                                    .clip(CircleShape)
                                    .background(CrimsonRed)
                                    .border(1.dp, DarkSurface, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (notificationCount > 9) "9+" else "$notificationCount",
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MoinBattleBottomNav(
    currentScreen: Screen,
    onNavigate: (Screen) -> Unit,
    isLoading: Boolean = false
) {
    val items = listOf(
        Triple(Screen.Home, "Home", Icons.Default.Home to Icons.Outlined.Home),
        Triple(Screen.Matches, "Matches", Icons.Default.SportsScore to Icons.Outlined.SportsScore),
        Triple(Screen.Leaderboard, "Ranks", Icons.Default.EmojiEvents to Icons.Outlined.EmojiEvents),
        Triple(Screen.Refer, "Refer", Icons.Default.CardGiftcard to Icons.Outlined.CardGiftcard),
        Triple(Screen.Profile, "Profile", Icons.Default.Person to Icons.Outlined.Person)
    )
    val shimmerBrush = if (isLoading) rememberGamingShimmerBrush() else null

    NavigationBar(
        containerColor = DarkSurface,
        tonalElevation = 8.dp,
        windowInsets = WindowInsets.navigationBars,
        modifier = Modifier
            .border(width = 0.5.dp, color = CardBorder)
            .testTag(if (isLoading) "bottom_nav_loading" else "bottom_nav_bar")
    ) {
        items.forEach { (screen, label, icons) ->
            val isSelected = currentScreen::class == screen::class
            val tagKey = label.lowercase()
            NavigationBarItem(
                selected = isSelected && !isLoading,
                onClick = { onNavigate(screen) },
                icon = {
                    if (isLoading && shimmerBrush != null) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(shimmerBrush)
                                .testTag("nav_logo_shimmer_$tagKey"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isSelected) icons.first else icons.second,
                                contentDescription = label,
                                tint = ObsidianBg.copy(alpha = 0.45f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else {
                        Icon(
                            imageVector = if (isSelected) icons.first else icons.second,
                            contentDescription = label,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                },
                label = {
                    if (isLoading && shimmerBrush != null) {
                        ShimmerBlock(
                            brush = shimmerBrush,
                            cornerRadius = 4.dp,
                            modifier = Modifier.width(38.dp).height(10.dp)
                        )
                    } else {
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = ObsidianBg,
                    indicatorColor = if (isLoading) Color.Transparent else NeonGreen,
                    unselectedIconColor = TextSecondary,
                    selectedTextColor = NeonGreen,
                    unselectedTextColor = TextSecondary
                ),
                modifier = Modifier.testTag("nav_item_$tagKey")
            )
        }
    }
}

@Composable
fun GamingCard(
    modifier: Modifier = Modifier,
    borderColor: Color = CardBorder,
    backgroundColor: Color = CardSurface,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(width = 1.dp, color = borderColor, shape = RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = backgroundColor)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            content = content
        )
    }
}

@Composable
fun StatusBadge(
    status: String,
    modifier: Modifier = Modifier
) {
    val (bgColor, textColor, label) = when (status.trim().lowercase()) {
        "upcoming" -> Triple(ElectricCyan.copy(alpha = 0.18f), ElectricCyan, "UPCOMING")
        "live" -> Triple(CrimsonRed.copy(alpha = 0.2f), CrimsonRed, "● LIVE")
        "completed" -> Triple(NeonGreen.copy(alpha = 0.18f), NeonGreen, "COMPLETED")
        "approved", "paid", "verified", "success", "successful", "refunded" -> Triple(NeonGreen.copy(alpha = 0.18f), NeonGreen, "SUCCESS")
        "processing", "in_progress", "in progress" -> Triple(ElectricCyan.copy(alpha = 0.18f), ElectricCyan, "PROCESSING")
        "pending" -> Triple(AmberGold.copy(alpha = 0.18f), AmberGold, "PENDING")
        "pending approval", "pending_approval" -> Triple(AmberGold.copy(alpha = 0.18f), AmberGold, "PENDING APPROVAL")
        "failed" -> Triple(CrimsonRed.copy(alpha = 0.18f), CrimsonRed, "FAILED")
        "cancelled", "canceled" -> Triple(CrimsonRed.copy(alpha = 0.18f), CrimsonRed, "CANCELLED")
        "active" -> Triple(NeonGreen.copy(alpha = 0.18f), NeonGreen, "ACTIVE")
        "blocked", "suspended", "banned" -> Triple(CrimsonRed.copy(alpha = 0.2f), CrimsonRed, "BLOCKED")
        "rejected", "declined" -> Triple(CrimsonRed.copy(alpha = 0.18f), CrimsonRed, "REJECTED")
        else -> Triple(Color.Gray.copy(alpha = 0.2f), Color.White, status.trim().uppercase())
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp
        )
    }
}

@Composable
fun CopyablePill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
                Toast.makeText(context, "$label copied to clipboard!", Toast.LENGTH_SHORT).show()
            },
        color = ObsidianBg,
        border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "$label: ",
                color = TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = value,
                color = ElectricCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Default.ContentCopy,
                contentDescription = "Copy $label",
                tint = NeonGreen,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
fun RoomCredentialsCard(
    matchId: String,
    roomId: String,
    roomPassword: String,
    isLive: Boolean = false,
    modifier: Modifier = Modifier
) {
    val cleanRoomId = roomId.trim()
    val cleanPassword = roomPassword.trim()

    Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, NeonGreen.copy(alpha = 0.85f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            NeonGreen.copy(alpha = 0.10f),
                            ObsidianBg
                        )
                    )
                )
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.VpnKey,
                        contentDescription = "Room Credentials",
                        tint = NeonGreen,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "ROOM ID & PASSWORD",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black,
                        color = NeonGreen,
                        letterSpacing = 0.8.sp
                    )
                }

                Surface(
                    color = NeonGreen.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(20.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(NeonGreen)
                        )
                        Text(
                            text = if (isLive) "LIVE" else "READY",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = NeonGreen,
                            letterSpacing = 0.6.sp
                        )
                    }
                }
            }

            // Room ID Row (full width so long Room IDs never clip)
            RoomCredentialCopyRow(
                label = "ROOM ID",
                value = cleanRoomId,
                accentColor = ElectricCyan,
                canCopy = cleanRoomId.isNotBlank(),
                testTagName = "room_id_copy_row_$matchId"
            )

            // Password Row (full width so passwords never clip)
            RoomCredentialCopyRow(
                label = "PASSWORD",
                value = cleanPassword.ifBlank { "No Password" },
                accentColor = AmberGold,
                canCopy = cleanPassword.isNotBlank(),
                copyValue = cleanPassword,
                testTagName = "room_password_copy_row_$matchId"
            )
        }
    }
}

@Composable
private fun RoomCredentialCopyRow(
    label: String,
    value: String,
    accentColor: Color,
    canCopy: Boolean,
    copyValue: String = value,
    testTagName: String
) {
    val context = LocalContext.current
    Surface(
        color = DarkSurface,
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = canCopy) {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(label, copyValue))
                Toast.makeText(context, "$label copied!", Toast.LENGTH_SHORT).show()
            }
            .testTag(testTagName)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = label,
                    color = TextSecondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = value,
                    color = accentColor,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (canCopy) {
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = NeonGreen.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy $label",
                            tint = NeonGreen,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "COPY",
                            color = NeonGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )
                    }
                }
            }
        }
    }
}
