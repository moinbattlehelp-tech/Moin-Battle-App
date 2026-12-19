package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.*
import com.example.ui.components.DynamicLogoRegistry
import com.example.ui.components.DynamicSectionLogo
import com.example.ui.components.GamingCard
import com.example.ui.components.GamingPullToRefreshBox
import com.example.ui.components.ProfileFullScreenShimmer
import com.example.ui.components.rememberGamingShimmerBrush
import com.example.ui.theme.*
import com.example.util.ImageUploadHelper
import com.example.util.MatchTimeHelper
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun ProfileScreen(
    userProfile: UserProfile?,
    appSettings: AppSettings,
    isAdmin: Boolean,
    registrations: List<Registration> = emptyList(),
    matchResults: List<VerifiedWinning> = emptyList(),
    tournaments: List<Tournament> = emptyList(),
    supportTickets: List<SupportTicket> = emptyList(),
    supportItems: List<SupportItem> = emptyList(),
    socialChannels: List<SocialChannel> = emptyList(),
    legalPolicies: List<LegalPolicy> = emptyList(),
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onUploadProfilePicture: (imageBytes: ByteArray, onResult: (Result<String>) -> Unit) -> Unit = { _, _ -> },
    onUpdateFreeFireName: (newName: String, onResult: (Result<Unit>) -> Unit) -> Unit = { _, _ -> },
    onSubmitSupportTicket: (category: String, subject: String, message: String) -> Unit = { _, _, _ -> },
    observeSupportTicketMessages: (String) -> kotlinx.coroutines.flow.Flow<List<SupportMessage>> = { kotlinx.coroutines.flow.flowOf(emptyList()) },
    onSendSupportTicketMessage: (ticketId: String, message: String, onDone: (Boolean, String) -> Unit) -> Unit = { _, _, _ -> },
    onAdminClick: () -> Unit,
    onSupportChatClick: () -> Unit = {},
    onPrivacyDataClick: () -> Unit = {},
    onRedeemPromoCode: (code: String, onDone: (Boolean, String) -> Unit) -> Unit = { _, _ -> },
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var selectedPolicyTitle by remember { mutableStateOf<String?>(null) }
    var selectedPolicyContent by remember { mutableStateOf<String?>(null) }
    var showTicketsDialog by remember { mutableStateOf(false) }
    var showPromoCodeDialog by remember { mutableStateOf(false) }
    var showEditFfNameDialog by remember { mutableStateOf(false) }
    var isUploadingAvatar by remember { mutableStateOf(false) }
    var avatarFeedbackMessage by remember { mutableStateOf<String?>(null) }
    var localAvatarPreviewUri by remember { mutableStateOf<Uri?>(null) }

    val handleAvatarUriSelected: (Uri?) -> Unit = { uri ->
        if (uri != null) {
            localAvatarPreviewUri = uri
            isUploadingAvatar = true
            avatarFeedbackMessage = null
            coroutineScope.launch {
                val bytes = ImageUploadHelper.compressImageUri(
                    context = context,
                    uri = uri,
                    maxDimension = 512,
                    quality = 75
                )
                if (bytes != null && bytes.isNotEmpty()) {
                    onUploadProfilePicture(bytes) { uploadRes ->
                        isUploadingAvatar = false
                        avatarFeedbackMessage = uploadRes.fold(
                            onSuccess = { "Profile picture updated!" },
                            onFailure = { err -> err.message ?: "Failed to update photo." }
                        )
                    }
                } else {
                    isUploadingAvatar = false
                    avatarFeedbackMessage = "Could not read selected image."
                }
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = handleAvatarUriSelected
    )

    fun openUrlSafely(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
        } catch (_: Exception) {}
    }

    fun openWhatsApp(number: String) {
        try {
            val cleanNumber = number.replace("[^0-9]".toRegex(), "")
            val url = "https://wa.me/$cleanNumber?text=Hello%20Moin%20Battle%20Support,%20I%20need%20assistance."
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
        } catch (_: Exception) {}
    }

    fun openEmail(email: String) {
        try {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:$email")
                putExtra(Intent.EXTRA_SUBJECT, "Moin Battle User Support Request")
            }
            context.startActivity(intent)
        } catch (_: Exception) {}
        }

    fun getDynamicIcon(
        iconName: String,
        section: LogoSection = LogoSection.CUSTOMER_SUPPORT,
        secondaryHint: String = ""
    ): androidx.compose.ui.graphics.vector.ImageVector {
        return DynamicLogoRegistry.resolveVectorIcon(iconName, section, secondaryHint)
    }

    fun getDynamicColor(
        iconName: String,
        platform: String = "",
        section: LogoSection = LogoSection.CUSTOMER_SUPPORT
    ): Color {
        return DynamicLogoRegistry.resolveIconTint(iconName, section, platform)
    }

    val activeSupportItems = remember(supportItems) {
        val list = supportItems.filter { it.enabled }.sortedBy { it.displayOrder }
        if (list.isNotEmpty()) list else listOf(
            SupportItem(title = "24/7 Live Support Chat", description = "Instant responses from support team", icon = "support_agent", buttonText = "ONLINE", actionType = "live_chat"),
            SupportItem(title = "Support Tickets (सपोर्ट टिकट)", description = "Raise a query for deposit, withdrawal or room issue", icon = "ticket", buttonText = if (supportTickets.isNotEmpty()) "${supportTickets.size} Tickets" else "OPEN", actionType = "ticket"),
            SupportItem(title = "WhatsApp Helpline", description = appSettings.supportWhatsapp, icon = "whatsapp", buttonText = "CHAT", actionType = "whatsapp", actionValue = appSettings.supportWhatsapp),
            SupportItem(title = "Official Support Email", description = appSettings.supportEmail, icon = "email", buttonText = "EMAIL", actionType = "email", actionValue = appSettings.supportEmail)
        )
    }

    val activeSocials = remember(socialChannels) {
        val list = socialChannels.filter { it.enabled }.sortedBy { it.displayOrder }
        if (list.isNotEmpty()) list else listOf(
            SocialChannel(name = "Telegram Official Channel", description = "Get room credentials, match updates & giveaways", platform = "telegram", icon = "telegram", buttonText = "JOIN", url = "https://t.me/moinbattle"),
            SocialChannel(name = "YouTube Gaming Channel", description = "Watch match live streams & highlight reels", platform = "youtube", icon = "youtube", buttonText = "WATCH", url = "https://youtube.com/@moinbattle"),
            SocialChannel(name = "Instagram Official Page", description = "Daily tournament notices & winners stories", platform = "instagram", icon = "instagram", buttonText = "FOLLOW", url = "https://instagram.com/moinbattle")
        )
    }

    val activePolicies = remember(legalPolicies) {
        val list = legalPolicies.filter { it.enabled }.sortedBy { it.displayOrder }
        if (list.isNotEmpty()) list else listOf(
            LegalPolicy(title = "Fair Play & Anti-Cheat Rules", description = "Strict zero tolerance policy on hacks & scripts", icon = "shield", content = appSettings.antiCheatPolicy),
            LegalPolicy(title = "Terms & Conditions", description = "User agreement & tournament participation terms", icon = "gavel", content = appSettings.termsPolicy),
            LegalPolicy(title = "Refund & Cancellation Policy", description = "Match cancellation & payment refund terms", icon = "restore", content = "Tournament entry fees are refundable if the match is cancelled by tournament officials. Once a room ID is released or the match begins, entry fees are strictly non-refundable."),
            LegalPolicy(title = "18+ Responsible Gaming Notice", description = "Age verification & responsible esports notice", icon = "warning", content = "This tournament platform involves real money gaming and skill-based competition. Only players aged 18 and above are permitted to participate in paid tournaments. Play responsibly."),
            LegalPolicy(title = "Help & Support Contact Desk", description = "Operating hours & official escalation desk", icon = "support", content = "Official Support Email: ${appSettings.supportEmail}\nOfficial WhatsApp Helpline: ${appSettings.supportWhatsapp}\nResponse Time: Within 1-2 hours\n\nOr submit a ticket or chat with our 24/7 Live Support Desk above!")
        )
    }

    val nowMillis = remember(userProfile) { MatchTimeHelper.currentServerTimeMillis() }
    val canChangeFfName = remember(userProfile, nowMillis) {
        userProfile?.canChangeFfName(nowMillis) ?: true
    }
    val daysUntilFfNameChange = remember(userProfile, nowMillis) {
        userProfile?.daysUntilFfNameChange(nowMillis) ?: 0
    }
    val profileStats = remember(userProfile, registrations, matchResults, tournaments) {
        calculateProfileMatchStats(
            userProfile = userProfile,
            registrations = registrations,
            matchResults = matchResults,
            tournaments = tournaments
        )
    }

    GamingPullToRefreshBox(
        isRefreshing = false,
        onRefresh = {},
        enabled = false
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBg)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (isRefreshing) {
                val shimmerBrush = rememberGamingShimmerBrush()
                ProfileFullScreenShimmer(brush = shimmerBrush)
            } else {
                // Player Profile Header with Avatar Picker & 60-Day Free Fire Name Editor
                GamingCard(
                    borderColor = NeonGreen.copy(alpha = 0.55f),
                    backgroundColor = DarkSurface
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Profile Avatar with Camera Overlay Badge
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clickable(enabled = !isUploadingAvatar) {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                                .testTag("profile_change_avatar_btn"),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(68.dp)
                                    .clip(CircleShape)
                                    .background(CardSurface)
                                    .border(2.dp, NeonGreen.copy(alpha = 0.75f), CircleShape)
                                    .testTag("profile_avatar_box"),
                                contentAlignment = Alignment.Center
                            ) {
                                val avatarSource: Any? = localAvatarPreviewUri
                                    ?: userProfile?.avatarUrl?.takeIf { it.isNotBlank() }
                                if (avatarSource != null) {
                                    AsyncImage(
                                        model = avatarSource,
                                        contentDescription = "Player Profile Picture",
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Image(
                                        painter = painterResource(id = R.drawable.app_logo),
                                        contentDescription = "MOIN BATTLE Official Logo",
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape),
                                        contentScale = ContentScale.Fit
                                    )
                                }
                                if (isUploadingAvatar) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(ObsidianBg.copy(alpha = 0.65f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(
                                            color = NeonGreen,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }

                            // Camera Badge at bottom-end of avatar
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(NeonGreen)
                                    .border(1.5.dp, DarkSurface, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PhotoCamera,
                                    contentDescription = "Change Profile Picture",
                                    tint = ObsidianBg,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = userProfile?.ffName?.ifBlank { "Free Fire Gamer" } ?: "Free Fire Gamer",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Black,
                                    color = TextPrimary,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .testTag("profile_ffname_text")
                                )
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = NeonGreen.copy(alpha = 0.16f),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.6f)),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showEditFfNameDialog = true }
                                        .testTag("profile_edit_ffname_btn")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "Edit Free Fire Name",
                                            tint = NeonGreen,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            text = "Edit Name",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = NeonGreen
                                        )
                                    }
                                }
                            }

                            Text(
                                text = "UID: ${userProfile?.ffUid?.ifBlank { "Not set" } ?: "Not set"}",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ElectricCyan
                            )
                            if (!userProfile?.email.isNullOrBlank()) {
                                Text(
                                    text = userProfile?.email ?: "",
                                    fontSize = 11.sp,
                                    color = TextSecondary
                                )
                            }

                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Auto-Synced Player Match Stats (Matches, Wins, Kills, Win Rate)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(ObsidianBg)
                            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                            .padding(vertical = 12.dp, horizontal = 6.dp)
                            .testTag("profile_match_stats_row"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ProfileStatColumn(
                            value = "${profileStats.matches}",
                            label = "Matches",
                            valueColor = TextPrimary,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("profile_stat_matches")
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(30.dp)
                                .background(CardBorder)
                        )
                        ProfileStatColumn(
                            value = "${profileStats.wins}",
                            label = "Wins",
                            valueColor = NeonGreen,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("profile_stat_wins")
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(30.dp)
                                .background(CardBorder)
                        )
                        ProfileStatColumn(
                            value = "${profileStats.kills}",
                            label = "Kills",
                            valueColor = AmberGold,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("profile_stat_kills")
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(30.dp)
                                .background(CardBorder)
                        )
                        ProfileStatColumn(
                            value = "${profileStats.winRatePercent}%",
                            label = "Win Rate",
                            valueColor = ElectricCyan,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("profile_stat_win_rate")
                        )
                    }

                    if (!avatarFeedbackMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = avatarFeedbackMessage!!,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = NeonGreen
                        )
                    }
                }

        // REWARDS & PROMOTIONS (Promo Codes)
        GamingCard(
            borderColor = CardBorder,
            backgroundColor = CardSurface
        ) {
            Text(
                text = "REWARDS & PROMOTIONS",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = TextSecondary,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(10.dp))

            ProfileMenuItem(
                icon = Icons.Default.CardGiftcard,
                iconTint = AmberGold,
                title = "Redeem Promo Code",
                subtitle = "Claim cash bonus with official promo codes",
                badge = "NEW PROMO CODE",
                onClick = { showPromoCodeDialog = true }
            )
        }

        // Organizer Console Tile (if authorized)
        if (isAdmin) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onAdminClick() }
                    .testTag("profile_admin_console_btn"),
                color = VioletAccent.copy(alpha = 0.15f),
                border = androidx.compose.foundation.BorderStroke(1.dp, VioletAccent)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(ObsidianBg)
                                .border(1.dp, VioletAccent.copy(alpha = 0.4f), RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(imageVector = Icons.Default.Shield, contentDescription = null, tint = VioletAccent, modifier = Modifier.size(20.dp))
                        }
                        Column {
                            Text("ORGANIZER CONSOLE", fontWeight = FontWeight.Black, color = TextPrimary, fontSize = 14.sp)
                            Text("Manage matches, deposits, cashouts & results", color = TextSecondary, fontSize = 11.sp)
                        }
                    }
                    Icon(imageVector = Icons.Default.ChevronRight, contentDescription = null, tint = VioletAccent)
                }
            }
        }

        // CUSTOMER SUPPORT & HELP SECTION (Dynamic from Firestore)
        GamingCard(
            borderColor = CardBorder,
            backgroundColor = CardSurface
        ) {
            Text(
                text = "CUSTOMER SUPPORT & HELP",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = TextSecondary,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(10.dp))

            for ((idx, item) in activeSupportItems.withIndex()) {
                if (idx > 0) HorizontalDivider(color = CardBorder)
                val itemTagKey = item.id.ifBlank { idx.toString() }
                val resolvedLogo = item.resolvedLogo
                val iconHint = item.actionType.ifBlank { item.title }
                ProfileMenuItem(
                    section = LogoSection.CUSTOMER_SUPPORT,
                    itemId = itemTagKey,
                    icon = getDynamicIcon(resolvedLogo.iconKey, LogoSection.CUSTOMER_SUPPORT, iconHint),
                    iconTint = getDynamicColor(resolvedLogo.iconKey, iconHint, LogoSection.CUSTOMER_SUPPORT),
                    resolvedLogo = resolvedLogo,
                    logoCacheVersion = item.updatedAtMillis,
                    logoTestTag = "support_item_logo_$itemTagKey",
                    title = item.title,
                    subtitle = item.description.ifBlank { item.actionValue },
                    badge = item.buttonText.ifBlank { null },
                    onClick = {
                        when (item.actionType.lowercase().trim()) {
                            "live_chat" -> onSupportChatClick()
                            "ticket" -> showTicketsDialog = true
                            "whatsapp" -> openWhatsApp(item.actionValue.ifBlank { appSettings.supportWhatsapp })
                            "email" -> openEmail(item.actionValue.ifBlank { appSettings.supportEmail })
                            "url" -> openUrlSafely(item.actionValue)
                            else -> {
                                if (item.actionValue.startsWith("http")) openUrlSafely(item.actionValue)
                                else if (item.actionValue.contains("@")) openEmail(item.actionValue)
                                else onSupportChatClick()
                            }
                        }
                    }
                )
            }
        }

        // OFFICIAL SOCIAL CHANNELS SECTION (Dynamic from Firestore)
        GamingCard(
            borderColor = CardBorder,
            backgroundColor = CardSurface
        ) {
            Text(
                text = "OFFICIAL SOCIAL CHANNELS",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = TextSecondary,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(10.dp))

            for ((idx, ch) in activeSocials.withIndex()) {
                if (idx > 0) HorizontalDivider(color = CardBorder)
                val channelTagKey = ch.id.ifBlank { idx.toString() }
                val resolvedLogo = ch.resolvedLogo
                val channelHint = ch.platform
                ProfileMenuItem(
                    section = LogoSection.SOCIAL_CHANNEL,
                    itemId = channelTagKey,
                    icon = getDynamicIcon(resolvedLogo.iconKey, LogoSection.SOCIAL_CHANNEL, channelHint),
                    iconTint = getDynamicColor(resolvedLogo.iconKey, channelHint, LogoSection.SOCIAL_CHANNEL),
                    resolvedLogo = resolvedLogo,
                    logoCacheVersion = ch.updatedAtMillis,
                    logoTestTag = "social_channel_logo_$channelTagKey",
                    title = ch.name,
                    subtitle = ch.description,
                    badge = ch.buttonText.ifBlank { "JOIN" },
                    onClick = { openUrlSafely(ch.url) }
                )
            }
        }

        // PRIVACY & DATA CONTROL (DPDP Compliance)
        GamingCard(
            borderColor = ElectricCyan.copy(alpha = 0.45f),
            backgroundColor = CardSurface
        ) {
            Text(
                text = "PRIVACY & DATA CONTROL",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = ElectricCyan,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(10.dp))

            Box(modifier = Modifier.testTag("profile_privacy_data_btn")) {
                ProfileMenuItem(
                    icon = Icons.Default.PrivacyTip,
                    iconTint = ElectricCyan,
                    title = "Privacy & Data",
                    subtitle = "Consent, personal data, data requests, notifications & deletion",
                    badge = "DPDP",
                    onClick = onPrivacyDataClick
                )
            }
        }

        // LEGAL & POLICIES SECTION (Dynamic from Firestore)
        GamingCard(
            borderColor = CardBorder,
            backgroundColor = CardSurface
        ) {
            Text(
                text = "LEGAL & POLICIES",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = TextSecondary,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(10.dp))

            for ((idx, policy) in activePolicies.withIndex()) {
                if (idx > 0) HorizontalDivider(color = CardBorder)
                val policyTagKey = policy.id.ifBlank { idx.toString() }
                val resolvedLogo = policy.resolvedLogo
                ProfileMenuItem(
                    section = LogoSection.LEGAL_POLICY,
                    itemId = policyTagKey,
                    icon = getDynamicIcon(resolvedLogo.iconKey, LogoSection.LEGAL_POLICY, policy.title),
                    iconTint = getDynamicColor(resolvedLogo.iconKey, policy.title, LogoSection.LEGAL_POLICY),
                    resolvedLogo = resolvedLogo,
                    logoCacheVersion = policy.updatedAtMillis,
                    logoTestTag = "legal_policy_logo_$policyTagKey",
                    title = policy.title,
                    subtitle = policy.description.ifBlank { "View detailed rules and guidelines" },
                    onClick = {
                        selectedPolicyTitle = policy.title
                        selectedPolicyContent = policy.content.ifBlank { policy.description }
                    }
                )
            }
        }

        // Sign Out Button
        OutlinedButton(
            onClick = onSignOut,
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonRed),
            border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("sign_out_button")
        ) {
            Icon(imageVector = Icons.Default.ExitToApp, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Sign Out", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
            }
        }
    }

    // Edit Free Fire Name Dialog (60-Day Cooldown Rule)
    if (showEditFfNameDialog) {
        EditFreeFireNameDialog(
            currentFfName = userProfile?.ffName.orEmpty(),
            canChange = canChangeFfName,
            daysRemaining = daysUntilFfNameChange,
            onDismiss = { showEditFfNameDialog = false },
            onSave = { newName, onResult ->
                onUpdateFreeFireName(newName) { res ->
                    if (res.isSuccess) {
                        showEditFfNameDialog = false
                    }
                    onResult(res)
                }
            }
        )
    }

    // Policy Detail Dialog
    if (selectedPolicyTitle != null && selectedPolicyContent != null) {
        AlertDialog(
            onDismissRequest = {
                selectedPolicyTitle = null
                selectedPolicyContent = null
            },
            containerColor = DarkSurface,
            title = {
                Text(selectedPolicyTitle!!, fontWeight = FontWeight.Black, color = TextPrimary, fontSize = 18.sp)
            },
            text = {
                Text(selectedPolicyContent!!, color = TextSecondary, fontSize = 13.sp, lineHeight = 19.sp)
            },
            confirmButton = {
                Button(
                    onClick = {
                        selectedPolicyTitle = null
                        selectedPolicyContent = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
                ) {
                    Text("OK", fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // Support Tickets Dialog
    if (showTicketsDialog) {
        SupportTicketsDialog(
            tickets = supportTickets,
            onSubmitTicket = { cat, sub, msg ->
                onSubmitSupportTicket(cat, sub, msg)
            },
            observeTicketMessages = observeSupportTicketMessages,
            onSendTicketMessage = onSendSupportTicketMessage,
            onDismiss = { showTicketsDialog = false }
        )
    }

    // Promo Code Dialog
    if (showPromoCodeDialog) {
        PromoCodeDialog(
            appSettings = appSettings,
            onDismiss = { showPromoCodeDialog = false },
            onApplyPromoCode = { code, onDone ->
                onRedeemPromoCode(code, onDone)
            }
        )
    }
}

@Composable
fun EditFreeFireNameDialog(
    currentFfName: String,
    canChange: Boolean,
    daysRemaining: Int,
    onDismiss: () -> Unit,
    onSave: (String, (Result<Unit>) -> Unit) -> Unit
) {
    var ffNameInput by remember(currentFfName) { mutableStateOf(currentFfName) }
    var isSaving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        modifier = Modifier.testTag("edit_ffname_dialog"),
        containerColor = DarkSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(NeonGreen.copy(alpha = 0.16f))
                        .border(1.dp, NeonGreen.copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.SportsEsports,
                        contentDescription = null,
                        tint = NeonGreen,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column {
                    Text(
                        text = "CHANGE FREE FIRE NAME",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = "Allowed once every 60 days",
                        color = NeonGreen,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (canChange) NeonGreen.copy(alpha = 0.10f) else AmberGold.copy(alpha = 0.14f),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (canChange) NeonGreen.copy(alpha = 0.4f) else AmberGold.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (canChange) Icons.Default.Verified else Icons.Default.LockClock,
                            contentDescription = null,
                            tint = if (canChange) NeonGreen else AmberGold,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = if (canChange) {
                                "You can change your Free Fire Name once every 60 days. After saving, it will be locked for 60 days."
                            } else {
                                "Free Fire Name can only be changed once every 60 days. You can change it again in $daysRemaining day${if (daysRemaining == 1) "" else "s"}."
                            },
                            fontSize = 11.5.sp,
                            color = if (canChange) TextPrimary else AmberGold,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("ffname_cooldown_notice")
                        )
                    }
                }

                OutlinedTextField(
                    value = ffNameInput,
                    onValueChange = {
                        if (it.length <= 24) {
                            ffNameInput = it
                            errorMessage = null
                        }
                    },
                    enabled = canChange && !isSaving,
                    singleLine = true,
                    label = { Text("Free Fire In-Game Name") },
                    placeholder = { Text("Enter your Free Fire Name") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        disabledTextColor = TextSecondary,
                        disabledBorderColor = CardBorder
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_ffname_input")
                )

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage!!,
                        color = CrimsonRed,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("edit_ffname_error")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = ffNameInput.trim()
                    if (!canChange) {
                        errorMessage = "Free Fire Name can only be changed once every 60 days ($daysRemaining days left)."
                        return@Button
                    }
                    if (trimmed.length < 2) {
                        errorMessage = "Please enter at least 2 characters."
                        return@Button
                    }
                    if (trimmed == currentFfName.trim()) {
                        errorMessage = "Please enter a new Free Fire Name."
                        return@Button
                    }
                    isSaving = true
                    errorMessage = null
                    onSave(trimmed) { res ->
                        isSaving = false
                        res.onFailure { err ->
                            errorMessage = err.message ?: "Could not update Free Fire Name."
                        }
                    }
                },
                enabled = canChange && !isSaving,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeonGreen,
                    contentColor = ObsidianBg,
                    disabledContainerColor = CardSurface,
                    disabledContentColor = TextMuted
                ),
                modifier = Modifier.testTag("save_ffname_btn")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        color = ObsidianBg,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Text(
                        text = if (canChange) "Save Name" else "Locked (${daysRemaining}d)",
                        fontWeight = FontWeight.Black
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = { if (!isSaving) onDismiss() },
                modifier = Modifier.testTag("cancel_ffname_btn")
            ) {
                Text("Cancel", color = TextSecondary, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun SupportTicketsDialog(
    tickets: List<SupportTicket>,
    onSubmitTicket: (category: String, subject: String, message: String) -> Unit,
    observeTicketMessages: (String) -> kotlinx.coroutines.flow.Flow<List<SupportMessage>> = { kotlinx.coroutines.flow.flowOf(emptyList()) },
    onSendTicketMessage: (ticketId: String, message: String, onDone: (Boolean, String) -> Unit) -> Unit = { _, _, _ -> },
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableStateOf(if (tickets.isEmpty()) 1 else 0) }
    var selectedTicketId by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf("Deposit Issue") }
    var subject by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var isSubmitted by remember { mutableStateOf(false) }
    var chatReplyInput by remember { mutableStateOf("") }
    var isSendingReply by remember { mutableStateOf(false) }
    var chatErrorMsg by remember { mutableStateOf<String?>(null) }
    val categories = listOf("Deposit Issue", "Withdrawal Issue", "Room ID / Password", "Prize / Kills", "Account / KYC", "Other")
    val dateFormat = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.US) }

    val activeTicket = remember(tickets, selectedTicketId) {
        selectedTicketId?.let { id -> tickets.firstOrNull { it.id == id } }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            if (activeTicket != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    IconButton(
                        onClick = {
                            selectedTicketId = null
                            chatReplyInput = ""
                            chatErrorMsg = null
                        },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("user_ticket_chat_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Back to tickets",
                            tint = ElectricCyan
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeTicket.subject.ifBlank { activeTicket.category },
                            fontWeight = FontWeight.Black,
                            color = TextPrimary,
                            fontSize = 15.sp,
                            maxLines = 1
                        )
                        Text(
                            text = "${activeTicket.category} • ${activeTicket.displayStatusLabel}",
                            fontSize = 11.sp,
                            color = when (activeTicket.normalizedStatus) {
                                "CLOSED" -> CrimsonRed
                                "RESOLVED" -> NeonGreen
                                "IN_PROGRESS" -> ElectricCyan
                                else -> AmberGold
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(ObsidianBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(imageVector = Icons.Default.ConfirmationNumber, contentDescription = null, tint = AmberGold, modifier = Modifier.size(20.dp))
                    }
                    Text("Support Tickets", fontWeight = FontWeight.Black, color = TextPrimary, fontSize = 18.sp)
                }
            }
        },
        text = {
            if (activeTicket != null) {
                val messagesFlow = remember(activeTicket.id) { observeTicketMessages(activeTicket.id) }
                val chatMessages by messagesFlow.collectAsState(initial = emptyList())
                val displayMessages = remember(chatMessages, activeTicket) {
                    if (chatMessages.isNotEmpty()) {
                        chatMessages
                    } else {
                        buildList {
                            if (activeTicket.message.isNotBlank()) {
                                add(
                                    SupportMessage(
                                        id = "initial_${activeTicket.id}",
                                        ticketId = activeTicket.id,
                                        senderId = activeTicket.effectiveUserId,
                                        senderRole = "user",
                                        senderName = activeTicket.userName.ifBlank { "You" },
                                        message = activeTicket.message,
                                        createdAt = activeTicket.createdAt
                                    )
                                )
                            }
                            if (activeTicket.adminReply.isNotBlank()) {
                                add(
                                    SupportMessage(
                                        id = "reply_${activeTicket.id}",
                                        ticketId = activeTicket.id,
                                        senderId = "admin",
                                        senderRole = "admin",
                                        senderName = "Support Team",
                                        message = activeTicket.adminReply,
                                        createdAt = activeTicket.updatedAt
                                    )
                                )
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 280.dp, max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(displayMessages, key = { it.id.ifBlank { "${it.senderId}_${it.message.hashCode()}" } }) { msg ->
                            val isAdminMsg = msg.isFromAdmin
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = if (isAdminMsg) Arrangement.Start else Arrangement.End
                            ) {
                                Surface(
                                    color = if (isAdminMsg) ObsidianBg else NeonGreen.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(10.dp),
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        if (isAdminMsg) ElectricCyan.copy(alpha = 0.5f) else NeonGreen.copy(alpha = 0.6f)
                                    ),
                                    modifier = Modifier.fillMaxWidth(0.88f)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(
                                            text = if (isAdminMsg) msg.senderName.ifBlank { "Support Team" } else "You",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isAdminMsg) ElectricCyan else NeonGreen
                                        )
                                        Text(
                                            text = msg.message,
                                            fontSize = 12.sp,
                                            color = TextPrimary
                                        )
                                        val timeStr = msg.createdAt?.toDate()?.let { dateFormat.format(it) } ?: "Just now"
                                        Text(
                                            text = timeStr,
                                            fontSize = 9.sp,
                                            color = TextMuted
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!chatErrorMsg.isNullOrBlank()) {
                        Text(
                            text = chatErrorMsg!!,
                            color = CrimsonRed,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (activeTicket.isClosed) {
                        Surface(
                            color = CrimsonRed.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("user_ticket_closed_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = "Ticket Closed",
                                    tint = CrimsonRed,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Ticket closed by Admin. Conversation is read-only. Raise a new ticket if you need further help.",
                                    fontSize = 11.sp,
                                    color = TextPrimary
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = chatReplyInput,
                                onValueChange = {
                                    chatReplyInput = it
                                    chatErrorMsg = null
                                },
                                placeholder = { Text("Type your message...", fontSize = 12.sp) },
                                maxLines = 3,
                                enabled = !isSendingReply,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = NeonGreen,
                                    unfocusedBorderColor = CardBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("user_ticket_chat_input")
                            )
                            IconButton(
                                onClick = {
                                    val clean = chatReplyInput.trim()
                                    if (clean.isNotBlank() && !isSendingReply) {
                                        isSendingReply = true
                                        chatErrorMsg = null
                                        onSendTicketMessage(activeTicket.id, clean) { ok, err ->
                                            isSendingReply = false
                                            if (ok) {
                                                chatReplyInput = ""
                                            } else {
                                                chatErrorMsg = err
                                            }
                                        }
                                    }
                                },
                                enabled = chatReplyInput.isNotBlank() && !isSendingReply,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (chatReplyInput.isNotBlank() && !isSendingReply) NeonGreen else CardBorder)
                                    .testTag("user_ticket_send_btn")
                            ) {
                                if (isSendingReply) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        color = ObsidianBg,
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Send,
                                        contentDescription = "Send Message",
                                        tint = ObsidianBg,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TabRow(
                        selectedTabIndex = selectedTab,
                        containerColor = ObsidianBg,
                        contentColor = NeonGreen,
                        indicator = {}
                    ) {
                        Tab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = { Text("My Tickets (${tickets.size})", fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal) }
                        )
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = { Text("+ Raise Ticket", fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal) }
                        )
                    }

                    if (selectedTab == 0) {
                        if (tickets.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(imageVector = Icons.Default.Inbox, contentDescription = null, tint = TextMuted, modifier = Modifier.size(36.dp))
                                    Text("No Support Tickets Yet", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("Facing an issue with deposit, withdrawal or room? Click Raise Ticket.", color = TextSecondary, fontSize = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                    Button(
                                        onClick = { selectedTab = 1 },
                                        colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                                        modifier = Modifier.padding(top = 8.dp)
                                    ) {
                                        Text("Raise New Ticket", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(tickets, key = { it.id }) { t ->
                                    Surface(
                                        color = ObsidianBg,
                                        shape = RoundedCornerShape(8.dp),
                                        border = androidx.compose.foundation.BorderStroke(
                                            1.dp,
                                            if (t.isClosed) CardBorder else ElectricCyan.copy(alpha = 0.4f)
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedTicketId = t.id
                                                chatReplyInput = ""
                                                chatErrorMsg = null
                                            }
                                            .testTag("user_ticket_card_${t.id}")
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = t.category,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = ElectricCyan
                                                )
                                                val badgeColor = when (t.normalizedStatus) {
                                                    "RESOLVED" -> NeonGreen
                                                    "IN_PROGRESS" -> ElectricCyan
                                                    "CLOSED" -> CrimsonRed
                                                    else -> AmberGold
                                                }
                                                Surface(
                                                    color = badgeColor.copy(alpha = 0.15f),
                                                    shape = RoundedCornerShape(4.dp),
                                                    border = androidx.compose.foundation.BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f))
                                                ) {
                                                    Text(
                                                        text = t.displayStatusLabel,
                                                        color = badgeColor,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Black,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }

                                            Text(
                                                text = t.subject,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                color = TextPrimary
                                            )
                                            Text(
                                                text = t.effectiveLastMessage,
                                                fontSize = 11.sp,
                                                color = TextSecondary,
                                                maxLines = 2
                                            )

                                            if (t.adminReply.isNotBlank()) {
                                                Surface(
                                                    color = DarkSurface,
                                                    shape = RoundedCornerShape(6.dp),
                                                    border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.4f)),
                                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                                                ) {
                                                    Column(modifier = Modifier.padding(8.dp)) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            Icon(imageVector = Icons.Default.SupportAgent, contentDescription = null, tint = NeonGreen, modifier = Modifier.size(13.dp))
                                                            Text("Support Team Reply:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = NeonGreen)
                                                        }
                                                        Text(t.adminReply, fontSize = 11.sp, color = TextPrimary, maxLines = 2)
                                                    }
                                                }
                                            }

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 4.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                val createdStr = t.createdAt?.toDate()?.let { dateFormat.format(it) } ?: "Recent"
                                                Text(
                                                    text = "Created: $createdStr",
                                                    fontSize = 9.sp,
                                                    color = TextMuted
                                                )
                                                Text(
                                                    text = if (t.isClosed) "Closed • View History →" else "Tap to Chat →",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (t.isClosed) TextMuted else NeonGreen
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Category", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                categories.forEach { cat ->
                                    val isSelected = category == cat
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { category = cat },
                                        label = { Text(cat, fontSize = 11.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = NeonGreen,
                                            selectedLabelColor = ObsidianBg,
                                            containerColor = ObsidianBg,
                                            labelColor = TextSecondary
                                        )
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = subject,
                                onValueChange = { subject = it },
                                label = { Text("Subject (e.g. Deposit not credited)") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = NeonGreen,
                                    unfocusedBorderColor = CardBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )

                            OutlinedTextField(
                                value = message,
                                onValueChange = { message = it },
                                label = { Text("Details / Issue description") },
                                minLines = 3,
                                maxLines = 5,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = NeonGreen,
                                    unfocusedBorderColor = CardBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )

                            if (isSubmitted) {
                                Text(
                                    text = "Ticket submitted successfully! Tap it in My Tickets to continue chatting.",
                                    color = NeonGreen,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (activeTicket != null) {
                TextButton(onClick = onDismiss) {
                    Text("Done", color = TextSecondary)
                }
            } else if (selectedTab == 1) {
                Button(
                    onClick = {
                        if (subject.isNotBlank() && message.isNotBlank()) {
                            onSubmitTicket(category, subject, message)
                            isSubmitted = true
                            subject = ""
                            message = ""
                            selectedTab = 0
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                    enabled = subject.isNotBlank() && message.isNotBlank()
                ) {
                    Text("Submit Ticket", fontWeight = FontWeight.Bold)
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("Close", color = TextSecondary)
                }
            }
        },
        dismissButton = {
            if (activeTicket != null) {
                TextButton(onClick = {
                    selectedTicketId = null
                    chatReplyInput = ""
                    chatErrorMsg = null
                }) {
                    Text("All Tickets", color = ElectricCyan)
                }
            } else if (selectedTab == 1) {
                TextButton(onClick = { selectedTab = 0 }) {
                    Text("Back to Tickets", color = TextSecondary)
                }
            }
        }
    )
}

@Composable
private fun ProfileMenuItem(
    section: LogoSection = LogoSection.CUSTOMER_SUPPORT,
    itemId: String = "",
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color = ElectricCyan,
    resolvedLogo: ResolvedLogo = ResolvedLogo(),
    logoCacheVersion: Long = 0L,
    logoTestTag: String? = null,
    title: String,
    subtitle: String? = null,
    badge: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 10.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            // UNIFORM ICON CONTAINER - EXACT SAME 38.dp size, 8.dp shape, Obsidian background
            // Shared reusable logo component for Support, Social Channels, and Legal & Policies
            DynamicSectionLogo(
                section = section,
                itemId = itemId.ifBlank { title },
                title = title,
                resolvedLogo = resolvedLogo,
                fallbackIcon = icon,
                iconTint = iconTint,
                cacheVersion = logoCacheVersion,
                logoTestTag = logoTestTag
            )
            Column {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        fontSize = 11.sp,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (badge != null) {
            Surface(
                color = iconTint.copy(alpha = 0.15f),
                shape = RoundedCornerShape(4.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, iconTint.copy(alpha = 0.4f))
            ) {
                Text(
                    text = badge,
                    color = iconTint,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
        }
        Icon(imageVector = Icons.Default.ChevronRight, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp))
    }
}

@Composable
fun PromoCodeDialog(
    appSettings: AppSettings,
    onDismiss: () -> Unit,
    onApplyPromoCode: (String, (Boolean, String) -> Unit) -> Unit
) {
    var promoCodeText by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isSuccess by remember { mutableStateOf(false) }
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        modifier = Modifier.testTag("promo_code_dialog"),
        containerColor = DarkSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CardGiftcard,
                    contentDescription = null,
                    tint = AmberGold,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = "REDEEM PROMO CODE",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Telegram Promotion Section (Dynamic: Shown only if enabled by admin and valid link)
                if (appSettings.telegramPromotionEnabled && appSettings.telegramChannelLink.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF1E2836),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2AABEE).copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("telegram_promo_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "🎁 NEW PROMO CODE",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Black,
                                    color = AmberGold
                                )
                                Spacer(modifier = Modifier.weight(1f))
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = Color(0xFF2AABEE).copy(alpha = 0.2f)
                                ) {
                                    Text(
                                        text = "OFFICIAL",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF2AABEE),
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }

                            Text(
                                text = "Get latest promo codes from our official Telegram Channel.",
                                fontSize = 12.sp,
                                color = TextPrimary,
                                fontWeight = FontWeight.Medium
                            )

                            if (appSettings.telegramAnnouncement.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = ObsidianBg.copy(alpha = 0.6f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = appSettings.telegramAnnouncement,
                                        fontSize = 11.sp,
                                        color = NeonGreen,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }

                            if (appSettings.telegramChannelName.isNotBlank()) {
                                Text(
                                    text = "Channel: ${appSettings.telegramChannelName}",
                                    fontSize = 11.sp,
                                    color = TextSecondary
                                )
                            }

                            Button(
                                onClick = {
                                    try {
                                        val normalized = com.example.data.model.TelegramLinkValidator.normalize(appSettings.telegramChannelLink)
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized))
                                        context.startActivity(intent)
                                    } catch (_: Exception) {
                                        android.widget.Toast.makeText(context, "Could not open Telegram link", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF2AABEE),
                                    contentColor = Color.White
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(42.dp)
                                    .testTag("join_telegram_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "JOIN TELEGRAM CHANNEL",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }
                    }
                }

                // Input code field
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Enter Promo Code",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextSecondary
                    )
                    OutlinedTextField(
                        value = promoCodeText,
                        onValueChange = {
                            promoCodeText = it
                            statusMessage = null
                        },
                        placeholder = { Text("Enter your promo code", color = TextMuted) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AmberGold,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            cursorColor = AmberGold
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("promo_code_input")
                    )
                }

                if (statusMessage != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isSuccess) NeonGreen.copy(alpha = 0.15f) else CrimsonRed.copy(alpha = 0.15f),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (isSuccess) NeonGreen.copy(alpha = 0.5f) else CrimsonRed.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = statusMessage!!,
                            color = if (isSuccess) NeonGreen else CrimsonRed,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedCode = promoCodeText.trim()
                    if (trimmedCode.isBlank()) {
                        statusMessage = "Invalid Promo Code"
                        isSuccess = false
                        return@Button
                    }
                    isSubmitting = true
                    statusMessage = null
                    onApplyPromoCode(trimmedCode) { success, msg ->
                        isSubmitting = false
                        isSuccess = success
                        statusMessage = msg
                        if (success) {
                            promoCodeText = ""
                        }
                    }
                },
                enabled = !isSubmitting && promoCodeText.trim().isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberGold,
                    contentColor = ObsidianBg
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.testTag("apply_promo_code_btn")
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = ObsidianBg,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text("Apply Code", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting
            ) {
                Text("Close", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun ProfileStatColumn(
    value: String,
    label: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            fontSize = 17.sp,
            fontWeight = FontWeight.Black,
            color = valueColor,
            maxLines = 1
        )
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextSecondary,
            maxLines = 1
        )
    }
}
