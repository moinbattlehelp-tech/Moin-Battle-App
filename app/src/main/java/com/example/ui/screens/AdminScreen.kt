package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.automirrored.filled.Send
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.data.model.*
import com.example.ui.components.DynamicLogoRegistry
import com.example.ui.components.DynamicSectionLogo
import com.example.ui.components.GamingCard
import com.example.ui.components.StatusBadge
import com.example.ui.theme.*
import com.example.util.MatchTimeHelper
import com.google.firebase.Timestamp
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun AdminScreen(
    tournaments: List<Tournament>,
    deposits: List<Deposit>,
    withdrawals: List<Withdrawal>,
    killProofs: List<KillProof>,
    kycRecords: List<KycRecord>,
    supportTickets: List<SupportTicket> = emptyList(),
    supportItems: List<SupportItem> = emptyList(),
    socialChannels: List<SocialChannel> = emptyList(),
    legalPolicies: List<LegalPolicy> = emptyList(),
    promoCodes: List<PromoCode> = emptyList(),
    sliders: List<SliderBanner> = emptyList(),
    appSettings: AppSettings,
    paymentGatewayConfig: PaymentGatewayConfig = PaymentGatewayConfig(),
    isSwitchingGateway: Boolean = false,
    users: List<UserProfile> = emptyList(),
    onBlockUser: (UserProfile, String) -> Unit = { _, _ -> },
    onUnblockUser: (UserProfile) -> Unit = {},
    onSetUserAccountType: (UserProfile, Boolean) -> Unit = { _, _ -> },
    onBackToUser: () -> Unit,
    onApproveDeposit: (Deposit) -> Unit,
    onRejectDeposit: (Deposit, String) -> Unit,
    onApproveWithdrawal: (Withdrawal, String) -> Unit,
    onRejectWithdrawal: (Withdrawal, String) -> Unit,
    onMarkWithdrawalProcessing: (Withdrawal) -> Unit = {},
    onApproveKillProof: (KillProof, Int, Int) -> Unit,
    onCreateTournament: (Tournament) -> Unit,
    onUpdateTournamentPrizes: (tournamentId: String, entryFee: Int, prizePool: Int, perKillReward: Int, booyahPrize: Int, booyahEnabled: Boolean) -> Unit = { _, _, _, _, _, _ -> },
    onReleaseRoom: (tournamentId: String, roomId: String, pass: String) -> Unit,
    onCompleteTournament: (tournamentId: String) -> Unit = {},
    onDeclareResults: (Tournament, List<Pair<Registration, Pair<Int, Double>>>) -> Unit = { _, _ -> },
    onCancelTournament: (Tournament) -> Unit = {},
    onReplySupportTicket: (ticketId: String, reply: String) -> Unit = { _, _ -> },
    onUpdateSupportTicket: (ticketId: String, status: String, reply: String) -> Unit = { _, _, _ -> },
    observeSupportTicketMessages: (String) -> kotlinx.coroutines.flow.Flow<List<SupportMessage>> = { kotlinx.coroutines.flow.flowOf(emptyList()) },
    onSendAdminSupportTicketMessage: (ticketId: String, message: String, onDone: (Boolean, String) -> Unit) -> Unit = { _, _, _ -> },
    onSaveSupportItem: (SupportItem) -> Unit = {},
    onDeleteSupportItem: (String) -> Unit = {},
    onToggleSupportItem: (SupportItem) -> Unit = {},
    onMoveSupportItem: (SupportItem, Boolean) -> Unit = { _, _ -> },
    onSaveSocialChannel: (SocialChannel) -> Unit = {},
    onDeleteSocialChannel: (String) -> Unit = {},
    onToggleSocialChannel: (SocialChannel) -> Unit = {},
    onMoveSocialChannel: (SocialChannel, Boolean) -> Unit = { _, _ -> },
    onSaveLegalPolicy: (LegalPolicy) -> Unit = {},
    onDeleteLegalPolicy: (String) -> Unit = {},
    onToggleLegalPolicy: (LegalPolicy) -> Unit = {},
    onMoveLegalPolicy: (LegalPolicy, Boolean) -> Unit = { _, _ -> },
    onSavePromoCode: (PromoCode) -> Unit = {},
    onDeletePromoCode: (String) -> Unit = {},
    onTogglePromoCode: (String, Boolean) -> Unit = { _, _ -> },
    onUploadAndSaveSlider: (
        sliderId: String?,
        imageBytes: ByteArray?,
        existingImageUrl: String,
        title: String,
        subtitle: String,
        isActive: Boolean,
        sortOrder: Int,
        onResult: (Boolean, String) -> Unit
    ) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onToggleSliderActive: (SliderBanner) -> Unit = {},
    onDeleteSlider: (String) -> Unit = {},
    onUpdateTelegramPromotion: (name: String, link: String, announcement: String, enabled: Boolean) -> Unit = { _, _, _, _ -> },
    onUpdateAnnouncement: (message: String) -> Unit = {},
    onSendBroadcastNotification: (title: String, message: String) -> Unit = { _, _ -> },
    onSetActivePaymentGateway: (ActivePaymentGateway) -> Unit = {},
    onSaveManualUpiSettings: (ManualUpiSettings) -> Unit = {},
    onSaveGatewayConfig: (
        gateway: ActivePaymentGateway,
        mode: GatewayMode,
        enabled: Boolean,
        minimumAmount: Int,
        maximumAmount: Int,
        publicKeyOrId: String,
        secretKey: String,
        webhookSecret: String,
        instructions: String,
        createOrderEndpoint: String,
        statusEndpoint: String,
        onResult: (Result<String>) -> Unit
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, cb -> cb(Result.failure(Exception("Not configured"))) },
    onTestGatewayConnection: (
        gateway: ActivePaymentGateway,
        mode: GatewayMode,
        publicKeyOrId: String,
        secretKey: String,
        createOrderEndpoint: String,
        onResult: (Result<GatewayConnectionTestResult>) -> Unit
    ) -> Unit = { _, _, _, _, _, cb -> cb(Result.failure(Exception("Not configured"))) },
    onSaveSettings: (AppSettings) -> Unit
) {
    var selectedModule by remember { mutableStateOf(0) } // 0: Stats, 1: Matches, 2: Deposits, 3: Withdrawals, 4: Proofs, 5: Tickets, 6: Promo Codes, 7: Content, 8: Settings, 9: Sliders, 10: Users
    var depositFilter by remember { mutableStateOf("ALL") }
    var showCreateTournamentDialog by remember { mutableStateOf(false) }
    var showCreatePromoCodeDialog by remember { mutableStateOf(false) }
    var editingPromoCode by remember { mutableStateOf<PromoCode?>(null) }
    var promoToDelete by remember { mutableStateOf<PromoCode?>(null) }
    var selectedTournamentForRelease by remember { mutableStateOf<Tournament?>(null) }
    var selectedTournamentForPrizes by remember { mutableStateOf<Tournament?>(null) }
    var selectedTournamentForResults by remember { mutableStateOf<Tournament?>(null) }
    var selectedProofForApproval by remember { mutableStateOf<KillProof?>(null) }
    var selectedWithdrawalForApproval by remember { mutableStateOf<Withdrawal?>(null) }
    var selectedWithdrawalForRejection by remember { mutableStateOf<Withdrawal?>(null) }
    var selectedDepositForRejection by remember { mutableStateOf<Deposit?>(null) }
    var selectedTicketIdForChat by remember { mutableStateOf<String?>(null) }
    var ticketReplyTextMap = remember { mutableStateMapOf<String, String>() }
    var viewScreenshotUrl by remember { mutableStateOf<String?>(null) }
    val processingDepositIds = remember { mutableStateListOf<String>() }
    val processingWithdrawalLockedStatus = remember { mutableStateMapOf<String, String>() }

    LaunchedEffect(deposits) {
        val pendingIds = deposits.filter { it.isPending }.map { it.id }.toSet()
        processingDepositIds.removeAll { it !in pendingIds }
    }
    LaunchedEffect(withdrawals) {
        val statusById = withdrawals.associate { it.id to it.normalizedStatus }
        val keysToClear = processingWithdrawalLockedStatus.entries
            .filter { (id, lockedAtStatus) ->
                val liveStatus = statusById[id]
                liveStatus == null || liveStatus != lockedAtStatus || !WithdrawalStatus.normalize(liveStatus).let {
                    it == WithdrawalStatus.PENDING || it == WithdrawalStatus.PROCESSING
                }
            }
            .map { it.key }
        keysToClear.forEach { processingWithdrawalLockedStatus.remove(it) }
    }

    val pendingDeposits = remember(deposits) { deposits.filter { it.isPending } }
    val pendingWithdrawals = remember(withdrawals) { withdrawals.filter { it.canAdminProcess } }
    val pendingProofs = remember(killProofs) { killProofs.filter { it.status.equals("pending", ignoreCase = true) } }
    val openTickets = remember(supportTickets) { supportTickets.filter { it.status.equals("open", ignoreCase = true) } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        // Admin Top Bar
        Surface(
            color = DarkSurface,
            modifier = Modifier.fillMaxWidth().statusBarsPadding(),
            tonalElevation = 6.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IconButton(onClick = onBackToUser) {
                        Icon(imageVector = Icons.Default.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                    }
                    Column {
                        Text("ADMIN DASHBOARD", fontWeight = FontWeight.Black, fontSize = 16.sp, color = TextPrimary)
                        Text("Moin Battle Esports Engine", fontSize = 11.sp, color = VioletAccent)
                    }
                }

                FilledTonalButton(
                    onClick = onBackToUser,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = CardSurface,
                        contentColor = TextSecondary
                    )
                ) {
                    Text("Player View", fontSize = 11.sp)
                }
            }
        }

        // Sub-tabs Scrollable
        ScrollableTabRow(
            selectedTabIndex = selectedModule,
            containerColor = DarkSurface,
            contentColor = VioletAccent,
            edgePadding = 12.dp,
            divider = { HorizontalDivider(color = CardBorder) }
        ) {
            val tabs = listOf(
                "Stats",
                "Matches (${tournaments.size})",
                "Deposits (${pendingDeposits.size})",
                "Withdrawals (${pendingWithdrawals.size})",
                "Kill Proofs (${pendingProofs.size})",
                "Tickets (${openTickets.size})",
                "Promo Codes (${promoCodes.size})",
                "Content Management",
                "Settings",
                "Sliders (${sliders.size})",
                "Users (${users.size})"
            )
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedModule == index,
                    onClick = { selectedModule = index },
                    text = {
                        Text(
                            title,
                            fontSize = 12.sp,
                            fontWeight = if (selectedModule == index) FontWeight.Bold else FontWeight.Normal,
                            color = if (selectedModule == index) VioletAccent else TextSecondary
                        )
                    }
                )
            }
        }

        when (selectedModule) {
            // 0: Overview
            0 -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item {
                        Text("REAL-TIME PLATFORM METRICS", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                    }

                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricCard(title = "Total Matches", value = "${tournaments.size}", color = ElectricCyan, modifier = Modifier.weight(1f))
                            MetricCard(title = "Pending Deposits", value = "${pendingDeposits.size}", color = AmberGold, modifier = Modifier.weight(1f))
                        }
                    }

                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricCard(title = "Pending Withdrawals", value = "${pendingWithdrawals.size}", color = CrimsonRed, modifier = Modifier.weight(1f))
                            MetricCard(title = "Open Tickets", value = "${openTickets.size}", color = VioletAccent, modifier = Modifier.weight(1f))
                        }
                    }

                    item {
                        Button(
                            onClick = { showCreateTournamentDialog = true },
                            colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("quick_create_match_btn")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Create New Free Fire Match", fontWeight = FontWeight.Black)
                        }
                    }

                    item {
                        AdminPaymentDashboardStatsSection(deposits = deposits)
                    }
                }
            }

            // 1: Tournaments Management
            1 -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Button(
                            onClick = { showCreateTournamentDialog = true },
                            colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                            modifier = Modifier.fillMaxWidth().testTag("admin_create_match_tab_btn")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Create New Match", fontWeight = FontWeight.Bold)
                        }
                    }

                    items(tournaments, key = { it.id }) { t ->
                        GamingCard(backgroundColor = CardSurface) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(t.title, fontWeight = FontWeight.Black, color = TextPrimary, fontSize = 15.sp)
                                StatusBadge(status = t.status)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            val booyahSummary = if (t.booyahEnabled) "Booyah: ₹${t.effectiveBooyahPrize}" else "Booyah: OFF"
                            val perKillSummary = if (t.supportsPerKillReward) " • Per Kill: ₹${t.effectivePerKillReward}" else ""
                            Text("${t.category} • ${t.map} • Fee: ₹${t.entryFee} • Pool: ₹${t.prizePool}$perKillSummary • $booyahSummary", fontSize = 12.sp, color = ElectricCyan)
                            Text("Slots: ${t.effectiveJoinedSlots}/${t.effectiveTotalSlots} joined", fontSize = 11.sp, color = TextSecondary)

                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(ObsidianBg.copy(alpha = 0.7f))
                                    .border(1.dp, if (t.booyahEnabled) AmberGold.copy(alpha = 0.45f) else CardBorder, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (t.booyahEnabled) "Booyah Enabled (₹${t.effectiveBooyahPrize})" else "Booyah Disabled",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (t.booyahEnabled) AmberGold else TextSecondary
                                    )
                                    Text(
                                        text = if (t.booyahEnabled) "Shown as 4th prize on match card" else "Hidden on match card",
                                        fontSize = 10.sp,
                                        color = TextSecondary
                                    )
                                }
                                Switch(
                                    checked = t.booyahEnabled,
                                    onCheckedChange = { enabled ->
                                        onUpdateTournamentPrizes(
                                            t.id,
                                            t.entryFee,
                                            t.prizePool,
                                            t.effectivePerKillReward,
                                            t.effectiveBooyahPrize,
                                            enabled
                                        )
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = ObsidianBg,
                                        checkedTrackColor = AmberGold,
                                        uncheckedThumbColor = TextSecondary,
                                        uncheckedTrackColor = CardSurface
                                    ),
                                    modifier = Modifier.testTag("admin_booyah_toggle_${t.id}")
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { selectedTournamentForPrizes = t },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberGold),
                                border = androidx.compose.foundation.BorderStroke(1.dp, AmberGold.copy(alpha = 0.7f)),
                                modifier = Modifier.fillMaxWidth().testTag("admin_edit_prizes_${t.id}")
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Manage Fee / Prize Pool / Per Kill / Booyah", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            if (t.roomReleased && t.roomId.isNotBlank()) {
                                Text("Room: ${t.roomId} | Pass: ${t.roomPassword} (RELEASED)", fontSize = 12.sp, color = NeonGreen, fontWeight = FontWeight.Bold)
                            } else {
                                Button(
                                    onClick = { selectedTournamentForRelease = t },
                                    colors = ButtonDefaults.buttonColors(containerColor = AmberGold, contentColor = ObsidianBg),
                                    modifier = Modifier.fillMaxWidth().testTag("admin_release_room_${t.id}")
                                ) {
                                    Icon(Icons.Default.VpnKey, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Set & Release Room ID / Pass", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            Button(
                                onClick = { selectedTournamentForResults = t },
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBg),
                                modifier = Modifier.fillMaxWidth().testTag("admin_declare_results_${t.id}")
                            ) {
                                Icon(Icons.Default.EmojiEvents, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Declare Results / Kills & Prizes", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }

                            if (!t.status.equals("completed", true) && !t.status.equals("cancelled", true)) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { onCompleteTournament(t.id) },
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = NeonGreen),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Mark Completed", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { onCancelTournament(t) },
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonRed),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Cancel & Refund", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2: Deposits Management
            2 -> {
                val filteredDeposits = remember(deposits, depositFilter) {
                    when (depositFilter) {
                        "PENDING" -> deposits.filter { it.isPending }
                        "SUCCESS" -> deposits.filter { it.isApproved }
                        "FAILED" -> deposits.filter { it.isRejected }
                        else -> deposits
                    }
                }
                val successDepositsCount = remember(deposits) { deposits.count { it.isApproved } }
                val failedDepositsCount = remember(deposits) { deposits.count { it.isRejected } }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                Triple("ALL", "All (${deposits.size})", ElectricCyan),
                                Triple("PENDING", "Pending (${pendingDeposits.size})", AmberGold),
                                Triple("SUCCESS", "Successful ($successDepositsCount)", NeonGreen),
                                Triple("FAILED", "Failed ($failedDepositsCount)", CrimsonRed)
                            ).forEach { (key, label, accent) ->
                                FilterChip(
                                    selected = depositFilter == key,
                                    onClick = { depositFilter = key },
                                    label = { Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Bold) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = accent,
                                        selectedLabelColor = ObsidianBg
                                    ),
                                    modifier = Modifier.testTag("admin_deposit_filter_$key")
                                )
                            }
                        }
                    }

                    if (filteredDeposits.isEmpty()) {
                        item {
                            Text("No matching deposit transactions found", color = TextSecondary, modifier = Modifier.padding(20.dp))
                        }
                    } else {
                        items(filteredDeposits, key = { it.id }) { dep ->
                            val isDepositActionBusy = dep.id in processingDepositIds
                            AdminDepositTransactionCard(
                                dep = dep,
                                isDepositActionBusy = isDepositActionBusy,
                                onApprove = {
                                    if (!isDepositActionBusy) {
                                        processingDepositIds.add(dep.id)
                                        onApproveDeposit(dep)
                                    }
                                },
                                onReject = {
                                    if (!isDepositActionBusy) {
                                        selectedDepositForRejection = dep
                                    }
                                },
                                onViewScreenshot = { url -> viewScreenshotUrl = url }
                            )
                        }
                    }
                }
            }

            // 3: Withdrawals Management
            3 -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (withdrawals.isEmpty()) {
                        item {
                            Text("No withdrawal requests found", color = TextSecondary, modifier = Modifier.padding(20.dp))
                        }
                    } else {
                        items(withdrawals, key = { it.id }) { w ->
                            GamingCard(backgroundColor = CardSurface) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("₹${w.amount.toInt()}", fontSize = 18.sp, fontWeight = FontWeight.Black, color = ElectricCyan)
                                        if (w.userName.isNotBlank()) {
                                            Text("Player: ${w.userName}", fontSize = 12.sp, color = TextPrimary, fontWeight = FontWeight.Bold)
                                        }
                                        Text("Method: ${w.payoutMethod}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                                        if (w.payoutMethod == "BANK") {
                                            Text("A/C: ${w.bankAccount}", fontSize = 12.sp, color = TextPrimary)
                                            Text("IFSC: ${w.ifscCode} (${w.accountHolderName})", fontSize = 11.sp, color = TextSecondary)
                                        } else {
                                            Text("UPI: ${w.upiId}", fontSize = 12.sp, color = TextPrimary)
                                            if (w.accountHolderName.isNotBlank()) Text("Name: ${w.accountHolderName}", fontSize = 11.sp, color = TextSecondary)
                                        }
                                        if (w.rejectionReason.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text("Reject Reason: ${w.rejectionReason}", color = CrimsonRed, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        if (w.paymentReference.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text("Payment Ref: ${w.paymentReference}", color = NeonGreen, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    StatusBadge(status = w.normalizedStatus)
                                }

                                if (w.canAdminProcess) {
                                    val isWithdrawalActionBusy = processingWithdrawalLockedStatus[w.id] == w.normalizedStatus
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (w.isPending) {
                                            OutlinedButton(
                                                onClick = {
                                                    if (!isWithdrawalActionBusy) {
                                                        processingWithdrawalLockedStatus[w.id] = w.normalizedStatus
                                                        onMarkWithdrawalProcessing(w)
                                                    }
                                                },
                                                enabled = !isWithdrawalActionBusy,
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ElectricCyan),
                                                border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("Processing", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                            }
                                        }
                                        Button(
                                            onClick = {
                                                if (!isWithdrawalActionBusy) {
                                                    selectedWithdrawalForApproval = w
                                                }
                                            },
                                            enabled = !isWithdrawalActionBusy,
                                            colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Accept & Pay", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                        }

                                        OutlinedButton(
                                            onClick = {
                                                if (!isWithdrawalActionBusy) {
                                                    selectedWithdrawalForRejection = w
                                                }
                                            },
                                            enabled = !isWithdrawalActionBusy,
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonRed),
                                            border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Reject & Refund", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4: Kill Proofs / Results
            4 -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (killProofs.isEmpty()) {
                        item {
                            Text("No kill proofs submitted yet", color = TextSecondary, modifier = Modifier.padding(20.dp))
                        }
                    } else {
                        items(killProofs, key = { it.id }) { p ->
                            GamingCard(backgroundColor = CardSurface) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column {
                                        Text(p.tournamentTitle, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)
                                        Text("Player IGN: ${p.ffName} (UID: ${p.ffUid})", fontSize = 12.sp, color = ElectricCyan)
                                        Text("Claimed Kills: ${p.claimedKills}", fontSize = 13.sp, fontWeight = FontWeight.Black, color = AmberGold)
                                        if (p.screenshotUrl.isNotBlank()) {
                                            Text("Note / Proof: ${p.screenshotUrl}", fontSize = 11.sp, color = TextSecondary)
                                        }
                                    }
                                    StatusBadge(status = p.status)
                                }

                                if (p.status == "pending") {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Button(
                                        onClick = { selectedProofForApproval = p },
                                        colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                                        modifier = Modifier.fillMaxWidth().testTag("review_proof_${p.id}")
                                    ) {
                                        Text("Verify Kills & Reward", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 5: Support Tickets
            5 -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (supportTickets.isEmpty()) {
                        item {
                            Text("No support tickets raised by players.", color = TextSecondary, modifier = Modifier.padding(20.dp))
                        }
                    } else {
                        items(supportTickets, key = { it.id }) { ticket ->
                            GamingCard(backgroundColor = CardSurface) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(ticket.category, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ElectricCyan)
                                        Text(ticket.userName.ifBlank { ticket.userEmail }, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                                        if (ticket.userEmail.isNotBlank()) {
                                            Text(ticket.userEmail, fontSize = 11.sp, color = TextSecondary)
                                        }
                                        Text("User ID: ${ticket.effectiveUserId} • Ticket #${ticket.id.takeLast(6)}", fontSize = 10.sp, color = TextSecondary)
                                    }
                                    StatusBadge(status = ticket.displayStatusLabel)
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text("Subject: ${ticket.subject}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = TextPrimary)
                                Text("Latest: ${ticket.effectiveLastMessage}", fontSize = 12.sp, color = TextSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)

                                if (ticket.adminReply.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text("Last Admin Reply: ${ticket.adminReply}", fontSize = 11.sp, color = NeonGreen)
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { selectedTicketIdForChat = ticket.id },
                                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBg),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("admin_open_ticket_chat_${ticket.id}")
                                    ) {
                                        Icon(Icons.Default.Forum, contentDescription = "Open Live Chat", modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Open Live Chat", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                    if (!ticket.isClosed) {
                                        OutlinedButton(
                                            onClick = {
                                                onUpdateSupportTicket(ticket.id, "CLOSED", ticket.adminReply)
                                            },
                                            border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonRed),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.testTag("admin_close_ticket_${ticket.id}")
                                        ) {
                                            Icon(Icons.Default.Lock, contentDescription = "Close Ticket", modifier = Modifier.size(15.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Close", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                Text("Status:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                                val statuses = listOf("OPEN" to "Open", "IN_PROGRESS" to "In Progress", "RESOLVED" to "Resolved", "CLOSED" to "Closed")
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    statuses.forEach { (normCode, label) ->
                                        val isSelected = ticket.normalizedStatus == normCode
                                        FilterChip(
                                            selected = isSelected,
                                            onClick = {
                                                onUpdateSupportTicket(ticket.id, normCode, ticket.adminReply)
                                            },
                                            label = { Text(label, fontSize = 11.sp) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = when (normCode) {
                                                    "RESOLVED" -> NeonGreen
                                                    "IN_PROGRESS" -> AmberGold
                                                    "CLOSED" -> CrimsonRed
                                                    else -> ElectricCyan
                                                },
                                                selectedLabelColor = if (normCode == "CLOSED") Color.White else ObsidianBg
                                            )
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                var replyText by remember(ticket.id, ticket.adminReply) { mutableStateOf("") }
                                OutlinedTextField(
                                    value = replyText,
                                    onValueChange = { replyText = it },
                                    label = { Text("Quick reply to player", fontSize = 11.sp) },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = NeonGreen,
                                        unfocusedBorderColor = CardBorder,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Button(
                                    onClick = {
                                        if (replyText.isNotBlank()) {
                                            val newSt = if (ticket.normalizedStatus == "OPEN") "IN_PROGRESS" else ticket.normalizedStatus
                                            onUpdateSupportTicket(ticket.id, newSt, replyText.trim())
                                            replyText = ""
                                        }
                                    },
                                    enabled = replyText.isNotBlank(),
                                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Send Reply & Update Ticket", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 6: Promo Codes & Telegram Promotion
            6 -> {
                AdminPromoCodesTab(
                    promoCodes = promoCodes,
                    appSettings = appSettings,
                    onCreatePromo = { showCreatePromoCodeDialog = true },
                    onEditPromo = { editingPromoCode = it },
                    onDeletePromo = { promoToDelete = it },
                    onTogglePromo = onTogglePromoCode,
                    onQuickUpdateTelegram = onUpdateTelegramPromotion
                )
            }

            // 7: Content Management
            7 -> {
                AdminContentManagementTab(
                    supportItems = supportItems,
                    socialChannels = socialChannels,
                    legalPolicies = legalPolicies,
                    onSaveSupportItem = onSaveSupportItem,
                    onDeleteSupportItem = onDeleteSupportItem,
                    onToggleSupportItem = onToggleSupportItem,
                    onMoveSupportItem = onMoveSupportItem,
                    onSaveSocialChannel = onSaveSocialChannel,
                    onDeleteSocialChannel = onDeleteSocialChannel,
                    onToggleSocialChannel = onToggleSocialChannel,
                    onMoveSocialChannel = onMoveSocialChannel,
                    onSaveLegalPolicy = onSaveLegalPolicy,
                    onDeleteLegalPolicy = onDeleteLegalPolicy,
                    onToggleLegalPolicy = onToggleLegalPolicy,
                    onMoveLegalPolicy = onMoveLegalPolicy
                )
            }

            // 8: App Settings
            8 -> {
                AdminSettingsTab(
                    settings = appSettings,
                    paymentGatewayConfig = paymentGatewayConfig,
                    isSwitchingGateway = isSwitchingGateway,
                    onSetActivePaymentGateway = onSetActivePaymentGateway,
                    onSaveManualUpiSettings = onSaveManualUpiSettings,
                    onSaveGatewayConfig = onSaveGatewayConfig,
                    onTestGatewayConnection = onTestGatewayConnection,
                    onSave = onSaveSettings,
                    onUpdateAnnouncement = onUpdateAnnouncement,
                    onSendBroadcastNotification = onSendBroadcastNotification
                )
            }

            // 9: Home Sliders / Banners Management
            9 -> {
                AdminSliderManagementTab(
                    sliders = sliders,
                    onUploadAndSaveSlider = onUploadAndSaveSlider,
                    onToggleSliderActive = onToggleSliderActive,
                    onDeleteSlider = onDeleteSlider
                )
            }

            // 10: Real-Time User Block / Unblock Management
            10 -> {
                AdminUserManagementTab(
                    users = users,
                    onBlockUser = onBlockUser,
                    onUnblockUser = onUnblockUser,
                    onSetUserAccountType = onSetUserAccountType
                )
            }
        }
    }

    // Create Tournament Dialog
    if (showCreateTournamentDialog) {
        CreateTournamentDialog(
            onDismiss = { showCreateTournamentDialog = false },
            onCreate = { newT ->
                onCreateTournament(newT)
                showCreateTournamentDialog = false
            }
        )
    }

    // Edit Match Prizes (Entry Fee, Prize Pool, Per Kill, Booyah Enable/Disable) Dialog
    selectedTournamentForPrizes?.let { t ->
        EditTournamentPrizesDialog(
            tournament = t,
            onDismiss = { selectedTournamentForPrizes = null },
            onSave = { entryFee, prizePool, perKillReward, booyahPrize, booyahEnabled ->
                onUpdateTournamentPrizes(t.id, entryFee, prizePool, perKillReward, booyahPrize, booyahEnabled)
                selectedTournamentForPrizes = null
            }
        )
    }

    // Release Room Dialog
    selectedTournamentForRelease?.let { t ->
        ReleaseRoomDialog(
            tournament = t,
            onDismiss = { selectedTournamentForRelease = null },
            onRelease = { roomId, pass ->
                onReleaseRoom(t.id, roomId, pass)
                selectedTournamentForRelease = null
            }
        )
    }

    // Declare Results Dialog
    selectedTournamentForResults?.let { t ->
        DeclareResultsDialog(
            tournament = t,
            onDismiss = { selectedTournamentForResults = null },
            onSave = { results ->
                onDeclareResults(t, results)
                selectedTournamentForResults = null
            }
        )
    }

    // Verify Kill Proof Dialog
    selectedProofForApproval?.let { p ->
        val matchedTournament = tournaments.firstOrNull { it.id == p.tournamentId }
        ApproveProofDialog(
            proof = p,
            perKillReward = matchedTournament?.effectivePerKillReward ?: 20,
            matchPrizePool = matchedTournament?.prizePool ?: 0,
            onDismiss = { selectedProofForApproval = null },
            onConfirm = { approvedKills, rewardAmt ->
                onApproveKillProof(p, approvedKills, rewardAmt)
                selectedProofForApproval = null
            }
        )
    }

    // Approve Withdrawal Dialog
    selectedWithdrawalForApproval?.let { w ->
        ApproveWithdrawalDialog(
            withdrawal = w,
            onDismiss = { selectedWithdrawalForApproval = null },
            onConfirm = { ref ->
                if (processingWithdrawalLockedStatus[w.id] != w.normalizedStatus) {
                    processingWithdrawalLockedStatus[w.id] = w.normalizedStatus
                    onApproveWithdrawal(w, ref)
                }
                selectedWithdrawalForApproval = null
            }
        )
    }

    // Reject Withdrawal Dialog
    selectedWithdrawalForRejection?.let { w ->
        RejectWithdrawalDialog(
            withdrawal = w,
            onDismiss = { selectedWithdrawalForRejection = null },
            onConfirm = { reason ->
                if (processingWithdrawalLockedStatus[w.id] != w.normalizedStatus) {
                    processingWithdrawalLockedStatus[w.id] = w.normalizedStatus
                    onRejectWithdrawal(w, reason)
                }
                selectedWithdrawalForRejection = null
            }
        )
    }

    // Reject Deposit Dialog
    selectedDepositForRejection?.let { dep ->
        RejectDepositDialog(
            deposit = dep,
            onDismiss = { selectedDepositForRejection = null },
            onConfirm = { reason ->
                if (dep.id !in processingDepositIds) {
                    processingDepositIds.add(dep.id)
                    onRejectDeposit(dep, reason)
                }
                selectedDepositForRejection = null
            }
        )
    }

    // Admin Real-Time Support Ticket Chat Dialog
    val activeChatTicket = remember(supportTickets, selectedTicketIdForChat) {
        selectedTicketIdForChat?.let { id -> supportTickets.firstOrNull { it.id == id } }
    }
    if (activeChatTicket != null) {
        AdminSupportTicketChatDialog(
            ticket = activeChatTicket,
            observeMessages = observeSupportTicketMessages,
            onSendMessage = onSendAdminSupportTicketMessage,
            onUpdateStatus = { newStatus ->
                onUpdateSupportTicket(activeChatTicket.id, newStatus, activeChatTicket.adminReply)
            },
            onDismiss = { selectedTicketIdForChat = null }
        )
    }

    // View Deposit Screenshot Full-Screen Dialog
    if (viewScreenshotUrl != null) {
        AlertDialog(
            onDismissRequest = { viewScreenshotUrl = null },
            containerColor = DarkSurface,
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Payment Screenshot", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                    IconButton(onClick = { viewScreenshotUrl = null }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 260.dp, max = 460.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(ObsidianBg),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = viewScreenshotUrl,
                        contentDescription = "Payment Screenshot Full View",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewScreenshotUrl = null },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
                ) {
                    Text("Close", fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // Promo Code Create / Edit Dialog
    if (showCreatePromoCodeDialog || editingPromoCode != null) {
        AdminCreateEditPromoCodeDialog(
            initialPromo = editingPromoCode,
            defaultTelegramName = appSettings.telegramChannelName,
            defaultTelegramLink = appSettings.telegramChannelLink,
            defaultAnnouncement = appSettings.telegramAnnouncement,
            defaultTelegramEnabled = appSettings.telegramPromotionEnabled,
            onDismiss = {
                showCreatePromoCodeDialog = false
                editingPromoCode = null
            },
            onSave = { promo ->
                onSavePromoCode(promo)
                showCreatePromoCodeDialog = false
                editingPromoCode = null
            }
        )
    }

    // Delete Promo Code Dialog
    promoToDelete?.let { promo ->
        ConfirmDeleteDialog(
            title = "Delete Promo Code?",
            message = "Are you sure you want to delete promo code '${promo.code}'? Users will no longer be able to redeem it.",
            onDismiss = { promoToDelete = null },
            onConfirm = {
                onDeletePromoCode(promo.id)
                promoToDelete = null
            }
        )
    }
}

@Composable
fun DeclareResultsDialog(
    tournament: Tournament,
    onDismiss: () -> Unit,
    onSave: (List<Pair<Registration, Pair<Int, Double>>>) -> Unit
) {
    val effectivePerKill = remember(tournament.perKillReward, tournament.prizePool, tournament.effectiveTotalSlots) {
        tournament.effectivePerKillReward
    }
    var registrations by remember { mutableStateOf<List<Registration>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    val killsMap = remember { mutableStateMapOf<String, String>() }
    val prizeMap = remember { mutableStateMapOf<String, String>() }
    val booyahMap = remember { mutableStateMapOf<String, Boolean>() }
    val manualKillsEditedMap = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(tournament.id, effectivePerKill) {
        isLoading = true
        try {
            val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
            val byKey = LinkedHashMap<String, Registration>()

            fun parseRegDoc(doc: com.google.firebase.firestore.DocumentSnapshot): Registration? {
                return try {
                    val savedKills = (doc.getLong("kills") ?: doc.getLong("approvedKills") ?: doc.getLong("kill") ?: 0L).toInt().coerceAtLeast(0)
                    val savedPrize = (doc.getDouble("prizeWon")
                        ?: doc.getDouble("prize")
                        ?: doc.getDouble("amount")
                        ?: doc.getDouble("matchEarnings")
                        ?: doc.getDouble("killPrize")
                        ?: 0.0).coerceAtLeast(0.0)
                    Registration(
                        id = doc.id,
                        tournamentId = doc.getString("tournamentId") ?: doc.getString("matchId") ?: tournament.id,
                        matchId = doc.getString("matchId") ?: doc.getString("tournamentId") ?: tournament.id,
                        userId = doc.getString("userId") ?: doc.getString("uid") ?: "",
                        userName = doc.getString("userName") ?: doc.getString("name") ?: "",
                        ffName = doc.getString("ffName") ?: doc.getString("ingameName") ?: "",
                        ffUid = doc.getString("ffUid") ?: doc.getString("freeFireUid") ?: "",
                        selectedSlot = doc.getLong("selectedSlot")?.toInt() ?: 0,
                        category = doc.getString("category") ?: "Solo",
                        teamMembers = doc.getString("teamMembers") ?: "",
                        entryFeePaid = doc.getLong("entryFeePaid")?.toInt() ?: 0,
                        kills = savedKills,
                        prizeWon = savedPrize,
                        joinedAt = doc.getTimestamp("joinedAt")
                    )
                } catch (_: Exception) { null }
            }

            val snapByTournament = db.collection("registrations")
                .whereEqualTo("tournamentId", tournament.id)
                .get()
                .await()
            for (doc in snapByTournament.documents) {
                val parsed = parseRegDoc(doc) ?: continue
                val key = parsed.userId.ifBlank { parsed.ffUid }.ifBlank { parsed.id }
                byKey[key] = parsed
            }

            try {
                val snapByMatch = db.collection("registrations")
                    .whereEqualTo("matchId", tournament.id)
                    .get()
                    .await()
                for (doc in snapByMatch.documents) {
                    val parsed = parseRegDoc(doc) ?: continue
                    val key = parsed.userId.ifBlank { parsed.ffUid }.ifBlank { parsed.id }
                    if (!byKey.containsKey(key)) {
                        byKey[key] = parsed
                    }
                }
            } catch (_: Exception) {}

            // Fallback: include any joined player recorded in tournament.occupiedSlots
            for ((_, occupant) in tournament.occupiedSlots) {
                val key = occupant.userId.ifBlank { occupant.ffUid }.ifBlank { "slot_${occupant.slotNumber}" }
                if (key.isNotBlank() && !byKey.containsKey(key)) {
                    byKey[key] = Registration(
                        id = if (occupant.userId.isNotBlank()) "${tournament.id}_${occupant.userId}" else "${tournament.id}_slot_${occupant.slotNumber}",
                        tournamentId = tournament.id,
                        matchId = tournament.id,
                        userId = occupant.userId,
                        userName = occupant.ingameName,
                        ffName = occupant.ingameName,
                        ffUid = occupant.ffUid,
                        selectedSlot = occupant.slotNumber,
                        teamMembers = occupant.teamMembers,
                        kills = occupant.kills.coerceAtLeast(0),
                        prizeWon = occupant.prizeWon.coerceAtLeast(0.0),
                        joinedAt = occupant.joinedAt
                    )
                }
            }

            // Also load any existing matchResults / verifiedWinnings so saved kills & prizes pre-fill cleanly
            for (resultCol in listOf("matchResults", "verifiedWinnings")) {
                try {
                    val resSnap = db.collection(resultCol)
                        .whereEqualTo("tournamentId", tournament.id)
                        .get()
                        .await()
                    for (doc in resSnap.documents) {
                        val uid = (doc.getString("userId") ?: doc.getString("uid") ?: "").trim()
                        val ffUid = (doc.getString("ffUid") ?: doc.getString("freeFireUid") ?: "").trim()
                        val key = uid.ifBlank { ffUid }.ifBlank { doc.id }
                        if (key.isBlank()) continue
                        val savedKills = (doc.getLong("kills") ?: doc.getLong("approvedKills") ?: doc.getLong("kill") ?: 0L).toInt().coerceAtLeast(0)
                        val savedPrize = (doc.getDouble("prizeWon")
                            ?: doc.getDouble("prize")
                            ?: doc.getDouble("amount")
                            ?: doc.getDouble("matchEarnings")
                            ?: doc.getDouble("killPrize")
                            ?: 0.0).coerceAtLeast(0.0)
                        val existing = byKey[key]
                        if (existing != null) {
                            byKey[key] = existing.copy(
                                kills = maxOf(existing.kills, savedKills),
                                prizeWon = maxOf(existing.prizeWon, savedPrize)
                            )
                        } else if (savedPrize > 0.0 || savedKills > 0) {
                            byKey[key] = Registration(
                                id = if (uid.isNotBlank()) "${tournament.id}_$uid" else doc.id,
                                tournamentId = tournament.id,
                                matchId = tournament.id,
                                userId = uid,
                                userName = (doc.getString("ffName") ?: doc.getString("userName") ?: "").trim(),
                                ffName = (doc.getString("ffName") ?: doc.getString("ingameName") ?: doc.getString("userName") ?: "").trim(),
                                ffUid = ffUid,
                                kills = savedKills,
                                prizeWon = savedPrize
                            )
                        }
                    }
                } catch (_: Exception) {}
            }

            val list = byKey.values.toList()
            registrations = list
            val booyahBonusAmt = if (tournament.booyahEnabled) tournament.effectiveBooyahPrize.coerceAtLeast(0) else 0
            list.forEach { reg ->
                val initialKills = TournamentPrizeCalculator.resolveEffectiveKills(
                    explicitKills = reg.kills,
                    totalAmount = reg.prizeWon,
                    perKillRate = effectivePerKill.toDouble()
                )
                killsMap[reg.id] = initialKills.toString()
                val killOnlyPrize = TournamentPrizeCalculator.calculateKillPrize(initialKills, effectivePerKill)
                val initialHasBooyah = booyahBonusAmt > 0 && reg.prizeWon >= (killOnlyPrize + booyahBonusAmt - 0.5)
                booyahMap[reg.id] = initialHasBooyah
                val resolvedInitialPrize = if (reg.prizeWon > 0.0) {
                    reg.prizeWon.toInt()
                } else {
                    killOnlyPrize + if (initialHasBooyah) booyahBonusAmt else 0
                }
                prizeMap[reg.id] = resolvedInitialPrize.toString()
            }
        } catch (_: Exception) {
        } finally {
            isLoading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Text("Declare Results & Prizes", fontWeight = FontWeight.Black, color = TextPrimary, fontSize = 18.sp)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "${tournament.title} (${registrations.size} Joined Players)",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = ElectricCyan
                )
                val booyahBonusAmt = if (tournament.booyahEnabled) tournament.effectiveBooyahPrize.coerceAtLeast(0) else 0
                val summaryLine = buildString {
                    append("Match Prize: ₹${tournament.prizePool}")
                    if (tournament.supportsPerKillReward) {
                        append(" • Per Kill: ₹$effectivePerKill")
                    }
                    if (booyahBonusAmt > 0) {
                        append(" • Booyah: ₹$booyahBonusAmt")
                    } else if (tournament.supportsPerKillReward) {
                        append(" (Auto-updates)")
                    }
                }
                Text(
                    summaryLine,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp,
                    color = AmberGold
                )

                if (isLoading) {
                    Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = NeonGreen, strokeWidth = 2.dp)
                    }
                } else if (registrations.isEmpty()) {
                    Text("No registered players found for this match.", color = TextSecondary, fontSize = 12.sp)
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(registrations, key = { it.id }) { reg ->
                            val isBooyahSelected = booyahMap[reg.id] == true
                            Surface(
                                color = ObsidianBg,
                                shape = RoundedCornerShape(8.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isBooyahSelected) AmberGold.copy(alpha = 0.7f) else CardBorder
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(reg.ffName.ifBlank { reg.userName }, fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 13.sp)
                                            Text("UID: ${reg.ffUid}", fontSize = 10.sp, color = TextMuted)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            OutlinedTextField(
                                                value = killsMap[reg.id] ?: "0",
                                                onValueChange = { rawInput ->
                                                    val digits = rawInput.filter { it.isDigit() }
                                                    killsMap[reg.id] = digits
                                                    manualKillsEditedMap[reg.id] = true
                                                    val parsedKills = digits.toIntOrNull() ?: 0
                                                    val autoKillPrize = TournamentPrizeCalculator.calculateKillPrize(parsedKills, effectivePerKill)
                                                    val booyahAdd = if (booyahMap[reg.id] == true) booyahBonusAmt else 0
                                                    prizeMap[reg.id] = (autoKillPrize + booyahAdd).toString()
                                                },
                                                label = { Text("Kills", fontSize = 9.sp) },
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                modifier = Modifier.width(68.dp),
                                                singleLine = true
                                            )
                                            OutlinedTextField(
                                                value = prizeMap[reg.id] ?: "0",
                                                onValueChange = { rawPrize ->
                                                    prizeMap[reg.id] = rawPrize
                                                    val parsedPrize = rawPrize.trim().toDoubleOrNull() ?: 0.0
                                                    val currentKills = killsMap[reg.id]?.toIntOrNull() ?: 0
                                                    if (effectivePerKill > 0 && (manualKillsEditedMap[reg.id] != true || currentKills == 0)) {
                                                        val booyahAdd = if (booyahMap[reg.id] == true) booyahBonusAmt.toDouble() else 0.0
                                                        val derivedKills = TournamentPrizeCalculator.resolveEffectiveKills(
                                                            explicitKills = 0,
                                                            totalAmount = parsedPrize,
                                                            booyahPrize = booyahAdd,
                                                            perKillRate = effectivePerKill.toDouble()
                                                        )
                                                        killsMap[reg.id] = derivedKills.toString()
                                                    }
                                                },
                                                label = { Text("Prize ₹", fontSize = 9.sp) },
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                modifier = Modifier.width(80.dp),
                                                singleLine = true
                                            )
                                        }
                                    }
                                    if (booyahBonusAmt > 0) {
                                        Surface(
                                            onClick = {
                                                val nextState = !isBooyahSelected
                                                booyahMap[reg.id] = nextState
                                                val parsedKills = killsMap[reg.id]?.toIntOrNull() ?: 0
                                                val autoKillPrize = TournamentPrizeCalculator.calculateKillPrize(parsedKills, effectivePerKill)
                                                val booyahAdd = if (nextState) booyahBonusAmt else 0
                                                prizeMap[reg.id] = (autoKillPrize + booyahAdd).toString()
                                            },
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (isBooyahSelected) AmberGold.copy(alpha = 0.2f) else DarkSurface,
                                            border = androidx.compose.foundation.BorderStroke(
                                                1.dp,
                                                if (isBooyahSelected) AmberGold else CardBorder
                                            )
                                        ) {
                                            Text(
                                                text = if (isBooyahSelected) "🏆 BOOYAH (+₹$booyahBonusAmt ADDED)" else "+ Add Booyah Prize (₹$booyahBonusAmt)",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isBooyahSelected) AmberGold else TextSecondary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val booyahBonusAmt = if (tournament.booyahEnabled) tournament.effectiveBooyahPrize.coerceAtLeast(0) else 0
                    val results = registrations.map { reg ->
                        val explicitK = killsMap[reg.id]?.toIntOrNull() ?: 0
                        val p = prizeMap[reg.id]?.toDoubleOrNull()
                            ?: TournamentPrizeCalculator.calculateKillPrize(explicitK, effectivePerKill).toDouble()
                        val booyahAdd = if (booyahMap[reg.id] == true) booyahBonusAmt.toDouble() else 0.0
                        val resolvedK = TournamentPrizeCalculator.resolveEffectiveKills(
                            explicitKills = explicitK,
                            totalAmount = p,
                            booyahPrize = booyahAdd,
                            perKillRate = effectivePerKill.toDouble()
                        )
                        Pair(reg, Pair(resolvedK, p))
                    }
                    onSave(results)
                    onDismiss()
                },
                enabled = registrations.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
            ) {
                Text("Credit & Complete Match", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun MetricCard(title: String, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    GamingCard(modifier = modifier, backgroundColor = DarkSurface) {
        Text(title, fontSize = 11.sp, color = TextSecondary)
        Spacer(modifier = Modifier.height(4.dp))
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Black, color = color)
    }
}

@Composable
fun CreateTournamentDialog(
    onDismiss: () -> Unit,
    onCreate: (Tournament) -> Unit
) {
    val matchTypes = TournamentCategories.MATCH_TYPES
    var title by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(matchTypes[0]) }
    var map by remember { mutableStateOf("Bermuda") }
    var matchDate by remember { mutableStateOf("Today") }
    var matchTime by remember { mutableStateOf("08:00 PM") }
    var entryFeeText by remember { mutableStateOf("30") }
    var prizePoolText by remember { mutableStateOf("1200") }
    var slotsText by remember { mutableStateOf("48") }
    var perKillText by remember { mutableStateOf(TournamentPrizeCalculator.calculateAutoPerKill(1200, 48).toString()) }
    var hasEditedPerKill by remember { mutableStateOf(false) }
    var booyahEnabled by remember { mutableStateOf(true) }
    var booyahText by remember { mutableStateOf("1200") }
    var hasEditedBooyah by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = { Text("Create Free Fire Tournament", fontWeight = FontWeight.Black, color = TextPrimary, fontSize = 18.sp) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Match Title (e.g. Daily Grand Showdown)") },
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                    modifier = Modifier.fillMaxWidth().testTag("new_tournament_title")
                )

                Text("Match Type", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    matchTypes.forEach { cat ->
                        val isSelected = category == cat
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                category = cat
                                val updatedSlots = when (cat) {
                                    "BR Full Map Solo", "BR Full Map Duos", "BR Full Map Squads" -> 48
                                    "CS 1vs1", "Clash Squad 1vs1", "Lone Wolf 1vs1" -> 2
                                    "CS 2vs2", "Clash Squad 2vs2", "Lone Wolf 2vs2" -> 4
                                    "CS 4vs4", "Clash Squad 4vs4" -> 8
                                    else -> slotsText.toIntOrNull() ?: 48
                                }
                                slotsText = updatedSlots.toString()
                                if (!hasEditedPerKill) {
                                    val currentPool = prizePoolText.toIntOrNull() ?: 0
                                    perKillText = TournamentPrizeCalculator.calculateAutoPerKill(currentPool, updatedSlots).toString()
                                }
                            },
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

                Text("Map Type", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TournamentCategories.MAP_TYPES.forEach { mapOption ->
                        val isSelected = map.equals(mapOption, ignoreCase = true)
                        FilterChip(
                            selected = isSelected,
                            onClick = { map = mapOption },
                            label = { Text(mapOption, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ElectricCyan,
                                selectedLabelColor = ObsidianBg,
                                containerColor = ObsidianBg,
                                labelColor = TextSecondary
                            ),
                            modifier = Modifier.testTag("admin_map_chip_${mapOption.lowercase()}")
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = matchDate,
                        onValueChange = { matchDate = it },
                        label = { Text("Date (e.g. Today)") },
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = matchTime,
                        onValueChange = { matchTime = it },
                        label = { Text("Time (e.g. 08:00 PM)") },
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = entryFeeText,
                        onValueChange = { entryFeeText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Entry Fee (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                        modifier = Modifier.weight(1f).testTag("new_tournament_entry_fee")
                    )
                    OutlinedTextField(
                        value = prizePoolText,
                        onValueChange = { raw ->
                            val cleaned = raw.filter { it.isDigit() }
                            prizePoolText = cleaned
                            val poolVal = cleaned.toIntOrNull() ?: 0
                            val slotsVal = slotsText.toIntOrNull() ?: 48
                            if (!hasEditedPerKill) {
                                perKillText = TournamentPrizeCalculator.calculateAutoPerKill(poolVal, slotsVal).toString()
                            }
                            if (!hasEditedBooyah) {
                                booyahText = cleaned
                            }
                        },
                        label = { Text("Prize Pool (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                        modifier = Modifier.weight(1f).testTag("new_tournament_prize_pool")
                    )
                }

                val selectedModeSupportsPerKill = !category.contains("Clash", ignoreCase = true) &&
                    !category.startsWith("CS", ignoreCase = true) &&
                    !category.contains("Lone", ignoreCase = true) &&
                    !category.contains("Wolf", ignoreCase = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (selectedModeSupportsPerKill) {
                        OutlinedTextField(
                            value = perKillText,
                            onValueChange = { raw ->
                                hasEditedPerKill = true
                                perKillText = raw.filter { it.isDigit() }
                            },
                            label = { Text("Per Kill (₹)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = ElectricCyan, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                            modifier = Modifier.weight(1f).testTag("new_tournament_per_kill")
                        )
                    }
                    OutlinedTextField(
                        value = slotsText,
                        onValueChange = { raw ->
                            val cleaned = raw.filter { it.isDigit() }
                            slotsText = cleaned
                            if (!hasEditedPerKill && selectedModeSupportsPerKill) {
                                val poolVal = prizePoolText.toIntOrNull() ?: 0
                                val slotsVal = cleaned.toIntOrNull() ?: 48
                                perKillText = TournamentPrizeCalculator.calculateAutoPerKill(poolVal, slotsVal).toString()
                            }
                        },
                        label = { Text("Total Slots") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianBg.copy(alpha = 0.75f))
                        .border(1.dp, if (booyahEnabled) AmberGold.copy(alpha = 0.5f) else CardBorder, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Enable Booyah Prize",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (booyahEnabled) AmberGold else TextSecondary
                        )
                        Text(
                            text = if (booyahEnabled) "Shows Booyah as 4th prize column" else "Booyah hidden on match card",
                            fontSize = 10.sp,
                            color = TextSecondary
                        )
                    }
                    Switch(
                        checked = booyahEnabled,
                        onCheckedChange = { booyahEnabled = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBg,
                            checkedTrackColor = AmberGold,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = CardSurface
                        ),
                        modifier = Modifier.testTag("new_tournament_booyah_switch")
                    )
                }

                if (booyahEnabled) {
                    OutlinedTextField(
                        value = booyahText,
                        onValueChange = {
                            hasEditedBooyah = true
                            booyahText = it.filter { ch -> ch.isDigit() }
                        },
                        label = { Text("Booyah (₹)") },
                        supportingText = { Text("Admin managed Booyah prize", fontSize = 10.sp, color = AmberGold) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = AmberGold, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                        modifier = Modifier.fillMaxWidth().testTag("new_tournament_booyah")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val entryFee = entryFeeText.toIntOrNull() ?: 0
                    val prizePool = prizePoolText.toIntOrNull() ?: 0
                    val slots = slotsText.toIntOrNull() ?: 48
                    val booyah = booyahText.toIntOrNull() ?: prizePool
                    val supportsPerKill = !category.contains("Clash", ignoreCase = true) &&
                        !category.startsWith("CS", ignoreCase = true) &&
                        !category.contains("Lone", ignoreCase = true) &&
                        !category.contains("Wolf", ignoreCase = true)
                    val perKill = if (supportsPerKill) {
                        perKillText.toIntOrNull() ?: TournamentPrizeCalculator.calculateAutoPerKill(prizePool, slots)
                    } else {
                        0
                    }
                    val cleanTitle = if (title.isBlank()) "$category Match" else title

                    val baseTournament = Tournament(
                        id = "",
                        title = cleanTitle,
                        category = category,
                        map = map,
                        matchDate = matchDate,
                        matchTime = matchTime,
                        entryFee = entryFee,
                        prizePool = prizePool,
                        perKillReward = perKill,
                        booyahPrize = booyah,
                        booyahPrizeExplicit = true,
                        booyahEnabled = booyahEnabled,
                        totalSlots = slots,
                        joinedSlots = 0,
                        status = "upcoming",
                        isPublished = true,
                        visible = true,
                        active = true,
                        registrationOpen = true
                    )
                    val resolvedMillis = MatchTimeHelper.resolveMatchStartMillis(baseTournament)
                    val resolvedTimestamp = resolvedMillis?.let {
                        Timestamp(it / 1000L, ((it % 1000L) * 1_000_000L).toInt())
                    }
                    onCreate(baseTournament.copy(matchStartTime = resolvedTimestamp))
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                modifier = Modifier.testTag("admin_submit_match_btn")
            ) {
                Text("Create Tournament", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
fun EditTournamentPrizesDialog(
    tournament: Tournament,
    onDismiss: () -> Unit,
    onSave: (entryFee: Int, prizePool: Int, perKillReward: Int, booyahPrize: Int, booyahEnabled: Boolean) -> Unit
) {
    var entryFeeText by remember(tournament.id) { mutableStateOf(tournament.entryFee.toString()) }
    var prizePoolText by remember(tournament.id) { mutableStateOf(tournament.prizePool.toString()) }
    var perKillText by remember(tournament.id) { mutableStateOf(tournament.effectivePerKillReward.toString()) }
    var booyahEnabled by remember(tournament.id) { mutableStateOf(tournament.booyahEnabled) }
    var booyahText by remember(tournament.id) { mutableStateOf(tournament.effectiveBooyahPrize.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Text(
                text = "Manage Match Prizes",
                fontWeight = FontWeight.Black,
                color = TextPrimary,
                fontSize = 17.sp
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = tournament.displayTitle,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ElectricCyan
                )
                OutlinedTextField(
                    value = entryFeeText,
                    onValueChange = { entryFeeText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Entry Fee (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("edit_match_entry_fee")
                )
                OutlinedTextField(
                    value = prizePoolText,
                    onValueChange = { prizePoolText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Prize Pool (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("edit_match_prize_pool")
                )
                if (tournament.supportsPerKillReward) {
                    OutlinedTextField(
                        value = perKillText,
                        onValueChange = { perKillText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Per Kill (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("edit_match_per_kill")
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianBg.copy(alpha = 0.75f))
                        .border(1.dp, if (booyahEnabled) AmberGold.copy(alpha = 0.5f) else CardBorder, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Enable Booyah Prize",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (booyahEnabled) AmberGold else TextSecondary
                        )
                        Text(
                            text = if (booyahEnabled) "Visible on match card" else "Hidden on match card",
                            fontSize = 10.sp,
                            color = TextSecondary
                        )
                    }
                    Switch(
                        checked = booyahEnabled,
                        onCheckedChange = { booyahEnabled = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBg,
                            checkedTrackColor = AmberGold,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = CardSurface
                        ),
                        modifier = Modifier.testTag("edit_match_booyah_switch")
                    )
                }
                if (booyahEnabled) {
                    OutlinedTextField(
                        value = booyahText,
                        onValueChange = { booyahText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Booyah (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AmberGold,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("edit_match_booyah")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val fee = entryFeeText.toIntOrNull() ?: 0
                    val pool = prizePoolText.toIntOrNull() ?: 0
                    val perKill = if (tournament.supportsPerKillReward) (perKillText.toIntOrNull() ?: 0) else 0
                    val booyah = booyahText.toIntOrNull() ?: 0
                    onSave(fee, pool, perKill, booyah, booyahEnabled)
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                modifier = Modifier.testTag("admin_save_match_prizes_btn")
            ) {
                Text("Save Prizes", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
fun ReleaseRoomDialog(
    tournament: Tournament,
    onDismiss: () -> Unit,
    onRelease: (roomId: String, pass: String) -> Unit
) {
    var roomId by remember { mutableStateOf(tournament.roomId) }
    var password by remember { mutableStateOf(tournament.roomPassword) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = { Text("Set Room ID & Password", fontWeight = FontWeight.Black, color = TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Match: ${tournament.title}", fontSize = 12.sp, color = ElectricCyan)
                Text("Releasing will alert all joined players immediately via notification and banner.", fontSize = 11.sp, color = TextSecondary)

                OutlinedTextField(
                    value = roomId,
                    onValueChange = { roomId = it },
                    label = { Text("Room ID (e.g. 8472910)") },
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                    modifier = Modifier.fillMaxWidth().testTag("admin_room_id_input")
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Room Password") },
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                    modifier = Modifier.fillMaxWidth().testTag("admin_room_pass_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (roomId.isNotBlank()) {
                        onRelease(roomId.trim(), password.trim())
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                modifier = Modifier.testTag("admin_confirm_release_btn")
            ) {
                Text("Release to Players", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
fun ApproveProofDialog(
    proof: KillProof,
    perKillReward: Int = 20,
    matchPrizePool: Int = 0,
    onDismiss: () -> Unit,
    onConfirm: (approvedKills: Int, rewardAmt: Int) -> Unit
) {
    val safePerKill = perKillReward.coerceAtLeast(0)
    var approvedKillsText by remember(proof.id) { mutableStateOf(proof.claimedKills.toString()) }
    var rewardText by remember(proof.id, safePerKill) {
        mutableStateOf(TournamentPrizeCalculator.calculateKillPrize(proof.claimedKills, safePerKill).toString())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = { Text("Verify Kill Proof", fontWeight = FontWeight.Black, color = TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Player: ${proof.ffName} (UID: ${proof.ffUid})", color = TextPrimary)
                Text("Claimed Kills: ${proof.claimedKills}", color = AmberGold, fontWeight = FontWeight.Bold)
                Text(
                    text = if (matchPrizePool > 0) {
                        "Match Prize: ₹$matchPrizePool • Per Kill: ₹$safePerKill (Auto-calculated)"
                    } else {
                        "Per Kill Rate: ₹$safePerKill (Auto-calculated)"
                    },
                    color = ElectricCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )

                OutlinedTextField(
                    value = approvedKillsText,
                    onValueChange = { raw ->
                        val cleaned = raw.filter { it.isDigit() }
                        approvedKillsText = cleaned
                        val k = cleaned.toIntOrNull() ?: 0
                        rewardText = TournamentPrizeCalculator.calculateKillPrize(k, safePerKill).toString()
                    },
                    label = { Text("Approved Kills") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = rewardText,
                    onValueChange = { rewardText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Reward Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val k = approvedKillsText.toIntOrNull() ?: 0
                    val r = rewardText.toIntOrNull() ?: TournamentPrizeCalculator.calculateKillPrize(k, safePerKill)
                    onConfirm(k, r)
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
            ) {
                Text("Credit Winnings", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
fun ApproveWithdrawalDialog(
    withdrawal: Withdrawal,
    onDismiss: () -> Unit,
    onConfirm: (reference: String) -> Unit
) {
    var referenceText by remember {
        mutableStateOf("IMPS-" + System.currentTimeMillis().toString().takeLast(6))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Text("Approve Withdrawal", fontWeight = FontWeight.Black, color = TextPrimary, fontSize = 18.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (withdrawal.userName.isNotBlank()) {
                    Text("User: ${withdrawal.userName}", color = TextPrimary, fontSize = 13.sp)
                }
                Text(
                    "Amount: ₹${withdrawal.amount.toInt()}",
                    color = NeonGreen,
                    fontWeight = FontWeight.Black,
                    fontSize = 18.sp
                )
                Text(
                    if (withdrawal.payoutMethod == "BANK") {
                        "Bank A/C: ${withdrawal.bankAccount}\nIFSC: ${withdrawal.ifscCode}\nHolder: ${withdrawal.accountHolderName}"
                    } else {
                        "UPI ID: ${withdrawal.upiId}\nHolder: ${withdrawal.accountHolderName}"
                    },
                    color = TextSecondary,
                    fontSize = 12.sp
                )

                OutlinedTextField(
                    value = referenceText,
                    onValueChange = { referenceText = it },
                    label = { Text("Payment Reference / UTR Number") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(referenceText.trim().ifBlank { "IMPS-${System.currentTimeMillis().toString().takeLast(6)}" })
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
            ) {
                Text("Confirm & Mark Success", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
fun RejectWithdrawalDialog(
    withdrawal: Withdrawal,
    onDismiss: () -> Unit,
    onConfirm: (reason: String) -> Unit
) {
    var reasonText by remember { mutableStateOf("") }
    val presets = listOf(
        "Incorrect UPI ID",
        "Invalid Bank Account or IFSC",
        "Name mismatch with Bank",
        "Suspected Fair Play violation",
        "KYC Verification Required"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Text("Reject Withdrawal & Refund", fontWeight = FontWeight.Black, color = CrimsonRed, fontSize = 18.sp)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Amount of ₹${withdrawal.amount.toInt()} will be refunded immediately back to the user's Winning Balance.",
                    color = TextSecondary,
                    fontSize = 12.sp
                )

                Text("Quick Reason Presets:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = reasonText == preset,
                            onClick = { reasonText = preset },
                            label = { Text(preset, fontSize = 10.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CrimsonRed,
                                selectedLabelColor = TextPrimary
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = reasonText,
                    onValueChange = { reasonText = it },
                    label = { Text("Rejection Reason (Visible to user in history & alerts)") },
                    minLines = 2,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CrimsonRed,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (reasonText.isNotBlank()) {
                        onConfirm(reasonText.trim())
                    }
                },
                enabled = reasonText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed, contentColor = TextPrimary)
            ) {
                Text("Confirm Reject & Refund", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
fun RejectDepositDialog(
    deposit: Deposit,
    onDismiss: () -> Unit,
    onConfirm: (reason: String) -> Unit
) {
    var reasonText by remember { mutableStateOf("") }
    val presets = listOf(
        "Invalid UTR / Payment Not Verified",
        "Screenshot unclear or mismatched",
        "Amount mismatch with payment proof",
        "Duplicate payment proof"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Text("Reject Deposit Request", fontWeight = FontWeight.Black, color = CrimsonRed, fontSize = 18.sp)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Deposit of ₹${deposit.amount.toInt()} (UTR: ${deposit.effectiveUtr}) will be marked REJECTED with no wallet credit.",
                    color = TextSecondary,
                    fontSize = 12.sp
                )

                Text("Quick Reason Presets:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = reasonText == preset,
                            onClick = { reasonText = preset },
                            label = { Text(preset, fontSize = 10.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CrimsonRed,
                                selectedLabelColor = TextPrimary
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = reasonText,
                    onValueChange = { reasonText = it },
                    label = { Text("Rejection Reason (Visible to user in history & alerts)") },
                    minLines = 2,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CrimsonRed,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (reasonText.isNotBlank()) {
                        onConfirm(reasonText.trim())
                    }
                },
                enabled = reasonText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed, contentColor = TextPrimary)
            ) {
                Text("Confirm Reject", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
fun AdminSettingsTab(
    settings: AppSettings,
    paymentGatewayConfig: PaymentGatewayConfig = PaymentGatewayConfig(),
    isSwitchingGateway: Boolean = false,
    onSetActivePaymentGateway: (ActivePaymentGateway) -> Unit = {},
    onSaveManualUpiSettings: (ManualUpiSettings) -> Unit = {},
    onSaveGatewayConfig: (
        gateway: ActivePaymentGateway,
        mode: GatewayMode,
        enabled: Boolean,
        minimumAmount: Int,
        maximumAmount: Int,
        publicKeyOrId: String,
        secretKey: String,
        webhookSecret: String,
        instructions: String,
        createOrderEndpoint: String,
        statusEndpoint: String,
        onResult: (Result<String>) -> Unit
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, cb -> cb(Result.failure(Exception("Not configured"))) },
    onTestGatewayConnection: (
        gateway: ActivePaymentGateway,
        mode: GatewayMode,
        publicKeyOrId: String,
        secretKey: String,
        createOrderEndpoint: String,
        onResult: (Result<GatewayConnectionTestResult>) -> Unit
    ) -> Unit = { _, _, _, _, _, cb -> cb(Result.failure(Exception("Not configured"))) },
    onSave: (AppSettings) -> Unit,
    onUpdateAnnouncement: (String) -> Unit = {},
    onSendBroadcastNotification: (String, String) -> Unit = { _, _ -> }
) {
    var whatsapp by remember(settings.supportWhatsapp) { mutableStateOf(settings.supportWhatsapp) }
    var email by remember(settings.supportEmail) { mutableStateOf(settings.supportEmail) }
    var announcementText by remember(settings.announcement) { mutableStateOf(settings.announcement) }
    var broadcastTitle by remember { mutableStateOf("") }
    var broadcastMessage by remember { mutableStateOf("") }
    var pendingManualSwitch by remember { mutableStateOf<ActivePaymentGateway?>(null) }

    // Admin-controlled Manual UPI configuration (stored in paymentSettings/manualUpi)
    val manualCfg = paymentGatewayConfig.manualUpi
    var upiId by remember(manualCfg.upiId) { mutableStateOf(manualCfg.upiId) }
    var merchantName by remember(manualCfg.merchantName) { mutableStateOf(manualCfg.merchantName) }
    var qrCodeUrl by remember(manualCfg.qrCodeUrl) { mutableStateOf(manualCfg.qrCodeUrl) }
    var minDeposit by remember(manualCfg.minimumAmount) { mutableStateOf(manualCfg.minimumAmount.toString()) }
    var maxDeposit by remember(manualCfg.maximumAmount) { mutableStateOf(manualCfg.maximumAmount.toString()) }
    var instructions by remember(manualCfg.instructions) { mutableStateOf(manualCfg.instructions) }
    var manualSupportEmail by remember(manualCfg.supportEmail) { mutableStateOf(manualCfg.supportEmail) }

    pendingManualSwitch?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingManualSwitch = null },
            containerColor = DarkSurface,
            title = { Text("Switch Active Payment Gateway?", fontWeight = FontWeight.Black, color = TextPrimary) },
            text = {
                Text(
                    text = "Only one gateway can be active at a time.\n\n" +
                        "New deposits will immediately use ${target.displayName} while existing pending transactions preserve their original gateway.",
                    fontSize = 13.sp,
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingManualSwitch = null
                        onSetActivePaymentGateway(target)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
                ) {
                    Text("Confirm Switch", fontWeight = FontWeight.Black)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingManualSwitch = null }) {
                    Text("Cancel", color = TextMuted)
                }
            }
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        AdminPaymentGatewayManagementSection(
            paymentGatewayConfig = paymentGatewayConfig,
            isSwitchingGateway = isSwitchingGateway,
            onSetActivePaymentGateway = onSetActivePaymentGateway,
            onSaveGatewayConfig = onSaveGatewayConfig,
            onTestGatewayConnection = onTestGatewayConnection
        )

        // Manual UPI Configuration Card (Existing)
        GamingCard(
            borderColor = if (paymentGatewayConfig.isManualUpiActive) NeonGreen.copy(alpha = 0.55f) else CardBorder,
            backgroundColor = CardSurface
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("E. Manual UPI Payments (Existing)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)
                    Text(
                        if (paymentGatewayConfig.isManualUpiActive) "ACTIVE" else "STANDBY",
                        fontSize = 11.sp,
                        color = if (paymentGatewayConfig.isManualUpiActive) NeonGreen else TextSecondary
                    )
                }
                Switch(
                    checked = paymentGatewayConfig.isManualUpiActive,
                    enabled = !isSwitchingGateway,
                    onCheckedChange = { enable ->
                        pendingManualSwitch = if (enable) ActivePaymentGateway.MANUAL_UPI else ActivePaymentGateway.NONE
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = NeonGreen),
                    modifier = Modifier.testTag("admin_toggle_manual_upi")
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Stored in paymentSettings/manualUpi and shown dynamically on Wallet → Add Cash.",
                fontSize = 10.sp,
                color = TextMuted
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = upiId,
                onValueChange = { upiId = it },
                label = { Text("UPI ID (e.g. merchant@upi)") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = merchantName,
                onValueChange = { merchantName = it },
                label = { Text("Account / Merchant Name") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = qrCodeUrl,
                onValueChange = { qrCodeUrl = it },
                label = { Text("QR Code Image URL (https://...)") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = minDeposit,
                    onValueChange = { minDeposit = it.filter { c -> c.isDigit() }.take(6) },
                    label = { Text("Min Amount (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = maxDeposit,
                    onValueChange = { maxDeposit = it.filter { c -> c.isDigit() }.take(6) },
                    label = { Text("Max Amount (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = instructions,
                onValueChange = { instructions = it },
                label = { Text("Payment Instructions") },
                minLines = 2,
                maxLines = 4,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = manualSupportEmail,
                onValueChange = { manualSupportEmail = it },
                label = { Text("Payment Support Email (Optional)") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = {
                    val minVal = minDeposit.toIntOrNull()?.coerceAtLeast(1) ?: manualCfg.minimumAmount
                    val maxVal = maxDeposit.toIntOrNull()?.coerceAtLeast(minVal) ?: manualCfg.maximumAmount.coerceAtLeast(minVal)
                    onSaveManualUpiSettings(
                        manualCfg.copy(
                            enabled = paymentGatewayConfig.isManualUpiActive,
                            upiId = upiId.trim(),
                            merchantName = merchantName.trim(),
                            qrCodeUrl = qrCodeUrl.trim(),
                            minimumAmount = minVal,
                            maximumAmount = maxVal,
                            instructions = instructions.trim(),
                            supportEmail = manualSupportEmail.trim()
                        )
                    )
                },
                enabled = !isSwitchingGateway,
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                modifier = Modifier.fillMaxWidth().height(44.dp).testTag("admin_save_manual_upi_btn")
            ) {
                Text("Save Manual UPI Settings", fontWeight = FontWeight.Black)
            }
        }

        HorizontalDivider(color = CardBorder)

        Text("IN-APP ANNOUNCEMENT BANNER", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = NeonGreen)

        OutlinedTextField(
            value = announcementText,
            onValueChange = { announcementText = it },
            label = { Text("In-App Announcement Message") },
            minLines = 2,
            maxLines = 4,
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
            modifier = Modifier.fillMaxWidth().testTag("admin_announcement_input")
        )

        Button(
            onClick = {
                if (announcementText.isNotBlank()) {
                    onUpdateAnnouncement(announcementText.trim())
                }
            },
            enabled = announcementText.isNotBlank(),
            colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("admin_publish_announcement_btn")
        ) {
            Text("Publish In-App Announcement", fontWeight = FontWeight.Black)
        }

        HorizontalDivider(color = CardBorder)

        Text("BROADCAST NOTIFICATION TO ALL USERS", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = ElectricCyan)

        OutlinedTextField(
            value = broadcastTitle,
            onValueChange = { broadcastTitle = it },
            label = { Text("Notification Title") },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = ElectricCyan, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
            modifier = Modifier.fillMaxWidth().testTag("admin_broadcast_title_input")
        )

        OutlinedTextField(
            value = broadcastMessage,
            onValueChange = { broadcastMessage = it },
            label = { Text("Notification Message") },
            minLines = 2,
            maxLines = 4,
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = ElectricCyan, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
            modifier = Modifier.fillMaxWidth().testTag("admin_broadcast_message_input")
        )

        Button(
            onClick = {
                if (broadcastTitle.isNotBlank() && broadcastMessage.isNotBlank()) {
                    onSendBroadcastNotification(broadcastTitle.trim(), broadcastMessage.trim())
                    broadcastTitle = ""
                    broadcastMessage = ""
                }
            },
            enabled = broadcastTitle.isNotBlank() && broadcastMessage.isNotBlank(),
            colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBg),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("admin_send_broadcast_btn")
        ) {
            Text("Send Broadcast Notification", fontWeight = FontWeight.Black)
        }

        HorizontalDivider(color = CardBorder)

        Text("GLOBAL SUPPORT SETTINGS", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = TextSecondary)

        OutlinedTextField(
            value = whatsapp,
            onValueChange = { whatsapp = it },
            label = { Text("Official Support WhatsApp (+91...)") },
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Official Support Email") },
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NeonGreen, unfocusedBorderColor = CardBorder, focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary),
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            onClick = {
                onSave(
                    settings.copy(
                        announcement = announcementText.trim(),
                        supportWhatsapp = whatsapp.trim(),
                        supportEmail = email.trim()
                    )
                )
            },
            colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) {
            Text("Save Global Settings", fontWeight = FontWeight.Black)
        }
    }
}

@Composable
fun AdminContentManagementTab(
    supportItems: List<SupportItem>,
    socialChannels: List<SocialChannel>,
    legalPolicies: List<LegalPolicy>,
    onSaveSupportItem: (SupportItem) -> Unit,
    onDeleteSupportItem: (String) -> Unit,
    onToggleSupportItem: (SupportItem) -> Unit,
    onMoveSupportItem: (SupportItem, Boolean) -> Unit,
    onSaveSocialChannel: (SocialChannel) -> Unit,
    onDeleteSocialChannel: (String) -> Unit,
    onToggleSocialChannel: (SocialChannel) -> Unit,
    onMoveSocialChannel: (SocialChannel, Boolean) -> Unit,
    onSaveLegalPolicy: (LegalPolicy) -> Unit,
    onDeleteLegalPolicy: (String) -> Unit,
    onToggleLegalPolicy: (LegalPolicy) -> Unit,
    onMoveLegalPolicy: (LegalPolicy, Boolean) -> Unit
) {
    var selectedSubTab by remember { mutableStateOf(0) } // 0: Support & Help, 1: Social Channels, 2: Legal & Policies
    var editingSupportItem by remember { mutableStateOf<SupportItem?>(null) }
    var isCreatingSupportItem by remember { mutableStateOf(false) }

    var editingSocialChannel by remember { mutableStateOf<SocialChannel?>(null) }
    var isCreatingSocialChannel by remember { mutableStateOf(false) }

    var editingLegalPolicy by remember { mutableStateOf<LegalPolicy?>(null) }
    var isCreatingLegalPolicy by remember { mutableStateOf(false) }

    var deleteConfirmation by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(
            selectedTabIndex = selectedSubTab,
            containerColor = CardSurface,
            contentColor = NeonGreen,
            divider = { HorizontalDivider(color = CardBorder) }
        ) {
            Tab(
                selected = selectedSubTab == 0,
                onClick = { selectedSubTab = 0 },
                text = { Text("Support & Help (${supportItems.size})", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            )
            Tab(
                selected = selectedSubTab == 1,
                onClick = { selectedSubTab = 1 },
                text = { Text("Socials (${socialChannels.size})", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            )
            Tab(
                selected = selectedSubTab == 2,
                onClick = { selectedSubTab = 2 },
                text = { Text("Legal & Policies (${legalPolicies.size})", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            )
        }

        when (selectedSubTab) {
            0 -> {
                // Support & Guidelines
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("CUSTOMER SUPPORT & HELPLINE", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = TextSecondary)
                                Text("Dynamic items managed in Firestore without app update", fontSize = 10.sp, color = ElectricCyan)
                            }
                            Button(
                                onClick = { isCreatingSupportItem = true },
                                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("+ Add New", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    if (supportItems.isEmpty()) {
                        item {
                            Text("No support items configured. Tap '+ Add New' to create one.", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(16.dp))
                        }
                    } else {
                        items(supportItems.sortedBy { it.displayOrder }, key = { it.id }) { item ->
                            GamingCard(backgroundColor = CardSurface) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val itemResolvedLogo = item.resolvedLogo
                                        val itemIconHint = item.actionType.ifBlank { item.title }
                                        DynamicSectionLogo(
                                            section = LogoSection.CUSTOMER_SUPPORT,
                                            itemId = item.id.ifBlank { item.title },
                                            title = item.title,
                                            resolvedLogo = itemResolvedLogo,
                                            fallbackIcon = DynamicLogoRegistry.resolveVectorIcon(
                                                itemResolvedLogo.iconKey,
                                                LogoSection.CUSTOMER_SUPPORT,
                                                itemIconHint
                                            ),
                                            iconTint = DynamicLogoRegistry.resolveIconTint(
                                                itemResolvedLogo.iconKey,
                                                LogoSection.CUSTOMER_SUPPORT,
                                                itemIconHint
                                            ),
                                            cacheVersion = item.updatedAtMillis,
                                            logoTestTag = "admin_support_logo_${item.id}"
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(item.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)
                                            if (item.description.isNotBlank()) {
                                                Text(item.description, fontSize = 11.sp, color = TextSecondary)
                                            }
                                            Row(
                                                modifier = Modifier.padding(top = 4.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("Action: ${item.actionType.uppercase()}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ElectricCyan)
                                                if (item.actionValue.isNotBlank()) {
                                                    Text("(${item.actionValue})", fontSize = 10.sp, color = TextSecondary)
                                                }
                                            }
                                        }
                                    }
                                    StatusBadge(status = if (item.enabled) "ACTIVE" else "DISABLED")
                                }

                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider(color = CardBorder.copy(alpha = 0.5f))
                                Spacer(modifier = Modifier.height(6.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        IconButton(
                                            onClick = { onMoveSupportItem(item, true) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move Up", tint = TextSecondary, modifier = Modifier.size(20.dp))
                                        }
                                        IconButton(
                                            onClick = { onMoveSupportItem(item, false) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move Down", tint = TextSecondary, modifier = Modifier.size(20.dp))
                                        }
                                    }

                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Switch(
                                            checked = item.enabled,
                                            onCheckedChange = { onToggleSupportItem(item) },
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = ObsidianBg,
                                                checkedTrackColor = NeonGreen
                                            )
                                        )
                                        IconButton(
                                            onClick = { editingSupportItem = item },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit", tint = ElectricCyan, modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                deleteConfirmation = Triple(
                                                    "Delete Support Option?",
                                                    "Are you sure you want to permanently delete '${item.title}'? This action cannot be undone."
                                                ) {
                                                    onDeleteSupportItem(item.id)
                                                }
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = CrimsonRed, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                // Social Channels
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("OFFICIAL SOCIAL CHANNELS", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = TextSecondary)
                                Text("Display YouTube, Instagram, Telegram, Discord, etc.", fontSize = 10.sp, color = AmberGold)
                            }
                            Button(
                                onClick = { isCreatingSocialChannel = true },
                                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("+ Add New", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    if (socialChannels.isEmpty()) {
                        item {
                            Text("No social channels configured. Tap '+ Add New' to add official channels.", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(16.dp))
                        }
                    } else {
                        items(socialChannels.sortedBy { it.displayOrder }, key = { it.id }) { channel ->
                            GamingCard(backgroundColor = CardSurface) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val channelResolvedLogo = channel.resolvedLogo
                                        DynamicSectionLogo(
                                            section = LogoSection.SOCIAL_CHANNEL,
                                            itemId = channel.id.ifBlank { channel.name },
                                            title = channel.name,
                                            resolvedLogo = channelResolvedLogo,
                                            fallbackIcon = DynamicLogoRegistry.resolveVectorIcon(
                                                channelResolvedLogo.iconKey,
                                                LogoSection.SOCIAL_CHANNEL,
                                                channel.platform
                                            ),
                                            iconTint = DynamicLogoRegistry.resolveIconTint(
                                                channelResolvedLogo.iconKey,
                                                LogoSection.SOCIAL_CHANNEL,
                                                channel.platform
                                            ),
                                            cacheVersion = channel.updatedAtMillis,
                                            logoTestTag = "admin_social_logo_${channel.id}"
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(channel.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)
                                            if (channel.description.isNotBlank()) {
                                                Text(channel.description, fontSize = 11.sp, color = TextSecondary)
                                            }
                                            Text("URL: ${channel.url}", fontSize = 10.sp, color = ElectricCyan, maxLines = 1)
                                        }
                                    }
                                    StatusBadge(status = if (channel.enabled) "ACTIVE" else "DISABLED")
                                }

                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider(color = CardBorder.copy(alpha = 0.5f))
                                Spacer(modifier = Modifier.height(6.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        IconButton(
                                            onClick = { onMoveSocialChannel(channel, true) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move Up", tint = TextSecondary, modifier = Modifier.size(20.dp))
                                        }
                                        IconButton(
                                            onClick = { onMoveSocialChannel(channel, false) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move Down", tint = TextSecondary, modifier = Modifier.size(20.dp))
                                        }
                                    }

                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Switch(
                                            checked = channel.enabled,
                                            onCheckedChange = { onToggleSocialChannel(channel) },
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = ObsidianBg,
                                                checkedTrackColor = NeonGreen
                                            )
                                        )
                                        IconButton(
                                            onClick = { editingSocialChannel = channel },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit", tint = ElectricCyan, modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                deleteConfirmation = Triple(
                                                    "Delete Social Channel?",
                                                    "Are you sure you want to permanently delete '${channel.name}'? This action cannot be undone."
                                                ) {
                                                    onDeleteSocialChannel(channel.id)
                                                }
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = CrimsonRed, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            2 -> {
                // Legal & Policies
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("LEGAL & POLICIES MANAGEMENT", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = TextSecondary)
                                Text("Full rich text policy documents rendered in app", fontSize = 10.sp, color = VioletAccent)
                            }
                            Button(
                                onClick = { isCreatingLegalPolicy = true },
                                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("+ Add New", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    if (legalPolicies.isEmpty()) {
                        item {
                            Text("No legal policies configured. Tap '+ Add New' to create policy documents.", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(16.dp))
                        }
                    } else {
                        items(legalPolicies.sortedBy { it.displayOrder }, key = { it.id }) { policy ->
                            GamingCard(backgroundColor = CardSurface) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val policyResolvedLogo = policy.resolvedLogo
                                        DynamicSectionLogo(
                                            section = LogoSection.LEGAL_POLICY,
                                            itemId = policy.id.ifBlank { policy.title },
                                            title = policy.title,
                                            resolvedLogo = policyResolvedLogo,
                                            fallbackIcon = DynamicLogoRegistry.resolveVectorIcon(
                                                policyResolvedLogo.iconKey,
                                                LogoSection.LEGAL_POLICY,
                                                policy.title
                                            ),
                                            iconTint = DynamicLogoRegistry.resolveIconTint(
                                                policyResolvedLogo.iconKey,
                                                LogoSection.LEGAL_POLICY,
                                                policy.title
                                            ),
                                            cacheVersion = policy.updatedAtMillis,
                                            logoTestTag = "admin_policy_logo_${policy.id}"
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(policy.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)
                                            if (policy.description.isNotBlank()) {
                                                Text(policy.description, fontSize = 11.sp, color = TextSecondary)
                                            }
                                            Text(
                                                text = policy.content.replace("\n", " ").take(100) + if (policy.content.length > 100) "..." else "",
                                                fontSize = 10.sp,
                                                color = TextSecondary.copy(alpha = 0.7f),
                                                modifier = Modifier.padding(top = 2.dp)
                                            )
                                        }
                                    }
                                    StatusBadge(status = if (policy.enabled) "ACTIVE" else "DISABLED")
                                }

                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider(color = CardBorder.copy(alpha = 0.5f))
                                Spacer(modifier = Modifier.height(6.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        IconButton(
                                            onClick = { onMoveLegalPolicy(policy, true) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move Up", tint = TextSecondary, modifier = Modifier.size(20.dp))
                                        }
                                        IconButton(
                                            onClick = { onMoveLegalPolicy(policy, false) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move Down", tint = TextSecondary, modifier = Modifier.size(20.dp))
                                        }
                                    }

                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Switch(
                                            checked = policy.enabled,
                                            onCheckedChange = { onToggleLegalPolicy(policy) },
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = ObsidianBg,
                                                checkedTrackColor = NeonGreen
                                            )
                                        )
                                        IconButton(
                                            onClick = { editingLegalPolicy = policy },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit", tint = ElectricCyan, modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                deleteConfirmation = Triple(
                                                    "Delete Policy?",
                                                    "Are you sure you want to permanently delete '${policy.title}'? This action cannot be undone."
                                                ) {
                                                    onDeleteLegalPolicy(policy.id)
                                                }
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = CrimsonRed, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (isCreatingSupportItem || editingSupportItem != null) {
        EditSupportItemDialog(
            item = editingSupportItem,
            existingCount = supportItems.size,
            onDismiss = {
                isCreatingSupportItem = false
                editingSupportItem = null
            },
            onSave = { saved ->
                onSaveSupportItem(saved)
                isCreatingSupportItem = false
                editingSupportItem = null
            }
        )
    }

    if (isCreatingSocialChannel || editingSocialChannel != null) {
        EditSocialChannelDialog(
            channel = editingSocialChannel,
            existingCount = socialChannels.size,
            onDismiss = {
                isCreatingSocialChannel = false
                editingSocialChannel = null
            },
            onSave = { saved ->
                onSaveSocialChannel(saved)
                isCreatingSocialChannel = false
                editingSocialChannel = null
            }
        )
    }

    if (isCreatingLegalPolicy || editingLegalPolicy != null) {
        EditLegalPolicyDialog(
            policy = editingLegalPolicy,
            existingCount = legalPolicies.size,
            onDismiss = {
                isCreatingLegalPolicy = false
                editingLegalPolicy = null
            },
            onSave = { saved ->
                onSaveLegalPolicy(saved)
                isCreatingLegalPolicy = false
                editingLegalPolicy = null
            }
        )
    }

    deleteConfirmation?.let { (title, msg, onConfirm) ->
        ConfirmDeleteDialog(
            title = title,
            message = msg,
            onDismiss = { deleteConfirmation = null },
            onConfirm = {
                onConfirm()
                deleteConfirmation = null
            }
        )
    }
}

@Composable
private fun AdminDynamicLogoThumb(
    logoUrl: String,
    cacheVersion: Long = 0L,
    contentDescription: String = "Logo"
) {
    val context = LocalContext.current
    val resolved = remember(logoUrl) { AdminLogoResolver.resolveLogoSource(logoUrl) }
    if (resolved.isBlank()) return

    val request = remember(resolved, cacheVersion, context) {
        val inlineBytes = AdminLogoResolver.decodeDataImageBytes(resolved)
        val builder = ImageRequest.Builder(context).crossfade(true)
        if (inlineBytes != null) {
            builder.data(inlineBytes)
        } else {
            val cacheKey = if (cacheVersion > 0L) "$resolved|$cacheVersion" else resolved
            builder.data(resolved).memoryCacheKey(cacheKey).diskCacheKey(cacheKey)
        }
        builder.build()
    }

    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(ObsidianBg)
            .border(1.dp, CardBorder, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        SubcomposeAsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .padding(3.dp)
                .clip(RoundedCornerShape(6.dp))
        )
    }
}

@Composable
fun EditSupportItemDialog(
    item: SupportItem?,
    existingCount: Int,
    onDismiss: () -> Unit,
    onSave: (SupportItem) -> Unit
) {
    var title by remember { mutableStateOf(item?.title ?: "") }
    var description by remember { mutableStateOf(item?.description ?: "") }
    var icon by remember { mutableStateOf(item?.icon ?: "headset") }
    var logoUrl by remember { mutableStateOf(item?.logoUrl ?: "") }
    var buttonText by remember { mutableStateOf(item?.buttonText ?: "ONLINE") }
    var actionType by remember { mutableStateOf(item?.actionType ?: "live_chat") }
    var actionValue by remember { mutableStateOf(item?.actionValue ?: "") }
    var enabled by remember { mutableStateOf(item?.enabled ?: true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Text(
                if (item == null) "+ Add Support Option" else "Edit Support Option",
                fontWeight = FontWeight.Black,
                color = TextPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title (e.g. 24/7 Live Support Chat)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Subtitle / Description (optional)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Action Type", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                val actionTypes = listOf(
                    "live_chat" to "Live Chat",
                    "ticket" to "Support Ticket",
                    "whatsapp" to "WhatsApp",
                    "email" to "Email",
                    "url" to "External Link"
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    actionTypes.forEach { (typeKey, label) ->
                        FilterChip(
                            selected = actionType == typeKey,
                            onClick = {
                                actionType = typeKey
                                if (typeKey == "live_chat" && buttonText.isBlank()) buttonText = "ONLINE"
                                if (typeKey == "ticket" && buttonText.isBlank()) buttonText = "OPEN TICKET"
                                if (typeKey == "whatsapp" && buttonText.isBlank()) buttonText = "CHAT"
                                if (typeKey == "email" && buttonText.isBlank()) buttonText = "MAIL"
                            },
                            label = { Text(label, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = NeonGreen,
                                selectedLabelColor = ObsidianBg
                            )
                        )
                    }
                }

                if (actionType in listOf("whatsapp", "email", "url")) {
                    OutlinedTextField(
                        value = actionValue,
                        onValueChange = { actionValue = it },
                        label = {
                            Text(
                                when (actionType) {
                                    "whatsapp" -> "WhatsApp Phone (+91XXXXXXXXXX)"
                                    "email" -> "Support Email Address"
                                    else -> "Destination URL (https://...)"
                                }
                            )
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = NeonGreen,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = buttonText,
                    onValueChange = { buttonText = it },
                    label = { Text("Button Text (e.g. ONLINE, CHAT, OPEN TICKET)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Icon Preset", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                val iconPresets = listOf("headset", "whatsapp", "ticket", "email", "call", "telegram", "instagram", "help", "chat", "shield", "support_agent")
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    iconPresets.forEach { ic ->
                        FilterChip(
                            selected = icon.equals(ic, ignoreCase = true),
                            onClick = { icon = ic },
                            label = { Text(ic, fontSize = 10.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ElectricCyan,
                                selectedLabelColor = ObsidianBg
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = logoUrl,
                    onValueChange = { logoUrl = it },
                    label = { Text("Custom Logo URL (optional)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (AdminLogoResolver.resolveLogoSource(logoUrl).isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AdminDynamicLogoThumb(logoUrl = logoUrl, contentDescription = "Support logo preview")
                        Text("Custom logo active", fontSize = 11.sp, color = NeonGreen)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Enabled / Visible in User App", color = TextPrimary, fontSize = 12.sp)
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = NeonGreen)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.isNotBlank()) {
                        val trimmedLogoUrl = logoUrl.trim()
                        val trimmedIcon = icon.trim()
                        onSave(
                            SupportItem(
                                id = item?.id ?: "",
                                title = title.trim(),
                                description = description.trim(),
                                icon = trimmedIcon,
                                buttonText = buttonText.trim().ifBlank { "ONLINE" },
                                actionType = actionType.trim(),
                                actionValue = actionValue.trim(),
                                enabled = enabled,
                                displayOrder = item?.displayOrder ?: existingCount,
                                logoUrl = trimmedLogoUrl,
                                logoType = if (trimmedLogoUrl.isNotBlank()) "custom" else "builtin",
                                logoKey = trimmedIcon
                            )
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
            ) {
                Text("Save Option", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
fun EditSocialChannelDialog(
    channel: SocialChannel?,
    existingCount: Int,
    onDismiss: () -> Unit,
    onSave: (SocialChannel) -> Unit
) {
    var name by remember { mutableStateOf(channel?.name ?: "") }
    val initialPlatform = remember(channel) {
        AdminLogoResolver.canonicalSocialPlatform(channel?.platform)
            ?: AdminLogoResolver.canonicalSocialPlatform(channel?.logoKey)
            ?: AdminLogoResolver.canonicalSocialPlatform(channel?.icon)
            ?: channel?.platform?.trim()?.lowercase().orEmpty().ifBlank { "youtube" }
    }
    var platform by remember { mutableStateOf(initialPlatform) }
    var description by remember { mutableStateOf(channel?.description ?: "") }
    var url by remember { mutableStateOf(channel?.url ?: "") }
    var buttonText by remember { mutableStateOf(channel?.buttonText ?: "SUBSCRIBE") }
    var icon by remember { mutableStateOf(initialPlatform) }
    var logoUrl by remember { mutableStateOf(channel?.logoUrl ?: "") }
    var enabled by remember { mutableStateOf(channel?.enabled ?: true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Text(
                if (channel == null) "+ Add Social Channel" else "Edit Social Channel",
                fontWeight = FontWeight.Black,
                color = TextPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Platform", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                val platforms = listOf(
                    "telegram" to "Telegram",
                    "youtube" to "YouTube",
                    "instagram" to "Instagram",
                    "whatsapp" to "WhatsApp Channel",
                    "discord" to "Discord",
                    "facebook" to "Facebook",
                    "twitter" to "X / Twitter",
                    "website" to "Website"
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    platforms.forEach { (pKey, pLabel) ->
                        FilterChip(
                            selected = platform.equals(pKey, ignoreCase = true),
                            onClick = {
                                platform = pKey
                                icon = pKey
                                if (name.isBlank() || platforms.any { it.second == name }) {
                                    name = pLabel
                                }
                                buttonText = when (pKey) {
                                    "youtube" -> "SUBSCRIBE"
                                    "instagram", "facebook", "twitter" -> "FOLLOW"
                                    "telegram", "discord", "whatsapp" -> "JOIN"
                                    else -> "VISIT"
                                }
                            },
                            label = { Text(pLabel, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AmberGold,
                                selectedLabelColor = ObsidianBg
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Display Name (e.g. Official YouTube Channel)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Short Description / Tagline") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Channel / Group URL (https://...)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = buttonText,
                    onValueChange = { buttonText = it },
                    label = { Text("Button Text (e.g. SUBSCRIBE, JOIN, FOLLOW)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = logoUrl,
                    onValueChange = { logoUrl = it },
                    label = { Text("Custom Logo URL (optional)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (AdminLogoResolver.resolveLogoSource(logoUrl).isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AdminDynamicLogoThumb(logoUrl = logoUrl, contentDescription = "Channel logo preview")
                        Text("Custom logo active", fontSize = 11.sp, color = NeonGreen)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Enabled / Visible in User App", color = TextPrimary, fontSize = 12.sp)
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = NeonGreen)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank() && url.isNotBlank()) {
                        val trimmedLogoUrl = logoUrl.trim()
                        val normalizedPlatform = platform.trim()
                        val effectiveIcon = icon.trim().ifBlank { normalizedPlatform }
                        onSave(
                            SocialChannel(
                                id = channel?.id ?: "",
                                name = name.trim(),
                                platform = normalizedPlatform,
                                description = description.trim(),
                                url = url.trim(),
                                buttonText = buttonText.trim().ifBlank { "JOIN" },
                                icon = effectiveIcon,
                                enabled = enabled,
                                displayOrder = channel?.displayOrder ?: existingCount,
                                logoUrl = trimmedLogoUrl,
                                logoType = if (trimmedLogoUrl.isNotBlank()) "custom" else "builtin",
                                logoKey = effectiveIcon
                            )
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
            ) {
                Text("Save Channel", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
fun EditLegalPolicyDialog(
    policy: LegalPolicy?,
    existingCount: Int,
    onDismiss: () -> Unit,
    onSave: (LegalPolicy) -> Unit
) {
    var title by remember { mutableStateOf(policy?.title ?: "") }
    var description by remember { mutableStateOf(policy?.description ?: "") }
    var content by remember { mutableStateOf(policy?.content ?: "") }
    var icon by remember { mutableStateOf(policy?.icon ?: "gavel") }
    var logoUrl by remember { mutableStateOf(policy?.logoUrl ?: "") }
    var enabled by remember { mutableStateOf(policy?.enabled ?: true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Text(
                if (policy == null) "+ Add Policy / Terms" else "Edit Policy / Terms",
                fontWeight = FontWeight.Black,
                color = TextPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Policy Title (e.g. Terms & Conditions)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Short Summary / Subtitle") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Icon Preset", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                val iconPresets = listOf("gavel", "shield", "privacy", "refund", "warning", "verified", "policy", "description", "security", "support")
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    iconPresets.forEach { ic ->
                        FilterChip(
                            selected = icon.equals(ic, ignoreCase = true),
                            onClick = { icon = ic },
                            label = { Text(ic, fontSize = 10.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VioletAccent,
                                selectedLabelColor = ObsidianBg
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Full Policy Content (Multi-line text)") },
                    minLines = 6,
                    maxLines = 15,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = logoUrl,
                    onValueChange = { logoUrl = it },
                    label = { Text("Custom Logo URL (optional)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (AdminLogoResolver.resolveLogoSource(logoUrl).isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AdminDynamicLogoThumb(logoUrl = logoUrl, contentDescription = "Policy logo preview")
                        Text("Custom logo active", fontSize = 11.sp, color = NeonGreen)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Published / Visible in User App", color = TextPrimary, fontSize = 12.sp)
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = NeonGreen)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.isNotBlank()) {
                        val trimmedLogoUrl = logoUrl.trim()
                        val trimmedIcon = icon.trim()
                        onSave(
                            LegalPolicy(
                                id = policy?.id ?: "",
                                title = title.trim(),
                                description = description.trim(),
                                content = content.trim(),
                                icon = trimmedIcon,
                                enabled = enabled,
                                displayOrder = policy?.displayOrder ?: existingCount,
                                logoUrl = trimmedLogoUrl,
                                logoType = if (trimmedLogoUrl.isNotBlank()) "custom" else "builtin",
                                logoKey = trimmedIcon
                            )
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
            ) {
                Text("Save Policy", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
fun ConfirmDeleteDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = { Text(title, fontWeight = FontWeight.Bold, color = CrimsonRed) },
        text = { Text(message, color = TextPrimary) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed, contentColor = TextPrimary)
            ) {
                Text("Delete Permanently", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

// -------------------------------------------------------------
// PROMO CODES & TELEGRAM PROMOTION MANAGEMENT
// -------------------------------------------------------------
@Composable
fun AdminPromoCodesTab(
    promoCodes: List<PromoCode>,
    appSettings: AppSettings,
    onCreatePromo: () -> Unit,
    onEditPromo: (PromoCode) -> Unit,
    onDeletePromo: (PromoCode) -> Unit,
    onTogglePromo: (String, Boolean) -> Unit,
    onQuickUpdateTelegram: (name: String, link: String, announcement: String, enabled: Boolean) -> Unit
) {
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var showEditTelegramDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_promo_codes_tab"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Telegram Promotion Live Channel Card
        item {
            GamingCard(
                borderColor = Color(0xFF2AABEE).copy(alpha = 0.6f),
                backgroundColor = Color(0xFF162332)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            tint = Color(0xFF2AABEE),
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "TELEGRAM CHANNEL DISTRIBUTION",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Black,
                            color = Color(0xFF2AABEE),
                            letterSpacing = 1.sp
                        )
                    }

                    Switch(
                        checked = appSettings.telegramPromotionEnabled,
                        onCheckedChange = { isEnabled ->
                            onQuickUpdateTelegram(
                                appSettings.telegramChannelName,
                                appSettings.telegramChannelLink,
                                appSettings.telegramAnnouncement,
                                isEnabled
                            )
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBg,
                            checkedTrackColor = Color(0xFF2AABEE)
                        ),
                        modifier = Modifier.testTag("admin_quick_telegram_toggle")
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (appSettings.telegramChannelName.isNotBlank() || appSettings.telegramChannelLink.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Channel: ${appSettings.telegramChannelName.ifBlank { "Not Set" }}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "Link: ${appSettings.telegramChannelLink.ifBlank { "Not Set" }}",
                            fontSize = 11.sp,
                            color = Color(0xFF2AABEE)
                        )
                        if (appSettings.telegramAnnouncement.isNotBlank()) {
                            Text(
                                text = "Announcement: \"${appSettings.telegramAnnouncement}\"",
                                fontSize = 11.sp,
                                color = NeonGreen
                            )
                        }
                    }
                } else {
                    Text(
                        text = "No Telegram channel configured yet. Create a promo code or edit settings below to link your official Telegram channel.",
                        fontSize = 11.sp,
                        color = TextSecondary
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { showEditTelegramDialog = true },
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2AABEE)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF2AABEE)),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .testTag("admin_edit_telegram_settings_btn")
                    ) {
                        Icon(imageVector = Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Edit Telegram", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }

                    if (appSettings.telegramPromotionEnabled && appSettings.telegramAnnouncement.isNotBlank()) {
                        Button(
                            onClick = {
                                clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(appSettings.telegramAnnouncement))
                                Toast.makeText(context, "Announcement copied to clipboard!", Toast.LENGTH_SHORT).show()
                            },
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF2AABEE).copy(alpha = 0.25f),
                                contentColor = Color(0xFF2AABEE)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .testTag("admin_copy_telegram_announcement_btn")
                        ) {
                            Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy Message", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Action Button: Create Promo Code
        item {
            Button(
                onClick = onCreatePromo,
                colors = ButtonDefaults.buttonColors(containerColor = AmberGold, contentColor = ObsidianBg),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("admin_create_promo_btn")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Create New Promo Code", fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
        }

        // Promo Codes Header & Count
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ACTIVE & EXPIRED PROMO CODES",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextSecondary,
                    letterSpacing = 1.sp
                )
                Text(
                    text = "${promoCodes.size} Codes",
                    fontSize = 11.sp,
                    color = AmberGold,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (promoCodes.isEmpty()) {
            item {
                Surface(
                    color = DarkSurface,
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CardGiftcard,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "No promo codes created yet.",
                            color = TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Tap '+ Create New Promo Code' above to generate bonus or main balance rewards for your players.",
                            color = TextMuted,
                            fontSize = 11.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(promoCodes, key = { it.id.ifBlank { it.code } }) { promo ->
                AdminPromoCodeCard(
                    promo = promo,
                    onEdit = { onEditPromo(promo) },
                    onDelete = { onDeletePromo(promo) },
                    onToggle = { enabled -> onTogglePromo(promo.id, enabled) },
                    onCopyAnnouncement = { text ->
                        clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(text))
                        Toast.makeText(context, "Announcement copied!", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }

    if (showEditTelegramDialog) {
        AdminEditTelegramPromotionDialog(
            currentName = appSettings.telegramChannelName,
            currentLink = appSettings.telegramChannelLink,
            currentAnnouncement = appSettings.telegramAnnouncement,
            currentEnabled = appSettings.telegramPromotionEnabled,
            onDismiss = { showEditTelegramDialog = false },
            onSave = { name, link, ann, enabled ->
                onQuickUpdateTelegram(name, link, ann, enabled)
                showEditTelegramDialog = false
            }
        )
    }
}

@Composable
fun AdminPromoCodeCard(
    promo: PromoCode,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onCopyAnnouncement: (String) -> Unit
) {
    val statusColor = when {
        !promo.enabled -> CrimsonRed
        promo.isExpired -> TextMuted
        promo.isLimitReached -> AmberGold
        else -> NeonGreen
    }
    val statusLabel = when {
        !promo.enabled -> "DISABLED"
        promo.isExpired -> "EXPIRED"
        promo.isLimitReached -> "LIMIT REACHED"
        else -> "ACTIVE"
    }

    GamingCard(
        borderColor = if (promo.enabled) statusColor.copy(alpha = 0.5f) else CardBorder,
        backgroundColor = DarkSurface
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = AmberGold.copy(alpha = 0.15f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AmberGold.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = promo.code,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Black,
                        color = AmberGold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        letterSpacing = 1.sp
                    )
                }

                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = statusColor.copy(alpha = 0.15f)
                ) {
                    Text(
                        text = statusLabel,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Switch(
                checked = promo.enabled,
                onCheckedChange = { onToggle(it) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = ObsidianBg,
                    checkedTrackColor = NeonGreen
                ),
                modifier = Modifier.testTag("admin_promo_toggle_${promo.code}")
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Info details row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("Reward", fontSize = 10.sp, color = TextSecondary)
                Text(
                    text = "₹${promo.rewardAmount.toInt()} (${promo.rewardType})",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            }
            Column {
                Text("Redemptions", fontSize = 10.sp, color = TextSecondary)
                Text(
                    text = "${promo.redemptionCount} / ${if (promo.userLimit > 0) promo.userLimit else "∞"}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            }
            Column {
                Text("Expires", fontSize = 10.sp, color = TextSecondary)
                Text(
                    text = promo.expiryDate.ifBlank { "Never" },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (promo.isExpired) CrimsonRed else TextPrimary
                )
            }
        }

        // Telegram promotion snippet
        if (promo.telegramPromotionEnabled && promo.telegramChannelLink.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF1E2836),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2AABEE).copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            tint = Color(0xFF2AABEE),
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "Telegram: ${promo.telegramChannelName.ifBlank { promo.telegramChannelLink }}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF2AABEE)
                        )
                    }
                    if (promo.telegramAnnouncement.isNotBlank()) {
                        Text(
                            text = "\"${promo.telegramAnnouncement}\"",
                            fontSize = 10.sp,
                            color = TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = CardBorder)
        Spacer(modifier = Modifier.height(8.dp))

        // Action buttons: Edit, Delete, Copy Announcement
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (promo.telegramAnnouncement.isNotBlank()) {
                TextButton(
                    onClick = { onCopyAnnouncement(promo.telegramAnnouncement) }
                ) {
                    Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color(0xFF2AABEE))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy Announcement", fontSize = 11.sp, color = Color(0xFF2AABEE))
                }
            }

            IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Edit, contentDescription = "Edit", tint = TextSecondary, modifier = Modifier.size(16.dp))
            }

            IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = CrimsonRed, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
fun AdminCreateEditPromoCodeDialog(
    initialPromo: PromoCode?,
    defaultTelegramName: String,
    defaultTelegramLink: String,
    defaultAnnouncement: String,
    defaultTelegramEnabled: Boolean,
    onDismiss: () -> Unit,
    onSave: (PromoCode) -> Unit
) {
    val isEdit = initialPromo != null
    var code by remember { mutableStateOf(initialPromo?.code ?: "") }
    var rewardAmountText by remember { mutableStateOf(if (isEdit) initialPromo!!.rewardAmount.toInt().toString() else "50") }
    var rewardType by remember { mutableStateOf(initialPromo?.rewardType ?: "BONUS") }
    var userLimitText by remember { mutableStateOf(if (isEdit && initialPromo!!.userLimit > 0) initialPromo.userLimit.toString() else "0") }
    var expiryDate by remember { mutableStateOf(initialPromo?.expiryDate ?: "") }
    var enabled by remember { mutableStateOf(initialPromo?.enabled ?: true) }

    // Telegram Promotion section state
    var telegramPromotionEnabled by remember {
        mutableStateOf(initialPromo?.telegramPromotionEnabled ?: defaultTelegramEnabled)
    }
    var telegramChannelName by remember {
        mutableStateOf(initialPromo?.telegramChannelName ?: defaultTelegramName.ifBlank { "Moin Battle Official" })
    }
    var telegramChannelLink by remember {
        mutableStateOf(initialPromo?.telegramChannelLink ?: defaultTelegramLink.ifBlank { "https://t.me/moinbattleofficial" })
    }
    var telegramAnnouncement by remember {
        mutableStateOf(
            initialPromo?.telegramAnnouncement ?: defaultAnnouncement.ifBlank {
                "🎁 New Promo Code Available! Use this code in Moin Battle and claim ₹50 bonus."
            }
        )
    }

    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        modifier = Modifier.testTag("admin_promo_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CardGiftcard,
                    contentDescription = null,
                    tint = AmberGold,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = if (isEdit) "EDIT PROMO CODE" else "CREATE PROMO CODE",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Black,
                    color = TextPrimary,
                    letterSpacing = 1.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Section 1: Basic Info
                Text("PROMO CODE DETAILS", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AmberGold)

                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it.uppercase(Locale.US).trim()
                        errorMessage = null
                    },
                    label = { Text("Promo Code (e.g. MOIN50)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AmberGold,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_promo_input_code")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = rewardAmountText,
                        onValueChange = {
                            rewardAmountText = it.filter { ch -> ch.isDigit() }
                            errorMessage = null
                        },
                        label = { Text("Reward (₹)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AmberGold,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("admin_promo_input_amount")
                    )

                    OutlinedTextField(
                        value = userLimitText,
                        onValueChange = {
                            userLimitText = it.filter { ch -> ch.isDigit() }
                        },
                        label = { Text("Limit (0=Unltd)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AmberGold,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("admin_promo_input_limit")
                    )
                }

                // Reward Type Choice
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Reward Balance Type", fontSize = 11.sp, color = TextSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("BONUS" to "Bonus Balance", "MAIN" to "Main Balance").forEach { (typeKey, typeLabel) ->
                            val isSelected = rewardType == typeKey
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) AmberGold else CardSurface,
                                border = androidx.compose.foundation.BorderStroke(1.dp, if (isSelected) AmberGold else CardBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { rewardType = typeKey }
                                    .testTag("admin_promo_type_${typeKey.lowercase()}")
                            ) {
                                Text(
                                    text = typeLabel,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) ObsidianBg else TextSecondary,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            }
                        }
                    }
                }

                // Expiry Date
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = expiryDate,
                        onValueChange = { expiryDate = it.trim() },
                        label = { Text("Expiry Date (yyyy-MM-dd)") },
                        placeholder = { Text("Optional, e.g. 2026-12-31") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AmberGold,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_promo_input_expiry")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            "+3 Days" to 3,
                            "+7 Days" to 7,
                            "+30 Days" to 30
                        ).forEach { (label, days) ->
                            TextButton(
                                onClick = {
                                    val cal = java.util.Calendar.getInstance()
                                    cal.add(java.util.Calendar.DAY_OF_YEAR, days)
                                    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                                    expiryDate = sdf.format(cal.time)
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Text(label, fontSize = 10.sp, color = AmberGold)
                            }
                        }
                        if (expiryDate.isNotBlank()) {
                            TextButton(
                                onClick = { expiryDate = "" },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Text("Clear", fontSize = 10.sp, color = TextMuted)
                            }
                        }
                    }
                }

                // Status Enabled Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Code Status: Active", fontSize = 12.sp, color = TextPrimary, fontWeight = FontWeight.Bold)
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = NeonGreen)
                    )
                }

                HorizontalDivider(color = CardBorder)

                // Section 2: Telegram Promotion
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF1E2836),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2AABEE).copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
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
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = null,
                                    tint = Color(0xFF2AABEE),
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Telegram Promotion",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Black,
                                    color = Color(0xFF2AABEE)
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (telegramPromotionEnabled) "Enabled" else "Disabled",
                                    fontSize = 10.sp,
                                    color = if (telegramPromotionEnabled) Color(0xFF2AABEE) else TextSecondary,
                                    fontWeight = FontWeight.Bold
                                )
                                Switch(
                                    checked = telegramPromotionEnabled,
                                    onCheckedChange = { telegramPromotionEnabled = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = ObsidianBg,
                                        checkedTrackColor = Color(0xFF2AABEE)
                                    ),
                                    modifier = Modifier.testTag("admin_telegram_promo_toggle")
                                )
                            }
                        }

                        OutlinedTextField(
                            value = telegramChannelName,
                            onValueChange = { telegramChannelName = it },
                            label = { Text("Telegram Channel Name") },
                            placeholder = { Text("e.g. Moin Battle Official") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color(0xFF2AABEE),
                                unfocusedBorderColor = CardBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_telegram_channel_name")
                        )

                        val isLinkValid = com.example.data.model.TelegramLinkValidator.isValid(telegramChannelLink)

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            OutlinedTextField(
                                value = telegramChannelLink,
                                onValueChange = {
                                    telegramChannelLink = it.trim()
                                    errorMessage = null
                                },
                                label = { Text("Telegram Channel Link") },
                                placeholder = { Text("https://t.me/moinbattleofficial") },
                                singleLine = true,
                                isError = telegramChannelLink.isNotBlank() && !isLinkValid,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color(0xFF2AABEE),
                                    unfocusedBorderColor = CardBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_telegram_channel_link")
                            )
                            if (telegramChannelLink.isNotBlank() && !isLinkValid) {
                                Text(
                                    text = "Invalid link! Must be e.g. https://t.me/yourchannel",
                                    fontSize = 10.sp,
                                    color = CrimsonRed,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Promo Code Announcement", fontSize = 11.sp, color = TextSecondary)
                                TextButton(
                                    onClick = {
                                        val amt = rewardAmountText.toIntOrNull() ?: 50
                                        val c = code.ifBlank { "MOIN50" }
                                        telegramAnnouncement = "🎁 New Promo Code Available! Use code \"$c\" in Moin Battle and claim ₹$amt ${rewardType.lowercase()}!"
                                    },
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.height(24.dp)
                                ) {
                                    Text("Generate Template", fontSize = 10.sp, color = Color(0xFF2AABEE))
                                }
                            }
                            OutlinedTextField(
                                value = telegramAnnouncement,
                                onValueChange = { telegramAnnouncement = it },
                                placeholder = { Text("🎁 New Promo Code Available! Use this code...") },
                                minLines = 2,
                                maxLines = 4,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color(0xFF2AABEE),
                                    unfocusedBorderColor = CardBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_telegram_announcement")
                            )
                        }
                    }
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        color = CrimsonRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanCode = code.trim().uppercase(Locale.US)
                    val amt = rewardAmountText.toDoubleOrNull() ?: 0.0
                    val limit = userLimitText.toIntOrNull() ?: 0

                    if (cleanCode.isBlank()) {
                        errorMessage = "Please enter a valid Promo Code."
                        return@Button
                    }
                    if (amt <= 0.0) {
                        errorMessage = "Reward amount must be greater than ₹0."
                        return@Button
                    }
                    if (telegramPromotionEnabled) {
                        if (telegramChannelLink.isBlank() || !com.example.data.model.TelegramLinkValidator.isValid(telegramChannelLink)) {
                            errorMessage = "Please enter a valid Telegram Channel link (e.g. https://t.me/yourchannel)."
                            return@Button
                        }
                    }

                    errorMessage = null
                    val promo = PromoCode(
                        id = initialPromo?.id ?: "",
                        code = cleanCode,
                        rewardAmount = amt,
                        rewardType = rewardType,
                        userLimit = limit,
                        redemptionCount = initialPromo?.redemptionCount ?: 0,
                        expiryDate = expiryDate.trim(),
                        enabled = enabled,
                        telegramChannelName = telegramChannelName.trim(),
                        telegramChannelLink = telegramChannelLink.trim(),
                        telegramAnnouncement = telegramAnnouncement.trim(),
                        telegramPromotionEnabled = telegramPromotionEnabled,
                        usedByUsers = initialPromo?.usedByUsers ?: emptyList(),
                        createdAt = initialPromo?.createdAt
                    )
                    onSave(promo)
                },
                colors = ButtonDefaults.buttonColors(containerColor = AmberGold, contentColor = ObsidianBg),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.testTag("admin_save_promo_btn")
            ) {
                Text(if (isEdit) "Update Promo Code" else "Create & Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
fun AdminEditTelegramPromotionDialog(
    currentName: String,
    currentLink: String,
    currentAnnouncement: String,
    currentEnabled: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String, link: String, announcement: String, enabled: Boolean) -> Unit
) {
    var name by remember { mutableStateOf(currentName) }
    var link by remember { mutableStateOf(currentLink) }
    var announcement by remember { mutableStateOf(currentAnnouncement) }
    var enabled by remember { mutableStateOf(currentEnabled) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        modifier = Modifier.testTag("admin_telegram_settings_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = null,
                    tint = Color(0xFF2AABEE),
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "TELEGRAM CHANNEL SETTINGS",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black,
                    color = TextPrimary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Promotion Status (Show in User App)", fontSize = 12.sp, color = TextPrimary, fontWeight = FontWeight.Bold)
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = Color(0xFF2AABEE))
                    )
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Telegram Channel Name") },
                    placeholder = { Text("e.g. Moin Battle Official") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF2AABEE),
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                val isLinkValid = com.example.data.model.TelegramLinkValidator.isValid(link)

                OutlinedTextField(
                    value = link,
                    onValueChange = {
                        link = it.trim()
                        errorMessage = null
                    },
                    label = { Text("Telegram Channel Link") },
                    placeholder = { Text("https://t.me/moinbattleofficial") },
                    singleLine = true,
                    isError = link.isNotBlank() && !isLinkValid,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF2AABEE),
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                if (link.isNotBlank() && !isLinkValid) {
                    Text(
                        text = "Must be a valid Telegram URL (e.g. https://t.me/yourchannel)",
                        fontSize = 11.sp,
                        color = CrimsonRed
                    )
                }

                OutlinedTextField(
                    value = announcement,
                    onValueChange = { announcement = it },
                    label = { Text("Promo Code Announcement") },
                    placeholder = { Text("🎁 New Promo Code Available! Use this code...") },
                    minLines = 2,
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF2AABEE),
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                if (errorMessage != null) {
                    Text(text = errorMessage!!, color = CrimsonRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (enabled && (link.isBlank() || !com.example.data.model.TelegramLinkValidator.isValid(link))) {
                        errorMessage = "Please enter a valid Telegram link before enabling."
                        return@Button
                    }
                    errorMessage = null
                    onSave(name.trim(), link.trim(), announcement.trim(), enabled)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2AABEE), contentColor = Color.White),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Save Settings", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun AdminUserManagementTab(
    users: List<UserProfile>,
    onBlockUser: (UserProfile, String) -> Unit,
    onUnblockUser: (UserProfile) -> Unit,
    onSetUserAccountType: (UserProfile, Boolean) -> Unit = { _, _ -> }
) {
    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("ALL") } // ALL, ACTIVE, BLOCKED, TEST
    var userToBlock by remember { mutableStateOf<UserProfile?>(null) }
    var blockReasonInput by remember { mutableStateOf("") }
    var userToUnblock by remember { mutableStateOf<UserProfile?>(null) }

    val blockedCount = remember(users) { users.count { it.isAccountBlocked } }
    val activeCount = remember(users) { users.count { !it.isAccountBlocked } }
    val testCount = remember(users) { users.count { it.isTestAccount } }

    val filteredUsers = remember(users, searchQuery, statusFilter) {
        val q = searchQuery.trim().lowercase(Locale.US)
        users.filter { u ->
            val matchesFilter = when (statusFilter) {
                "BLOCKED" -> u.isAccountBlocked
                "ACTIVE" -> !u.isAccountBlocked
                "TEST" -> u.isTestAccount
                else -> true
            }
            val matchesQuery = q.isBlank() ||
                u.ffName.lowercase(Locale.US).contains(q) ||
                u.fullName.lowercase(Locale.US).contains(q) ||
                u.email.lowercase(Locale.US).contains(q) ||
                u.ffUid.lowercase(Locale.US).contains(q) ||
                u.id.lowercase(Locale.US).contains(q)
            matchesFilter && matchesQuery
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("admin_users_tab"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "PLAYER ACCOUNT STATUS, TEST TAGS & BLOCK CONTROL",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = TextSecondary
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search by Name, IGN, FF UID, Email, or UID...", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search Users", tint = TextSecondary) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = VioletAccent,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth().testTag("admin_users_search")
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = statusFilter == "ALL",
                    onClick = { statusFilter = "ALL" },
                    label = { Text("All (${users.size})", fontSize = 11.sp) }
                )
                FilterChip(
                    selected = statusFilter == "ACTIVE",
                    onClick = { statusFilter = "ACTIVE" },
                    label = { Text("Active ($activeCount)", fontSize = 11.sp) }
                )
                FilterChip(
                    selected = statusFilter == "BLOCKED",
                    onClick = { statusFilter = "BLOCKED" },
                    label = { Text("Blocked ($blockedCount)", fontSize = 11.sp) }
                )
                FilterChip(
                    selected = statusFilter == "TEST",
                    onClick = { statusFilter = "TEST" },
                    label = { Text("Test ($testCount)", fontSize = 11.sp) }
                )
            }
        }

        if (filteredUsers.isEmpty()) {
            item {
                GamingCard(borderColor = CardBorder, backgroundColor = CardSurface) {
                    Text(
                        text = "No matching players found.",
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                }
            }
        } else {
            items(filteredUsers, key = { it.id.ifBlank { it.userId } }) { user ->
                val isBlocked = user.isAccountBlocked
                val isTest = user.isTestAccount
                val displayName = user.ffName.ifBlank { user.fullName.ifBlank { "Player" } }
                val uid = user.id.ifBlank { user.userId }
                GamingCard(
                    borderColor = when {
                        isBlocked -> CrimsonRed.copy(alpha = 0.6f)
                        isTest -> AmberGold.copy(alpha = 0.6f)
                        else -> CardBorder
                    },
                    backgroundColor = CardSurface
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = displayName,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isTest) {
                                    Surface(
                                        color = AmberGold.copy(alpha = 0.18f),
                                        shape = RoundedCornerShape(4.dp),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, AmberGold.copy(alpha = 0.6f))
                                    ) {
                                        Text(
                                            text = "TEST USER",
                                            color = AmberGold,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Black,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            if (user.email.isNotBlank()) {
                                Text(
                                    text = user.email,
                                    fontSize = 11.sp,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "FF UID: ${user.ffUid.ifBlank { "N/A" }} • UID: ${uid.take(10)}...",
                                fontSize = 10.sp,
                                color = TextMuted
                            )
                        }
                        StatusBadge(
                            status = if (isBlocked) "blocked" else "active"
                        )
                    }

                    if (isBlocked && user.blockReason.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Reason: ${user.blockReason}",
                            fontSize = 11.sp,
                            color = CrimsonRed
                        )
                    }

                    if (!user.isAdminAccount) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { onSetUserAccountType(user, !isTest) },
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isTest) ElectricCyan else AmberGold
                                ),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = if (isTest) ElectricCyan else AmberGold
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .height(40.dp)
                                    .testTag("admin_toggle_test_user_$uid")
                            ) {
                                Text(
                                    text = if (isTest) "Mark Real" else "Mark Test",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (isBlocked) {
                                Button(
                                    onClick = { userToUnblock = user },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = NeonGreen,
                                        contentColor = ObsidianBg
                                    ),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.height(40.dp).testTag("admin_unblock_btn_$uid")
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = "Unblock", modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Unblock User", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Button(
                                    onClick = {
                                        blockReasonInput = ""
                                        userToBlock = user
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CrimsonRed,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.height(40.dp).testTag("admin_block_btn_$uid")
                                ) {
                                    Icon(Icons.Default.Block, contentDescription = "Block", modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Block User", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Administrator Account (Protected)", fontSize = 10.sp, color = VioletAccent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    userToBlock?.let { target ->
        AlertDialog(
            onDismissRequest = { userToBlock = null },
            containerColor = DarkSurface,
            title = {
                Text(
                    text = "Block ${target.ffName.ifBlank { target.fullName.ifBlank { target.email } }}?",
                    color = CrimsonRed,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "This will immediately log the user out and block all matches, deposits, withdrawals, and wallet actions.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = blockReasonInput,
                        onValueChange = { blockReasonInput = it },
                        label = { Text("Block Reason (shown to user)") },
                        placeholder = { Text("e.g. Cheating / Teaming / Fake UTR screenshot") },
                        minLines = 2,
                        maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CrimsonRed,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("admin_block_reason_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onBlockUser(target, blockReasonInput.trim())
                        userToBlock = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed, contentColor = Color.White),
                    modifier = Modifier.testTag("admin_confirm_block_btn")
                ) {
                    Text("Confirm Block", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { userToBlock = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    userToUnblock?.let { target ->
        AlertDialog(
            onDismissRequest = { userToUnblock = null },
            containerColor = DarkSurface,
            title = {
                Text(
                    text = "Unblock ${target.ffName.ifBlank { target.fullName.ifBlank { target.email } }}?",
                    color = NeonGreen,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Text(
                    text = "This restores accountStatus to 'active' and allows the user to sign in again. Wallet balances are NOT modified.",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUnblockUser(target)
                        userToUnblock = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                    modifier = Modifier.testTag("admin_confirm_unblock_btn")
                ) {
                    Text("Confirm Unblock", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { userToUnblock = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun AdminSupportTicketChatDialog(
    ticket: SupportTicket,
    observeMessages: (String) -> kotlinx.coroutines.flow.Flow<List<SupportMessage>>,
    onSendMessage: (ticketId: String, message: String, onDone: (Boolean, String) -> Unit) -> Unit,
    onUpdateStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val messagesFlow = remember(ticket.id) { observeMessages(ticket.id) }
    val messages by messagesFlow.collectAsState(initial = emptyList())
    val dateFormat = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.US) }
    var adminInput by remember(ticket.id) { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val displayMessages = remember(messages, ticket) {
        if (messages.isNotEmpty()) {
            messages
        } else {
            buildList {
                if (ticket.message.isNotBlank()) {
                    add(
                        SupportMessage(
                            id = "initial_${ticket.id}",
                            ticketId = ticket.id,
                            senderId = ticket.effectiveUserId,
                            senderRole = "user",
                            senderName = ticket.userName.ifBlank { "Player" },
                            message = ticket.message,
                            createdAt = ticket.createdAt
                        )
                    )
                }
                if (ticket.adminReply.isNotBlank()) {
                    add(
                        SupportMessage(
                            id = "reply_${ticket.id}",
                            ticketId = ticket.id,
                            senderId = "admin",
                            senderRole = "admin",
                            senderName = "Admin Support",
                            message = ticket.adminReply,
                            createdAt = ticket.updatedAt
                        )
                    )
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = ticket.subject.ifBlank { ticket.category },
                        fontWeight = FontWeight.Black,
                        color = TextPrimary,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    StatusBadge(status = ticket.displayStatusLabel)
                }
                Text(
                    text = "${ticket.userName.ifBlank { ticket.userEmail }} • #${ticket.id.takeLast(6)}",
                    fontSize = 11.sp,
                    color = TextSecondary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 300.dp, max = 460.dp),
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
                            horizontalArrangement = if (isAdminMsg) Arrangement.End else Arrangement.Start
                        ) {
                            Surface(
                                color = if (isAdminMsg) ElectricCyan.copy(alpha = 0.16f) else ObsidianBg,
                                shape = RoundedCornerShape(10.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isAdminMsg) ElectricCyan.copy(alpha = 0.6f) else CardBorder
                                ),
                                modifier = Modifier.fillMaxWidth(0.88f)
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = if (isAdminMsg) "Admin Support" else msg.senderName.ifBlank { "Player" },
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isAdminMsg) ElectricCyan else AmberGold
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

                if (!errorMsg.isNullOrBlank()) {
                    Text(
                        text = errorMsg!!,
                        color = CrimsonRed,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (ticket.isClosed) {
                    Surface(
                        color = CrimsonRed.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "This ticket is CLOSED. Player can no longer send messages.",
                            fontSize = 11.sp,
                            color = TextPrimary,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = adminInput,
                            onValueChange = {
                                adminInput = it
                                errorMsg = null
                            },
                            placeholder = { Text("Reply to player...", fontSize = 12.sp) },
                            maxLines = 3,
                            enabled = !isSending,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ElectricCyan,
                                unfocusedBorderColor = CardBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("admin_ticket_chat_input")
                        )
                        IconButton(
                            onClick = {
                                val clean = adminInput.trim()
                                if (clean.isNotBlank() && !isSending) {
                                    isSending = true
                                    errorMsg = null
                                    onSendMessage(ticket.id, clean) { ok, err ->
                                        isSending = false
                                        if (ok) {
                                            adminInput = ""
                                        } else {
                                            errorMsg = err
                                        }
                                    }
                                }
                            },
                            enabled = adminInput.isNotBlank() && !isSending,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (adminInput.isNotBlank() && !isSending) ElectricCyan else CardBorder)
                                .testTag("admin_ticket_chat_send_btn")
                        ) {
                            if (isSending) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = ObsidianBg,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Send Admin Reply",
                                    tint = ObsidianBg,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!ticket.isClosed) {
                Button(
                    onClick = { onUpdateStatus("CLOSED") },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed, contentColor = Color.White),
                    modifier = Modifier.testTag("admin_dialog_close_ticket_btn")
                ) {
                    Icon(Icons.Default.Lock, contentDescription = "Close Ticket", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Close Ticket", fontWeight = FontWeight.Bold)
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("Done", color = TextSecondary)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Back", color = TextSecondary)
            }
        }
    )
}



