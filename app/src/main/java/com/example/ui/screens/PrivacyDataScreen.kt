package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.*
import com.example.ui.components.GamingCard
import com.example.ui.theme.*
import com.google.firebase.Timestamp
import java.text.SimpleDateFormat
import java.util.Locale

enum class PrivacySection(val title: String, val subtitle: String) {
    HUB("Privacy & Data", "Manage your DPDP privacy controls & personal data"),
    PRIVACY_POLICY("Privacy Policy", "How Moin Battle collects, uses & protects your data"),
    MY_CONSENT("My Consent", "Manage optional marketing & notification consent"),
    MY_PERSONAL_DATA("My Personal Data", "Review personal data stored for your account"),
    DATA_CORRECTION("Request Data Correction", "Submit correction requests for permitted profile fields"),
    REQUEST_DATA("Request My Data", "Request a copy of your personal data"),
    DELETE_ACCOUNT("Delete My Account", "Request account & personal data deletion"),
    NOTIFICATION_PREFERENCES("Notification Preferences", "Control tournament, match, payment & promo alerts"),
    DATA_SHARING("Data Sharing", "Categories of third-party services we work with"),
    DATA_RETENTION("Data Retention", "How long account, match & financial records are kept"),
    CONTACT_GRIEVANCE("Contact / Grievance", "Reach our Data Protection & Grievance Desk")
}

@Composable
fun PrivacyDataScreen(
    userProfile: UserProfile?,
    wallet: Wallet?,
    registrationsCount: Int,
    appSettings: AppSettings,
    consentRecord: ConsentRecord?,
    notificationPreferences: UserNotificationPreferences,
    dataRequests: List<DataRequestRecord>,
    isActionLoading: Boolean,
    actionError: String?,
    isOnline: Boolean,
    onBackClick: () -> Unit,
    onSupportChatClick: () -> Unit,
    onSignOutNow: () -> Unit,
    onClearError: () -> Unit,
    onUpdateConsent: (marketingConsent: Boolean, notificationConsent: Boolean, onDone: (Boolean, String) -> Unit) -> Unit,
    onSaveNotificationPreferences: (UserNotificationPreferences, onDone: (Boolean, String) -> Unit) -> Unit,
    onSubmitDataAccessRequest: (onDone: (Boolean, String) -> Unit) -> Unit,
    onSubmitDataCorrectionRequest: (
        field: CorrectableProfileField,
        currentValue: String,
        requestedValue: String,
        reason: String,
        onDone: (Boolean, String) -> Unit
    ) -> Unit,
    onSubmitAccountDeletionRequest: (
        password: String,
        reason: String,
        onDone: (Boolean, String) -> Unit
    ) -> Unit
) {
    var activeSection by remember { mutableStateOf(PrivacySection.HUB) }
    var bannerSuccess by remember { mutableStateOf<String?>(null) }
    val supportEmail = remember(appSettings.supportEmail) {
        appSettings.supportEmail.ifBlank { PrivacyConstants.DEFAULT_GRIEVANCE_EMAIL }
    }

    val navigateBack: () -> Unit = {
        bannerSuccess = null
        onClearError()
        if (activeSection == PrivacySection.HUB) {
            onBackClick()
        } else {
            activeSection = PrivacySection.HUB
        }
    }

    BackHandler(onBack = navigateBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .testTag("privacy_data_screen")
    ) {
        // Top Header Bar
        Surface(
            color = DarkSurface,
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = navigateBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("privacy_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = TextPrimary
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeSection.title.uppercase(Locale.US),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.8.sp,
                        color = TextPrimary
                    )
                    Text(
                        text = activeSection.subtitle,
                        fontSize = 11.sp,
                        color = TextSecondary,
                        maxLines = 1
                    )
                }
                if (!isOnline) {
                    Surface(
                        color = AmberGold.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, AmberGold.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "OFFLINE",
                            color = AmberGold,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!bannerSuccess.isNullOrBlank()) {
                PrivacyStatusBanner(
                    message = bannerSuccess!!,
                    isError = false,
                    onDismiss = { bannerSuccess = null }
                )
            }
            if (!actionError.isNullOrBlank()) {
                PrivacyStatusBanner(
                    message = actionError,
                    isError = true,
                    onDismiss = onClearError
                )
            }

            when (activeSection) {
                PrivacySection.HUB -> PrivacyHubMenu(
                    consentRecord = consentRecord,
                    activeRequestsCount = dataRequests.count { it.isActive },
                    onSelectSection = { section ->
                        bannerSuccess = null
                        onClearError()
                        activeSection = section
                    }
                )

                PrivacySection.PRIVACY_POLICY -> PrivacyPolicyView(
                    contactEmail = supportEmail
                )

                PrivacySection.MY_CONSENT -> MyConsentSection(
                    consentRecord = consentRecord,
                    isLoading = isActionLoading,
                    isOnline = isOnline,
                    onSaveConsent = { marketing, notifications ->
                        bannerSuccess = null
                        onClearError()
                        onUpdateConsent(marketing, notifications) { ok, msg ->
                            if (ok) bannerSuccess = msg
                        }
                    }
                )

                PrivacySection.MY_PERSONAL_DATA -> MyPersonalDataView(
                    userProfile = userProfile,
                    wallet = wallet,
                    registrationsCount = registrationsCount,
                    hasActiveAccessRequest = dataRequests.any {
                        it.parsedType == DataRequestType.ACCESS && it.isActive
                    },
                    isLoading = isActionLoading,
                    isOnline = isOnline,
                    onRequestDataCopy = {
                        bannerSuccess = null
                        onClearError()
                        onSubmitDataAccessRequest { ok, msg ->
                            if (ok) {
                                bannerSuccess = msg
                                activeSection = PrivacySection.REQUEST_DATA
                            }
                        }
                    }
                )

                PrivacySection.DATA_CORRECTION -> DataCorrectionSection(
                    userProfile = userProfile,
                    existingRequests = dataRequests.filter { it.parsedType == DataRequestType.CORRECTION },
                    isLoading = isActionLoading,
                    isOnline = isOnline,
                    onSubmitCorrection = { field, currentVal, newVal, reason ->
                        bannerSuccess = null
                        onClearError()
                        onSubmitDataCorrectionRequest(field, currentVal, newVal, reason) { ok, msg ->
                            if (ok) bannerSuccess = msg
                        }
                    }
                )

                PrivacySection.REQUEST_DATA -> RequestMyDataSection(
                    existingRequests = dataRequests.filter { it.parsedType == DataRequestType.ACCESS },
                    isLoading = isActionLoading,
                    isOnline = isOnline,
                    onSubmitAccessRequest = {
                        bannerSuccess = null
                        onClearError()
                        onSubmitDataAccessRequest { ok, msg ->
                            if (ok) bannerSuccess = msg
                        }
                    }
                )

                PrivacySection.DELETE_ACCOUNT -> DeleteAccountSection(
                    existingDeletionRequests = dataRequests.filter { it.parsedType == DataRequestType.DELETION },
                    isLoading = isActionLoading,
                    isOnline = isOnline,
                    onSubmitDeletion = { password, reason ->
                        bannerSuccess = null
                        onClearError()
                        onSubmitAccountDeletionRequest(password, reason) { ok, msg ->
                            if (ok) bannerSuccess = msg
                        }
                    },
                    onSignOutNow = onSignOutNow
                )

                PrivacySection.NOTIFICATION_PREFERENCES -> NotificationPreferencesSection(
                    preferences = notificationPreferences,
                    isLoading = isActionLoading,
                    isOnline = isOnline,
                    onSavePreferences = { updated ->
                        bannerSuccess = null
                        onClearError()
                        onSaveNotificationPreferences(updated) { ok, msg ->
                            if (ok) bannerSuccess = msg
                        }
                    }
                )

                PrivacySection.DATA_SHARING -> StaticInfoSectionsView(
                    introTitle = "Data Sharing & Service Providers",
                    introBody = "Moin Battle does not sell your personal information. Data is shared only with the operational infrastructure categories listed below. No API tokens or private server secrets are ever stored in this app.",
                    sections = PrivacyPolicyContent.dataSharingCategories,
                    accentColor = ElectricCyan
                )

                PrivacySection.DATA_RETENTION -> StaticInfoSectionsView(
                    introTitle = "Data Retention Policy",
                    introBody = "We keep your data only for as long as needed to deliver Moin Battle tournaments, prevent fraud, and satisfy Indian financial, tax, and statutory audit obligations.",
                    sections = PrivacyPolicyContent.dataRetentionSections,
                    accentColor = AmberGold
                )

                PrivacySection.CONTACT_GRIEVANCE -> ContactGrievanceView(
                    supportEmail = supportEmail,
                    onSupportChatClick = onSupportChatClick
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PrivacyHubMenu(
    consentRecord: ConsentRecord?,
    activeRequestsCount: Int,
    onSelectSection: (PrivacySection) -> Unit
) {
    GamingCard(
        borderColor = ElectricCyan.copy(alpha = 0.45f),
        backgroundColor = DarkSurface
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ElectricCyan.copy(alpha = 0.14f))
                    .border(1.dp, ElectricCyan.copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = "DPDP Privacy Controls",
                    tint = ElectricCyan,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "YOUR PRIVACY & DATA CONTROLS",
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.6.sp
                )
                Text(
                    text = "Review stored personal data, manage consent, submit data requests, or request account deletion.",
                    color = TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }

    val menuItems = listOf(
        Triple(PrivacySection.PRIVACY_POLICY, Icons.Default.Description, ElectricCyan),
        Triple(PrivacySection.MY_CONSENT, Icons.Default.FactCheck, NeonGreen),
        Triple(PrivacySection.MY_PERSONAL_DATA, Icons.Default.Badge, ElectricCyan),
        Triple(PrivacySection.DATA_CORRECTION, Icons.Default.EditNote, AmberGold),
        Triple(PrivacySection.REQUEST_DATA, Icons.Default.DownloadForOffline, NeonGreen),
        Triple(PrivacySection.DELETE_ACCOUNT, Icons.Default.DeleteForever, CrimsonRed),
        Triple(PrivacySection.NOTIFICATION_PREFERENCES, Icons.Default.NotificationsActive, ElectricCyan),
        Triple(PrivacySection.DATA_SHARING, Icons.Default.Share, VioletAccent),
        Triple(PrivacySection.DATA_RETENTION, Icons.Default.Schedule, AmberGold),
        Triple(PrivacySection.CONTACT_GRIEVANCE, Icons.Default.SupportAgent, NeonGreen)
    )

    GamingCard(
        borderColor = CardBorder,
        backgroundColor = CardSurface
    ) {
        menuItems.forEachIndexed { index, (section, icon, tint) ->
            if (index > 0) {
                HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 2.dp))
            }
            val badgeText = when {
                section == PrivacySection.MY_CONSENT && consentRecord != null ->
                    if (consentRecord.marketingConsent) "OPTED IN" else "ESSENTIAL"
                section == PrivacySection.REQUEST_DATA && activeRequestsCount > 0 ->
                    "$activeRequestsCount ACTIVE"
                else -> null
            }
            PrivacyHubRow(
                icon = icon,
                tint = tint,
                title = section.title,
                subtitle = section.subtitle,
                badge = badgeText,
                testTag = "privacy_menu_${section.name.lowercase(Locale.US)}",
                onClick = { onSelectSection(section) }
            )
        }
    }
}

@Composable
private fun PrivacyHubRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    badge: String?,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(ObsidianBg)
                .border(1.dp, tint.copy(alpha = 0.4f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    color = TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                )
                if (!badge.isNullOrBlank()) {
                    Surface(
                        color = tint.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = badge,
                            color = tint,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Text(
                text = subtitle,
                color = TextSecondary,
                fontSize = 11.sp,
                lineHeight = 14.5.sp
            )
        }
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = "Open $title",
            tint = TextMuted,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun PrivacyPolicyView(contactEmail: String) {
    val sections = remember(contactEmail) {
        PrivacyPolicyContent.buildPrivacyPolicySections(contactEmail)
    }
    GamingCard(
        borderColor = ElectricCyan.copy(alpha = 0.4f),
        backgroundColor = DarkSurface
    ) {
        Text(
            text = "MOIN BATTLE PRIVACY POLICY",
            color = ElectricCyan,
            fontSize = 13.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Policy Version: ${PrivacyConstants.CURRENT_CONSENT_VERSION} • Readable Offline",
            color = TextMuted,
            fontSize = 11.sp
        )
    }

    sections.forEach { (heading, body) ->
        GamingCard(
            borderColor = CardBorder,
            backgroundColor = CardSurface
        ) {
            Text(
                text = heading,
                color = NeonGreen,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = body,
                color = TextSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
private fun MyPersonalDataView(
    userProfile: UserProfile?,
    wallet: Wallet?,
    registrationsCount: Int,
    hasActiveAccessRequest: Boolean,
    isLoading: Boolean,
    isOnline: Boolean,
    onRequestDataCopy: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US) }
    val createdDate = remember(userProfile?.createdAt) {
        userProfile?.createdAt?.toDate()?.let { dateFormat.format(it) } ?: "Not recorded"
    }
    val mainBal = wallet?.mainBalance ?: userProfile?.mainBalance ?: 0.0
    val winBal = wallet?.winningBalance ?: userProfile?.winningBalance ?: 0.0
    val bonusBal = wallet?.bonusBalance ?: userProfile?.bonusBalance ?: 0.0
    val totalBal = wallet?.totalBalance ?: userProfile?.effectiveBalance ?: 0.0

    GamingCard(
        borderColor = ElectricCyan.copy(alpha = 0.45f),
        backgroundColor = CardSurface
    ) {
        Text(
            text = "ACCOUNT & PROFILE DETAILS",
            color = ElectricCyan,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(10.dp))

        PersonalDataFieldRow("User ID", userProfile?.userId?.ifBlank { userProfile.id } ?: "Not available")
        PersonalDataFieldRow("Free Fire Name", userProfile?.ffName?.ifBlank { "Not set" } ?: "Not set")
        PersonalDataFieldRow("Free Fire UID", userProfile?.ffUid?.ifBlank { "Not set" } ?: "Not set")
        PersonalDataFieldRow("Email Address", userProfile?.email?.ifBlank { "Not set" } ?: "Not set")
        if (!userProfile?.mobileNumber.isNullOrBlank()) {
            PersonalDataFieldRow("Mobile Number", userProfile?.mobileNumber.orEmpty())
        }
        PersonalDataFieldRow("Account Created", createdDate)
        PersonalDataFieldRow("Referral Code", userProfile?.referralCode?.ifBlank { "Not assigned" } ?: "Not assigned")
        val kycLabel = userProfile?.kycStatus?.replace("_", " ")?.replaceFirstChar { it.uppercase() } ?: "Not submitted"
        PersonalDataFieldRow("KYC Status", kycLabel)
    }

    GamingCard(
        borderColor = NeonGreen.copy(alpha = 0.35f),
        backgroundColor = CardSurface
    ) {
        Text(
            text = "WALLET & MATCH PARTICIPATION SUMMARY",
            color = NeonGreen,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(10.dp))

        PersonalDataFieldRow("Total Wallet Balance", "₹${String.format(Locale.US, "%.2f", totalBal)}")
        PersonalDataFieldRow("Deposit / Main Balance", "₹${String.format(Locale.US, "%.2f", mainBal)}")
        PersonalDataFieldRow("Winning Balance", "₹${String.format(Locale.US, "%.2f", winBal)}")
        PersonalDataFieldRow("Bonus Balance", "₹${String.format(Locale.US, "%.2f", bonusBal)}")
        PersonalDataFieldRow("Matches Registered", "$registrationsCount match(es)")
        PersonalDataFieldRow("Total Matches Played", "${userProfile?.matchesPlayed ?: 0}")
        PersonalDataFieldRow("Total Kills Recorded", "${userProfile?.totalKills ?: 0}")
    }

    GamingCard(
        borderColor = CardBorder,
        backgroundColor = DarkSurface
    ) {
        Text(
            text = "Only user-facing personal and gameplay records are displayed here. Internal security/admin audit fields are protected.",
            color = TextSecondary,
            fontSize = 11.5.sp,
            lineHeight = 16.sp
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = onRequestDataCopy,
            enabled = !isLoading && !hasActiveAccessRequest && isOnline,
            colors = ButtonDefaults.buttonColors(
                containerColor = NeonGreen,
                contentColor = ObsidianBg,
                disabledContainerColor = CardSurface,
                disabledContentColor = TextMuted
            ),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("personal_data_request_copy_btn")
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    color = ObsidianBg,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.DownloadForOffline,
                    contentDescription = "Request a copy of my data",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (hasActiveAccessRequest) "Data Copy Request Already Active" else "Request a Copy of My Data",
                    fontWeight = FontWeight.Black,
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun PersonalDataFieldRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = TextSecondary,
            fontSize = 12.sp,
            modifier = Modifier.weight(0.45f)
        )
        Text(
            text = value,
            color = TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(0.55f)
        )
    }
    HorizontalDivider(color = CardBorder.copy(alpha = 0.5f))
}

@Composable
private fun StaticInfoSectionsView(
    introTitle: String,
    introBody: String,
    sections: List<Pair<String, String>>,
    accentColor: Color
) {
    GamingCard(
        borderColor = accentColor.copy(alpha = 0.45f),
        backgroundColor = DarkSurface
    ) {
        Text(
            text = introTitle.uppercase(Locale.US),
            color = accentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.6.sp
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = introBody,
            color = TextSecondary,
            fontSize = 12.sp,
            lineHeight = 17.5.sp
        )
    }

    sections.forEach { (title, description) ->
        GamingCard(
            borderColor = CardBorder,
            backgroundColor = CardSurface
        ) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = description,
                color = TextSecondary,
                fontSize = 12.sp,
                lineHeight = 17.5.sp
            )
        }
    }
}

@Composable
private fun ContactGrievanceView(
    supportEmail: String,
    onSupportChatClick: () -> Unit
) {
    val context = LocalContext.current
    var copiedNotice by remember { mutableStateOf(false) }

    GamingCard(
        borderColor = NeonGreen.copy(alpha = 0.45f),
        backgroundColor = CardSurface
    ) {
        Text(
            text = "PRIVACY & GRIEVANCE REDRESSAL DESK",
            color = NeonGreen,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "If you have questions about your personal data, consent records, correction or deletion requests, or wish to raise a privacy grievance, contact our Data Protection & Grievance Officer:",
            color = TextSecondary,
            fontSize = 12.sp,
            lineHeight = 17.5.sp
        )
        Spacer(modifier = Modifier.height(12.dp))

        Surface(
            color = ObsidianBg,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Official Privacy & Grievance Email",
                        color = TextMuted,
                        fontSize = 10.5.sp
                    )
                    Text(
                        text = supportEmail,
                        color = ElectricCyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("grievance_email_text")
                    )
                }
                IconButton(
                    onClick = {
                        try {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Moin Battle Grievance Email", supportEmail))
                            copiedNotice = true
                        } catch (_: Throwable) {}
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("copy_grievance_email_btn")
                ) {
                    Icon(
                        imageVector = if (copiedNotice) Icons.Default.Check else Icons.Default.ContentCopy,
                        contentDescription = "Copy Grievance Email",
                        tint = if (copiedNotice) NeonGreen else ElectricCyan
                    )
                }
            }
        }

        if (copiedNotice) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Email copied to clipboard.",
                color = NeonGreen,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = {
                    try {
                        val intent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:$supportEmail")
                            putExtra(Intent.EXTRA_SUBJECT, "Moin Battle Privacy / Grievance Request")
                        }
                        context.startActivity(intent)
                    } catch (_: Throwable) {}
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("email_grievance_btn")
            ) {
                Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Send Email", fontWeight = FontWeight.Black, fontSize = 12.5.sp)
            }

            OutlinedButton(
                onClick = onSupportChatClick,
                border = BorderStroke(1.dp, ElectricCyan),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = ElectricCyan),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("grievance_support_chat_btn")
            ) {
                Icon(Icons.Default.SupportAgent, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Support Chat", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
        }
    }
}

@Composable
internal fun PrivacyStatusBanner(
    message: String,
    isError: Boolean,
    onDismiss: () -> Unit
) {
    val accent = if (isError) CrimsonRed else NeonGreen
    Surface(
        color = accent.copy(alpha = 0.14f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(if (isError) "privacy_error_banner" else "privacy_success_banner")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (isError) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                contentDescription = if (isError) "Error" else "Success",
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = message,
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss message",
                    tint = TextSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

internal fun formatPrivacyTimestamp(ts: Timestamp?): String {
    if (ts == null) return "Not recorded"
    return try {
        SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(ts.toDate())
    } catch (_: Exception) {
        "Recorded"
    }
}
