package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.model.*
import com.example.ui.components.GamingCard
import com.example.ui.components.StatusBadge
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun gatewayAccentColor(gw: ActivePaymentGateway): Color = when (gw) {
    ActivePaymentGateway.MANUAL_UPI -> NeonGreen
    ActivePaymentGateway.LUMOUPI -> ElectricCyan
    ActivePaymentGateway.PAYU -> AmberGold
    ActivePaymentGateway.RAZORPAY -> Color(0xFF38BDF8)
    ActivePaymentGateway.CASHFREE -> VioletAccent
    ActivePaymentGateway.NONE -> CrimsonRed
}

/**
 * Dashboard Statistics Section (Total Deposits, Successful, Pending, Failed, Total Collection
 * + separate per-gateway breakdown for Manual UPI, Lumoupi, PayU, Razorpay, Cashfree).
 */
@Composable
fun AdminPaymentDashboardStatsSection(deposits: List<Deposit>) {
    val stats = remember(deposits) { PaymentDashboardStatsCalculator.calculate(deposits) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "DEPOSIT & COLLECTION STATISTICS",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = ElectricCyan
        )

        GamingCard(
            borderColor = NeonGreen.copy(alpha = 0.55f),
            backgroundColor = CardSurface
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("TOTAL VERIFIED COLLECTION", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                    Text(
                        text = "₹${String.format(Locale.US, "%.2f", stats.totalCollection)}",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black,
                        color = NeonGreen,
                        modifier = Modifier.testTag("admin_total_collection_text")
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = NeonGreen.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "${stats.totalDeposits} Total",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        color = NeonGreen,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactStatPill("Successful", "${stats.successfulDeposits}", NeonGreen, Modifier.weight(1f))
                CompactStatPill("Pending", "${stats.pendingDeposits}", AmberGold, Modifier.weight(1f))
                CompactStatPill("Failed", "${stats.failedDeposits}", CrimsonRed, Modifier.weight(1f))
            }
        }

        Text(
            text = "GATEWAY-WISE BREAKDOWN",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = TextSecondary
        )

        stats.byGateway.forEach { gwStat ->
            val accent = gatewayAccentColor(gwStat.gateway)
            GamingCard(
                borderColor = accent.copy(alpha = 0.35f),
                backgroundColor = CardSurface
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
                            color = accent.copy(alpha = 0.18f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = gwStat.gateway.displayName,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                color = accent,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Text(
                            text = "${gwStat.totalCount} txns",
                            fontSize = 11.sp,
                            color = TextSecondary
                        )
                    }
                    Text(
                        text = "₹${String.format(Locale.US, "%.2f", gwStat.totalCollection)}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black,
                        color = TextPrimary
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Success: ${gwStat.successCount}", fontSize = 11.sp, color = NeonGreen, fontWeight = FontWeight.SemiBold)
                    Text("Pending: ${gwStat.pendingCount}", fontSize = 11.sp, color = AmberGold, fontWeight = FontWeight.SemiBold)
                    Text("Failed: ${gwStat.failedCount}", fontSize = 11.sp, color = CrimsonRed, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun CompactStatPill(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value, fontSize = 16.sp, fontWeight = FontWeight.Black, color = color)
            Text(label, fontSize = 10.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Admin Transaction Management Row Card with Transaction ID, User Name, User ID, Order ID,
 * Amount, Gateway Name, Payment Status, Date and Time, Screenshot Preview, and Pending Approve/Reject.
 */
@Composable
fun AdminDepositTransactionCard(
    dep: Deposit,
    isDepositActionBusy: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onViewScreenshot: (String) -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US) }
    val formattedDate = remember(dep.createdAt) {
        dep.createdAt?.toDate()?.let { dateFormat.format(it) } ?: "Pending timestamp"
    }
    val gw = dep.effectiveGateway
    val gwAccent = gatewayAccentColor(gw)
    val txIdDisplay = dep.transactionId.ifBlank { "deposit_${dep.id}" }
    val orderOrUtrDisplay = if (dep.isOnlineGateway) dep.effectiveOrderId else dep.effectiveUtr
    val statusText = when {
        dep.isApproved -> "Successful"
        dep.isRejected -> "Failed"
        else -> "Pending"
    }

    GamingCard(backgroundColor = CardSurface) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "₹${String.format(Locale.US, "%.2f", dep.amount)}",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        color = NeonGreen
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = gwAccent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, gwAccent.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = dep.gatewayDisplayName,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = gwAccent,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = "User: ${dep.userName.ifBlank { dep.freeFireName.ifBlank { dep.userEmail.ifBlank { "Player" } } }}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                Text(
                    text = "User ID: ${dep.userId.ifBlank { "-" }}",
                    fontSize = 11.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Txn ID: $txIdDisplay",
                    fontSize = 11.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (dep.isOnlineGateway) "Order ID: $orderOrUtrDisplay" else "Order/UTR: $orderOrUtrDisplay",
                    fontSize = 11.5.sp,
                    color = ElectricCyan,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Date: $formattedDate",
                    fontSize = 10.5.sp,
                    color = TextMuted
                )
                if (dep.isRejected && dep.effectiveAdminRemark.isNotBlank()) {
                    Text(
                        text = "Reason: ${dep.effectiveAdminRemark}",
                        color = CrimsonRed,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            StatusBadge(status = statusText.uppercase(Locale.US))
        }

        if (dep.screenshotUrl.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Payment Screenshot / Receipt:",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextSecondary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, CardBorder),
                color = ObsidianBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onViewScreenshot(dep.screenshotUrl) }
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AsyncImage(
                        model = dep.screenshotUrl,
                        contentDescription = "Payment Screenshot for ${dep.effectiveOrderId}",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                    Surface(
                        color = ObsidianBg.copy(alpha = 0.75f),
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.ZoomIn, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(12.dp))
                            Text("Tap to Zoom", fontSize = 10.sp, color = ElectricCyan, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (dep.isPending) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onApprove,
                    enabled = !isDepositActionBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("approve_dep_${dep.id}")
                ) {
                    Text(if (isDepositActionBusy) "Processing..." else "Approve", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onReject,
                    enabled = !isDepositActionBusy,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonRed),
                    border = BorderStroke(1.dp, CrimsonRed),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("reject_dep_${dep.id}")
                ) {
                    Text("Reject", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * Finance & Ledger -> Payment Gateway Selector + Configuration Cards for PayU, Razorpay, Cashfree, and Lumoupi UPI.
 */
@Composable
fun AdminPaymentGatewayManagementSection(
    paymentGatewayConfig: PaymentGatewayConfig,
    isSwitchingGateway: Boolean,
    onSetActivePaymentGateway: (ActivePaymentGateway) -> Unit,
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
    ) -> Unit,
    onTestGatewayConnection: (
        gateway: ActivePaymentGateway,
        mode: GatewayMode,
        publicKeyOrId: String,
        secretKey: String,
        createOrderEndpoint: String,
        onResult: (Result<GatewayConnectionTestResult>) -> Unit
    ) -> Unit
) {
    var pendingGatewaySwitch by remember { mutableStateOf<ActivePaymentGateway?>(null) }

    val selectorOptions = listOf(
        ActivePaymentGateway.MANUAL_UPI to "Manual UPI",
        ActivePaymentGateway.LUMOUPI to "Lumoupi UPI",
        ActivePaymentGateway.PAYU to "PayU",
        ActivePaymentGateway.RAZORPAY to "Razorpay",
        ActivePaymentGateway.CASHFREE to "Cashfree",
        ActivePaymentGateway.NONE to "Disabled"
    )

    // Confirmation dialog before switching Active Payment Gateway
    pendingGatewaySwitch?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingGatewaySwitch = null },
            containerColor = DarkSurface,
            title = {
                Text("Switch Active Payment Gateway?", fontWeight = FontWeight.Black, color = TextPrimary)
            },
            text = {
                Text(
                    text = "Only one gateway can be active at a time.\n\n" +
                        "New deposits will immediately use ${target.displayName} across the User App.\n\n" +
                        "All existing pending transactions will preserve their original gateway.",
                    fontSize = 13.sp,
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingGatewaySwitch = null
                        onSetActivePaymentGateway(target)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                    modifier = Modifier.testTag("confirm_switch_gateway_btn")
                ) {
                    Text("Confirm Switch", fontWeight = FontWeight.Black)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingGatewaySwitch = null }) {
                    Text("Cancel", color = TextMuted)
                }
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "FINANCE & LEDGER • ACTIVE PAYMENT GATEWAY",
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = AmberGold
        )

        GamingCard(
            borderColor = gatewayAccentColor(paymentGatewayConfig.activePaymentGateway).copy(alpha = 0.6f),
            backgroundColor = CardSurface
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Active: ${paymentGatewayConfig.activeGatewayDisplayName}",
                        fontWeight = FontWeight.Black,
                        fontSize = 15.sp,
                        color = gatewayAccentColor(paymentGatewayConfig.activePaymentGateway),
                        modifier = Modifier.testTag("admin_active_gateway_label")
                    )
                    Text(
                        text = "Only ONE gateway is active at a time. Changes sync live to Wallet → Add Cash while preserving pending orders.",
                        fontSize = 11.sp,
                        color = TextSecondary
                    )
                }
                if (isSwitchingGateway) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = AmberGold, strokeWidth = 2.dp)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                selectorOptions.forEach { (gw, label) ->
                    val isSelected = paymentGatewayConfig.activePaymentGateway == gw
                    val accent = gatewayAccentColor(gw)
                    FilterChip(
                        selected = isSelected,
                        enabled = !isSwitchingGateway,
                        onClick = {
                            if (gw != paymentGatewayConfig.activePaymentGateway) {
                                pendingGatewaySwitch = gw
                            }
                        },
                        label = { Text(label, fontWeight = FontWeight.Bold, fontSize = 11.5.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent,
                            selectedLabelColor = ObsidianBg
                        ),
                        modifier = Modifier.testTag("admin_select_gw_${gw.wireValue}")
                    )
                }
            }
        }

        // A. PayU Gateway Card
        OnlineGatewayConfigCard(
            gateway = ActivePaymentGateway.PAYU,
            cardTitle = "A. PayU Payment Gateway",
            isBusy = isSwitchingGateway,
            isCurrentlyActive = paymentGatewayConfig.isPayUActive,
            initialMode = paymentGatewayConfig.payu.mode,
            initialPublicKey = paymentGatewayConfig.payu.merchantKey,
            publicKeyLabel = "Merchant Key (Public)",
            secretKeyLabel = "Merchant Salt (Backend Secret)",
            hasSavedSecret = paymentGatewayConfig.payu.hasSecretKey,
            showWebhookSecret = false,
            hasSavedWebhookSecret = false,
            showEndpoints = false,
            initialCreateEndpoint = "",
            initialStatusEndpoint = "",
            initialMinAmount = paymentGatewayConfig.payu.minimumAmount,
            initialMaxAmount = paymentGatewayConfig.payu.maximumAmount,
            initialInstructions = paymentGatewayConfig.payu.instructions,
            connectionStatus = paymentGatewayConfig.payu.connectionStatus,
            lastTestedAtMs = paymentGatewayConfig.payu.lastTestedAtMs,
            lastError = paymentGatewayConfig.payu.lastError,
            onRequestEnableToggle = { enable ->
                pendingGatewaySwitch = if (enable) ActivePaymentGateway.PAYU else ActivePaymentGateway.NONE
            },
            onTestConnection = onTestGatewayConnection,
            onSaveConfiguration = onSaveGatewayConfig
        )

        // B. Razorpay Gateway Card
        OnlineGatewayConfigCard(
            gateway = ActivePaymentGateway.RAZORPAY,
            cardTitle = "B. Razorpay Payment Gateway",
            isBusy = isSwitchingGateway,
            isCurrentlyActive = paymentGatewayConfig.isRazorpayActive,
            initialMode = paymentGatewayConfig.razorpay.mode,
            initialPublicKey = paymentGatewayConfig.razorpay.keyId,
            publicKeyLabel = "Key ID (rzp_test_... / rzp_live_...)",
            secretKeyLabel = "Key Secret (Backend Secret)",
            hasSavedSecret = paymentGatewayConfig.razorpay.hasSecretKey,
            showWebhookSecret = true,
            hasSavedWebhookSecret = paymentGatewayConfig.razorpay.hasWebhookSecret,
            showEndpoints = false,
            initialCreateEndpoint = "",
            initialStatusEndpoint = "",
            initialMinAmount = paymentGatewayConfig.razorpay.minimumAmount,
            initialMaxAmount = paymentGatewayConfig.razorpay.maximumAmount,
            initialInstructions = paymentGatewayConfig.razorpay.instructions,
            connectionStatus = paymentGatewayConfig.razorpay.connectionStatus,
            lastTestedAtMs = paymentGatewayConfig.razorpay.lastTestedAtMs,
            lastError = paymentGatewayConfig.razorpay.lastError,
            onRequestEnableToggle = { enable ->
                pendingGatewaySwitch = if (enable) ActivePaymentGateway.RAZORPAY else ActivePaymentGateway.NONE
            },
            onTestConnection = onTestGatewayConnection,
            onSaveConfiguration = onSaveGatewayConfig
        )

        // C. Cashfree Gateway Card
        OnlineGatewayConfigCard(
            gateway = ActivePaymentGateway.CASHFREE,
            cardTitle = "C. Cashfree Payment Gateway",
            isBusy = isSwitchingGateway,
            isCurrentlyActive = paymentGatewayConfig.isCashfreeActive,
            initialMode = paymentGatewayConfig.cashfree.mode,
            initialPublicKey = paymentGatewayConfig.cashfree.appId,
            publicKeyLabel = "App ID / Client ID",
            secretKeyLabel = "Secret Key (Backend Secret)",
            hasSavedSecret = paymentGatewayConfig.cashfree.hasSecretKey,
            showWebhookSecret = true,
            hasSavedWebhookSecret = paymentGatewayConfig.cashfree.hasWebhookSecret,
            showEndpoints = false,
            initialCreateEndpoint = "",
            initialStatusEndpoint = "",
            initialMinAmount = paymentGatewayConfig.cashfree.minimumAmount,
            initialMaxAmount = paymentGatewayConfig.cashfree.maximumAmount,
            initialInstructions = paymentGatewayConfig.cashfree.instructions,
            connectionStatus = paymentGatewayConfig.cashfree.connectionStatus,
            lastTestedAtMs = paymentGatewayConfig.cashfree.lastTestedAtMs,
            lastError = paymentGatewayConfig.cashfree.lastError,
            onRequestEnableToggle = { enable ->
                pendingGatewaySwitch = if (enable) ActivePaymentGateway.CASHFREE else ActivePaymentGateway.NONE
            },
            onTestConnection = onTestGatewayConnection,
            onSaveConfiguration = onSaveGatewayConfig
        )

        // D. Lumoupi UPI (Existing) Gateway Card
        OnlineGatewayConfigCard(
            gateway = ActivePaymentGateway.LUMOUPI,
            cardTitle = "D. Lumoupi UPI Gateway (Existing)",
            isBusy = isSwitchingGateway,
            isCurrentlyActive = paymentGatewayConfig.isLumoupiActive,
            initialMode = paymentGatewayConfig.lumoupi.mode,
            initialPublicKey = "",
            publicKeyLabel = "",
            secretKeyLabel = "Lumoupi User Token (Backend Secret)",
            hasSavedSecret = paymentGatewayConfig.lumoupi.hasSecretKey,
            showWebhookSecret = false,
            hasSavedWebhookSecret = false,
            showEndpoints = true,
            initialCreateEndpoint = paymentGatewayConfig.lumoupi.createOrderEndpoint,
            initialStatusEndpoint = paymentGatewayConfig.lumoupi.statusEndpoint,
            initialMinAmount = paymentGatewayConfig.lumoupi.minimumAmount,
            initialMaxAmount = paymentGatewayConfig.lumoupi.maximumAmount,
            initialInstructions = paymentGatewayConfig.lumoupi.instructions,
            connectionStatus = paymentGatewayConfig.lumoupi.connectionStatus,
            lastTestedAtMs = paymentGatewayConfig.lumoupi.lastTestedAtMs,
            lastError = paymentGatewayConfig.lumoupi.lastError,
            onRequestEnableToggle = { enable ->
                pendingGatewaySwitch = if (enable) ActivePaymentGateway.LUMOUPI else ActivePaymentGateway.NONE
            },
            onTestConnection = onTestGatewayConnection,
            onSaveConfiguration = onSaveGatewayConfig
        )
    }
}

@Composable
private fun OnlineGatewayConfigCard(
    gateway: ActivePaymentGateway,
    cardTitle: String,
    isBusy: Boolean,
    isCurrentlyActive: Boolean,
    initialMode: GatewayMode,
    initialPublicKey: String,
    publicKeyLabel: String,
    secretKeyLabel: String,
    hasSavedSecret: Boolean,
    showWebhookSecret: Boolean,
    hasSavedWebhookSecret: Boolean,
    showEndpoints: Boolean,
    initialCreateEndpoint: String,
    initialStatusEndpoint: String,
    initialMinAmount: Int,
    initialMaxAmount: Int,
    initialInstructions: String,
    connectionStatus: String,
    lastTestedAtMs: Long,
    lastError: String,
    onRequestEnableToggle: (Boolean) -> Unit,
    onTestConnection: (
        ActivePaymentGateway,
        GatewayMode,
        String,
        String,
        String,
        (Result<GatewayConnectionTestResult>) -> Unit
    ) -> Unit,
    onSaveConfiguration: (
        ActivePaymentGateway,
        GatewayMode,
        Boolean,
        Int,
        Int,
        String,
        String,
        String,
        String,
        String,
        String,
        (Result<String>) -> Unit
    ) -> Unit
) {
    val accent = gatewayAccentColor(gateway)
    var selectedMode by remember(initialMode) { mutableStateOf(initialMode) }
    var publicKey by remember(initialPublicKey) { mutableStateOf(initialPublicKey) }
    var secretKeyInput by remember { mutableStateOf("") }
    var webhookSecretInput by remember { mutableStateOf("") }
    var revealSecret by remember { mutableStateOf(false) }
    var createEndpoint by remember(initialCreateEndpoint) { mutableStateOf(initialCreateEndpoint) }
    var statusEndpoint by remember(initialStatusEndpoint) { mutableStateOf(initialStatusEndpoint) }
    var minAmountStr by remember(initialMinAmount) { mutableStateOf(initialMinAmount.toString()) }
    var maxAmountStr by remember(initialMaxAmount) { mutableStateOf(initialMaxAmount.toString()) }
    var instructions by remember(initialInstructions) { mutableStateOf(initialInstructions) }
    var localFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    val statusColor = when (connectionStatus.uppercase(Locale.US)) {
        "CONNECTED" -> NeonGreen
        "FAILED" -> CrimsonRed
        else -> AmberGold
    }
    val dateFormat = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.US) }

    GamingCard(
        borderColor = if (isCurrentlyActive) accent.copy(alpha = 0.7f) else CardBorder,
        backgroundColor = CardSurface
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(cardTitle, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (isCurrentlyActive) "ACTIVE" else "STANDBY",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Black,
                        color = if (isCurrentlyActive) accent else TextSecondary
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = statusColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = connectionStatus.uppercase(Locale.US),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Black,
                            color = statusColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Switch(
                checked = isCurrentlyActive,
                enabled = !isBusy,
                onCheckedChange = onRequestEnableToggle,
                colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = accent),
                modifier = Modifier.testTag("admin_toggle_${gateway.wireValue}")
            )
        }

        if (lastTestedAtMs > 0L) {
            Text(
                text = "Last Tested: ${dateFormat.format(Date(lastTestedAtMs))}",
                fontSize = 10.sp,
                color = TextMuted
            )
        }
        if (lastError.isNotBlank() && connectionStatus.equals("FAILED", ignoreCase = true)) {
            Text(
                text = lastError,
                fontSize = 10.5.sp,
                color = CrimsonRed
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GatewayMode.entries.forEach { m ->
                FilterChip(
                    selected = selectedMode == m,
                    enabled = !isBusy,
                    onClick = { selectedMode = m },
                    label = { Text(m.label, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = accent,
                        selectedLabelColor = ObsidianBg
                    )
                )
            }
        }

        if (publicKeyLabel.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = publicKey,
                onValueChange = { publicKey = it },
                label = { Text(publicKeyLabel) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth().testTag("admin_pub_${gateway.wireValue}")
            )
        }

        if (showEndpoints) {
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = createEndpoint,
                onValueChange = { createEndpoint = it },
                label = { Text("Create Order Endpoint (HTTPS)") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = statusEndpoint,
                onValueChange = { statusEndpoint = it },
                label = { Text("Order Status Endpoint (HTTPS)") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = secretKeyInput,
            onValueChange = { secretKeyInput = it },
            label = {
                Text(
                    if (hasSavedSecret) "$secretKeyLabel • Stored securely on backend (leave blank to keep)"
                    else secretKeyLabel
                )
            },
            placeholder = { if (hasSavedSecret) Text("•••••••••••• (Saved on Backend)") },
            singleLine = true,
            visualTransformation = if (revealSecret) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { revealSecret = !revealSecret }) {
                    Icon(
                        imageVector = if (revealSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (revealSecret) "Hide secret" else "Show secret",
                        tint = TextSecondary
                    )
                }
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = accent,
                unfocusedBorderColor = CardBorder,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            ),
            modifier = Modifier.fillMaxWidth().testTag("admin_sec_${gateway.wireValue}")
        )

        if (showWebhookSecret) {
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = webhookSecretInput,
                onValueChange = { webhookSecretInput = it },
                label = {
                    Text(
                        if (hasSavedWebhookSecret) "Webhook Secret (Saved on Backend)"
                        else "Webhook Secret (Optional)"
                    )
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = minAmountStr,
                onValueChange = { minAmountStr = it.filter { c -> c.isDigit() }.take(6) },
                label = { Text("Min Deposit (₹)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = maxAmountStr,
                onValueChange = { maxAmountStr = it.filter { c -> c.isDigit() }.take(6) },
                label = { Text("Max Deposit (₹)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = instructions,
            onValueChange = { instructions = it },
            label = { Text("Deposit Instructions") },
            minLines = 2,
            maxLines = 3,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = accent,
                unfocusedBorderColor = CardBorder,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )

        localFeedback?.let { (ok, msg) ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = msg,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (ok) NeonGreen else CrimsonRed
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    localFeedback = null
                    onTestConnection(
                        gateway,
                        selectedMode,
                        publicKey.trim(),
                        secretKeyInput.trim(),
                        createEndpoint.trim()
                    ) { res ->
                        res.fold(
                            onSuccess = { tr -> localFeedback = tr.connected to tr.message },
                            onFailure = { err -> localFeedback = false to (err.message ?: "Connection test failed.") }
                        )
                    }
                },
                enabled = !isBusy,
                border = BorderStroke(1.dp, accent),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = accent),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("admin_test_${gateway.wireValue}")
            ) {
                Text("Test API Connection", fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
            }

            Button(
                onClick = {
                    localFeedback = null
                    val minVal = minAmountStr.toIntOrNull()?.coerceAtLeast(1) ?: initialMinAmount
                    val maxVal = maxAmountStr.toIntOrNull()?.coerceAtLeast(minVal) ?: initialMaxAmount.coerceAtLeast(minVal)
                    onSaveConfiguration(
                        gateway,
                        selectedMode,
                        isCurrentlyActive,
                        minVal,
                        maxVal,
                        publicKey.trim(),
                        secretKeyInput.trim(),
                        webhookSecretInput.trim(),
                        instructions.trim(),
                        createEndpoint.trim(),
                        statusEndpoint.trim()
                    ) { res ->
                        res.fold(
                            onSuccess = { msg ->
                                secretKeyInput = ""
                                webhookSecretInput = ""
                                localFeedback = true to msg
                            },
                            onFailure = { err ->
                                localFeedback = false to (err.message ?: "Save failed.")
                            }
                        )
                    }
                },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = ObsidianBg),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("admin_save_${gateway.wireValue}")
            ) {
                Text("Save Configuration", fontWeight = FontWeight.Black, fontSize = 11.5.sp)
            }
        }
    }
}
