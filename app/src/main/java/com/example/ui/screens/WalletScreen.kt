package com.example.ui.screens

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import android.util.Base64
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.layout.ContentScale
import com.example.data.model.AppSettings
import com.example.data.model.Deposit
import com.example.data.model.DepositConfig
import com.example.data.model.LumoupiOrderResponse
import com.example.data.model.LumoupiStatusResponse
import com.example.data.model.ManualUpiScreenshotValidator
import com.example.data.model.ManualUpiSettings
import com.example.data.model.PaymentGatewayConfig
import com.example.data.model.Wallet
import com.example.data.model.WalletTransaction
import com.example.data.model.WithdrawalConfig
import com.example.ui.components.CopyablePill
import com.example.ui.components.GamingCard
import com.example.ui.components.GamingPullToRefreshBox
import com.example.ui.components.StatusBadge
import com.example.ui.components.WalletBalanceMasterShimmerCard
import com.example.ui.components.WalletTransactionShimmerRow
import com.example.ui.components.rememberGamingShimmerBrush
import com.example.ui.theme.*
import com.example.util.ImageUploadHelper
import com.example.util.ManualUpiQrGenerator
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID

@Composable
fun WalletScreen(
    wallet: Wallet?,
    transactions: List<WalletTransaction>,
    userDeposits: List<Deposit> = emptyList(),
    paymentGatewayConfig: PaymentGatewayConfig = PaymentGatewayConfig(),
    appSettings: AppSettings,
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onRefreshPaymentConfig: () -> Unit = {},
    onSubmitManualUpiDeposit: (
        amount: Int,
        utr: String,
        screenshotBytes: ByteArray,
        screenshotMimeType: String?,
        clientRequestId: String,
        onResult: (Result<Unit>) -> Unit
    ) -> Unit = { _, _, _, _, _, cb -> cb(Result.failure(Exception("Unable to submit deposit. Please try again."))) },
    onCreateLumoupiOrder: (
        amount: Int,
        clientRequestId: String,
        onResult: (Result<LumoupiOrderResponse>) -> Unit
    ) -> Unit = { _, _, cb -> cb(Result.failure(Exception("Unable to start Lumoupi payment. Please try again."))) },
    onCheckLumoupiStatus: (
        orderId: String,
        onResult: (Result<LumoupiStatusResponse>) -> Unit
    ) -> Unit = { _, cb -> cb(Result.failure(Exception("Unable to check payment status. Please try again."))) },
    onSubmitWithdrawal: (amount: Int, upiId: String, holderName: String, bankAcc: String, ifsc: String, clientRequestId: String, onResult: (Result<Unit>) -> Unit) -> Unit,
    isTestUser: Boolean = false
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var showWithdrawDialog by remember { mutableStateOf(false) }
    var selectedTxFilter by remember { mutableStateOf("ALL") }
    var checkingLumoupiOrderId by remember { mutableStateOf<String?>(null) }

    val hasPendingDepositTx = remember(transactions) {
        transactions.any { it.type.equals("DEPOSIT", ignoreCase = true) && it.status.equals("PENDING", ignoreCase = true) }
    }
    var currentEpochMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(hasPendingDepositTx) {
        while (hasPendingDepositTx) {
            currentEpochMillis = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val filteredTransactions = remember(transactions, selectedTxFilter) {
        when (selectedTxFilter) {
            "ADD_CASH" -> transactions.filter { tx ->
                val upperType = tx.type.trim().uppercase(Locale.US)
                val isDeposit = upperType == "DEPOSIT" || upperType == "ADD_CASH"
                val isRefund = upperType == "WITHDRAWAL_REFUND" ||
                    upperType == "REFUND" ||
                    upperType == "MATCH_REFUND" ||
                    tx.title.contains("Refund", ignoreCase = true)
                isDeposit && !isRefund
            }
            "WITHDRAWALS" -> transactions.filter { tx ->
                tx.type.trim().uppercase(Locale.US) == "WITHDRAWAL"
            }
            else -> transactions
        }
    }

    GamingPullToRefreshBox(
        isRefreshing = false,
        onRefresh = {},
        enabled = false
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBg)
                .testTag("wallet_lazy_column"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (isRefreshing) {
                item(key = "wallet_full_master_shimmer") {
                    val shimmerBrush = rememberGamingShimmerBrush()
                    WalletBalanceMasterShimmerCard(brush = shimmerBrush)
                }
                items(4, key = { "wallet_shimmer_$it" }) { idx ->
                    val shimmerBrush = rememberGamingShimmerBrush()
                    WalletTransactionShimmerRow(
                        brush = shimmerBrush,
                        modifier = if (idx == 0) Modifier.testTag("wallet_shimmer_list") else Modifier
                    )
                }
            } else {
                // Balances Master Card (Vibrant Moin Battle Gradient Theme)
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp)),
                        color = DarkSurface,
                        border = androidx.compose.foundation.BorderStroke(1.2.dp, NeonGreen.copy(alpha = 0.65f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            NeonGreen.copy(alpha = 0.16f),
                                            CardSurface,
                                            ElectricCyan.copy(alpha = 0.12f)
                                        )
                                    )
                                )
                                .padding(16.dp)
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
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(NeonGreen.copy(alpha = 0.2f))
                                            .border(1.dp, NeonGreen.copy(alpha = 0.6f), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AccountBalanceWallet,
                                            contentDescription = null,
                                            tint = NeonGreen,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    Text(
                                        text = "TOTAL WALLET BALANCE",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Black,
                                        color = TextPrimary,
                                        letterSpacing = 1.sp
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = NeonGreen.copy(alpha = 0.16f),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = "VERIFIED WALLET",
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Black,
                                        color = NeonGreen,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "₹${String.format(Locale.US, "%.2f", wallet?.totalBalance ?: 0.0)}",
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Black,
                                color = NeonGreen
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { if (!isTestUser) showAddDialog = true },
                                    enabled = !isTestUser,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = NeonGreen,
                                        contentColor = ObsidianBg,
                                        disabledContainerColor = NeonGreen.copy(alpha = 0.25f),
                                        disabledContentColor = TextSecondary
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(46.dp)
                                        .testTag("wallet_add_cash_button")
                                ) {
                                    Icon(imageVector = Icons.Default.AddCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Add Cash", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }

                                Button(
                                    onClick = { if (!isTestUser) showWithdrawDialog = true },
                                    enabled = !isTestUser,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ElectricCyan,
                                        contentColor = ObsidianBg,
                                        disabledContainerColor = ElectricCyan.copy(alpha = 0.25f),
                                        disabledContentColor = TextSecondary
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(46.dp)
                                        .testTag("wallet_withdraw_button")
                                ) {
                                    Icon(imageVector = Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Withdraw", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            if (isTestUser) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("wallet_test_user_notice"),
                                    shape = RoundedCornerShape(8.dp),
                                    color = AmberGold.copy(alpha = 0.14f),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, AmberGold.copy(alpha = 0.45f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Info,
                                            contentDescription = "Test account restriction",
                                            tint = AmberGold,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "Test account active: Real deposits and withdrawal requests are disabled.",
                                            fontSize = 11.5.sp,
                                            color = AmberGold,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(18.dp))
                            HorizontalDivider(color = NeonGreen.copy(alpha = 0.25f))
                            Spacer(modifier = Modifier.height(14.dp))

                            // Breakdown: Main, Bonus, Winning
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                BalanceBreakdownItem(
                                    title = "Main Balance",
                                    subtitle = "Usable Balance",
                                    amount = wallet?.displayMainBalance ?: (wallet?.totalBalance ?: 0.0),
                                    accentColor = NeonGreen,
                                    modifier = Modifier.weight(1f)
                                )
                                BalanceBreakdownItem(
                                    title = "Bonus Balance",
                                    subtitle = "Promo / Referrals",
                                    amount = wallet?.bonusBalance ?: 0.0,
                                    accentColor = AmberGold,
                                    modifier = Modifier.weight(1f)
                                )
                                BalanceBreakdownItem(
                                    title = "Winning Balance",
                                    subtitle = "Ready to Withdraw",
                                    amount = wallet?.winningBalance ?: 0.0,
                                    accentColor = ElectricCyan,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // Transactions Header & Wide Filter Tabs
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Header Bar (Wide & Prominent)
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = CardSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(
                                                NeonGreen.copy(alpha = 0.12f),
                                                CardSurface
                                            )
                                        )
                                    )
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                                        contentDescription = null,
                                        tint = NeonGreen,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = "TRANSACTION HISTORY",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Black,
                                        color = TextPrimary,
                                        letterSpacing = 1.sp
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = NeonGreen.copy(alpha = 0.15f),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.3f))
                                ) {
                                    Text(
                                        text = "${filteredTransactions.size} Records",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = NeonGreen,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        // Exactly 3 Tabs: All, Add Cash, Withdrawals
                        val filterTabs = listOf(
                            "ALL" to "All",
                            "ADD_CASH" to "Add Cash",
                            "WITHDRAWALS" to "Withdrawals"
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            filterTabs.forEach { (key, label) ->
                                val isSelected = selectedTxFilter == key
                                val tabCount = when (key) {
                                    "ADD_CASH" -> transactions.count { tx ->
                                        val upperType = tx.type.trim().uppercase(Locale.US)
                                        val isDeposit = upperType == "DEPOSIT" || upperType == "ADD_CASH"
                                        val isRefund = upperType == "WITHDRAWAL_REFUND" ||
                                            upperType == "REFUND" ||
                                            upperType == "MATCH_REFUND" ||
                                            tx.title.contains("Refund", ignoreCase = true)
                                        isDeposit && !isRefund
                                    }
                                    "WITHDRAWALS" -> transactions.count { tx ->
                                        tx.type.trim().uppercase(Locale.US) == "WITHDRAWAL"
                                    }
                                    else -> transactions.size
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isSelected) NeonGreen else CardSurface,
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        if (isSelected) NeonGreen else CardBorder
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(38.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { selectedTxFilter = key }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = label,
                                            fontSize = 11.sp,
                                            fontWeight = if (isSelected) FontWeight.Black else FontWeight.SemiBold,
                                            color = if (isSelected) ObsidianBg else TextSecondary,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (tabCount > 0) {
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Surface(
                                                shape = CircleShape,
                                                color = if (isSelected) ObsidianBg.copy(alpha = 0.2f) else DarkSurface
                                            ) {
                                                Text(
                                                    text = tabCount.toString(),
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isSelected) ObsidianBg else TextMuted,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (filteredTransactions.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null, tint = TextMuted, modifier = Modifier.size(44.dp))
                                Text(
                                    text = when (selectedTxFilter) {
                                        "ADD_CASH" -> "No Add Cash transactions found."
                                        "WITHDRAWALS" -> "No Withdrawal transactions found."
                                        else -> "No transactions found yet."
                                    },
                                    color = TextSecondary,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                } else {
                    items(filteredTransactions, key = { it.id.ifBlank { it.hashCode().toString() } }) { tx ->
                        TransactionRow(
                            tx = tx,
                            currentEpochMillis = currentEpochMillis,
                            checkingLumoupiOrderId = checkingLumoupiOrderId,
                            onCheckLumoupiStatus = { orderId ->
                                if (checkingLumoupiOrderId == null) {
                                    checkingLumoupiOrderId = orderId
                                    onCheckLumoupiStatus(orderId) {
                                        checkingLumoupiOrderId = null
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    // Add Cash Dialog (Admin-controlled: Manual UPI or Lumoupi UPI Gateway)
    if (showAddDialog) {
        AddCashDialog(
            paymentGatewayConfig = paymentGatewayConfig,
            appSettings = appSettings,
            userDeposits = userDeposits,
            onRefreshPaymentConfig = onRefreshPaymentConfig,
            onDismiss = { showAddDialog = false },
            onSubmitManualUpiDeposit = { amount, utr, screenshotBytes, mimeType, clientRequestId, onResult ->
                onSubmitManualUpiDeposit(amount, utr, screenshotBytes, mimeType, clientRequestId, onResult)
            },
            onCreateLumoupiOrder = onCreateLumoupiOrder,
            onCheckLumoupiStatus = onCheckLumoupiStatus
        )
    }

    // Withdraw Dialog
    if (showWithdrawDialog) {
        WithdrawDialog(
            availableWinning = wallet?.winningBalance ?: 0.0,
            minWithdrawal = appSettings.minWithdrawal.coerceAtLeast(WithdrawalConfig.MIN_WITHDRAWAL_RUPEES),
            maxWithdrawal = WithdrawalConfig.effectiveMaxWithdrawalRupees(appSettings.maxWithdrawal),
            onDismiss = { showWithdrawDialog = false },
            onSubmit = { amount, upiId, holderName, bankAcc, ifsc, clientRequestId, onResult ->
                onSubmitWithdrawal(amount, upiId, holderName, bankAcc, ifsc, clientRequestId) { res ->
                    if (res.isSuccess) {
                        showWithdrawDialog = false
                    }
                    onResult(res)
                }
            }
        )
    }


}

@Composable
private fun BalanceBreakdownItem(
    title: String,
    subtitle: String,
    amount: Double,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = accentColor.copy(alpha = 0.10f),
        border = androidx.compose.foundation.BorderStroke(1.dp, accentColor.copy(alpha = 0.30f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            Text(text = title, fontSize = 10.5.sp, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(text = subtitle, fontSize = 9.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "₹${String.format(Locale.US, "%.2f", amount)}",
                fontSize = 14.sp,
                fontWeight = FontWeight.Black,
                color = accentColor,
                maxLines = 1
            )
        }
    }
}

@Composable
fun TransactionRow(
    tx: WalletTransaction,
    currentEpochMillis: Long = System.currentTimeMillis(),
    checkingLumoupiOrderId: String? = null,
    onCheckLumoupiStatus: ((String) -> Unit)? = null
) {
    val dateFormat = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.US) }
    val formattedDate = remember(tx.createdAt) {
        tx.createdAt?.toDate()?.let { dateFormat.format(it) } ?: "Recent"
    }
    val upperType = tx.type.trim().uppercase(Locale.US)
    val isWithdrawalRefund = upperType == "WITHDRAWAL_REFUND" ||
        (upperType == "REFUND" && (
            tx.title.contains("Withdrawal", ignoreCase = true) ||
                tx.description.contains("withdrawal", ignoreCase = true) ||
                tx.withdrawalId.isNotBlank()
            ))
    val isWithdrawalRow = !isWithdrawalRefund && (
        upperType == "WITHDRAWAL" ||
            upperType == "WITHDRAWAL_PAYMENT" ||
            upperType == "WITHDRAW_PAYMENT" ||
            upperType == "PAYOUT" ||
            tx.title.contains("Withdrawal Payment", ignoreCase = true)
        )
    val rowAccentColor = when {
        isWithdrawalRow -> ElectricCyan
        upperType in setOf(
            "DEPOSIT", "ADD_CASH", "MATCH_WINNING", "WINNING", "SPIN_REWARD",
            "REFERRAL_BONUS", "REFERRAL_REWARD", "PROMO_CODE", "PROMO_BONUS",
            "PROMO", "BONUS", "WELCOME_BONUS", "SIGNUP_BONUS", "CREDIT",
            "REFUND", "WITHDRAWAL_REFUND", "MATCH_REFUND"
        ) -> NeonGreen
        else -> AmberGold
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 84.dp)
            .clip(RoundedCornerShape(10.dp)),
        color = CardSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, rowAccentColor.copy(alpha = 0.30f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            rowAccentColor.copy(alpha = 0.08f),
                            CardSurface
                        )
                    )
                )
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val icon = when {
                    upperType == "DEPOSIT" || upperType == "ADD_CASH" -> Icons.Default.AddCard
                    isWithdrawalRow -> Icons.Default.Payments
                    upperType == "MATCH_WINNING" || upperType == "WINNING" -> Icons.Default.EmojiEvents
                    upperType == "SPIN_REWARD" -> Icons.Default.Casino
                    upperType in setOf(
                        "REFERRAL_BONUS", "REFERRAL_REWARD", "PROMO_CODE", "PROMO_BONUS",
                        "PROMO", "BONUS", "WELCOME_BONUS", "SIGNUP_BONUS"
                    ) -> Icons.Default.CardGiftcard
                    upperType == "REFUND" || upperType == "WITHDRAWAL_REFUND" || upperType == "MATCH_REFUND" -> Icons.Default.Replay
                    else -> Icons.Default.Receipt
                }
                val iconTint = rowAccentColor

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(iconTint.copy(alpha = 0.16f))
                        .border(1.dp, iconTint.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(imageVector = icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val isMatchRefundRow = !isWithdrawalRefund && (
                        upperType == "MATCH_REFUND" ||
                        upperType == "DEPOSIT_REFUND" ||
                        tx.title.contains("Deposit Refund", ignoreCase = true) ||
                        tx.title.contains("Deposit Rifound", ignoreCase = true) ||
                        tx.title.contains("Deposit Refuod", ignoreCase = true) ||
                        tx.title.contains("Match Refund", ignoreCase = true) ||
                        tx.title.contains("Match Cancelled", ignoreCase = true) ||
                        tx.title.contains("Match Canceled", ignoreCase = true)
                    )
                    val displayTitle = when {
                        isWithdrawalRefund -> "Withdrawal Refund"
                        isMatchRefundRow -> "Match Refund"
                        isWithdrawalRow -> "Withdrawal"
                        else -> tx.title.ifBlank { tx.type.replace('_', ' ') }
                    }
                    Text(
                        text = displayTitle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val displayDescription = when {
                        isWithdrawalRefund && tx.description.isBlank() -> "Refund for rejected withdrawal"
                        isMatchRefundRow -> tx.description
                            .replace("Deposit Refund", "Match Refund", ignoreCase = true)
                            .replace("Deposit Rifound", "Match Refund", ignoreCase = true)
                            .replace("Deposit Refuod", "Match Refund", ignoreCase = true)
                            .ifBlank { "Refund for cancelled match" }
                        else -> tx.description
                    }
                    if (upperType == "MATCH_WINNING" || upperType == "MATCH_ENTRY" || upperType == "MATCH_REFUND" || isMatchRefundRow) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SportsEsports,
                                contentDescription = null,
                                tint = if (upperType == "MATCH_ENTRY") AmberGold else NeonGreen,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = displayDescription.ifBlank { "Match: ${tx.title}" },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (upperType == "MATCH_ENTRY") AmberGold else NeonGreen,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Text(
                            text = displayDescription.ifBlank { tx.balanceType.ifBlank { "Wallet" } },
                            fontSize = 11.sp,
                            color = TextSecondary,
                            maxLines = if (upperType == "DEPOSIT" || upperType == "ADD_CASH") 2 else 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val walletLabel = when (tx.walletType.ifBlank { tx.balanceType }.trim().uppercase(Locale.US)) {
                        "WINNING" -> "Winning"
                        "BONUS" -> "Bonus"
                        "MAIN" -> "Main"
                        else -> ""
                    }
                    val refDisplay = tx.orderId.ifBlank { tx.referenceId }
                    val metaLine = buildString {
                        append(formattedDate)
                        if (walletLabel.isNotBlank()) append(" • $walletLabel")
                        if (refDisplay.isNotBlank()) append(" • Ref: $refDisplay")
                    }
                    Text(
                        text = metaLine,
                        fontSize = 10.sp,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (tx.rejectionReason.isNotBlank()) {
                        Text(
                            text = "Reason: ${tx.rejectionReason}",
                            fontSize = 10.sp,
                            color = CrimsonRed,
                            fontWeight = FontWeight.Medium,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(horizontalAlignment = Alignment.End) {
                val isDebitType = tx.isDebit || isWithdrawalRow
                val isPositive = !isDebitType
                val absAmount = kotlin.math.abs(tx.amount)
                Text(
                    text = "${if (isPositive) "+" else "-"}₹${String.format(Locale.US, "%.2f", absAmount)}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black,
                    color = if (isPositive) NeonGreen else CrimsonRed
                )
                if (tx.updatedBalance > 0.0) {
                    Text(
                        text = "Bal: ₹${String.format(Locale.US, "%.2f", tx.updatedBalance)}",
                        fontSize = 9.sp,
                        color = TextMuted
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                StatusBadge(status = tx.status)
                if (upperType == "DEPOSIT" && tx.status.equals("PENDING", ignoreCase = true)) {
                    if (tx.isOnlineGateway && tx.orderId.isNotBlank() && onCheckLumoupiStatus != null) {
                        val isCheckingThis = checkingLumoupiOrderId == tx.orderId
                        Spacer(modifier = Modifier.height(4.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = ElectricCyan.copy(alpha = 0.16f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = !isCheckingThis) {
                                    onCheckLumoupiStatus(tx.orderId)
                                }
                                .testTag("tx_check_lumoupi_status_${tx.orderId}")
                        ) {
                            Text(
                                text = if (isCheckingThis) "Checking..." else "Check Status",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Black,
                                color = ElectricCyan,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    } else {
                        val createdMs = tx.createdAt?.toDate()?.time
                        val remainingSecs = if (createdMs != null) {
                            val elapsedSecs = ((currentEpochMillis - createdMs) / 1000L).coerceAtLeast(0L)
                            (DepositConfig.VERIFICATION_TIMEOUT_SECONDS - elapsedSecs).coerceAtLeast(0L)
                        } else {
                            DepositConfig.VERIFICATION_TIMEOUT_SECONDS
                        }
                        val mins = remainingSecs / 60L
                        val secs = remainingSecs % 60L
                        val timerLabel = if (remainingSecs > 0L) {
                            String.format(Locale.US, "⏱ %02d:%02d", mins, secs)
                        } else {
                            "⏱ Review"
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = timerLabel,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = AmberGold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun UserDepositRow(dep: Deposit) {
    val dateFormat = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.US) }
    val formattedDate = remember(dep.createdAt) {
        dep.createdAt?.toDate()?.let { dateFormat.format(it) } ?: "Recent"
    }
    val isApproved = dep.isApproved
    val isRejected = dep.isRejected

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 84.dp)
            .clip(RoundedCornerShape(8.dp)),
        color = CardSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(ObsidianBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.AddCard,
                        contentDescription = null,
                        tint = when {
                            isApproved -> NeonGreen
                            isRejected -> CrimsonRed
                            else -> AmberGold
                        },
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = dep.gatewayDisplayName,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (dep.isOnlineGateway) {
                            "Order: ${dep.effectiveOrderId}"
                        } else {
                            "UTR: ${dep.effectiveUtr}"
                        },
                        fontSize = 11.sp,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val statusMessage = when {
                        isApproved -> "$formattedDate • Deposit Success! Amount added to your wallet."
                        isRejected -> buildString {
                            append("$formattedDate • Deposit Failed.")
                            if (dep.effectiveAdminRemark.isNotBlank()) {
                                append(" Reason: ${dep.effectiveAdminRemark}")
                            }
                        }
                        else -> "$formattedDate • Payment verification pending."
                    }
                    val statusTextColor = when {
                        isApproved -> NeonGreen
                        isRejected -> CrimsonRed
                        else -> AmberGold
                    }
                    Text(
                        text = statusMessage,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = statusTextColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "+₹${String.format(Locale.US, "%.2f", dep.amount)}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black,
                    color = when {
                        isApproved -> NeonGreen
                        isRejected -> CrimsonRed
                        else -> AmberGold
                    }
                )
                Spacer(modifier = Modifier.height(3.dp))
                StatusBadge(status = when {
                    isApproved -> "APPROVED"
                    isRejected -> "REJECTED"
                    else -> "PENDING"
                })
            }
        }
    }
}

@Composable
fun AddCashDialog(
    paymentGatewayConfig: PaymentGatewayConfig = PaymentGatewayConfig(),
    appSettings: AppSettings = AppSettings(),
    userDeposits: List<Deposit> = emptyList(),
    onRefreshPaymentConfig: () -> Unit = {},
    onDismiss: () -> Unit,
    onSubmitManualUpiDeposit: (
        amount: Int,
        utr: String,
        screenshotBytes: ByteArray,
        screenshotMimeType: String?,
        clientRequestId: String,
        onResult: (Result<Unit>) -> Unit
    ) -> Unit = { _, _, _, _, _, cb -> cb(Result.failure(Exception("Unable to submit deposit. Please try again."))) },
    onCreateLumoupiOrder: (
        amount: Int,
        clientRequestId: String,
        onResult: (Result<LumoupiOrderResponse>) -> Unit
    ) -> Unit = { _, _, cb -> cb(Result.failure(Exception("Unable to start Lumoupi payment. Please try again."))) },
    onCheckLumoupiStatus: (
        orderId: String,
        onResult: (Result<LumoupiStatusResponse>) -> Unit
    ) -> Unit = { _, cb -> cb(Result.failure(Exception("Unable to check payment status. Please try again."))) },
    initialScreenshotBytes: ByteArray? = null,
    initialScreenshotMimeType: String? = null
) {
    // When Admin activates PayU, Razorpay, Cashfree, or Lumoupi UPI, open the secure automated gateway flow;
    // when Admin activates Manual UPI, preserve the existing Manual UPI 3-step screen untouched.
    if (paymentGatewayConfig.isOnlineGatewayActive) {
        LumoupiAddCashDialog(
            paymentGatewayConfig = paymentGatewayConfig,
            appSettings = appSettings,
            userDeposits = userDeposits,
            onRefreshPaymentConfig = onRefreshPaymentConfig,
            onDismiss = onDismiss,
            onCreateLumoupiOrder = onCreateLumoupiOrder,
            onCheckLumoupiStatus = onCheckLumoupiStatus
        )
        return
    }

    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    // Trigger an immediate server refresh of paymentSettings and appSettings/global on dialog open
    LaunchedEffect(Unit) {
        onRefreshPaymentConfig()
    }

    val rawManualUpi = paymentGatewayConfig.manualUpi
    val effectiveManualUpi = remember(rawManualUpi, appSettings) {
        ManualUpiSettings(
            enabled = rawManualUpi.enabled,
            upiId = rawManualUpi.upiId.ifBlank { appSettings.upiId.trim() },
            merchantName = rawManualUpi.merchantName.ifBlank { rawManualUpi.accountName },
            accountName = rawManualUpi.accountName.ifBlank { rawManualUpi.merchantName },
            qrCodeUrl = rawManualUpi.qrCodeUrl.ifBlank { appSettings.qrCodeUrl.trim() },
            instructions = rawManualUpi.instructions,
            minimumAmount = rawManualUpi.minimumAmount,
            maximumAmount = rawManualUpi.maximumAmount,
            minDeposit = rawManualUpi.minDeposit,
            maxDeposit = rawManualUpi.maxDeposit,
            supportEmail = rawManualUpi.supportEmail.ifBlank { appSettings.supportEmail.trim() }
        )
    }

    val isLoadingConfig = paymentGatewayConfig.isLoading && !effectiveManualUpi.isConfigured
    val isManualUpiAvailable = paymentGatewayConfig.isManualUpiActive && effectiveManualUpi.isConfigured
    val minAmount = effectiveManualUpi.minimumAmount.coerceAtLeast(1)
    val maxAmount = effectiveManualUpi.maximumAmount.coerceAtLeast(minAmount)

    val amountPresets = remember(minAmount, maxAmount) {
        listOf(50, 100, 200, 500)
            .filter { it in minAmount..maxAmount }
            .ifEmpty {
                listOf(minAmount, (minAmount * 2).coerceAtMost(maxAmount), maxAmount)
                    .distinct()
            }
            .take(4)
    }

    var currentStep by remember { mutableIntStateOf(1) }
    var amountText by remember { mutableStateOf("") }
    var utrText by remember { mutableStateOf("") }
    var screenshotBytes by remember { mutableStateOf(initialScreenshotBytes) }
    var screenshotMimeType by remember { mutableStateOf(initialScreenshotMimeType) }
    var screenshotLabel by remember {
        mutableStateOf(if (initialScreenshotBytes != null) "Payment screenshot selected" else "")
    }
    var isSubmitting by remember { mutableStateOf(false) }
    var isDownloadingQr by remember { mutableStateOf(false) }
    var qrDownloadMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var activeRequestId by remember { mutableStateOf("") }
    var qrRetryNonce by remember { mutableIntStateOf(0) }

    // Step 4: Live 5-minute countdown & real-time Admin verification tracking
    var submittedDepositAmount by remember { mutableIntStateOf(0) }
    var submittedDepositUtr by remember { mutableStateOf("") }
    var submittedRequestId by remember { mutableStateOf("") }
    var submittedAtEpochMs by remember { mutableLongStateOf(0L) }
    var remainingCountdownSecs by remember { mutableLongStateOf(DepositConfig.VERIFICATION_TIMEOUT_SECONDS) }

    val trackedDeposit = remember(userDeposits, submittedDepositUtr, submittedRequestId) {
        val normSubmittedUtr = DepositConfig.normalizeUtr(submittedDepositUtr)
        if (normSubmittedUtr.isBlank() && submittedRequestId.isBlank()) {
            null
        } else {
            userDeposits.firstOrNull { dep ->
                (submittedRequestId.isNotBlank() && (
                    dep.requestId == submittedRequestId ||
                    dep.id == submittedRequestId ||
                    dep.id.endsWith("_$submittedRequestId")
                )) || (normSubmittedUtr.isNotBlank() && (
                    DepositConfig.normalizeUtr(dep.effectiveUtr) == normSubmittedUtr ||
                    DepositConfig.normalizeUtr(dep.normalizedUtr) == normSubmittedUtr
                ))
            }
        }
    }
    val isDepositApproved = trackedDeposit?.isApproved == true
    val isDepositRejected = trackedDeposit?.isRejected == true

    val dialogScrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(currentStep) {
        dialogScrollState.scrollTo(0)
    }

    // Live 5-minute countdown timer in Step 4; stops immediately the moment Admin approves or rejects
    LaunchedEffect(currentStep, submittedAtEpochMs, isDepositApproved, isDepositRejected) {
        if (currentStep != 4) return@LaunchedEffect
        if (isDepositApproved || isDepositRejected) {
            remainingCountdownSecs = 0L
            return@LaunchedEffect
        }
        val startMs = if (submittedAtEpochMs > 0L) submittedAtEpochMs else System.currentTimeMillis()
        while (currentStep == 4 && !isDepositApproved && !isDepositRejected) {
            val elapsedSecs = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(0L)
            val remaining = (DepositConfig.VERIFICATION_TIMEOUT_SECONDS - elapsedSecs).coerceAtLeast(0L)
            remainingCountdownSecs = remaining
            if (remaining <= 0L) break
            delay(1000L)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val mimeType = context.contentResolver.getType(uri)
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (rawBytes == null || rawBytes.isEmpty()) {
                screenshotBytes = null
                screenshotMimeType = null
                screenshotLabel = ""
                errorMessage = "Unable to read selected image. Please pick a valid payment screenshot."
                return@rememberLauncherForActivityResult
            }
            val compressedBytes = if (rawBytes.size > 200_000 ||
                (mimeType != null && mimeType.lowercase(Locale.US) !in ManualUpiScreenshotValidator.ALLOWED_MIME_TYPES)
            ) {
                ImageUploadHelper.compressImageBytes(
                    rawBytes = rawBytes,
                    maxDimension = 1080,
                    initialQuality = 78,
                    maxBytes = 180_000
                )
            } else {
                null
            }
            val candidateBytes = compressedBytes ?: rawBytes
            val candidateMime = if (compressedBytes != null) "image/jpeg" else mimeType
            val validation = ManualUpiScreenshotValidator.validate(candidateBytes, candidateMime)
            if (!validation.isValid) {
                screenshotBytes = null
                screenshotMimeType = null
                screenshotLabel = ""
                errorMessage = validation.errorMessage ?: "Only PNG, JPG/JPEG, and WEBP screenshots are allowed."
            } else {
                screenshotBytes = candidateBytes
                screenshotMimeType = validation.normalizedMimeType
                val sizeKb = (candidateBytes.size / 1024).coerceAtLeast(1)
                screenshotLabel = "Screenshot attached (${validation.fileExtension.uppercase(Locale.US)}, ${sizeKb} KB)"
                errorMessage = null
            }
        } catch (_: Exception) {
            screenshotBytes = null
            screenshotMimeType = null
            screenshotLabel = ""
            errorMessage = "Unable to read selected image. Please pick a PNG, JPG, or WEBP screenshot."
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!isSubmitting) {
                onDismiss()
            }
        },
        containerColor = DarkSurface,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Manual UPI Payment",
                        fontWeight = FontWeight.Black,
                        color = TextPrimary,
                        fontSize = 17.sp
                    )
                    Text(
                        text = if (isManualUpiAvailable) {
                            when (currentStep) {
                                1 -> "Step 1 of 3 • Select Balance"
                                2 -> "Step 2 of 3 • Scan or Download QR"
                                3 -> "Step 3 of 3 • Submit UTR & Screenshot"
                                else -> when {
                                    isDepositApproved -> "Deposit Success"
                                    isDepositRejected -> "Deposit Failed"
                                    else -> "Verifying Payment • 5 Min Timer"
                                }
                            }
                        } else {
                            "Secure UPI deposit"
                        },
                        fontSize = 11.sp,
                        color = when {
                            currentStep == 4 && isDepositApproved -> NeonGreen
                            currentStep == 4 && isDepositRejected -> CrimsonRed
                            currentStep == 4 -> AmberGold
                            else -> ElectricCyan
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
                IconButton(
                    onClick = {
                        if (!isSubmitting) {
                            onDismiss()
                        }
                    },
                    enabled = !isSubmitting,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Close",
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(dialogScrollState),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isLoadingConfig) {
                    Surface(
                        color = CardSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("manual_upi_loading_section")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = ElectricCyan,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = "Loading Manual UPI payment details...",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        }
                    }
                } else if (!isManualUpiAvailable) {
                    Surface(
                        color = CrimsonRed.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("payment_gateway_unavailable_section")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DoNotDisturbOn,
                                contentDescription = "Payment gateway unavailable",
                                tint = CrimsonRed,
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = if (paymentGatewayConfig.isUnavailable) "Deposits Unavailable" else "Manual UPI Unavailable",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Black,
                                color = TextPrimary
                            )
                            Text(
                                text = paymentGatewayConfig.errorMessage?.takeIf { it.isNotBlank() }
                                    ?: "Payment gateway is currently unavailable. Please try again later.",
                                fontSize = 12.sp,
                                color = TextSecondary,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                            OutlinedButton(
                                onClick = { onRefreshPaymentConfig() },
                                border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan),
                                modifier = Modifier.testTag("manual_upi_retry_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Retry loading Manual UPI settings",
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Retry", color = ElectricCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            if (effectiveManualUpi.supportEmail.isNotBlank()) {
                                Text(
                                    text = "Support: ${effectiveManualUpi.supportEmail}",
                                    fontSize = 11.sp,
                                    color = ElectricCyan,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("manual_upi_section"),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // 3-Step Progress Indicator Bar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                Triple(1, "1. Amount", NeonGreen),
                                Triple(2, "2. QR Code", ElectricCyan),
                                Triple(3, "3. Verify", AmberGold)
                            ).forEach { (stepNum, label, activeColor) ->
                                val isCurrent = currentStep == stepNum
                                val isDone = currentStep > stepNum
                                val borderColor = when {
                                    isCurrent -> activeColor.copy(alpha = 0.8f)
                                    isDone -> NeonGreen.copy(alpha = 0.55f)
                                    else -> CardBorder
                                }
                                val bgColor = when {
                                    isCurrent -> activeColor.copy(alpha = 0.16f)
                                    isDone -> NeonGreen.copy(alpha = 0.10f)
                                    else -> CardSurface
                                }
                                Surface(
                                    color = bgColor,
                                    shape = RoundedCornerShape(8.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        if (isDone) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = "$label complete",
                                                tint = NeonGreen,
                                                modifier = Modifier.size(11.dp)
                                            )
                                            Spacer(modifier = Modifier.width(3.dp))
                                        }
                                        Text(
                                            text = label,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Black,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = when {
                                                isCurrent -> activeColor
                                                isDone -> TextPrimary
                                                else -> TextMuted
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (currentStep == 1) {
                            // Step 1: Select / Enter Deposit Amount (Step 2 opens only after balance is selected)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("manual_upi_step1_section"),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "STEP 1 • SELECT OR ENTER AMOUNT",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Black,
                                    color = NeonGreen,
                                    letterSpacing = 0.8.sp
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    amountPresets.forEach { preset ->
                                        val selected = amountText == preset.toString()
                                        FilterChip(
                                            selected = selected,
                                            enabled = !isSubmitting,
                                            onClick = {
                                                amountText = preset.toString()
                                                errorMessage = null
                                                qrDownloadMessage = null
                                                currentStep = 2
                                            },
                                            label = { Text("₹$preset", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = NeonGreen,
                                                selectedLabelColor = ObsidianBg
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("manual_upi_preset_$preset")
                                        )
                                    }
                                }

                                OutlinedTextField(
                                    value = amountText,
                                    onValueChange = { raw ->
                                        amountText = raw.filter { it.isDigit() }.take(6)
                                        errorMessage = null
                                    },
                                    label = { Text("Deposit Amount (₹$minAmount – ₹$maxAmount)") },
                                    singleLine = true,
                                    enabled = !isSubmitting,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = NeonGreen,
                                        unfocusedBorderColor = CardBorder,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("manual_upi_amount_input")
                                )

                                Surface(
                                    color = ElectricCyan.copy(alpha = 0.08f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.25f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Tap a quick balance chip above or enter a custom amount and tap Continue to open the QR Code.",
                                        fontSize = 10.5.sp,
                                        color = TextSecondary,
                                        lineHeight = 14.sp,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }

                                if (errorMessage != null) {
                                    Text(
                                        text = errorMessage!!,
                                        color = CrimsonRed,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.testTag("manual_upi_error_text")
                                    )
                                }
                            }
                        } else if (currentStep == 2) {
                            // Step 2: ONLY dynamic amount-locked QR Code + Download QR Code button (auto-opens Step 3 on download)
                            val selectedAmount = amountText.trim().toIntOrNull() ?: 0
                            val dynamicUpiUri = remember(
                                effectiveManualUpi.upiId,
                                effectiveManualUpi.accountName,
                                effectiveManualUpi.merchantName,
                                selectedAmount
                            ) {
                                if (effectiveManualUpi.upiId.isNotBlank() && selectedAmount > 0) {
                                    ManualUpiQrGenerator.buildUpiPaymentUri(
                                        upiId = effectiveManualUpi.upiId,
                                        payeeName = effectiveManualUpi.accountName
                                            .ifBlank { effectiveManualUpi.merchantName }
                                            .ifBlank { "Moin Battle" },
                                        amount = selectedAmount
                                    )
                                } else {
                                    null
                                }
                            }
                            val dynamicQrBitmap = remember(dynamicUpiUri) {
                                dynamicUpiUri?.let { uri ->
                                    ManualUpiQrGenerator.generateQrBitmap(uri, sizePx = 800)
                                }
                            }
                            val hasQrAvailable = dynamicQrBitmap != null || effectiveManualUpi.qrCodeUrl.isNotBlank()

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("manual_upi_step2_section"),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    color = CardSurface,
                                    shape = RoundedCornerShape(12.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("deposit_qr_card")
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Pay ₹${amountText.trim()}",
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Black,
                                                color = NeonGreen,
                                                modifier = Modifier.testTag("manual_upi_selected_amount_value")
                                            )
                                            OutlinedButton(
                                                onClick = {
                                                    if (!isDownloadingQr) {
                                                        errorMessage = null
                                                        currentStep = 1
                                                    }
                                                },
                                                enabled = !isDownloadingQr,
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.6f)),
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 32.dp)
                                                    .testTag("manual_upi_change_amount_btn")
                                            ) {
                                                Text("Change", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = NeonGreen)
                                            }
                                        }

                                        if (hasQrAvailable) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(Color.White)
                                                    .padding(12.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (dynamicQrBitmap != null) {
                                                    Image(
                                                        bitmap = dynamicQrBitmap.asImageBitmap(),
                                                        contentDescription = "Manual UPI QR Code for ₹$selectedAmount",
                                                        contentScale = ContentScale.Fit,
                                                        modifier = Modifier
                                                            .size(220.dp)
                                                            .testTag("manual_upi_qr_image")
                                                    )
                                                } else {
                                                    val qrImageData = remember(effectiveManualUpi.qrCodeUrl, qrRetryNonce) {
                                                        val raw = effectiveManualUpi.qrCodeUrl.trim()
                                                        if (raw.startsWith("data:image", ignoreCase = true) && raw.contains("base64,", ignoreCase = true)) {
                                                            try {
                                                                val base64Part = raw.substringAfter("base64,", "")
                                                                Base64.decode(base64Part, Base64.DEFAULT)
                                                            } catch (e: Exception) {
                                                                Log.e("MOIN_QR_IMAGE", "Failed to decode base64 QR data URI: ${e.message}")
                                                                raw
                                                            }
                                                        } else {
                                                            raw
                                                        }
                                                    }

                                                    SubcomposeAsyncImage(
                                                        model = ImageRequest.Builder(context)
                                                            .data(qrImageData)
                                                            .crossfade(true)
                                                            .setParameter("retry_nonce", qrRetryNonce, memoryCacheKey = null)
                                                            .listener(
                                                                onSuccess = { _, _ ->
                                                                    Log.i("MOIN_QR_IMAGE", "Manual UPI QR image rendered successfully")
                                                                },
                                                                onError = { _, result ->
                                                                    Log.e(
                                                                        "MOIN_QR_IMAGE",
                                                                        "Manual UPI QR image failed to load: ${result.throwable.message}"
                                                                    )
                                                                }
                                                            )
                                                            .build(),
                                                        contentDescription = "Manual UPI QR Code",
                                                        contentScale = ContentScale.Fit,
                                                        modifier = Modifier
                                                            .size(220.dp)
                                                            .testTag("manual_upi_qr_image"),
                                                        loading = {
                                                            Box(
                                                                modifier = Modifier.fillMaxSize(),
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                CircularProgressIndicator(
                                                                    color = ObsidianBg,
                                                                    strokeWidth = 2.dp,
                                                                    modifier = Modifier.size(30.dp)
                                                                )
                                                            }
                                                        },
                                                        error = {
                                                            Column(
                                                                modifier = Modifier
                                                                    .fillMaxSize()
                                                                    .padding(8.dp),
                                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                                verticalArrangement = Arrangement.Center
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Default.QrCode2,
                                                                    contentDescription = "QR load error",
                                                                    tint = CrimsonRed,
                                                                    modifier = Modifier.size(34.dp)
                                                                )
                                                                Spacer(modifier = Modifier.height(6.dp))
                                                                Text(
                                                                    text = "Unable to load QR image",
                                                                    fontSize = 11.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = ObsidianBg
                                                                )
                                                                Spacer(modifier = Modifier.height(6.dp))
                                                                OutlinedButton(
                                                                    onClick = {
                                                                        qrRetryNonce += 1
                                                                        onRefreshPaymentConfig()
                                                                    },
                                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                    modifier = Modifier.testTag("manual_upi_qr_retry_btn")
                                                                ) {
                                                                    Text("Retry QR", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                                }
                                                            }
                                                        }
                                                    )
                                                }
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    if (isDownloadingQr) return@OutlinedButton
                                                    isDownloadingQr = true
                                                    qrDownloadMessage = null
                                                    coroutineScope.launch {
                                                        val saveResult = if (dynamicQrBitmap != null) {
                                                            ManualUpiQrGenerator.saveBitmapToGallery(
                                                                context = context,
                                                                bitmap = dynamicQrBitmap,
                                                                amount = selectedAmount
                                                            )
                                                        } else {
                                                            saveQrCodeToGallery(
                                                                context = context,
                                                                qrSource = effectiveManualUpi.qrCodeUrl,
                                                                amount = selectedAmount
                                                            )
                                                        }
                                                        isDownloadingQr = false
                                                        saveResult.fold(
                                                            onSuccess = {
                                                                qrDownloadMessage = "₹$selectedAmount QR Code saved to Gallery!"
                                                                errorMessage = null
                                                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                                                    Toast.makeText(
                                                                        context,
                                                                        "₹$selectedAmount QR Code downloaded to Gallery!",
                                                                        Toast.LENGTH_SHORT
                                                                    ).show()
                                                                }
                                                                currentStep = 3
                                                            },
                                                            onFailure = { err ->
                                                                Log.e("MOIN_QR_IMAGE", "QR download failed: ${err.message}")
                                                                qrDownloadMessage = "Unable to download QR. Please try again."
                                                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                                                    Toast.makeText(
                                                                        context,
                                                                        "Unable to download QR. Please try again.",
                                                                        Toast.LENGTH_SHORT
                                                                    ).show()
                                                                }
                                                            }
                                                        )
                                                    }
                                                },
                                                enabled = !isDownloadingQr,
                                                shape = RoundedCornerShape(10.dp),
                                                border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.75f)),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(48.dp)
                                                    .testTag("manual_upi_download_qr_btn")
                                            ) {
                                                if (isDownloadingQr) {
                                                    CircularProgressIndicator(
                                                        color = ElectricCyan,
                                                        strokeWidth = 2.dp,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text(
                                                        text = "Downloading QR...",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = ElectricCyan
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = Icons.Default.Download,
                                                        contentDescription = "Download QR Code",
                                                        tint = ElectricCyan,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text(
                                                        text = "Download ₹$selectedAmount QR Code",
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.Black,
                                                        color = ElectricCyan
                                                    )
                                                }
                                            }

                                            if (qrDownloadMessage != null) {
                                                val isOk = qrDownloadMessage!!.contains("saved", ignoreCase = true)
                                                Text(
                                                    text = qrDownloadMessage!!,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (isOk) NeonGreen else CrimsonRed,
                                                    modifier = Modifier.testTag("manual_upi_qr_download_status")
                                                )
                                            }
                                        } else {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 16.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.QrCode2,
                                                    contentDescription = "QR unavailable",
                                                    tint = TextMuted,
                                                    modifier = Modifier.size(40.dp)
                                                )
                                                Text(
                                                    text = "QR Code is not configured by Admin yet.",
                                                    fontSize = 12.sp,
                                                    color = TextSecondary,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                                )
                                                OutlinedButton(
                                                    onClick = { onRefreshPaymentConfig() },
                                                    border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan),
                                                    modifier = Modifier.testTag("manual_upi_qr_retry_btn")
                                                ) {
                                                    Text("Retry", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ElectricCyan)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (currentStep == 3) {
                            // Step 3: Enter UTR / Transaction ID & Upload Payment Screenshot
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("manual_upi_step3_section"),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    color = NeonGreen.copy(alpha = 0.10f),
                                    shape = RoundedCornerShape(10.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("manual_upi_selected_amount_banner")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text(
                                                text = "SELECTED DEPOSIT AMOUNT",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = TextSecondary,
                                                letterSpacing = 0.6.sp
                                            )
                                            Text(
                                                text = "₹${amountText.trim()}",
                                                fontSize = 18.sp,
                                                fontWeight = FontWeight.Black,
                                                color = NeonGreen,
                                                modifier = Modifier.testTag("manual_upi_selected_amount_value")
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                if (!isSubmitting) {
                                                    errorMessage = null
                                                    currentStep = 1
                                                }
                                            },
                                            enabled = !isSubmitting,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.6f)),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 36.dp)
                                                .testTag("manual_upi_change_amount_btn")
                                        ) {
                                            Text("Change", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = NeonGreen)
                                        }
                                    }
                                }

                                if (qrDownloadMessage != null && qrDownloadMessage!!.contains("saved", ignoreCase = true)) {
                                    Surface(
                                        color = ElectricCyan.copy(alpha = 0.10f),
                                        shape = RoundedCornerShape(8.dp),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("manual_upi_qr_download_status")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = "QR saved",
                                                tint = NeonGreen,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Text(
                                                text = qrDownloadMessage!!,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = ElectricCyan
                                            )
                                        }
                                    }
                                }

                                // Enter 12-Digit Numeric UTR / Transaction ID
                                Text(
                                    text = "ENTER 12-DIGIT UTR NUMBER",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Black,
                                    color = AmberGold,
                                    letterSpacing = 0.8.sp
                                )

                                OutlinedTextField(
                                    value = utrText,
                                    onValueChange = { raw ->
                                        utrText = raw.filter { it.isDigit() }.take(DepositConfig.UTR_EXACT_DIGITS)
                                        errorMessage = null
                                    },
                                    label = { Text("12-Digit UTR Number") },
                                    placeholder = { Text("e.g. 429182736455") },
                                    supportingText = {
                                        Text(
                                            text = "Only 12 digits allowed (${utrText.length}/${DepositConfig.UTR_EXACT_DIGITS})",
                                            fontSize = 10.5.sp,
                                            color = if (utrText.length == DepositConfig.UTR_EXACT_DIGITS) NeonGreen else TextMuted
                                        )
                                    },
                                    singleLine = true,
                                    enabled = !isSubmitting,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = AmberGold,
                                        unfocusedBorderColor = CardBorder,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("manual_upi_utr_input")
                                )

                                // Upload Payment Screenshot (PNG, JPG/JPEG, WEBP only)
                                Text(
                                    text = "UPLOAD PAYMENT SCREENSHOT",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Black,
                                    color = NeonGreen,
                                    letterSpacing = 0.8.sp
                                )

                                OutlinedButton(
                                    onClick = {
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    enabled = !isSubmitting,
                                    shape = RoundedCornerShape(10.dp),
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        if (screenshotBytes != null) NeonGreen else CardBorder
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("manual_upi_upload_screenshot_btn")
                                ) {
                                    Icon(
                                        imageVector = if (screenshotBytes != null) Icons.Default.CheckCircle else Icons.Default.CloudUpload,
                                        contentDescription = "Upload payment screenshot",
                                        tint = if (screenshotBytes != null) NeonGreen else ElectricCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (screenshotBytes != null) "Change Payment Screenshot" else "Upload Payment Screenshot",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (screenshotBytes != null) NeonGreen else TextPrimary
                                    )
                                }

                                if (screenshotLabel.isNotBlank()) {
                                    Text(
                                        text = screenshotLabel,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = NeonGreen,
                                        modifier = Modifier.testTag("manual_upi_screenshot_status")
                                    )
                                } else {
                                    Text(
                                        text = "Accepted formats: PNG, JPG/JPEG, WEBP (max 5 MB).",
                                        fontSize = 10.sp,
                                        color = TextMuted
                                    )
                                }

                                Surface(
                                    color = AmberGold.copy(alpha = 0.08f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, AmberGold.copy(alpha = 0.3f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Your deposit will be marked PENDING and credited to your wallet only after Admin verification.",
                                        fontSize = 10.5.sp,
                                        color = AmberGold,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }

                                if (isSubmitting) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            color = NeonGreen,
                                            strokeWidth = 2.dp
                                        )
                                        Text(
                                            text = "Uploading screenshot & submitting deposit...",
                                            color = TextSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                }

                                if (errorMessage != null) {
                                    Text(
                                        text = errorMessage!!,
                                        color = CrimsonRed,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.testTag("manual_upi_error_text")
                                    )
                                }
                            }
                        } else {
                            // Step 4: Live 5-Minute Verification Countdown + Instant Deposit Success / Deposit Failed
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("manual_upi_step4_section"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                when {
                                    isDepositApproved -> {
                                        Surface(
                                            color = NeonGreen.copy(alpha = 0.12f),
                                            shape = RoundedCornerShape(14.dp),
                                            border = androidx.compose.foundation.BorderStroke(1.2.dp, NeonGreen.copy(alpha = 0.65f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("deposit_status_success_card")
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(18.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(64.dp)
                                                        .clip(CircleShape)
                                                        .background(NeonGreen.copy(alpha = 0.18f))
                                                        .border(2.dp, NeonGreen, CircleShape),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.CheckCircle,
                                                        contentDescription = "Deposit Success",
                                                        tint = NeonGreen,
                                                        modifier = Modifier.size(40.dp)
                                                    )
                                                }
                                                Text(
                                                    text = "Deposit Success",
                                                    fontSize = 20.sp,
                                                    fontWeight = FontWeight.Black,
                                                    color = NeonGreen
                                                )
                                                Text(
                                                    text = "₹$submittedDepositAmount has been added to your wallet!",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = TextPrimary,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                                )
                                                Surface(
                                                    color = ObsidianBg,
                                                    shape = RoundedCornerShape(8.dp),
                                                    border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.35f))
                                                ) {
                                                    Text(
                                                        text = "UTR: $submittedDepositUtr",
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = TextSecondary,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    isDepositRejected -> {
                                        val rejectionReason = trackedDeposit?.effectiveAdminRemark?.takeIf { it.isNotBlank() }
                                            ?: "Your deposit request was rejected by Admin."
                                        Surface(
                                            color = CrimsonRed.copy(alpha = 0.12f),
                                            shape = RoundedCornerShape(14.dp),
                                            border = androidx.compose.foundation.BorderStroke(1.2.dp, CrimsonRed.copy(alpha = 0.65f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("deposit_status_failed_card")
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(18.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(64.dp)
                                                        .clip(CircleShape)
                                                        .background(CrimsonRed.copy(alpha = 0.18f))
                                                        .border(2.dp, CrimsonRed, CircleShape),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Cancel,
                                                        contentDescription = "Deposit Failed",
                                                        tint = CrimsonRed,
                                                        modifier = Modifier.size(40.dp)
                                                    )
                                                }
                                                Text(
                                                    text = "Deposit Failed",
                                                    fontSize = 20.sp,
                                                    fontWeight = FontWeight.Black,
                                                    color = CrimsonRed
                                                )
                                                Text(
                                                    text = rejectionReason,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = TextPrimary,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                                )
                                                Surface(
                                                    color = ObsidianBg,
                                                    shape = RoundedCornerShape(8.dp),
                                                    border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.35f))
                                                ) {
                                                    Text(
                                                        text = "₹$submittedDepositAmount • UTR: $submittedDepositUtr",
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = TextSecondary,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    else -> {
                                        val mins = remainingCountdownSecs / 60L
                                        val secs = remainingCountdownSecs % 60L
                                        val formattedTimer = String.format(Locale.US, "%02d:%02d", mins, secs)
                                        val progressFraction = (remainingCountdownSecs.toFloat() /
                                            DepositConfig.VERIFICATION_TIMEOUT_SECONDS.toFloat()).coerceIn(0f, 1f)

                                        Surface(
                                            color = CardSurface,
                                            shape = RoundedCornerShape(14.dp),
                                            border = androidx.compose.foundation.BorderStroke(1.2.dp, AmberGold.copy(alpha = 0.55f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("deposit_verification_countdown_card")
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(18.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier.size(116.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    CircularProgressIndicator(
                                                        progress = { progressFraction },
                                                        color = if (remainingCountdownSecs > 0L) AmberGold else ElectricCyan,
                                                        trackColor = ObsidianBg,
                                                        strokeWidth = 7.dp,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                        Text(
                                                            text = formattedTimer,
                                                            fontSize = 24.sp,
                                                            fontWeight = FontWeight.Black,
                                                            color = if (remainingCountdownSecs > 0L) AmberGold else ElectricCyan,
                                                            modifier = Modifier.testTag("deposit_countdown_timer")
                                                        )
                                                        Text(
                                                            text = if (remainingCountdownSecs > 0L) "MIN LEFT" else "REVIEW",
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = TextMuted,
                                                            letterSpacing = 0.8.sp
                                                        )
                                                    }
                                                }

                                                Text(
                                                    text = if (remainingCountdownSecs > 0L) {
                                                        "Waiting for Admin Approval"
                                                    } else {
                                                        "Verification Under Review"
                                                    },
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.Black,
                                                    color = TextPrimary
                                                )

                                                Surface(
                                                    color = ObsidianBg,
                                                    shape = RoundedCornerShape(10.dp),
                                                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(10.dp),
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Text(
                                                            text = "Amount: ₹$submittedDepositAmount",
                                                            fontSize = 14.sp,
                                                            fontWeight = FontWeight.Black,
                                                            color = NeonGreen
                                                        )
                                                        Text(
                                                            text = "UTR: $submittedDepositUtr",
                                                            fontSize = 11.5.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = TextSecondary
                                                        )
                                                    }
                                                }

                                                Text(
                                                    text = if (remainingCountdownSecs > 0L) {
                                                        "Jaise hi Admin approve ya reject karega, timer turant band hokar status update ho jayega."
                                                    } else {
                                                        "Admin is still verifying your payment. Your status will update automatically."
                                                    },
                                                    fontSize = 11.sp,
                                                    color = TextSecondary,
                                                    lineHeight = 15.sp,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                                )
                                            }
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
            if (isLoadingConfig || !isManualUpiAvailable) {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = CardSurface, contentColor = TextPrimary),
                    modifier = Modifier.testTag("payment_gateway_unavailable_close_btn")
                ) {
                    Text("Close", fontWeight = FontWeight.Bold)
                }
            } else if (currentStep == 1) {
                Button(
                    onClick = {
                        val parsedAmount = amountText.trim().toIntOrNull()
                        if (parsedAmount == null || parsedAmount < minAmount || parsedAmount > maxAmount) {
                            errorMessage = "Enter an amount between ₹$minAmount and ₹$maxAmount."
                            return@Button
                        }
                        errorMessage = null
                        qrDownloadMessage = null
                        currentStep = 2
                    },
                    enabled = !isSubmitting,
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                    modifier = Modifier.testTag("manual_upi_continue_btn")
                ) {
                    Text(
                        text = if (amountText.trim().toIntOrNull() in minAmount..maxAmount) {
                            "Continue • ₹${amountText.trim()}"
                        } else {
                            "Continue to QR"
                        },
                        fontWeight = FontWeight.Black
                    )
                }
            } else if (currentStep == 2) {
                Button(
                    onClick = {
                        errorMessage = null
                        currentStep = 3
                    },
                    enabled = !isDownloadingQr,
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                    modifier = Modifier.testTag("manual_upi_next_to_utr_btn")
                ) {
                    Text(
                        text = "I Have Paid • Next",
                        fontWeight = FontWeight.Black
                    )
                }
            } else if (currentStep == 3) {
                Button(
                    onClick = {
                        if (isSubmitting) return@Button
                        val parsedAmount = amountText.trim().toIntOrNull()
                        if (parsedAmount == null || parsedAmount < minAmount || parsedAmount > maxAmount) {
                            errorMessage = "Enter an amount between ₹$minAmount and ₹$maxAmount."
                            currentStep = 1
                            return@Button
                        }
                        val cleanUtr = utrText.trim()
                        DepositConfig.validateUtr(cleanUtr)?.let { msg ->
                            errorMessage = msg
                            return@Button
                        }
                        val bytes = screenshotBytes
                        val screenshotCheck = ManualUpiScreenshotValidator.validate(bytes, screenshotMimeType)
                        if (!screenshotCheck.isValid || bytes == null) {
                            errorMessage = screenshotCheck.errorMessage
                                ?: "Please upload a valid PNG, JPG, or WEBP payment screenshot."
                            return@Button
                        }

                        errorMessage = null
                        isSubmitting = true
                        if (activeRequestId.isBlank()) {
                            activeRequestId = UUID.randomUUID().toString()
                        }
                        val requestIdForAttempt = activeRequestId
                        onSubmitManualUpiDeposit(
                            parsedAmount,
                            cleanUtr,
                            bytes,
                            screenshotCheck.normalizedMimeType,
                            requestIdForAttempt
                        ) { res ->
                            isSubmitting = false
                            res.fold(
                                onSuccess = {
                                    submittedDepositAmount = parsedAmount
                                    submittedDepositUtr = cleanUtr
                                    submittedRequestId = requestIdForAttempt
                                    submittedAtEpochMs = System.currentTimeMillis()
                                    remainingCountdownSecs = DepositConfig.VERIFICATION_TIMEOUT_SECONDS
                                    activeRequestId = ""
                                    currentStep = 4
                                },
                                onFailure = { err ->
                                    errorMessage = err.message ?: "Unable to submit deposit. Please try again."
                                }
                            )
                        }
                    },
                    enabled = !isSubmitting,
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                    modifier = Modifier.testTag("manual_upi_submit_btn")
                ) {
                    Text(
                        text = if (isSubmitting) "Submitting..." else "Submit Deposit Payment",
                        fontWeight = FontWeight.Black
                    )
                }
            } else {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when {
                            isDepositApproved -> NeonGreen
                            isDepositRejected -> CrimsonRed
                            else -> CardSurface
                        },
                        contentColor = if (isDepositApproved) ObsidianBg else TextPrimary
                    ),
                    modifier = Modifier.testTag("manual_upi_done_btn")
                ) {
                    Text(
                        text = if (isDepositApproved) "Done" else "Close",
                        fontWeight = FontWeight.Black
                    )
                }
            }
        },
        dismissButton = {
            if (!isLoadingConfig && isManualUpiAvailable) {
                when (currentStep) {
                    1 -> {
                        TextButton(
                            onClick = {
                                if (!isSubmitting) onDismiss()
                            },
                            enabled = !isSubmitting
                        ) {
                            Text("Cancel", color = TextMuted)
                        }
                    }
                    2 -> {
                        TextButton(
                            onClick = {
                                if (!isDownloadingQr) {
                                    errorMessage = null
                                    currentStep = 1
                                }
                            },
                            enabled = !isDownloadingQr,
                            modifier = Modifier.testTag("manual_upi_back_btn")
                        ) {
                            Text("Back", color = TextSecondary, fontWeight = FontWeight.Bold)
                        }
                    }
                    3 -> {
                        TextButton(
                            onClick = {
                                if (!isSubmitting) {
                                    errorMessage = null
                                    currentStep = 2
                                }
                            },
                            enabled = !isSubmitting,
                            modifier = Modifier.testTag("manual_upi_back_btn")
                        ) {
                            Text("Back to QR", color = TextSecondary, fontWeight = FontWeight.Bold)
                        }
                    }
                    else -> Unit
                }
            }
        }
    )
}

@Composable
private fun LumoupiAddCashDialog(
    paymentGatewayConfig: PaymentGatewayConfig,
    appSettings: AppSettings,
    userDeposits: List<Deposit>,
    onRefreshPaymentConfig: () -> Unit,
    onDismiss: () -> Unit,
    onCreateLumoupiOrder: (
        amount: Int,
        clientRequestId: String,
        onResult: (Result<LumoupiOrderResponse>) -> Unit
    ) -> Unit,
    onCheckLumoupiStatus: (
        orderId: String,
        onResult: (Result<LumoupiStatusResponse>) -> Unit
    ) -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    LaunchedEffect(Unit) {
        onRefreshPaymentConfig()
    }

    val gatewayLabel = paymentGatewayConfig.activeGatewayDisplayName
    val gatewayInstructions = paymentGatewayConfig.activeInstructions
    val minAmount = paymentGatewayConfig.activeMinAmount
    val maxAmount = paymentGatewayConfig.activeMaxAmount
    val amountPresets = remember(minAmount, maxAmount) {
        listOf(50, 100, 200, 500)
            .filter { it in minAmount..maxAmount }
            .ifEmpty {
                listOf(minAmount, (minAmount * 2).coerceAtMost(maxAmount), maxAmount).distinct()
            }
            .take(4)
    }

    var amountText by remember { mutableStateOf("") }
    var isCreatingOrder by remember { mutableStateOf(false) }
    var isCheckingStatus by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var activeRequestId by remember { mutableStateOf("") }
    var activeOrder by remember { mutableStateOf<LumoupiOrderResponse?>(null) }
    var latestServerStatus by remember { mutableStateOf<LumoupiStatusResponse?>(null) }

    val trackedDeposit = remember(userDeposits, activeOrder?.orderId) {
        val ordId = activeOrder?.orderId.orEmpty()
        if (ordId.isBlank()) null
        else userDeposits.firstOrNull { dep ->
            dep.orderId == ordId || dep.id == ordId || dep.depositId == ordId
        }
    }

    val effectiveStatus: String = when {
        latestServerStatus?.isSuccess == true || trackedDeposit?.isApproved == true -> "SUCCESS"
        latestServerStatus?.isFailed == true || trackedDeposit?.isRejected == true -> "FAILED"
        activeOrder != null -> "PENDING"
        else -> ""
    }
    val effectiveUtr = latestServerStatus?.utr.orEmpty().ifBlank { trackedDeposit?.effectiveUtr.orEmpty() }
    val dialogScrollState = rememberScrollState()

    fun isTrustedPaymentHost(host: String): Boolean {
        val trustedSuffixes = listOf(
            "cloudfunctions.net",
            "a.run.app",
            "lumoupi.online",
            "payu.in",
            "razorpay.com",
            "cashfree.com"
        )
        return trustedSuffixes.any { suffix -> host == suffix || host.endsWith(".$suffix") }
    }

    fun launchSafeLumoupiPaymentUrl(url: String) {
        val cleanUrl = url.trim()
        val host = try { URL(cleanUrl).host.lowercase(Locale.US) } catch (_: Throwable) { "" }
        if (!cleanUrl.startsWith("https://", ignoreCase = true) || !isTrustedPaymentHost(host)) {
            errorMessage = "Invalid payment checkout link."
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(cleanUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
            infoMessage = "Tap Open Payment Page to open $gatewayLabel checkout in your browser."
        }
    }

    fun triggerStatusCheck() {
        val ord = activeOrder ?: return
        if (isCheckingStatus) return
        isCheckingStatus = true
        errorMessage = null
        onCheckLumoupiStatus(ord.orderId) { res ->
            isCheckingStatus = false
            res.fold(
                onSuccess = { statusResp ->
                    latestServerStatus = statusResp
                    infoMessage = statusResp.message.ifBlank {
                        when {
                            statusResp.isSuccess -> "Payment successful! Amount added to your Main Balance."
                            statusResp.isFailed -> "Payment failed. Wallet was not credited."
                            else -> "Payment is still pending confirmation."
                        }
                    }
                },
                onFailure = { err ->
                    errorMessage = err.message ?: "Unable to verify payment status right now."
                }
            )
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!isCreatingOrder && !isCheckingStatus) {
                onDismiss()
            }
        },
        containerColor = DarkSurface,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeOrder?.gatewayName?.ifBlank { gatewayLabel } ?: gatewayLabel,
                        fontWeight = FontWeight.Black,
                        color = TextPrimary,
                        fontSize = 17.sp
                    )
                    Text(
                        text = when (effectiveStatus) {
                            "SUCCESS" -> "Payment Successful"
                            "FAILED" -> "Payment Failed"
                            "PENDING" -> "Payment Pending • Verify Status"
                            else -> "Secure Online Deposit • Verified Server-Side"
                        },
                        fontSize = 11.sp,
                        color = when (effectiveStatus) {
                            "SUCCESS" -> NeonGreen
                            "FAILED" -> CrimsonRed
                            "PENDING" -> AmberGold
                            else -> ElectricCyan
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
                IconButton(
                    onClick = {
                        if (!isCreatingOrder && !isCheckingStatus) onDismiss()
                    },
                    enabled = !isCreatingOrder && !isCheckingStatus,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Close",
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(dialogScrollState)
                    .testTag("lumoupi_upi_section"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val order = activeOrder
                if (order == null) {
                    // Step 1: Enter Deposit Amount
                    Text(
                        text = "SELECT OR ENTER DEPOSIT AMOUNT",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Black,
                        color = NeonGreen,
                        letterSpacing = 0.8.sp
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        amountPresets.forEach { preset ->
                            val selected = amountText == preset.toString()
                            FilterChip(
                                selected = selected,
                                enabled = !isCreatingOrder,
                                onClick = {
                                    amountText = preset.toString()
                                    errorMessage = null
                                },
                                label = { Text("₹$preset", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = NeonGreen,
                                    selectedLabelColor = ObsidianBg
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("lumoupi_preset_$preset")
                            )
                        }
                    }

                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { raw ->
                            amountText = raw.filter { it.isDigit() }.take(6)
                            errorMessage = null
                        },
                        label = { Text("Deposit Amount (₹$minAmount – ₹$maxAmount)") },
                        singleLine = true,
                        enabled = !isCreatingOrder,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = NeonGreen,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lumoupi_amount_input")
                    )

                    Surface(
                        color = ElectricCyan.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = gatewayInstructions.ifBlank {
                                "Tap Add Money to open the official $gatewayLabel checkout page. Your Main Balance is credited automatically after server-side verification."
                            },
                            fontSize = 11.sp,
                            color = TextSecondary,
                            lineHeight = 15.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }

                    if (errorMessage != null) {
                        Text(
                            text = errorMessage!!,
                            color = CrimsonRed,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("lumoupi_error_text")
                        )
                    }
                } else {
                    // Step 2: Live Order Status (Pending / Successful / Failed)
                    val statusColor = when (effectiveStatus) {
                        "SUCCESS" -> NeonGreen
                        "FAILED" -> CrimsonRed
                        else -> AmberGold
                    }
                    val statusLabel = when (effectiveStatus) {
                        "SUCCESS" -> "Successful"
                        "FAILED" -> "Failed"
                        else -> "Pending"
                    }

                    Surface(
                        color = statusColor.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, statusColor.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lumoupi_order_status_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = when (effectiveStatus) {
                                    "SUCCESS" -> Icons.Default.CheckCircle
                                    "FAILED" -> Icons.Default.Cancel
                                    else -> Icons.Default.Schedule
                                },
                                contentDescription = "Lumoupi payment status: $statusLabel",
                                tint = statusColor,
                                modifier = Modifier.size(38.dp)
                            )
                            Text(
                                text = when (effectiveStatus) {
                                    "SUCCESS" -> "Deposit Successful!"
                                    "FAILED" -> "Payment Failed"
                                    else -> "Payment Pending"
                                },
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Black,
                                color = statusColor,
                                modifier = Modifier.testTag("lumoupi_status_title")
                            )
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = statusColor.copy(alpha = 0.18f),
                                border = androidx.compose.foundation.BorderStroke(1.dp, statusColor.copy(alpha = 0.6f))
                            ) {
                                Text(
                                    text = statusLabel.uppercase(Locale.US),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                    color = statusColor,
                                    modifier = Modifier
                                        .padding(horizontal = 10.dp, vertical = 3.dp)
                                        .testTag("lumoupi_status_badge")
                                )
                            }

                            Surface(
                                color = ObsidianBg,
                                shape = RoundedCornerShape(10.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "Amount: ₹${String.format(Locale.US, "%.2f", order.amount)}",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Black,
                                        color = NeonGreen
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Order ID: ${order.orderId}",
                                            fontSize = 11.sp,
                                            color = TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("lumoupi_order_id_text")
                                        )
                                        IconButton(
                                            onClick = {
                                                clipboardManager.setText(AnnotatedString(order.orderId))
                                                Toast.makeText(context, "Order ID copied", Toast.LENGTH_SHORT).show()
                                            },
                                            modifier = Modifier.size(24.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.ContentCopy,
                                                contentDescription = "Copy Order ID",
                                                tint = ElectricCyan,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "Gateway: ${order.gatewayName.ifBlank { gatewayLabel }}",
                                        fontSize = 11.sp,
                                        color = TextMuted
                                    )
                                    if (effectiveUtr.isNotBlank()) {
                                        Text(
                                            text = "Txn/UTR: $effectiveUtr",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = ElectricCyan
                                        )
                                    }
                                }
                            }

                            val messageToShow = infoMessage.orEmpty().ifBlank {
                                val gwLabel = order.gatewayName.ifBlank { gatewayLabel }
                                when (effectiveStatus) {
                                    "SUCCESS" -> "Amount has been credited to your Main Balance."
                                    "FAILED" -> "Payment was not completed. Your wallet was not credited."
                                    else -> "Complete payment on the $gwLabel checkout page, then tap Check Payment Status to verify."
                                }
                            }
                            Text(
                                text = messageToShow,
                                fontSize = 11.sp,
                                color = TextSecondary,
                                lineHeight = 15.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }

                    if (effectiveStatus == "PENDING") {
                        OutlinedButton(
                            onClick = { launchSafeLumoupiPaymentUrl(order.paymentUrl) },
                            enabled = !isCheckingStatus,
                            border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lumoupi_open_payment_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInNew,
                                contentDescription = "Open Payment Page",
                                tint = ElectricCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Open ${order.gatewayName.ifBlank { gatewayLabel }} Checkout",
                                color = ElectricCyan,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }

                    if (errorMessage != null) {
                        Text(
                            text = errorMessage!!,
                            color = CrimsonRed,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("lumoupi_error_text")
                        )
                    }
                }
            }
        },
        confirmButton = {
            val order = activeOrder
            if (order == null) {
                Button(
                    onClick = {
                        if (isCreatingOrder) return@Button
                        val parsedAmount = amountText.trim().toIntOrNull()
                        if (parsedAmount == null || parsedAmount < minAmount || parsedAmount > maxAmount) {
                            errorMessage = "Enter an amount between ₹$minAmount and ₹$maxAmount."
                            return@Button
                        }
                        errorMessage = null
                        infoMessage = null
                        isCreatingOrder = true
                        if (activeRequestId.isBlank()) {
                            activeRequestId = UUID.randomUUID().toString()
                        }
                        val reqId = activeRequestId
                        onCreateLumoupiOrder(parsedAmount, reqId) { res ->
                            isCreatingOrder = false
                            res.fold(
                                onSuccess = { createdOrder ->
                                    activeOrder = createdOrder
                                    latestServerStatus = null
                                    activeRequestId = ""
                                    launchSafeLumoupiPaymentUrl(createdOrder.paymentUrl)
                                },
                                onFailure = { err ->
                                    errorMessage = err.message ?: "Unable to start $gatewayLabel payment."
                                }
                            )
                        }
                    },
                    enabled = !isCreatingOrder,
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                    modifier = Modifier.testTag("lumoupi_add_money_btn")
                ) {
                    Text(
                        text = if (isCreatingOrder) "Creating..." else "Add Money",
                        fontWeight = FontWeight.Black
                    )
                }
            } else if (effectiveStatus == "PENDING") {
                Button(
                    onClick = { triggerStatusCheck() },
                    enabled = !isCheckingStatus,
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                    modifier = Modifier.testTag("lumoupi_check_status_btn")
                ) {
                    Text(
                        text = if (isCheckingStatus) "Checking..." else "Check Payment Status",
                        fontWeight = FontWeight.Black
                    )
                }
            } else {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (effectiveStatus == "SUCCESS") NeonGreen else CrimsonRed,
                        contentColor = if (effectiveStatus == "SUCCESS") ObsidianBg else TextPrimary
                    ),
                    modifier = Modifier.testTag("lumoupi_done_btn")
                ) {
                    Text(
                        text = if (effectiveStatus == "SUCCESS") "Done" else "Close",
                        fontWeight = FontWeight.Black
                    )
                }
            }
        },
        dismissButton = {
            if (activeOrder == null) {
                TextButton(
                    onClick = { if (!isCreatingOrder) onDismiss() },
                    enabled = !isCreatingOrder
                ) {
                    Text("Cancel", color = TextMuted)
                }
            } else if (effectiveStatus == "PENDING") {
                TextButton(
                    onClick = { if (!isCheckingStatus) onDismiss() },
                    enabled = !isCheckingStatus
                ) {
                    Text("Close", color = TextSecondary)
                }
            } else if (effectiveStatus == "FAILED") {
                TextButton(
                    onClick = {
                        activeOrder = null
                        latestServerStatus = null
                        errorMessage = null
                        infoMessage = null
                        activeRequestId = ""
                    }
                ) {
                    Text("Try Again", color = ElectricCyan, fontWeight = FontWeight.Bold)
                }
            }
        }
    )
}

/**
 * Downloads the Admin-uploaded Manual UPI QR image (HTTPS URL or data:image base64 URI)
 * and saves it to the device Gallery using zero-permission Scoped Storage (MediaStore on API 29+).
 */
private suspend fun saveQrCodeToGallery(
    context: Context,
    qrSource: String,
    amount: Int = 0
): Result<String> = withContext(Dispatchers.IO) {
    try {
        val raw = qrSource.trim()
        if (raw.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("QR image URL is empty."))
        }

        val imageBytes: ByteArray
        var detectedMimeType = "image/png"

        if (raw.startsWith("data:image", ignoreCase = true) && raw.contains("base64,", ignoreCase = true)) {
            val header = raw.substringBefore("base64,", "").lowercase(Locale.US)
            detectedMimeType = when {
                header.contains("jpeg") || header.contains("jpg") -> "image/jpeg"
                header.contains("webp") -> "image/webp"
                else -> "image/png"
            }
            val base64Part = raw.substringAfter("base64,", "")
            imageBytes = Base64.decode(base64Part, Base64.DEFAULT)
        } else {
            val connection = (URL(raw).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 15_000
                instanceFollowRedirects = true
            }
            try {
                val status = connection.responseCode
                if (status !in 200..299) {
                    return@withContext Result.failure(IllegalStateException("HTTP $status while fetching QR image."))
                }
                val contentType = connection.contentType?.lowercase(Locale.US).orEmpty()
                detectedMimeType = when {
                    contentType.contains("jpeg") || contentType.contains("jpg") -> "image/jpeg"
                    contentType.contains("webp") -> "image/webp"
                    else -> "image/png"
                }
                imageBytes = connection.inputStream.use { it.readBytes() }
            } finally {
                connection.disconnect()
            }
        }

        if (imageBytes.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Downloaded QR image is empty."))
        }

        val extension = when (detectedMimeType) {
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            else -> "png"
        }
        val amountTag = if (amount > 0) "Rs${amount}_" else ""
        val fileName = "MoinBattle_QR_${amountTag}${System.currentTimeMillis()}.$extension"

        ManualUpiQrGenerator.saveImageBytesToGallery(
            context = context,
            imageBytes = imageBytes,
            fileName = fileName,
            mimeType = detectedMimeType
        )
    } catch (e: Exception) {
        Result.failure(e)
    }
}

@Composable
fun WithdrawDialog(
    availableWinning: Double,
    minWithdrawal: Int,
    maxWithdrawal: Int = WithdrawalConfig.MAX_WITHDRAWAL_RUPEES,
    onDismiss: () -> Unit,
    onSubmit: (amount: Int, upiId: String, holderName: String, bankAcc: String, ifsc: String, clientRequestId: String, onResult: (Result<Unit>) -> Unit) -> Unit
) {
    var amountText by remember { mutableStateOf("") }
    var upiId by remember { mutableStateOf("") }
    var holderName by remember { mutableStateOf("") }
    var bankAcc by remember { mutableStateOf("") }
    var ifsc by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("UPI") } // UPI or BANK
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }
    var clientRequestId by remember { mutableStateOf(UUID.randomUUID().toString()) }

    val effectiveMaxWithdrawal = remember(maxWithdrawal) {
        WithdrawalConfig.effectiveMaxWithdrawalRupees(maxWithdrawal)
    }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        containerColor = DarkSurface,
        title = {
            Text("Withdraw Cash", fontWeight = FontWeight.Black, color = TextPrimary, fontSize = 18.sp)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = ObsidianBg,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Available to Withdraw:", fontSize = 12.sp, color = TextSecondary)
                        Text(
                            "₹${String.format(Locale.US, "%.2f", availableWinning)}",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = ElectricCyan
                        )
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = method == "UPI",
                        enabled = !isSubmitting,
                        onClick = {
                            method = "UPI"
                            clientRequestId = UUID.randomUUID().toString()
                            errorMessage = null
                        },
                        label = { Text("UPI Transfer") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricCyan,
                            selectedLabelColor = ObsidianBg
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = method == "BANK",
                        enabled = !isSubmitting,
                        onClick = {
                            method = "BANK"
                            clientRequestId = UUID.randomUUID().toString()
                            errorMessage = null
                        },
                        label = { Text("Bank Account") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricCyan,
                            selectedLabelColor = ObsidianBg
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = amountText,
                    onValueChange = {
                        amountText = it.filter { c -> c.isDigit() }.take(6)
                        clientRequestId = UUID.randomUUID().toString()
                        errorMessage = null
                    },
                    enabled = !isSubmitting,
                    label = { Text("Withdrawal Amount (₹)") },
                    placeholder = { Text("₹$minWithdrawal – ₹$effectiveMaxWithdrawal") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("withdrawal_amount_input")
                )

                if (method == "UPI") {
                    OutlinedTextField(
                        value = upiId,
                        onValueChange = {
                            upiId = it.trim()
                            clientRequestId = UUID.randomUUID().toString()
                            errorMessage = null
                        },
                        enabled = !isSubmitting,
                        label = { Text("UPI ID (VPA)") },
                        placeholder = { Text("e.g. mobile@upi or name@okaxis") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("withdrawal_upi_input")
                    )
                } else {
                    OutlinedTextField(
                        value = holderName,
                        onValueChange = {
                            holderName = it
                            clientRequestId = UUID.randomUUID().toString()
                            errorMessage = null
                        },
                        enabled = !isSubmitting,
                        label = { Text("Account Holder Name") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = bankAcc,
                        onValueChange = {
                            bankAcc = it.trim()
                            clientRequestId = UUID.randomUUID().toString()
                            errorMessage = null
                        },
                        enabled = !isSubmitting,
                        label = { Text("Bank Account Number") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = ifsc,
                        onValueChange = {
                            ifsc = it.trim().uppercase()
                            clientRequestId = UUID.randomUUID().toString()
                            errorMessage = null
                        },
                        enabled = !isSubmitting,
                        label = { Text("IFSC Code") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text(
                    text = "• Only Winnings balance can be withdrawn.\n• Allowed range: ₹$minWithdrawal to ₹$effectiveMaxWithdrawal per request.\n• Processed via IMPS / UPI within 2-4 hours.",
                    fontSize = 11.sp,
                    color = TextSecondary,
                    lineHeight = 15.sp
                )

                if (errorMessage != null) {
                    Text(text = errorMessage!!, color = CrimsonRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isSubmitting) return@Button
                    val amt = amountText.trim().toIntOrNull()
                    if (amt == null || amt < minWithdrawal) {
                        errorMessage = "Minimum withdrawal is ₹$minWithdrawal."
                    } else if (amt > effectiveMaxWithdrawal) {
                        errorMessage = "Maximum withdrawal per request is ₹$effectiveMaxWithdrawal."
                    } else if (amt > availableWinning) {
                        errorMessage = "Insufficient winning balance (Available: ₹${String.format(Locale.US, "%.2f", availableWinning)})."
                    } else if (method == "UPI" && (upiId.isBlank() || !upiId.contains("@"))) {
                        errorMessage = "Please enter a valid UPI ID (e.g. name@upi)."
                    } else if (method == "BANK" && (bankAcc.length < 6 || ifsc.length < 4 || holderName.isBlank())) {
                        errorMessage = "Please enter complete bank details (Holder Name, Account Number & IFSC Code)."
                    } else {
                        errorMessage = null
                        isSubmitting = true
                        onSubmit(
                            amt,
                            if (method == "UPI") upiId else "",
                            holderName,
                            if (method == "BANK") bankAcc else "",
                            if (method == "BANK") ifsc else "",
                            clientRequestId
                        ) { res ->
                            isSubmitting = false
                            if (res.isFailure) {
                                errorMessage = res.exceptionOrNull()?.message ?: "Withdrawal failed. Please try again."
                            }
                        }
                    }
                },
                enabled = !isSubmitting,
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBg),
                modifier = Modifier.testTag("submit_withdrawal_confirm_btn")
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = ObsidianBg, strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Processing...", fontWeight = FontWeight.Bold)
                } else {
                    Text("Request Cashout", fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = { if (!isSubmitting) onDismiss() },
                enabled = !isSubmitting
            ) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}
