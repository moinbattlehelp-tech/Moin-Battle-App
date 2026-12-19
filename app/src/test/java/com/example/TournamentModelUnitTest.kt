package com.example

import com.example.data.model.Tournament
import com.example.data.model.Wallet
import org.junit.Assert.*
import org.junit.Test

class TournamentModelUnitTest {
    @Test
    fun walletTotalBalance_calculatesAccurately() {
        val wallet = Wallet(
            userId = "user123",
            mainBalance = 250.0,
            bonusBalance = 25.0,
            winningBalance = 500.0
        )
        assertEquals(775.0, wallet.totalBalance, 0.001)
    }

    @Test
    fun walletSignupBonus_canPayEntryFee() {
        val signupWallet = Wallet(
            userId = "new_user_1",
            mainBalance = 0.0,
            bonusBalance = 25.0,
            winningBalance = 0.0
        )
        val entryFee = 10.0
        val totalAvailable = signupWallet.mainBalance + signupWallet.bonusBalance
        assertTrue("Available balance should cover entry fee", totalAvailable >= entryFee)

        val newMain: Double
        val newBonus: Double
        if (signupWallet.mainBalance >= entryFee) {
            newMain = signupWallet.mainBalance - entryFee
            newBonus = signupWallet.bonusBalance
        } else {
            val remaining = entryFee - signupWallet.mainBalance
            newMain = 0.0
            newBonus = (signupWallet.bonusBalance - remaining).coerceAtLeast(0.0)
        }

        assertEquals(0.0, newMain, 0.001)
        assertEquals(15.0, newBonus, 0.001)
        assertTrue("No negative balances", newMain >= 0.0 && newBonus >= 0.0)
    }

    @Test
    fun walletDeductions_prioritizesMainBalance() {
        val wallet = Wallet(
            userId = "user_2",
            mainBalance = 50.0,
            bonusBalance = 25.0,
            winningBalance = 100.0
        )
        val entryFee = 10.0

        val newMain: Double
        val newBonus: Double
        if (wallet.mainBalance >= entryFee) {
            newMain = wallet.mainBalance - entryFee
            newBonus = wallet.bonusBalance
        } else {
            val remaining = entryFee - wallet.mainBalance
            newMain = 0.0
            newBonus = (wallet.bonusBalance - remaining).coerceAtLeast(0.0)
        }

        assertEquals(40.0, newMain, 0.001)
        assertEquals(25.0, newBonus, 0.001)
    }

    @Test
    fun walletDeductions_preventsNegativeBalances() {
        val wallet = Wallet(
            userId = "user_3",
            mainBalance = 5.0,
            bonusBalance = 0.0,
            winningBalance = 0.0
        )
        val entryFee = 10.0
        val totalAvailable = wallet.mainBalance + wallet.bonusBalance
        assertFalse("Insufficient balance detected", totalAvailable >= entryFee)
    }

    @Test
    fun walletWinningBalance_canPayEntryFeeWhenMainIsZero() {
        val wallet = Wallet(
            userId = "user_winning_test",
            mainBalance = 0.0,
            bonusBalance = 17.0,
            winningBalance = 1234.0
        )
        val entryFee = 50.0
        val totalAvailable = wallet.mainBalance + wallet.winningBalance + wallet.bonusBalance
        assertTrue("Total available covers entry fee", totalAvailable >= entryFee)

        var remainingFee = entryFee
        var newMain = wallet.mainBalance
        var newWinning = wallet.winningBalance
        var newBonus = wallet.bonusBalance

        if (newMain > 0.0) {
            val deduct = minOf(newMain, remainingFee)
            newMain -= deduct
            remainingFee -= deduct
        }
        if (remainingFee > 0.0 && newWinning > 0.0) {
            val deduct = minOf(newWinning, remainingFee)
            newWinning -= deduct
            remainingFee -= deduct
        }
        if (remainingFee > 0.0 && newBonus > 0.0) {
            val deduct = minOf(newBonus, remainingFee)
            newBonus -= deduct
            remainingFee -= deduct
        }

        assertEquals(0.0, remainingFee, 0.001)
        assertEquals(0.0, newMain, 0.001)
        assertEquals(1184.0, newWinning, 0.001)
        assertEquals(17.0, newBonus, 0.001)
    }

    @Test
    fun walletUsableMainBalance_andDeductionMatchesUserSpec() {
        val wallet = Wallet(
            userId = "user_434",
            mainBalance = 0.0,
            bonusBalance = 10.0,
            winningBalance = 424.0
        )
        // Check display balances
        assertEquals(434.0, wallet.totalBalance, 0.001)
        assertEquals(434.0, wallet.displayMainBalance, 0.001)
        assertEquals(10.0, wallet.bonusBalance, 0.001)
        assertEquals(424.0, wallet.winningBalance, 0.001)

        // Tournament entry of ₹10
        val entryFee = 10.0
        var remainingFee = entryFee
        var newMain = wallet.mainBalance
        var newWinning = wallet.winningBalance
        var newBonus = wallet.bonusBalance

        if (newBonus > 0.0) {
            val deduct = minOf(newBonus, remainingFee)
            newBonus -= deduct
            remainingFee -= deduct
        }
        if (remainingFee > 0.0 && newMain > 0.0) {
            val deduct = minOf(newMain, remainingFee)
            newMain -= deduct
            remainingFee -= deduct
        }
        if (remainingFee > 0.0 && newWinning > 0.0) {
            val deduct = minOf(newWinning, remainingFee)
            newWinning -= deduct
            remainingFee -= deduct
        }

        val updatedWallet = wallet.copy(
            mainBalance = newMain,
            bonusBalance = newBonus,
            winningBalance = newWinning
        )

        assertEquals(0.0, remainingFee, 0.001)
        assertEquals(0.0, updatedWallet.mainBalance, 0.001)
        assertEquals(0.0, updatedWallet.bonusBalance, 0.001)
        assertEquals(424.0, updatedWallet.winningBalance, 0.001)
        assertEquals(424.0, updatedWallet.totalBalance, 0.001)
        assertEquals(424.0, updatedWallet.displayMainBalance, 0.001)
    }

    @Test
    fun tournamentSlots_calculateAvailableCorrectly() {
        val tournament = Tournament(
            id = "t1",
            title = "Solo Clash",
            totalSlots = 48,
            joinedSlots = 28
        )
        assertFalse(tournament.isFull)
        assertEquals(20, tournament.availableSlots)
    }

    @Test
    fun tournamentSlots_detectsFullState() {
        val fullTournament = Tournament(
            id = "t2",
            title = "Squad Finale",
            totalSlots = 12,
            joinedSlots = 12
        )
        assertTrue(fullTournament.isFull)
        assertEquals(0, fullTournament.availableSlots)
    }

    @Test
    fun freeFireMatchTypes_hasExactEightModes() {
        val types = com.example.data.model.TournamentCategories.MATCH_TYPES
        assertEquals(8, types.size)
        assertTrue(types.contains("BR Full Map Solo"))
        assertTrue(types.contains("BR Full Map Duos"))
        assertTrue(types.contains("BR Full Map Squads"))
        assertTrue(types.contains("CS 1vs1"))
        assertTrue(types.contains("CS 2vs2"))
        assertTrue(types.contains("CS 4vs4"))
        assertTrue(types.contains("Lone Wolf 1vs1"))
        assertTrue(types.contains("Lone Wolf 2vs2"))
    }

    @Test
    fun supportTicket_modelHoldsCorrectFields() {
        val ticket = com.example.data.model.SupportTicket(
            id = "ticket_1",
            userId = "user_456",
            userName = "ProGamer",
            userEmail = "gamer@example.com",
            category = "Withdrawal",
            subject = "Withdrawal pending",
            message = "Bank withdrawal pending since 2 hours",
            status = "OPEN"
        )
        assertEquals("OPEN", ticket.status)
        assertEquals("Withdrawal", ticket.category)
        assertTrue(ticket.adminReply.isBlank())
    }

    @Test
    fun withdrawalRejection_preservesReasonAndRefundsWinningBalance() {
        val initialWinning = 150.0
        val withdrawalAmount = 50.0
        val withdrawal = com.example.data.model.Withdrawal(
            id = "w_123",
            userId = "u_99",
            amount = withdrawalAmount,
            status = "pending"
        )
        val rejectReason = "Incorrect UPI ID"
        val updatedWithdrawal = withdrawal.copy(status = "rejected", rejectionReason = rejectReason)
        assertEquals("rejected", updatedWithdrawal.status)
        assertEquals(rejectReason, updatedWithdrawal.rejectionReason)

        // Winning balance is refunded
        val refundedWinning = initialWinning + withdrawalAmount
        assertEquals(200.0, refundedWinning, 0.001)

        val notif = com.example.data.model.InAppNotification(
            userId = withdrawal.userId,
            title = "Withdrawal Rejected",
            message = "Your withdrawal of ₹${withdrawal.amount.toInt()} was rejected. Reason: $rejectReason. The amount has been refunded to your Winning Balance.",
            type = "WALLET",
            targetScreen = "wallet"
        )
        assertTrue(notif.message.contains(rejectReason))
        assertEquals("wallet", notif.targetScreen)
    }

    @Test
    fun withdrawalAcceptance_setsSuccessAndRef() {
        val withdrawal = com.example.data.model.Withdrawal(
            id = "w_456",
            userId = "u_101",
            amount = 100.0,
            status = "pending"
        )
        val utr = "IMPS-987654"
        val approvedWithdrawal = withdrawal.copy(status = "success", paymentReference = utr)
        assertEquals("success", approvedWithdrawal.status)
        assertEquals(utr, approvedWithdrawal.paymentReference)

        val notif = com.example.data.model.InAppNotification(
            userId = withdrawal.userId,
            title = "Withdrawal Successful!",
            message = "Your withdrawal of ₹100.00 has been approved and paid! (Ref: $utr).",
            type = "WALLET",
            targetScreen = "wallet"
        )
        assertTrue(notif.message.contains(utr))
    }

    @Test
    fun inAppNotification_liveMatchFormatForJoinedUsers() {
        val tId = "tournament_alpha"
        val notif = com.example.data.model.InAppNotification(
            userId = "joined_user_7",
            title = "Your match is now LIVE!",
            message = "Your match is now LIVE! Tap to view Room ID & Password.",
            type = "MATCH",
            targetScreen = "my_matches",
            targetId = tId
        )
        assertEquals("Your match is now LIVE!", notif.title)
        assertEquals("Your match is now LIVE! Tap to view Room ID & Password.", notif.message)
        assertEquals("MATCH", notif.type)
        assertEquals("my_matches", notif.targetScreen)
        assertEquals(tId, notif.targetId)
    }

    @Test
    fun withdrawalRefundTransaction_hasCorrectTypeStatusAndDetails() {
        val refundReason = "Invalid Bank Account or IFSC"
        val normalized = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "w_999_refund",
            userId = "user_abc",
            rawType = "refund",
            rawCategory = "withdrawal_refund",
            rawAmount = -100.0, // Even if stored negative, refund is normalized to positive
            rawBalanceType = "main",
            rawTitle = "Withdrawal Refund",
            rawDescription = "Refund for rejected withdrawal",
            rawRejectionReason = refundReason,
            rawStatus = "success",
            rawOrderId = "REF-W_999",
            rawWithdrawalId = "w_999",
            updatedBalance = 434.0,
            createdAt = com.google.firebase.Timestamp(1700000100L, 0)
        )

        assertEquals("WITHDRAWAL_REFUND", normalized.type)
        assertEquals("Withdrawal Refund", normalized.title)
        assertEquals(100.0, normalized.amount, 0.001)
        assertEquals("SUCCESS", normalized.status)
        assertEquals("Refund for rejected withdrawal", normalized.description)
        assertEquals(refundReason, normalized.rejectionReason)
        assertEquals("w_999", normalized.withdrawalId)
    }

    @Test
    fun reconcileTransactionsWithWithdrawals_updatesFailedWithdrawalInPlaceWithoutCreatingDuplicateRefund() {
        val userId = "user_test_1"
        val originalTx = com.example.data.model.WalletTransaction(
            id = "withdrawal_w_101",
            userId = userId,
            type = "WITHDRAWAL",
            amount = 100.0,
            balanceType = "WINNING",
            title = "Withdrawal to UPI",
            description = "UPI: user@upi",
            status = "PENDING",
            orderId = "WD-000101",
            withdrawalId = "w_101",
            createdAt = com.google.firebase.Timestamp(1700000000L, 0)
        )
        // Admin rejects/fails the withdrawal in `withdrawals` collection
        val failedWithdrawal = com.example.data.model.Withdrawal(
            id = "w_101",
            userId = userId,
            amount = 100.0,
            upiId = "user@upi",
            payoutMethod = "UPI",
            referenceId = "WD-000101",
            transactionId = "withdrawal_w_101",
            status = "FAILED",
            rejectionReason = "Incorrect UPI ID",
            createdAt = com.google.firebase.Timestamp(1700000000L, 0),
            updatedAt = com.google.firebase.Timestamp(1700000060L, 0)
        )

        val reconciled = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(originalTx),
            withdrawals = listOf(failedWithdrawal)
        )

        // Strictly ONE transaction must exist for the withdrawal (never create a duplicate refund tx)
        assertEquals(1, reconciled.size)

        val updatedWithdrawalTx = reconciled[0]
        assertEquals("withdrawal_w_101", updatedWithdrawalTx.id)
        assertEquals("WITHDRAWAL", updatedWithdrawalTx.type)
        assertEquals("Withdrawal to UPI", updatedWithdrawalTx.title)
        assertEquals(100.0, updatedWithdrawalTx.amount, 0.001)
        assertEquals("UPI: user@upi", updatedWithdrawalTx.description)
        assertEquals("WD-000101", updatedWithdrawalTx.orderId)
        assertEquals("REJECTED", updatedWithdrawalTx.status)
        assertEquals("Incorrect UPI ID", updatedWithdrawalTx.rejectionReason)
        assertEquals(com.google.firebase.Timestamp(1700000000L, 0), updatedWithdrawalTx.createdAt)
    }

    @Test
    fun reconcileTransactionsWithWithdrawals_suppressesLegacyRefundDocAndSupportsAllFourStatuses() {
        val userId = "user_test_2"
        val originalTx = com.example.data.model.WalletTransaction(
            id = "withdrawal_w_202",
            userId = userId,
            type = "WITHDRAWAL",
            amount = 100.0,
            balanceType = "WINNING",
            title = "Withdrawal to UPI",
            description = "UPI: user@upi",
            status = "PENDING",
            orderId = "WD-000202",
            withdrawalId = "w_202",
            createdAt = com.google.firebase.Timestamp(1700000000L, 0)
        )
        // Legacy separate refund document in `transactions` from before the fix
        val legacyRefundDoc = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "w_202_refund",
            userId = userId,
            rawType = "refund",
            rawCategory = "withdrawal_refund",
            rawAmount = 100.0,
            rawBalanceType = "winning",
            rawTitle = "Withdrawal Refund",
            rawDescription = "Refund for rejected withdrawal",
            rawRejectionReason = "Invalid UPI",
            rawStatus = "success",
            rawOrderId = "",
            rawWithdrawalId = "w_202",
            updatedBalance = 0.0,
            createdAt = com.google.firebase.Timestamp(1700000050L, 0)
        )
        val rejectedWithdrawal = com.example.data.model.Withdrawal(
            id = "w_202",
            userId = userId,
            amount = 100.0,
            upiId = "user@upi",
            payoutMethod = "UPI",
            status = "rejected",
            rejectionReason = "Invalid UPI",
            transactionId = "withdrawal_w_202",
            createdAt = com.google.firebase.Timestamp(1700000000L, 0),
            updatedAt = com.google.firebase.Timestamp(1700000050L, 0)
        )

        val reconciled = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(originalTx, legacyRefundDoc),
            withdrawals = listOf(rejectedWithdrawal)
        )

        // Must collapse into 1 single WITHDRAWAL entry with REJECTED status (no duplicate refund entry)
        assertEquals(1, reconciled.size)
        assertEquals("WITHDRAWAL", reconciled[0].type)
        assertEquals("REJECTED", reconciled[0].status)
        assertEquals("Invalid UPI", reconciled[0].rejectionReason)
        assertEquals("withdrawal_w_202", reconciled[0].id)

        // Verify PROCESSING status is preserved distinctly from PENDING
        val processingWithdrawal = rejectedWithdrawal.copy(id = "w_203", status = "PROCESSING", transactionId = "withdrawal_w_203")
        val processingTx = originalTx.copy(id = "withdrawal_w_203", withdrawalId = "w_203", status = "PENDING")
        val reconciledProcessing = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(processingTx),
            withdrawals = listOf(processingWithdrawal)
        )
        assertEquals(1, reconciledProcessing.size)
        assertEquals("PROCESSING", reconciledProcessing[0].status)
        assertEquals("PENDING", com.example.data.model.WithdrawalStatus.normalize("pending"))
        assertEquals("PROCESSING", com.example.data.model.WithdrawalStatus.normalize("processing"))
        assertEquals("SUCCESS", com.example.data.model.WithdrawalStatus.normalize("paid"))
        assertEquals("REJECTED", com.example.data.model.WithdrawalStatus.normalize("rejected"))
    }

    @Test
    fun deterministicNotificationId_formatIsUserIdMatchIdType() {
        val userId = "user_42"
        val tournamentId = "match_77"
        val eventType = "LIVE"
        val deterministicId = "${userId}_${tournamentId}_${eventType}"
        assertEquals("user_42_match_77_LIVE", deterministicId)

        val startingId = "${userId}_${tournamentId}_STARTING"
        val resultId = "${userId}_${tournamentId}_RESULT"
        assertNotEquals(deterministicId, startingId)
        assertNotEquals(deterministicId, resultId)
    }

    @Test
    fun tournamentParticipantRanking_ranksAccuratelyByPrizeAndKills() {
        val playerA = com.example.data.model.TournamentParticipantScore(
            userId = "user_a",
            ffName = "SniperKing",
            rank = 2,
            kills = 4,
            prizeWon = 150.0
        )
        val playerB = com.example.data.model.TournamentParticipantScore(
            userId = "user_b",
            ffName = "BooyahMaster",
            rank = 1,
            kills = 5,
            prizeWon = 300.0,
            isBooyah = true
        )
        val playerC = com.example.data.model.TournamentParticipantScore(
            userId = "user_c",
            ffName = "RushHero",
            rank = 3,
            kills = 6,
            prizeWon = 100.0
        )

        val unrankedList = listOf(playerA, playerB, playerC)
        val sortedByOutcome = unrankedList.sortedWith(
            compareByDescending<com.example.data.model.TournamentParticipantScore> { it.prizeWon }
                .thenByDescending { it.kills }
        ).mapIndexed { idx, p -> p.copy(rank = idx + 1) }

        // Player B should be #1 with ₹300 prize
        assertEquals("user_b", sortedByOutcome[0].userId)
        assertEquals(1, sortedByOutcome[0].rank)
        assertEquals(300.0, sortedByOutcome[0].prizeWon, 0.001)

        // Player A should be #2 with ₹150 prize
        assertEquals("user_a", sortedByOutcome[1].userId)
        assertEquals(2, sortedByOutcome[1].rank)

        // Player C should be #3 with ₹100 prize & 6 kills
        assertEquals("user_c", sortedByOutcome[2].userId)
        assertEquals(3, sortedByOutcome[2].rank)
        assertEquals(6, sortedByOutcome[2].kills)
    }

    @Test
    fun multiUserSlotSelection_secondUserGetsNextAvailableSlot() {
        val slot1Occupant = com.example.data.model.MatchSlotOccupant(
            slotNumber = 1,
            userId = "user_1",
            ingameName = "MoinGaming"
        )
        val match = Tournament(
            id = "cs_1v1_match",
            title = "Clash Squad 1vs1 ~ Match #1",
            category = "Clash Squad 1vs1",
            totalSlots = 2,
            joinedSlots = 1,
            occupiedSlots = mapOf("1" to slot1Occupant)
        )

        assertTrue(match.isSlotOccupied(1))
        assertFalse(match.isSlotOccupied(2))
        assertFalse(match.isFull)
        val nextFreeSlot = (1..match.effectiveTotalSlots).firstOrNull { !match.isSlotOccupied(it) }
        assertEquals(2, nextFreeSlot)
    }

    @Test
    fun walletBalance84WithWinning34AndBonus0_isSufficientFor50Match() {
        val wallet = Wallet(
            userId = "user_84",
            mainBalance = 50.0,
            bonusBalance = 0.0,
            winningBalance = 34.0
        )
        assertEquals(84.0, wallet.totalBalance, 0.001)
        assertEquals(84.0, wallet.displayMainBalance, 0.001)
        assertTrue(wallet.totalBalance >= 50.0)
    }

    @Test
    fun manualUpiSettings_hasCorrectConfiguredDefaults() {
        val settings = com.example.data.model.ManualUpiSettings()
        assertEquals("", settings.upiId)
        assertEquals("", settings.merchantName)
        assertFalse(settings.isConfigured)
        assertEquals(50, settings.minimumAmount)
        assertEquals(50000, settings.maximumAmount)
        assertTrue(settings.enabled)
        assertTrue(settings.instructions.contains("UTR"))
    }

    @Test
    fun depositModel_hasRequiredSecurityAndStatusFields() {
        val dep = com.example.data.model.Deposit(
            id = "dep_123",
            depositId = "dep_123",
            userId = "user_456",
            userEmail = "player@test.com",
            userName = "Pro Gamer",
            freeFireName = "Ninja",
            freeFireUid = "99887766",
            amount = 500.0,
            utr = "412345678901",
            paymentMethod = "UPI",
            status = "pending",
            balanceCredited = false
        )
        assertEquals("dep_123", dep.depositId)
        assertEquals("user_456", dep.userId)
        assertEquals(500.0, dep.amount, 0.001)
        assertEquals("412345678901", dep.utr)
        assertEquals("pending", dep.status)
        assertFalse(dep.balanceCredited)
    }

    @Test
    fun transactionHistory_threeTabsFilteringLogic() {
        val depositTx = com.example.data.model.WalletTransaction(
            id = "tx_dep_1",
            type = "DEPOSIT",
            title = "Deposit via UPI",
            amount = 100.0,
            status = "SUCCESS"
        )
        val withdrawalTx = com.example.data.model.WalletTransaction(
            id = "tx_w_1",
            type = "WITHDRAWAL",
            title = "Withdrawal",
            amount = -100.0,
            status = "PENDING"
        )
        val rejectedWithdrawalTx = com.example.data.model.WalletTransaction(
            id = "tx_w_2",
            type = "WITHDRAWAL",
            title = "Withdrawal",
            amount = -100.0,
            status = "REJECTED",
            rejectionReason = "Invalid UPI ID"
        )
        val refundTx = com.example.data.model.WalletTransaction(
            id = "tx_ref_1",
            type = "WITHDRAWAL_REFUND",
            title = "Withdrawal Refund",
            description = "Refund for rejected withdrawal",
            amount = 100.0,
            status = "SUCCESS",
            rejectionReason = "Invalid UPI ID",
            withdrawalId = "w_123"
        )

        val allTransactions = listOf(depositTx, withdrawalTx, rejectedWithdrawalTx, refundTx)

        // ALL tab: contains everything
        val allFiltered = allTransactions
        assertEquals(4, allFiltered.size)

        // ADD_CASH tab: contains only deposit/add cash, explicitly excludes refunds
        val addCashFiltered = allTransactions.filter { tx ->
            val type = tx.type.trim().uppercase(java.util.Locale.US)
            val isRefund = type == "WITHDRAWAL_REFUND" ||
                type == "REFUND" ||
                type == "MATCH_REFUND" ||
                tx.title.contains("Refund", ignoreCase = true)
            (type == "DEPOSIT" || type == "ADD_CASH" || tx.title.contains("Deposit", ignoreCase = true)) && !isRefund
        }
        assertEquals(1, addCashFiltered.size)
        assertEquals("tx_dep_1", addCashFiltered[0].id)

        // WITHDRAWALS tab: contains normal withdrawals, rejected withdrawals, and withdrawal refunds
        val withdrawalsFiltered = allTransactions.filter { tx ->
            val type = tx.type.trim().uppercase(java.util.Locale.US)
            type == "WITHDRAWAL" ||
                type == "WITHDRAWAL_REFUND" ||
                tx.withdrawalId.isNotBlank() ||
                (type == "REFUND" && tx.title.contains("Withdrawal", ignoreCase = true))
        }
        assertEquals(3, withdrawalsFiltered.size)
        assertTrue(withdrawalsFiltered.any { it.id == "tx_w_1" })
        assertTrue(withdrawalsFiltered.any { it.id == "tx_w_2" && it.status == "REJECTED" })
        assertTrue(withdrawalsFiltered.any { it.id == "tx_ref_1" && it.type == "WITHDRAWAL_REFUND" })
    }

    @Test
    fun withdrawalRefund_hasValidAmountAndStatus() {
        val refundTx = com.example.data.model.WalletTransaction(
            id = "tx_ref_99",
            type = "WITHDRAWAL_REFUND",
            title = "Withdrawal Refund",
            description = "Refund for rejected withdrawal",
            amount = 120.0,
            status = "SUCCESS",
            rejectionReason = "Invalid UPI ID or VPA format. Bank/PSP rejected the handle.",
            orderId = "REF-YEVD0D",
            withdrawalId = "w_req_99"
        )

        assertEquals("Withdrawal Refund", refundTx.title)
        assertEquals(120.0, refundTx.amount, 0.001)
        assertEquals("SUCCESS", refundTx.status)
        assertEquals("REF-YEVD0D", refundTx.orderId)
        assertTrue(refundTx.rejectionReason.isNotBlank())
        assertEquals("w_req_99", refundTx.withdrawalId)
    }

    @Test
    fun clashSquad_matchType_displayBadgesAndDynamicMaps() {
        val cs1 = Tournament(
            id = "cs_1",
            title = "Clash Squad 1vs1 ~ Match #1",
            category = "Clash Squad 1vs1",
            map = "Bermuda"
        )
        val cs2Bermuda = Tournament(
            id = "cs_2",
            title = "Clash Squad 2vs2 ~ Match #1",
            category = "Clash Squad 2vs2",
            map = "Bermuda"
        )
        val cs2Kalahari = Tournament(
            id = "cs_3",
            title = "Clash Squad 2vs2 ~ Match #2",
            category = "Clash Squad 2vs2",
            map = "Kalahari"
        )
        val cs2Alpine = Tournament(
            id = "cs_4",
            title = "Clash Squad 2vs2 ~ Match #3",
            category = "Clash Squad 2vs2",
            map = "Alpine"
        )
        val cs4 = Tournament(
            id = "cs_5",
            title = "Clash Squad 4vs4 ~ Match #1",
            category = "Clash Squad 4vs4",
            map = "Bermuda"
        )
        val brSquad = Tournament(
            id = "br_1",
            title = "BR Full map 4vs4 ~ Match #1",
            category = "BR Full Map Squads",
            map = "Bermuda"
        )

        assertEquals("CS 1vs1 • BERMUDA", cs1.displayBadge)
        assertEquals("CS 2vs2 • BERMUDA", cs2Bermuda.displayBadge)
        assertEquals("CS 2vs2 • KALAHARI", cs2Kalahari.displayBadge)
        assertEquals("CS 2vs2 • ALPINE", cs2Alpine.displayBadge)
        assertEquals("CS 4vs4 • BERMUDA", cs4.displayBadge)
        assertEquals("BR 4vs4 • BERMUDA", brSquad.displayBadge)

        assertEquals("Clash Squad 1vs1 ~ Match #1", cs1.displayTitle)
        assertEquals("Clash Squad 2vs2 ~ Match #1", cs2Bermuda.displayTitle)
        assertEquals("BR Full map 4vs4 ~ Match #1", brSquad.displayTitle)
    }

    @Test
    fun clashSquad2vs2_strictFiltering_excludesBRMatches() {
        val cs2 = Tournament(
            id = "cs_2",
            title = "Clash Squad 2vs2 ~ Match #1",
            category = "Clash Squad 2vs2",
            gameMode = "Clash Squad",
            format = "2vs2",
            map = "Bermuda"
        )
        val cs4 = Tournament(
            id = "cs_4",
            title = "Clash Squad 4vs4 ~ Match #1",
            category = "Clash Squad 4vs4",
            gameMode = "Clash Squad",
            format = "4vs4",
            map = "Bermuda"
        )
        val brMatch = Tournament(
            id = "br_squad",
            title = "BR Full map 4vs4 ~ Match #1",
            category = "Squad",
            gameMode = "Battle Royale",
            format = "Squad",
            map = "Bermuda"
        )

        // When user selects "CS 2vs2" or legacy "Clash Squad 2vs2"
        assertTrue("CS 2vs2 matches CS 2vs2 filter", cs2.matchesCategoryFilter("CS 2vs2"))
        assertTrue("CS 2vs2 matches legacy Clash Squad 2vs2 filter", cs2.matchesCategoryFilter("Clash Squad 2vs2"))
        assertFalse("BR Squad match NEVER matches CS 2vs2 filter", brMatch.matchesCategoryFilter("CS 2vs2"))
        assertFalse("CS 4vs4 does not match CS 2vs2 filter", cs4.matchesCategoryFilter("CS 2vs2"))

        // When user selects "BR Full Map Squads"
        assertTrue("BR match matches BR Full Map Squads", brMatch.matchesCategoryFilter("BR Full Map Squads"))
        assertFalse("CS 2vs2 NEVER matches BR Full Map Squads", cs2.matchesCategoryFilter("BR Full Map Squads"))

        // When user selects "All"
        assertTrue("All includes CS 2vs2", cs2.matchesCategoryFilter("All"))
        assertTrue("All includes BR Squad", brMatch.matchesCategoryFilter("All"))
    }

    @Test
    fun telegramLinkValidator_validatesCorrectly() {
        // Valid links
        assertTrue(com.example.data.model.TelegramLinkValidator.isValid("https://t.me/moinbattleofficial"))
        assertTrue(com.example.data.model.TelegramLinkValidator.isValid("http://t.me/moinbattleofficial"))
        assertTrue(com.example.data.model.TelegramLinkValidator.isValid("t.me/moinbattleofficial"))
        assertTrue(com.example.data.model.TelegramLinkValidator.isValid("https://telegram.me/moinbattleofficial"))
        assertTrue(com.example.data.model.TelegramLinkValidator.isValid("telegram.me/moin_battle_123"))

        // Invalid links
        assertFalse(com.example.data.model.TelegramLinkValidator.isValid(""))
        assertFalse(com.example.data.model.TelegramLinkValidator.isValid("   "))
        assertFalse(com.example.data.model.TelegramLinkValidator.isValid("https://google.com"))
        assertFalse(com.example.data.model.TelegramLinkValidator.isValid("https://whatsapp.com/channel/abc"))
        assertFalse(com.example.data.model.TelegramLinkValidator.isValid("t.me/ab")) // too short handle

        // Normalization
        assertEquals("https://t.me/moinbattleofficial", com.example.data.model.TelegramLinkValidator.normalize("t.me/moinbattleofficial"))
        assertEquals("https://t.me/moinbattleofficial", com.example.data.model.TelegramLinkValidator.normalize("https://t.me/moinbattleofficial"))
    }

    @Test
    fun promoCode_validationLogic() {
        val activePromo = com.example.data.model.PromoCode(
            code = "MOIN50",
            rewardAmount = 50.0,
            rewardType = "BONUS",
            userLimit = 100,
            redemptionCount = 10,
            enabled = true,
            telegramChannelName = "Moin Battle Official",
            telegramChannelLink = "https://t.me/moinbattleofficial",
            telegramPromotionEnabled = true
        )
        assertTrue(activePromo.isValidForUse)
        assertFalse(activePromo.isLimitReached)
        assertFalse(activePromo.isExpired)

        val fullPromo = activePromo.copy(redemptionCount = 100)
        assertTrue(fullPromo.isLimitReached)
        assertFalse(fullPromo.isValidForUse)

        val disabledPromo = activePromo.copy(enabled = false)
        assertFalse(disabledPromo.isValidForUse)
    }

    @Test
    fun depositConfig_allowsOnlyFixedPresetAmounts50To500() {
        val expected = listOf(50, 100, 150, 200, 250, 300, 350, 400, 450, 500)
        assertEquals(expected, com.example.data.model.DepositConfig.ALLOWED_AMOUNTS)

        for (amt in expected) {
            assertTrue("Expected $amt to be valid", com.example.data.model.DepositConfig.isValidAmount(amt))
            assertTrue("Expected ${amt.toDouble()} to be valid", com.example.data.model.DepositConfig.isValidAmount(amt.toDouble()))
        }

        val disallowed = listOf(0, -50, 10, 25, 49, 75, 120, 199, 501, 550, 1000)
        for (amt in disallowed) {
            assertFalse("Expected $amt to be invalid", com.example.data.model.DepositConfig.isValidAmount(amt))
            assertFalse("Expected ${amt.toDouble()} to be invalid", com.example.data.model.DepositConfig.isValidAmount(amt.toDouble()))
        }
        assertFalse(com.example.data.model.DepositConfig.isValidAmount(50.5))
    }

    @Test
    fun resolveDefaultIngameName_prefersFfNameThenFullName() {
        val withFfName = com.example.data.model.UserProfile(
            userId = "u1",
            fullName = "Moin Khan",
            ffName = "  MOIN_GAMING  "
        )
        assertEquals("MOIN_GAMING", com.example.data.model.resolveDefaultIngameName(withFfName))

        val withoutFfName = com.example.data.model.UserProfile(
            userId = "u2",
            fullName = "  Rahul Pro  ",
            ffName = "   "
        )
        assertEquals("Rahul Pro", com.example.data.model.resolveDefaultIngameName(withoutFfName))

        assertEquals("FallbackPlayer", com.example.data.model.resolveDefaultIngameName(null, "FallbackPlayer"))
        assertEquals("", com.example.data.model.resolveDefaultIngameName(null))
    }

    @Test
    fun istAndUtcIsoParsing_neverShiftsZTimestampsAndResolvesDateOnlyDeadlinesToEndOfDay() {
        // "2026-11-14T14:30:00.000Z" == "2026-11-14T20:00:00+05:30" == "2026-11-14 20:00:00" (naive IST)
        val utcZMillis = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-11-14T14:30:00.000Z")
        val istOffsetMillis = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-11-14T20:00:00+05:30")
        val naiveIstMillis = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-11-14 20:00:00")

        assertNotNull(utcZMillis)
        assertEquals(utcZMillis, istOffsetMillis)
        assertEquals(utcZMillis, naiveIstMillis)

        // Date-only deadline must resolve to 23:59:59.999 IST, NOT 00:00:00 midnight
        val dateOnlyDeadline = com.example.util.MatchTimeHelper.parseAnyTimestampMillis(
            "2026-11-14",
            isDeadlineDateOnly = true
        )
        assertNotNull(dateOnlyDeadline)
        val noonIst = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-11-14 12:00:00")!!
        assertTrue("Date-only deadline must be after noon IST of the same day", dateOnlyDeadline!! > noonIst)
    }

    @Test
    fun registrationDeadlineResolution_keepsUpcomingMatchOpenUntilMatchStartTime() {
        val startMillis = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-11-14T20:00:00+05:30")!!
        val startTs = com.google.firebase.Timestamp(startMillis / 1000L, 0)

        // Case 1: No explicit deadline & default 0 cutoff -> deadline equals matchStartTime
        val matchNoDeadline = Tournament(
            id = "m1",
            status = "upcoming",
            totalSlots = 48,
            matchStartTime = startTs,
            registrationCutoffMinutes = 0
        )
        val beforeStart = startMillis - (5 * 60_000L)
        assertEquals(startMillis, com.example.util.MatchTimeHelper.resolveRegistrationDeadlineMillis(matchNoDeadline, beforeStart))
        assertTrue(com.example.util.MatchTimeHelper.isMatchJoinable(matchNoDeadline, beforeStart).joinable)

        // Case 2: Match with 15-minute cutoff / pre-start auto-deadline remains joinable at 00:11:05 before start
        val matchWithCutoff = matchNoDeadline.copy(
            registrationCutoffMinutes = 15,
            registrationDeadline = com.google.firebase.Timestamp((startMillis - (15 * 60_000L)) / 1000L, 0),
            registrationDeadlineExplicit = true
        )
        val elevenMinsFiveSecsBefore = startMillis - ((11 * 60_000L) + 5_000L)
        val joinableRes = com.example.util.MatchTimeHelper.isMatchJoinable(matchWithCutoff, elevenMinsFiveSecsBefore)
        assertTrue("Upcoming match with 11m05s left must stay joinable", joinableRes.joinable)
        assertEquals("JOIN MATCH (₹0)", joinableRes.buttonLabel)

        // Case 3: Once matchStartTime is reached, registration closes
        val atStartRes = com.example.util.MatchTimeHelper.isMatchJoinable(matchWithCutoff, startMillis + 1000L)
        assertFalse(atStartRes.joinable)
        assertEquals(com.example.util.MatchJoinBlockReason.DEADLINE_PASSED, atStartRes.blockReason)
        assertEquals("REGISTRATION CLOSED", atStartRes.buttonLabel)

        // Case 4: Match without matchStartTime falls back to explicit registrationDeadline
        val explicitOnlyMatch = Tournament(
            id = "m_explicit_only",
            status = "upcoming",
            totalSlots = 48,
            matchStartTime = null,
            registrationDeadline = com.google.firebase.Timestamp((startMillis - (2 * 60_000L)) / 1000L, 0),
            registrationDeadlineExplicit = true
        )
        assertTrue(com.example.util.MatchTimeHelper.isMatchJoinable(explicitOnlyMatch, startMillis - (5 * 60_000L)).joinable)
        assertFalse(com.example.util.MatchTimeHelper.isMatchJoinable(explicitOnlyMatch, startMillis - 60_000L).joinable)
    }

    @Test
    fun legacyMatchWithoutDeadlineOrVisibilityFlags_isJoinableWhenUpcomingAndOpen() {
        val legacy = Tournament(
            id = "legacy_1",
            title = "Legacy BR Match",
            category = "BR Full Map Solo",
            matchDate = "Today",
            matchTime = "TBA",
            totalSlots = 48,
            joinedSlots = 5,
            status = "upcoming"
        )
        val res = com.example.util.MatchTimeHelper.isMatchJoinable(legacy, System.currentTimeMillis())
        assertTrue("Legacy unscheduled match should remain joinable", res.joinable)
        assertEquals("JOIN MATCH (₹0)", res.buttonLabel)
    }

    @Test
    fun canJoinMatch_upcoming2026_11_14_23_00_ist_openAndBlockedCases() {
        val startMillis = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-11-14 23:00")!!
        val startTs = com.google.firebase.Timestamp(startMillis / 1000L, 0)
        val evalNow = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-11-14 18:00")!!

        val upcomingMatch = Tournament(
            id = "match_2300",
            title = "BR Full Map Squads #9",
            category = "BR Full Map Squads",
            entryFee = 50,
            totalSlots = 48,
            joinedSlots = 0,
            status = "upcoming",
            matchStartTime = startTs,
            isPublished = true,
            visible = true,
            active = true,
            registrationOpen = true,
            isRegistrationOpen = true,
            registrationStatus = "open"
        )
        val profile = com.example.data.model.UserProfile(
            userId = "player_1",
            ffName = "MoinPro",
            mainBalance = 100.0
        )

        // 1. Upcoming 0/48 open -> joinable
        val openRes = com.example.util.MatchTimeHelper.canJoinMatch(
            match = upcomingMatch,
            user = profile,
            currentServerTimeMillis = evalNow,
            walletBalance = 100.0,
            logDecision = false
        )
        assertTrue(openRes.canJoin)
        assertEquals("JOIN MATCH (₹50)", openRes.buttonLabel)

        // 2. Almost full (47/48) -> still joinable
        val almostFullRes = com.example.util.MatchTimeHelper.canJoinMatch(
            match = upcomingMatch.copy(joinedSlots = 47),
            user = profile,
            currentServerTimeMillis = evalNow,
            walletBalance = 100.0,
            logDecision = false
        )
        assertTrue(almostFullRes.canJoin)

        // 3. Full (48/48) -> blocked
        val fullRes = com.example.util.MatchTimeHelper.canJoinMatch(
            match = upcomingMatch.copy(joinedSlots = 48),
            user = profile,
            currentServerTimeMillis = evalNow,
            walletBalance = 100.0,
            logDecision = false
        )
        assertFalse(fullRes.canJoin)
        assertEquals(com.example.util.MatchJoinBlockReason.MATCH_FULL, fullRes.blockReason)
        assertEquals("SLOTS FULL", fullRes.buttonLabel)

        // 4. Already joined -> blocked
        val joinedMatch = upcomingMatch.copy(
            joinedSlots = 1,
            occupiedSlots = mapOf(
                "1" to com.example.data.model.MatchSlotOccupant(slotNumber = 1, userId = "player_1", ingameName = "MoinPro")
            )
        )
        val alreadyRes = com.example.util.MatchTimeHelper.canJoinMatch(
            match = joinedMatch,
            user = profile,
            currentServerTimeMillis = evalNow,
            walletBalance = 100.0,
            logDecision = false
        )
        assertFalse(alreadyRes.canJoin)
        assertEquals(com.example.util.MatchJoinBlockReason.ALREADY_JOINED, alreadyRes.blockReason)

        // 5. Registration explicitly closed -> blocked
        val closedFlagRes = com.example.util.MatchTimeHelper.canJoinMatch(
            match = upcomingMatch.copy(isRegistrationOpen = false, registrationStatus = "closed"),
            user = profile,
            currentServerTimeMillis = evalNow,
            walletBalance = 100.0,
            logDecision = false
        )
        assertFalse(closedFlagRes.canJoin)
        assertEquals("REGISTRATION CLOSED", closedFlagRes.buttonLabel)

        // 6. Live or Cancelled -> blocked
        val liveRes = com.example.util.MatchTimeHelper.canJoinMatch(
            match = upcomingMatch.copy(status = "live"),
            user = profile,
            currentServerTimeMillis = evalNow,
            walletBalance = 100.0,
            logDecision = false
        )
        assertFalse(liveRes.canJoin)
        assertEquals("MATCH LIVE", liveRes.buttonLabel)

        val cancelledRes = com.example.util.MatchTimeHelper.canJoinMatch(
            match = upcomingMatch.copy(status = "cancelled"),
            user = profile,
            currentServerTimeMillis = evalNow,
            walletBalance = 100.0,
            logDecision = false
        )
        assertFalse(cancelledRes.canJoin)
        assertEquals("CANCELLED", cancelledRes.buttonLabel)
    }

    @Test
    fun moneyUtilsAndUtrNormalization_rejectOversizedConcatenatedAmountsAndNormalizeUtrs() {
        assertNull(com.example.data.model.MoneyUtils.parseStrictRupeesInputToPaise("180008000"))
        assertFalse(com.example.data.model.WithdrawalConfig.isValidAmount(180008000))
        assertFalse(com.example.data.model.WithdrawalConfig.isValidAmount(99))
        assertTrue(com.example.data.model.WithdrawalConfig.isValidAmount(100))
        assertTrue(com.example.data.model.WithdrawalConfig.isValidAmount(50000))
        assertEquals(15000L, com.example.data.model.MoneyUtils.parseStrictRupeesInputToPaise("150"))

        assertEquals("ABC123456", com.example.data.model.DepositConfig.normalizeUtr("  ab c12 3456 "))
        assertEquals("ABC_123_XY", com.example.data.model.DepositConfig.safeUtrDocId("ABC/123.XY"))
    }

    @Test
    fun reconcileTransactionsWithWithdrawals_classifiesDebitWithdrawalPaymentWithoutDuplicateRow() {
        val w = com.example.data.model.Withdrawal(
            id = "w_single_1",
            userId = "u1",
            amount = 500.0,
            amountPaise = 50000L,
            upiId = "player@upi",
            status = "pending",
            requestId = "req_1"
        )
        val rawDebitTx = com.example.data.model.WalletTransaction(
            id = "withdrawal_w_single_1",
            userId = "u1",
            type = "DEBIT",
            title = "Withdrawal Payment",
            description = "UPI: player@upi",
            amount = 500.0,
            status = "PENDING",
            withdrawalId = "w_single_1",
            requestId = "req_1"
        )

        val reconciled = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = "u1",
            rawTransactions = listOf(rawDebitTx),
            withdrawals = listOf(w)
        )
        assertEquals("Should contain exactly 1 withdrawal transaction, no duplicate row", 1, reconciled.size)
        assertEquals("WITHDRAWAL", reconciled[0].type)
        assertEquals("PENDING", reconciled[0].status)
        assertEquals(500.0, reconciled[0].amount, 0.001)
    }

    @Test
    fun indianDateFormatsAndHourOnlyTimes_parseYearAccuratelyWithLiveCountdownAndOpenJoin() {
        val evalNow = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-11-15 18:00:00")!!

        val ddMmDashMatch = Tournament(
            id = "m_dd_mm_dash",
            title = "BR Solo #1",
            category = "BR Full Map Solo",
            matchDate = "15-11-2099",
            matchTime = "9 PM",
            totalSlots = 48,
            joinedSlots = 0,
            status = "upcoming"
        )
        val dashMillis = com.example.util.MatchTimeHelper.resolveMatchStartMillis(ddMmDashMatch, evalNow)
        assertNotNull(dashMillis)
        assertEquals("2099-11-15", com.example.util.MatchTimeHelper.formatIstDateKey(dashMillis!!))
        assertEquals("09:00 PM", com.example.util.MatchTimeHelper.formatIstTime(dashMillis))
        assertFalse("Countdown must not be expired for year 2099", com.example.util.MatchTimeHelper.computeCountdown(dashMillis, evalNow).isExpired)
        assertTrue("Match must remain joinable when slots are 0/48", com.example.util.MatchTimeHelper.isMatchJoinable(ddMmDashMatch, evalNow).joinable)

        val ddMmSlashMatch = ddMmDashMatch.copy(
            id = "m_dd_mm_slash",
            matchDate = "15/11/2099",
            matchTime = "10PM"
        )
        val slashMillis = com.example.util.MatchTimeHelper.resolveMatchStartMillis(ddMmSlashMatch, evalNow)
        assertNotNull(slashMillis)
        assertEquals("2099-11-15", com.example.util.MatchTimeHelper.formatIstDateKey(slashMillis!!))
        assertEquals("10:00 PM", com.example.util.MatchTimeHelper.formatIstTime(slashMillis))
        assertTrue(com.example.util.MatchTimeHelper.isMatchJoinable(ddMmSlashMatch, evalNow).joinable)

        val localDtDash = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("15-11-2099 23:00")
        assertNotNull(localDtDash)
        assertEquals("2099-11-15", com.example.util.MatchTimeHelper.formatIstDateKey(localDtDash!!))
        assertEquals("11:00 PM", com.example.util.MatchTimeHelper.formatIstTime(localDtDash))

        val commaDt = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("15 Nov 2099, 09:30 PM")
        assertNotNull(commaDt)
        assertEquals("2099-11-15", com.example.util.MatchTimeHelper.formatIstDateKey(commaDt!!))
        assertEquals("09:30 PM", com.example.util.MatchTimeHelper.formatIstTime(commaDt))

        val isoDt = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2099-11-15 11:00 PM")
        assertNotNull(isoDt)
        assertEquals("2099-11-15", com.example.util.MatchTimeHelper.formatIstDateKey(isoDt!!))
        assertEquals("11:00 PM", com.example.util.MatchTimeHelper.formatIstTime(isoDt))
    }

    @Test
    fun reconcileTransactionsWithWithdrawals_deduplicatesDuplicateDepositsAndWithdrawals() {
        val userId = "u_dedup"
        val dep = com.example.data.model.Deposit(
            id = "dep_1",
            depositId = "dep_1",
            userId = userId,
            amount = 200.0,
            amountPaise = 20000L,
            utr = "123456789012",
            utrNumber = "123456789012",
            normalizedUtr = "123456789012",
            status = "APPROVED",
            balanceCredited = true,
            requestId = "req_dep_1",
            transactionId = "deposit_dep_1",
            createdAt = com.google.firebase.Timestamp(1700000100L, 0)
        )
        // Suppose both original pending tx and an extra auto-ID admin tx exist for the same deposit
        val rawPendingDepTx = com.example.data.model.WalletTransaction(
            id = "deposit_dep_1",
            userId = userId,
            type = "DEPOSIT",
            amount = 200.0,
            title = "UPI Deposit",
            description = "UTR: 123456789012 (Processing / Pending)",
            status = "PENDING",
            depositId = "dep_1",
            orderId = "123456789012",
            requestId = "req_dep_1",
            createdAt = com.google.firebase.Timestamp(1700000100L, 0)
        )
        val rawAdminExtraDepTx = com.example.data.model.WalletTransaction(
            id = "auto_admin_dep_99",
            userId = userId,
            type = "ADD_CASH",
            amount = 200.0,
            title = "Add Cash",
            description = "Credited UTR: 123456789012",
            status = "APPROVED",
            depositId = "dep_1",
            orderId = "123456789012",
            createdAt = com.google.firebase.Timestamp(1700000150L, 0)
        )
        // And two withdrawal docs exist for a single withdrawal
        val w = com.example.data.model.Withdrawal(
            id = "wd_1",
            userId = userId,
            amount = 300.0,
            amountPaise = 30000L,
            upiId = "gamer@upi",
            status = "APPROVED",
            requestId = "req_wd_1",
            transactionId = "withdrawal_wd_1",
            createdAt = com.google.firebase.Timestamp(1700000200L, 0)
        )
        val rawWd1 = com.example.data.model.WalletTransaction(
            id = "withdrawal_wd_1",
            userId = userId,
            type = "WITHDRAWAL",
            amount = 300.0,
            status = "PENDING",
            withdrawalId = "wd_1",
            requestId = "req_wd_1",
            createdAt = com.google.firebase.Timestamp(1700000200L, 0)
        )
        val rawWd2 = com.example.data.model.WalletTransaction(
            id = "auto_wd_dup_2",
            userId = userId,
            type = "DEBIT",
            title = "Withdrawal Payment",
            amount = 300.0,
            status = "SUCCESS",
            withdrawalId = "wd_1",
            requestId = "req_wd_1",
            createdAt = com.google.firebase.Timestamp(1700000210L, 0)
        )

        val reconciled = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(rawPendingDepTx, rawAdminExtraDepTx, rawWd1, rawWd2),
            withdrawals = listOf(w),
            deposits = listOf(dep)
        )

        assertEquals("Should have exactly 1 deposit + 1 withdrawal = 2 rows", 2, reconciled.size)
        val depositsOut = reconciled.filter { it.type == "DEPOSIT" }
        val withdrawalsOut = reconciled.filter { it.type == "WITHDRAWAL" }
        assertEquals(1, depositsOut.size)
        assertEquals("SUCCESS", depositsOut[0].status)
        assertEquals(1, withdrawalsOut.size)
        assertEquals("SUCCESS", withdrawalsOut[0].status)
    }

    @Test
    fun buildLeaderboardPlayers_supportsDailyWeeklyMonthlyAndCapsAt99WithKillsAndPrize() {
        val nowMillis = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-11-18 18:00:00")!! // Wednesday
        val todayTs = com.google.firebase.Timestamp(java.util.Date(nowMillis - 3600_000L))
        val mondayTs = com.google.firebase.Timestamp(java.util.Date(nowMillis - 2 * 86_400_000L))
        val earlyMonthTs = com.google.firebase.Timestamp(java.util.Date(com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-11-02 12:00:00")!!))

        val winnings = (1..110).map { idx ->
            com.example.data.model.VerifiedWinning(
                id = "win_$idx",
                userId = "u_$idx",
                ffName = if (idx == 1) "" else "Pro_$idx",
                ffUid = "UID_$idx",
                amount = idx * 10.0,
                kills = idx,
                status = "approved",
                createdAt = when {
                    idx <= 40 -> todayTs
                    idx <= 80 -> mondayTs
                    else -> earlyMonthTs
                }
            )
        }
        val users = mapOf(
            "u_1" to com.example.data.model.UserProfile(id = "u_1", userId = "u_1", ffName = "EnrichedOne", ffUid = "111")
        )

        val daily = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "Daily",
            winnings = winnings,
            usersById = users,
            nowMillis = nowMillis,
            maxCount = 99
        )
        assertEquals(40, daily.size)
        assertEquals("Pro_40", daily[0].ffName)
        assertEquals(400.0, daily[0].totalEarnings, 0.01)
        assertEquals(40, daily[0].totalKills)
        assertEquals("EnrichedOne", daily.last().ffName)

        val weekly = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "Weekly",
            winnings = winnings,
            usersById = users,
            nowMillis = nowMillis,
            maxCount = 99
        )
        assertEquals(80, weekly.size)
        assertEquals("Pro_80", weekly[0].ffName)

        val monthly = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "Monthly",
            winnings = winnings,
            usersById = users,
            nowMillis = nowMillis,
            maxCount = 99
        )
        assertEquals("Monthly leaderboard must cap cleanly at 99 users", 99, monthly.size)
        assertEquals(1, monthly.first().rank)
        assertEquals("Pro_110", monthly.first().ffName)
        assertEquals(99, monthly.last().rank)
    }

    @Test
    fun referralShareText_includesDownloadUrlAndPromoCodeNormalizesProperly() {
        val shareText = com.example.ui.screens.buildReferralShareText("MB136739")
        assertTrue(shareText.contains("Use my referral code: MB136739 to get an instant ₹5 Welcome Bonus on sign up!"))
        assertTrue(shareText.contains("https://moinbattle.vercel.app/"))

        val normalizedPromo = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "tx_promo_50",
            userId = "u1",
            rawType = "PROMO_CODE",
            rawTitle = "Promo Code: WIN50",
            rawDescription = "🎁 Promo Code Applied Successfully! ₹50 claimed",
            rawAmount = 50.0,
            rawOrderId = "PROMO-WIN50"
        )
        assertEquals("PROMO_CODE", normalizedPromo.type)
        assertEquals(50.0, normalizedPromo.amount, 0.001)
    }

    @Test
    fun depositUtrValidation_requiresMinimum12DigitsAndNonBlank() {
        assertNotNull(com.example.data.model.DepositConfig.validateUtr(""))
        assertNotNull(com.example.data.model.DepositConfig.validateUtr("   "))
        assertNotNull(com.example.data.model.DepositConfig.validateUtr("12345678901")) // 11 digits
        assertNotNull(com.example.data.model.DepositConfig.validateUtr("1234567890123")) // 13 digits rejected
        assertNotNull(com.example.data.model.DepositConfig.validateUtr("UTR123456789")) // letters rejected
        assertNotNull(com.example.data.model.DepositConfig.validateUtr("UTR123456789012")) // letters + 12 digits rejected
        assertNull(com.example.data.model.DepositConfig.validateUtr("123456789012")) // exact 12 digits
        assertNull(com.example.data.model.DepositConfig.validateUtr("4123 4567 8901")) // 12 digits with spaces
        assertEquals("412345678901", com.example.data.model.DepositConfig.extractUtrDigits("4123 4567 8901"))

        val upiUri100 = com.example.util.ManualUpiQrGenerator.buildUpiPaymentUri(
            upiId = "moinadmin@oksbi",
            payeeName = "Moin Battle Official",
            amount = 100
        )
        assertTrue(upiUri100.startsWith("upi://pay?"))
        assertTrue(upiUri100.contains("pa=moinadmin%40oksbi"))
        assertTrue(upiUri100.contains("am=100.00"))
        assertTrue(upiUri100.contains("cu=INR"))

        val upiUri250 = com.example.util.ManualUpiQrGenerator.buildUpiPaymentUri(
            upiId = "moinadmin@oksbi",
            payeeName = "Moin Battle Official",
            amount = 250
        )
        assertTrue(upiUri250.contains("am=250.00"))

        val rejectedDep = com.example.data.model.Deposit(id = "d1", status = "REJECTED")
        assertTrue(rejectedDep.isRejected)
        assertEquals("Rejected", rejectedDep.displayStatusText)

        val failedDepTx = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "deposit_d1",
            userId = "u1",
            rawType = "DEPOSIT",
            rawAmount = 100.0,
            rawStatus = "failed"
        )
        assertEquals("REJECTED", failedDepTx.status)
    }

    @Test
    fun reconcileTransactionsWithWithdrawals_collapsesUnlinkedDuplicateApprovalAndOrphanRefundWhilePreservingMatchRefund() {
        val userId = "user_dedup_99"
        val tsSubmit = com.google.firebase.Timestamp(1700000000L, 0)
        val tsApprove = com.google.firebase.Timestamp(1700000120L, 0)
        val tsReject = com.google.firebase.Timestamp(1700000240L, 0)

        // Scenario A: Approved withdrawal with a second unlinked duplicate WITHDRAWAL doc created by Admin Web
        val wApproved = com.example.data.model.Withdrawal(
            id = "w_appr_1",
            userId = userId,
            amount = 100.0,
            upiId = "ok@upi",
            payoutMethod = "UPI",
            referenceId = "WD-APPR01",
            transactionId = "withdrawal_w_appr_1",
            status = "SUCCESS",
            createdAt = tsSubmit,
            updatedAt = tsApprove
        )
        val origApprTx = com.example.data.model.WalletTransaction(
            id = "withdrawal_w_appr_1",
            userId = userId,
            type = "WITHDRAWAL",
            amount = 100.0,
            title = "Withdrawal",
            status = "PENDING",
            withdrawalId = "w_appr_1",
            createdAt = tsSubmit
        )
        val dupAdminWebDebitTx = com.example.data.model.WalletTransaction(
            id = "auto_admin_dup_999",
            userId = userId,
            type = "WITHDRAWAL",
            amount = 100.0,
            title = "Withdrawal Approved",
            status = "SUCCESS",
            withdrawalId = "", // unlinked!
            createdAt = tsApprove
        )

        // Scenario B: Rejected withdrawal with an unlinked orphan "Withdrawal Refund" (+₹100) doc
        val wRejected = com.example.data.model.Withdrawal(
            id = "w_rej_2",
            userId = userId,
            amount = 100.0,
            upiId = "bad-vpa",
            payoutMethod = "UPI",
            referenceId = "WD-REJ02",
            transactionId = "withdrawal_w_rej_2",
            status = "REJECTED",
            rejectionReason = "", // missing on withdrawal doc, present on legacy refund doc
            createdAt = tsSubmit,
            updatedAt = tsReject
        )
        val origRejTx = com.example.data.model.WalletTransaction(
            id = "withdrawal_w_rej_2",
            userId = userId,
            type = "WITHDRAWAL",
            amount = 100.0,
            title = "Withdrawal",
            status = "PENDING",
            withdrawalId = "w_rej_2",
            createdAt = tsSubmit
        )
        val orphanWithdrawalRefundTx = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "auto_refund_doc_777",
            userId = userId,
            rawType = "WITHDRAWAL_REFUND",
            rawAmount = 100.0,
            rawTitle = "Withdrawal Refund",
            rawDescription = "Refund for rejected withdrawal",
            rawRejectionReason = "Invalid UPI ID or VPA format",
            rawStatus = "SUCCESS",
            rawWithdrawalId = "", // unlinked orphan!
            createdAt = tsReject
        )

        // Scenario C: Unrelated Match Refund MUST be preserved
        val matchRefundTx = com.example.data.model.WalletTransaction(
            id = "match_refund_m1",
            userId = userId,
            type = "MATCH_REFUND",
            amount = 50.0,
            title = "Match Cancelled Refund",
            status = "SUCCESS",
            createdAt = tsReject
        )

        val reconciled = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(
                origApprTx,
                dupAdminWebDebitTx,
                origRejTx,
                orphanWithdrawalRefundTx,
                matchRefundTx
            ),
            withdrawals = listOf(wApproved, wRejected)
        )

        // Strictly 3 rows total: 1 approved withdrawal + 1 rejected withdrawal + 1 match refund (ZERO duplicate debits, ZERO withdrawal refunds)
        assertEquals(3, reconciled.size)
        assertTrue(reconciled.none { it.type == "WITHDRAWAL_REFUND" })
        assertTrue(reconciled.any { it.id == "match_refund_m1" && it.type == "MATCH_REFUND" })

        val approvedRow = reconciled.first { it.id == "withdrawal_w_appr_1" }
        assertEquals("SUCCESS", approvedRow.status)
        assertEquals("WITHDRAWAL", approvedRow.type)

        val rejectedRow = reconciled.first { it.id == "withdrawal_w_rej_2" }
        assertEquals("REJECTED", rejectedRow.status)
        assertEquals("WITHDRAWAL", rejectedRow.type)
        assertEquals("Invalid UPI ID or VPA format", rejectedRow.rejectionReason)
    }

    @Test
    fun mapTypes_hasExactFiveMapsAndFiltersAccurately() {
        assertEquals(
            listOf("Bermuda", "Purgatory", "Kalahari", "Alpine", "Nexterra"),
            com.example.data.model.TournamentCategories.MAP_TYPES
        )

        val bermudaMatch = com.example.data.model.Tournament(id = "m1", map = "Bermuda")
        val purgatoryMatch = com.example.data.model.Tournament(id = "m2", map = "Purgatory")
        val kalahariMatch = com.example.data.model.Tournament(id = "m3", map = "Kalahari")
        val alpineMatch = com.example.data.model.Tournament(id = "m4", map = "Alpine")
        val nexterraMatch = com.example.data.model.Tournament(id = "m5", map = "NexTerra")

        assertTrue(bermudaMatch.matchesMapFilter("All"))
        assertTrue(bermudaMatch.matchesMapFilter("Bermuda"))
        assertFalse(bermudaMatch.matchesMapFilter("Purgatory"))
        assertTrue(purgatoryMatch.matchesMapFilter("Purgatory"))
        assertTrue(kalahariMatch.matchesMapFilter("Kalahari"))
        assertTrue(alpineMatch.matchesMapFilter("Alpine"))
        assertTrue(nexterraMatch.matchesMapFilter("Nexterra"))
        assertFalse(nexterraMatch.matchesMapFilter("Alpine"))
    }

    @Test
    fun matchHistory_includesCompletedAndCancelledMatches() {
        val upcoming = com.example.data.model.Tournament(id = "t1", status = "upcoming")
        val live = com.example.data.model.Tournament(id = "t2", status = "live")
        val completed = com.example.data.model.Tournament(id = "t3", status = "completed")
        val finished = com.example.data.model.Tournament(id = "t4", status = "FINISHED")
        val cancelled = com.example.data.model.Tournament(id = "t5", status = "cancelled")
        val canceledUs = com.example.data.model.Tournament(id = "t6", status = "Canceled")

        assertFalse(upcoming.isHistoryMatch)
        assertFalse(live.isHistoryMatch)

        assertTrue(completed.isCompletedMatch)
        assertFalse(completed.isCancelledMatch)
        assertTrue(completed.isHistoryMatch)

        assertTrue(finished.isCompletedMatch)
        assertTrue(finished.isHistoryMatch)

        assertTrue(cancelled.isCancelledMatch)
        assertFalse(cancelled.isCompletedMatch)
        assertTrue(cancelled.isHistoryMatch)

        assertTrue(canceledUs.isCancelledMatch)
        assertTrue(canceledUs.isHistoryMatch)
    }

    @Test
    fun promoCode_dateParsingAndAmountFormatting_handlesAllAdminFormats() {
        // Exact amount formatting (no truncation to Int and no hardcoded fallback)
        assertEquals("5", com.example.data.model.PromoCodeFormatUtils.formatAmount(5.0))
        assertEquals("7.50", com.example.data.model.PromoCodeFormatUtils.formatAmount(7.5))
        assertEquals("100", com.example.data.model.PromoCodeFormatUtils.formatAmount(100.0))
        assertEquals("0", com.example.data.model.PromoCodeFormatUtils.formatAmount(0.0))

        // Timestamp, ISO-8601, epoch seconds/millis, and date-only parsing
        val futureTs = com.google.firebase.Timestamp(4_102_444_800L, 0) // 2100-01-01
        val pastTs = com.google.firebase.Timestamp(1_577_836_800L, 0)   // 2020-01-01
        assertEquals(4_102_444_800_000L, com.example.data.model.PromoCodeDateParser.parseExpiryMillis(futureTs))
        assertEquals(1_577_836_800_000L, com.example.data.model.PromoCodeDateParser.parseExpiryMillis(1_577_836_800L))
        assertEquals(1_577_836_800_000L, com.example.data.model.PromoCodeDateParser.parseExpiryMillis(1_577_836_800_000L))
        assertNotNull(com.example.data.model.PromoCodeDateParser.parseExpiryMillis("2099-12-31T23:59:59.000Z"))
        assertNotNull(com.example.data.model.PromoCodeDateParser.parseExpiryMillis("31/12/2099"))
        assertNotNull(com.example.data.model.PromoCodeDateParser.parseExpiryMillis("31-12-2099"))
        assertNotNull(com.example.data.model.PromoCodeDateParser.parseExpiryMillis("2099-12-31"))

        val expiredPromo = com.example.data.model.PromoCode(
            code = "OLD",
            rewardAmount = 5.0,
            enabled = true,
            expiryMillis = com.example.data.model.PromoCodeDateParser.parseExpiryMillis(pastTs)
        )
        assertTrue(expiredPromo.isExpired)
        assertFalse(expiredPromo.isValidForUse)

        // Default PromoCode must NOT hardcode ₹50 reward
        val defaultPromo = com.example.data.model.PromoCode(code = "EMPTY")
        assertEquals(0.0, defaultPromo.rewardAmount, 0.001)
        assertFalse(defaultPromo.isValidForUse)
    }

    @Test
    fun cancelledMatchRefund_alwaysNormalizesToMatchRefundAndNeverDepositRefundOrDropped() {
        val ts = com.google.firebase.Timestamp(1700000500L, 0)

        // 1. Admin Web writes type="DEPOSIT" or "CREDIT" with title="Deposit Refund"
        val depRefund1 = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "tx_cancel_1",
            userId = "u1",
            rawType = "DEPOSIT",
            rawTitle = "Deposit Refund",
            rawDescription = "Deposit Refund for cancelled match",
            rawAmount = 50.0,
            createdAt = ts
        )
        assertEquals("MATCH_REFUND", depRefund1.type)
        assertEquals("Match Refund", depRefund1.title)
        assertEquals("Match Refund for cancelled match", depRefund1.description)

        // 2. Admin Web writes type="DEPOSIT_REFUND" with blank or "Deposit Rifound" title
        val depRefund2 = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "tx_cancel_2",
            userId = "u1",
            rawType = "DEPOSIT_REFUND",
            rawTitle = "Deposit Rifound",
            rawAmount = 30.0,
            createdAt = ts
        )
        assertEquals("MATCH_REFUND", depRefund2.type)
        assertEquals("Match Refund", depRefund2.title)

        // 3. Admin Web writes type="REFUND" with title="Entry Fee Refund" or "Deposit Refund"
        val depRefund3 = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "tx_cancel_3_refund",
            userId = "u1",
            rawType = "REFUND",
            rawTitle = "Deposit Refund",
            rawAmount = 40.0,
            createdAt = ts
        )
        assertEquals("MATCH_REFUND", depRefund3.type)
        assertEquals("Match Refund", depRefund3.title)

        // 4. In-app Admin writes type="MATCH_REFUND", title="Match Cancelled Refund"
        val depRefund4 = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "match_refund_t1_u1",
            userId = "u1",
            rawType = "MATCH_REFUND",
            rawTitle = "Match Cancelled Refund",
            rawDescription = "Refund for cancelled match: BR Solo #5",
            rawAmount = 25.0,
            createdAt = ts
        )
        assertEquals("MATCH_REFUND", depRefund4.type)
        assertEquals("Match Refund", depRefund4.title)

        // 5. Reconciling with withdrawals MUST keep all 4 MATCH_REFUND rows and never drop them as WITHDRAWAL_REFUND
        val reconciled = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = "u1",
            rawTransactions = listOf(depRefund1, depRefund2, depRefund3, depRefund4),
            withdrawals = emptyList()
        )
        assertEquals(4, reconciled.size)
        assertTrue(reconciled.all { it.type == "MATCH_REFUND" && it.title == "Match Refund" })
    }

    @Test
    fun leaderboard_autoUpdatesFromPaidRegistrationsEmbeddedResultsAndUserProfiles() {
        val nowMillis = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-11-18 18:00:00")!!
        val todayTs = com.google.firebase.Timestamp(java.util.Date(nowMillis - 60_000L))

        // 1. Existing verifiedWinning for Player A (today)
        val winA = com.example.data.model.VerifiedWinning(
            id = "t1_uA",
            userId = "uA",
            ffName = "Alpha",
            ffUid = "1001",
            tournamentId = "t1",
            amount = 100.0,
            kills = 5,
            status = "approved",
            createdAt = todayTs,
            updatedAt = todayTs
        )

        // 2. Admin marks Player B paid on registrations collection (today)
        val regPaidB = com.example.data.model.VerifiedWinning(
            id = "reg_t1_uB",
            userId = "uB",
            ffName = "Bravo",
            ffUid = "1002",
            tournamentId = "t1",
            amount = 250.0,
            kills = 9,
            status = "approved",
            createdAt = todayTs,
            updatedAt = todayTs
        )

        // 3. Admin uploads embedded match results for Player C on tournament doc, and duplicate for Player B
        val embeddedB = com.example.data.model.VerifiedWinning(
            id = "embedded_t1_uB",
            userId = "uB",
            ffName = "Bravo",
            ffUid = "1002",
            tournamentId = "t1",
            amount = 250.0,
            kills = 9,
            status = "approved",
            createdAt = todayTs,
            updatedAt = todayTs
        )
        val embeddedC = com.example.data.model.VerifiedWinning(
            id = "embedded_t2_uC",
            userId = "uC",
            ffName = "Charlie",
            ffUid = "1003",
            tournamentId = "t2",
            amount = 180.0,
            kills = 7,
            status = "paid",
            createdAt = todayTs,
            updatedAt = todayTs
        )

        // 4. Admin directly adds balance on users/{uD} without any match result -> MUST NOT appear on leaderboard!
        val usersMap = mapOf(
            "uD" to com.example.data.model.UserProfile(
                id = "uD",
                userId = "uD",
                ffName = "Delta",
                ffUid = "1004",
                winningBalance = 300.0,
                totalWon = 300.0,
                totalKills = 12,
                totalWins = 2,
                matchesPlayed = 3,
                updatedAt = todayTs
            )
        )

        val mergedWinnings = com.example.data.repository.TournamentRepository.mergeAllWinningSources(
            verifiedWinnings = listOf(winA),
            paidRegistrations = listOf(regPaidB),
            tournamentResults = listOf(embeddedB, embeddedC)
        )
        // Player B must be deduplicated for tournament t1 (not double-counted as 250 + 250)
        assertEquals(3, mergedWinnings.size)

        val leaderboard = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "Weekly",
            winnings = mergedWinnings,
            usersById = usersMap,
            nowMillis = nowMillis
        )

        // Only match prize winners (Bravo, Charlie, Alpha) appear; Delta (admin-added profile balance only) is excluded!
        assertEquals(3, leaderboard.size)
        assertFalse(leaderboard.any { it.userId == "uD" })
        // Rank 1: Bravo (₹250, 9 kills)
        assertEquals("uB", leaderboard[0].userId)
        assertEquals(1, leaderboard[0].rank)
        assertEquals(250.0, leaderboard[0].totalEarnings, 0.01)
        assertEquals(9, leaderboard[0].totalKills)
        // Rank 2: Charlie (₹180, 7 kills)
        assertEquals("uC", leaderboard[1].userId)
        assertEquals(2, leaderboard[1].rank)
        assertEquals(180.0, leaderboard[1].totalEarnings, 0.01)
        assertEquals(7, leaderboard[1].totalKills)
        // Rank 3: Alpha (₹100, 5 kills)
        assertEquals("uA", leaderboard[2].userId)
        assertEquals(3, leaderboard[2].rank)
        assertEquals(100.0, leaderboard[2].totalEarnings, 0.01)
    }

    @Test
    fun criticalWalletAndTransactionDuplicateBugFix_allTenScenariosAndLedgerReconciliation() {
        val userId = "user_fin_audit_1"
        val tsBase = com.google.firebase.Timestamp(1700500000L, 0)
        val tsPlus60 = com.google.firebase.Timestamp(1700500060L, 0)
        val tsPlus120 = com.google.firebase.Timestamp(1700500120L, 0)

        // =========================================================================
        // SCENARIO 1 & 4: ₹1000 Successful Withdrawal + Duplicate Admin "Withdrawal Payment"
        // Verifies that when Admin approves/pays a ₹1000 withdrawal and a second
        // "Withdrawal Payment" doc (with type="CREDIT" or "WITHDRAWAL_PAYMENT" and
        // referenceId="UTR1000999") exists, it NEVER appears as "+₹1000 Withdrawal Payment",
        // and merges into ONE single "-₹1000" DEBIT withdrawal entry.
        // =========================================================================
        val w1000 = com.example.data.model.Withdrawal(
            id = "${userId}_req_w1000",
            userId = userId,
            amount = 1000.0,
            amountPaise = 100000L,
            upiId = "winner@okaxis",
            payoutMethod = "UPI",
            referenceId = "WD-1000AA",
            paymentReference = "UTR1000999",
            transactionId = "withdrawal_${userId}_req_w1000",
            requestId = "req_w1000",
            status = "SUCCESS",
            createdAt = tsBase,
            updatedAt = tsPlus60
        )
        val w1000RequestTx = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "withdrawal_${userId}_req_w1000",
            userId = userId,
            rawType = "WITHDRAWAL",
            rawTitle = "Withdrawal to UPI",
            rawDescription = "UPI: winner@okaxis",
            rawStatus = "PENDING",
            rawAmount = 1000.0,
            rawBalanceType = "WINNING",
            rawOrderId = "WD-1000AA",
            rawWithdrawalId = "${userId}_req_w1000",
            rawRequestId = "req_w1000",
            createdAt = tsBase
        )
        // Admin Panel / Payout companion doc that previously caused "2. Withdrawal Payment: +₹1000"
        val adminWithdrawalPaymentCreditTx = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "admin_payout_tx_9001",
            userId = userId,
            rawType = "CREDIT", // Even if rawType was mistakenly written as CREDIT or WITHDRAWAL_PAYMENT!
            rawTitle = "Withdrawal Payment",
            rawDescription = "Withdrawal paid via UPI",
            rawStatus = "SUCCESS",
            rawAmount = 1000.0,
            rawBalanceType = "WINNING",
            rawOrderId = "UTR1000999",
            rawReferenceId = "UTR1000999",
            rawWithdrawalId = "", // unlinked or polluted with referenceId in legacy parser
            createdAt = tsPlus60
        )
        // Duplicate second Admin approval doc
        val duplicateAdminApprovalTx = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "admin_payout_tx_9002",
            userId = userId,
            rawType = "WITHDRAWAL_PAYMENT",
            rawTitle = "Withdrawal Payment",
            rawDescription = "Payout Completed",
            rawStatus = "PAID",
            rawAmount = 1000.0,
            rawBalanceType = "WINNING",
            rawOrderId = "UTR1000999",
            rawWithdrawalId = "${userId}_req_w1000",
            createdAt = tsPlus60
        )

        // Verify normalization of "Withdrawal Payment" is strictly WITHDRAWAL + DEBIT (never CREDIT or WITHDRAWAL_REFUND)
        assertEquals("WITHDRAWAL", adminWithdrawalPaymentCreditTx.type)
        assertEquals("DEBIT", adminWithdrawalPaymentCreditTx.direction)
        assertTrue(adminWithdrawalPaymentCreditTx.isDebit)
        assertFalse(adminWithdrawalPaymentCreditTx.isCredit)
        assertEquals("WITHDRAWAL", duplicateAdminApprovalTx.type)
        assertEquals("DEBIT", duplicateAdminApprovalTx.direction)
        assertTrue(duplicateAdminApprovalTx.isDebit)

        val reconciledScenario1 = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(w1000RequestTx, adminWithdrawalPaymentCreditTx, duplicateAdminApprovalTx),
            withdrawals = listOf(w1000)
        )
        assertEquals("Must collapse Withdrawal + Withdrawal Payment + duplicate approval into 1 entry", 1, reconciledScenario1.size)
        val finalW1000 = reconciledScenario1.single()
        assertEquals("WITHDRAWAL", finalW1000.type)
        assertEquals("DEBIT", finalW1000.direction)
        assertTrue(finalW1000.isDebit)
        assertEquals("WINNING", finalW1000.walletType)
        assertEquals("SUCCESS", finalW1000.status)
        assertEquals(1000.0, finalW1000.amount, 0.001)
        assertFalse("Title must not remain 'Withdrawal Payment'", finalW1000.title.equals("Withdrawal Payment", ignoreCase = true))

        // Even when `withdrawals` collection has NOT emitted yet (empty list), Withdrawal + Withdrawal Payment must collapse to 1 DEBIT!
        val reconciledWithoutWithdrawalCollection = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(w1000RequestTx, adminWithdrawalPaymentCreditTx),
            withdrawals = emptyList()
        )
        assertEquals(1, reconciledWithoutWithdrawalCollection.size)
        assertEquals("DEBIT", reconciledWithoutWithdrawalCollection.single().direction)
        assertEquals("SUCCESS", reconciledWithoutWithdrawalCollection.single().status)

        // =========================================================================
        // SCENARIO 2 & 3: ₹500 Rejected Withdrawal & ₹500 Match Refund
        // =========================================================================
        val w500Rejected = com.example.data.model.Withdrawal(
            id = "${userId}_req_w500",
            userId = userId,
            amount = 500.0,
            amountPaise = 50000L,
            upiId = "wrong@upi",
            payoutMethod = "UPI",
            referenceId = "WD-500REJ",
            transactionId = "withdrawal_${userId}_req_w500",
            requestId = "req_w500",
            status = "REJECTED",
            rejectionReason = "UPI ID inactive",
            refundProcessed = true,
            createdAt = tsBase,
            updatedAt = tsPlus120
        )
        val w500RequestTx = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "withdrawal_${userId}_req_w500",
            userId = userId,
            rawType = "WITHDRAWAL",
            rawTitle = "Withdrawal to UPI",
            rawStatus = "PENDING",
            rawAmount = 500.0,
            rawBalanceType = "WINNING",
            rawWithdrawalId = "${userId}_req_w500",
            rawRequestId = "req_w500",
            createdAt = tsBase
        )
        val matchRefund500Tx = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "match_refund_m500_${userId}",
            userId = userId,
            rawType = "MATCH_REFUND",
            rawTitle = "Match Refund",
            rawDescription = "Refund for cancelled match #500",
            rawStatus = "SUCCESS",
            rawAmount = 500.0,
            rawBalanceType = "MAIN",
            createdAt = tsPlus120
        )
        assertEquals("CREDIT", matchRefund500Tx.direction)
        assertTrue(matchRefund500Tx.isCredit)

        // =========================================================================
        // SCENARIO 5, 6, 7: Repeated API Request, Network Timeout Retry & Double-Click Withdrawal
        // Same requestId ("req_w1000") or same withdrawalId submitted multiple times
        // =========================================================================
        val retryDuplicateWithdrawalTx = w1000RequestTx.copy(
            id = "retry_network_timeout_tx",
            requestId = "req_w1000",
            withdrawalId = "${userId}_req_w1000"
        )
        val doubleClickWithdrawalTx = w1000RequestTx.copy(
            id = "double_click_tx",
            requestId = "req_w1000",
            withdrawalId = ""
        )

        // =========================================================================
        // SCENARIO 10: Match Entry Fee Protection (1 user + 1 match = 1 debit only)
        // =========================================================================
        val matchEntryTx1 = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "match_entry_tour_77_${userId}",
            userId = userId,
            rawType = "MATCH_ENTRY",
            rawTitle = "Match Entry Fee",
            rawDescription = "Joined Free Fire Grand Finals (Slot 4)",
            rawStatus = "SUCCESS",
            rawAmount = 100.0,
            rawBalanceType = "MAIN",
            rawReferenceId = "tour_77_${userId}",
            rawTournamentId = "tour_77",
            createdAt = tsBase
        )
        val matchEntryDuplicateAttempt = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "legacy_dup_entry_doc_888",
            userId = userId,
            rawType = "MATCH_ENTRY",
            rawTitle = "Match Entry Fee",
            rawDescription = "Joined Free Fire Grand Finals (Slot 4)",
            rawStatus = "SUCCESS",
            rawAmount = 100.0,
            rawBalanceType = "MAIN",
            rawReferenceId = "tour_77_${userId}",
            rawTournamentId = "tour_77",
            createdAt = tsPlus60
        )
        assertEquals("DEBIT", matchEntryTx1.direction)
        assertEquals("match_entry_tour_77_${userId}", matchEntryTx1.idempotencyKey)

        // Approved deposit of ₹2000 so user has sufficient ledger credits
        val deposit2000Tx = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "deposit_dep_2000",
            userId = userId,
            rawType = "DEPOSIT",
            rawTitle = "Manual UPI",
            rawStatus = "SUCCESS",
            rawAmount = 2000.0,
            rawBalanceType = "MAIN",
            rawOrderId = "412345678901",
            rawDepositId = "dep_2000",
            createdAt = tsBase
        )

        val allRawTransactions = listOf(
            deposit2000Tx,
            w1000RequestTx,
            adminWithdrawalPaymentCreditTx,
            duplicateAdminApprovalTx,
            retryDuplicateWithdrawalTx,
            doubleClickWithdrawalTx,
            w500RequestTx,
            matchRefund500Tx,
            matchEntryTx1,
            matchEntryDuplicateAttempt
        )

        // =========================================================================
        // SCENARIO 8 & 9: App Restart & Two Devices Opening Same Account
        // Reconciling in different arrival orders (Device A vs Device B vs App Restart)
        // must produce the exact same authoritative ledger!
        // =========================================================================
        val deviceALedger = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = allRawTransactions,
            withdrawals = listOf(w1000, w500Rejected)
        )
        val deviceBLedger = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = allRawTransactions.reversed(),
            withdrawals = listOf(w500Rejected, w1000)
        )
        val afterAppRestartLedger = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = deviceALedger,
            withdrawals = listOf(w1000, w500Rejected)
        )

        // Expected authoritative rows:
        // 1. DEPOSIT (+₹2000, SUCCESS, CREDIT)
        // 2. WITHDRAWAL (-₹1000, SUCCESS, DEBIT)
        // 3. WITHDRAWAL (-₹500, REJECTED, DEBIT - net 0 impact because refunded)
        // 4. MATCH_REFUND (+₹500, SUCCESS, CREDIT)
        // 5. MATCH_ENTRY (-₹100, SUCCESS, DEBIT)
        assertEquals(5, deviceALedger.size)
        assertEquals(deviceALedger.map { it.id to it.status }, deviceBLedger.map { it.id to it.status })
        assertEquals(deviceALedger.map { it.id to it.status }, afterAppRestartLedger.map { it.id to it.status })

        // =========================================================================
        // SECTION F: Wallet Balance Verification (Opening + Credits - Debits = Current Balance)
        // Credits = ₹2000 (Deposit) + ₹500 (Match Refund) = ₹2500
        // Debits = ₹1000 (Successful Withdrawal) + ₹100 (Match Entry) = ₹1100
        // (Rejected ₹500 withdrawal had its deduction restored, so net 0 debit)
        // Expected Current Balance = ₹0 + ₹2500 - ₹1100 = ₹1400.00
        // =========================================================================
        val report = com.example.data.model.WalletLedgerVerifier.verifyLedgerAndWallet(
            userId = userId,
            openingBalance = 0.0,
            actualWalletBalance = 1400.0,
            rawTransactions = allRawTransactions,
            reconciledTransactions = deviceALedger
        )
        assertTrue("Reconciled wallet balance must match Opening + Credits - Debits", report.isBalanced)
        assertEquals(2500.0, report.totalCredits, 0.001)
        assertEquals(1100.0, report.totalDebits, 0.001)
        assertEquals(1400.0, report.expectedBalance, 0.001)
        assertEquals(0.0, report.discrepancy, 0.001)
        assertTrue("Must flag duplicate withdrawal records from raw feed", report.duplicateTransactionIds.isNotEmpty())
    }

    @Test
    fun adminApproveAndReject_updatesSingleExistingTransactionStatusInPlaceWithoutCreatingTwoRows() {
        val userId = "user_single_tx_status"
        val day0 = com.google.firebase.Timestamp(1_760_000_000L, 0)
        val day3 = com.google.firebase.Timestamp(1_760_000_000L + 3L * 86_400L, 0) // 3 days later (> 24h)

        // =========================================================================
        // 1. DEPOSIT APPROVED (Admin Web creates a 2nd unlinked doc 3 days later)
        // Must collapse to 1 single DEPOSIT row keeping original ID & status = SUCCESS.
        // =========================================================================
        val depApproved = com.example.data.model.Deposit(
            id = "dep_app_01",
            userId = userId,
            amount = 500.0,
            utr = "123456789012",
            status = "APPROVED",
            balanceCredited = true,
            createdAt = day0,
            updatedAt = day3,
            approvedAt = day3
        )
        val rawDepApprovedPending = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "deposit_dep_app_01",
            userId = userId,
            rawType = "DEPOSIT",
            rawTitle = "Manual UPI",
            rawDescription = "Manual UPI Deposit (UTR: 123456789012)",
            rawStatus = "PENDING",
            rawAmount = 500.0,
            rawBalanceType = "MAIN",
            rawOrderId = "123456789012",
            rawDepositId = "dep_app_01",
            createdAt = day0
        )
        val rawDepApprovedAdminCompanion = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "admin_web_auto_dep_ok",
            userId = userId,
            rawType = "DEPOSIT_APPROVED",
            rawTitle = "Deposit Approved",
            rawDescription = "Wallet credited by admin",
            rawStatus = "SUCCESS",
            rawAmount = 500.0,
            rawBalanceType = "MAIN",
            createdAt = day3
        )

        val depApprovedLedger = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(rawDepApprovedPending, rawDepApprovedAdminCompanion),
            withdrawals = emptyList(),
            deposits = listOf(depApproved)
        )
        assertEquals("Admin deposit approval must show exactly 1 transaction, not 2", 1, depApprovedLedger.size)
        assertEquals("deposit_dep_app_01", depApprovedLedger[0].id)
        assertEquals("DEPOSIT", depApprovedLedger[0].type)
        assertEquals("SUCCESS", depApprovedLedger[0].status)
        assertEquals("CREDIT", depApprovedLedger[0].direction)
        assertEquals("Manual UPI", depApprovedLedger[0].title)

        // Even before the `deposits` stream emits (deposits = emptyList()), PENDING + SUCCESS must collapse to 1 row
        val depApprovedBeforeStreamLedger = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(rawDepApprovedPending, rawDepApprovedAdminCompanion),
            withdrawals = emptyList(),
            deposits = emptyList()
        )
        assertEquals("Even before deposits stream loads, pending + approved deposit must collapse to 1 row", 1, depApprovedBeforeStreamLedger.size)
        assertEquals("SUCCESS", depApprovedBeforeStreamLedger[0].status)

        // =========================================================================
        // 2. DEPOSIT REJECTED (Admin Web creates a 2nd unlinked doc with rejectionReason)
        // Must collapse to 1 single DEPOSIT row keeping original ID & status = REJECTED.
        // =========================================================================
        val depRejected = com.example.data.model.Deposit(
            id = "dep_rej_02",
            userId = userId,
            amount = 300.0,
            utr = "999888777666",
            status = "REJECTED",
            rejectionReason = "Invalid UTR",
            createdAt = day0,
            updatedAt = day3
        )
        val rawDepRejectedPending = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "deposit_dep_rej_02",
            userId = userId,
            rawType = "DEPOSIT",
            rawTitle = "Manual UPI",
            rawDescription = "Manual UPI Deposit (UTR: 999888777666)",
            rawStatus = "PENDING",
            rawAmount = 300.0,
            rawBalanceType = "MAIN",
            rawOrderId = "999888777666",
            rawDepositId = "dep_rej_02",
            createdAt = day0
        )
        val rawDepRejectedAdminCompanion = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "admin_web_auto_dep_rej",
            userId = userId,
            rawType = "DEPOSIT_REJECTED",
            rawTitle = "Deposit Rejected",
            rawDescription = "Invalid UTR",
            rawStatus = "REJECTED",
            rawAmount = 300.0,
            rawBalanceType = "MAIN",
            rawRejectionReason = "Invalid UTR",
            createdAt = day3
        )

        val depRejectedLedger = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(rawDepRejectedPending, rawDepRejectedAdminCompanion),
            withdrawals = emptyList(),
            deposits = listOf(depRejected)
        )
        assertEquals("Admin deposit rejection must show exactly 1 transaction, not 2", 1, depRejectedLedger.size)
        assertEquals("deposit_dep_rej_02", depRejectedLedger[0].id)
        assertEquals("DEPOSIT", depRejectedLedger[0].type)
        assertEquals("REJECTED", depRejectedLedger[0].status)
        assertEquals("Invalid UTR", depRejectedLedger[0].rejectionReason)

        // Even before the `deposits` stream emits (deposits = emptyList()), PENDING + REJECTED must collapse to 1 row
        val depRejectedBeforeStreamLedger = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(rawDepRejectedPending, rawDepRejectedAdminCompanion),
            withdrawals = emptyList(),
            deposits = emptyList()
        )
        assertEquals("Even before deposits stream loads, pending + rejected deposit must collapse to 1 row", 1, depRejectedBeforeStreamLedger.size)
        assertEquals("REJECTED", depRejectedBeforeStreamLedger[0].status)

        // =========================================================================
        // 3. WITHDRAWAL REJECTED (Admin Web creates a 2nd WITHDRAWAL_REJECTED doc
        //    AND a generic REFUND doc without "withdrawal" keyword, 3 days later)
        // Must collapse to 1 single WITHDRAWAL row with status = REJECTED while preserving
        // any legitimate unrelated MATCH_REFUND row.
        // =========================================================================
        val wdRejected = com.example.data.model.Withdrawal(
            id = "wd_rej_03",
            userId = userId,
            amount = 400.0,
            upiId = "player@upi",
            status = "REJECTED",
            rejectionReason = "Incorrect UPI ID",
            refundProcessed = true,
            createdAt = day0,
            updatedAt = day3
        )
        val rawWdRejectedPending = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "withdrawal_wd_rej_03",
            userId = userId,
            rawType = "WITHDRAWAL",
            rawTitle = "Withdrawal",
            rawDescription = "UPI Withdrawal (player@upi)",
            rawStatus = "PENDING",
            rawAmount = 400.0,
            rawBalanceType = "WINNING",
            rawWithdrawalId = "wd_rej_03",
            createdAt = day0
        )
        val rawWdRejectedAdminCompanion = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "admin_web_auto_wd_rej",
            userId = userId,
            rawType = "WITHDRAWAL_REJECTED",
            rawTitle = "Withdrawal Rejected",
            rawDescription = "Incorrect UPI ID",
            rawStatus = "REJECTED",
            rawAmount = 400.0,
            rawBalanceType = "WINNING",
            rawRejectionReason = "Incorrect UPI ID",
            createdAt = day3
        )
        val rawWdRejectedGenericRefund = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "admin_web_auto_wd_refund",
            userId = userId,
            rawType = "REFUND",
            rawTitle = "Amount Refunded",
            rawDescription = "Refunded to wallet",
            rawStatus = "SUCCESS",
            rawAmount = 400.0,
            rawBalanceType = "WINNING",
            createdAt = day3
        )
        val legitimateMatchRefund = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "match_refund_t99",
            userId = userId,
            rawType = "MATCH_REFUND",
            rawTitle = "Match Cancelled Refund",
            rawDescription = "Entry fee refunded for cancelled match",
            rawStatus = "SUCCESS",
            rawAmount = 400.0,
            rawBalanceType = "MAIN",
            rawTournamentId = "t99",
            createdAt = day0
        )

        val wdRejectedLedger = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(
                rawWdRejectedPending,
                rawWdRejectedAdminCompanion,
                rawWdRejectedGenericRefund,
                legitimateMatchRefund
            ),
            withdrawals = listOf(wdRejected),
            deposits = emptyList()
        )
        assertEquals("Rejected withdrawal + companion + generic refund + 1 match refund must produce exactly 2 rows", 2, wdRejectedLedger.size)
        val wdRow = wdRejectedLedger.first { it.type == "WITHDRAWAL" }
        assertEquals("withdrawal_wd_rej_03", wdRow.id)
        assertEquals("REJECTED", wdRow.status)
        assertEquals("DEBIT", wdRow.direction)
        assertEquals("Incorrect UPI ID", wdRow.rejectionReason)
        assertTrue("Legitimate MATCH_REFUND must still be preserved", wdRejectedLedger.any { it.id == "match_refund_t99" && it.type == "MATCH_REFUND" })

        // =========================================================================
        // 4. WITHDRAWAL APPROVED (Admin Web creates a 2nd WITHDRAWAL_APPROVED doc 3 days later)
        // Must collapse to 1 single WITHDRAWAL row with status = SUCCESS.
        // =========================================================================
        val wdApproved = com.example.data.model.Withdrawal(
            id = "wd_app_04",
            userId = userId,
            amount = 750.0,
            upiId = "player@upi",
            status = "APPROVED",
            createdAt = day0,
            updatedAt = day3
        )
        val rawWdApprovedPending = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "withdrawal_wd_app_04",
            userId = userId,
            rawType = "WITHDRAWAL",
            rawTitle = "Withdrawal",
            rawDescription = "UPI Withdrawal (player@upi)",
            rawStatus = "PENDING",
            rawAmount = 750.0,
            rawBalanceType = "WINNING",
            rawWithdrawalId = "wd_app_04",
            createdAt = day0
        )
        val rawWdApprovedAdminCompanion = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "admin_web_auto_wd_ok",
            userId = userId,
            rawType = "WITHDRAWAL_APPROVED",
            rawTitle = "Withdrawal Approved",
            rawDescription = "Payout sent",
            rawStatus = "SUCCESS",
            rawAmount = 750.0,
            rawBalanceType = "WINNING",
            createdAt = day3
        )

        val wdApprovedLedger = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(rawWdApprovedPending, rawWdApprovedAdminCompanion),
            withdrawals = listOf(wdApproved),
            deposits = emptyList()
        )
        assertEquals("Admin withdrawal approval must show exactly 1 transaction, not 2", 1, wdApprovedLedger.size)
        assertEquals("withdrawal_wd_app_04", wdApprovedLedger[0].id)
        assertEquals("WITHDRAWAL", wdApprovedLedger[0].type)
        assertEquals("SUCCESS", wdApprovedLedger[0].status)
        assertEquals("DEBIT", wdApprovedLedger[0].direction)

        // =========================================================================
        // 5. DUPLICATE DEPOSIT RECORDS FOR SAME UTR OR REQUEST ID
        //    (e.g., 1 PENDING deposit doc + 1 APPROVED/REJECTED deposit doc with same UTR)
        //    AND STALE PENDING DEPOSIT DOC PAIRED WITH ADMIN APPROVED TRANSACTION DOC
        // Must collapse to 1 single DEPOSIT row with status = SUCCESS / REJECTED.
        // =========================================================================
        val depPendingDoc = com.example.data.model.Deposit(
            id = "dep_dup_pending",
            userId = userId,
            amount = 200.0,
            utr = "555444333222",
            requestId = "req_200",
            status = "PENDING",
            createdAt = day0,
            updatedAt = day0
        )
        val depAcceptedCloneDoc = com.example.data.model.Deposit(
            id = "dep_dup_accepted",
            userId = userId,
            amount = 200.0,
            utr = "555444333222",
            requestId = "req_200",
            status = "APPROVED",
            balanceCredited = true,
            createdAt = day0,
            updatedAt = day3
        )
        val rawPendingDepositTx = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "deposit_dep_dup_pending",
            userId = userId,
            rawType = "DEPOSIT",
            rawTitle = "Manual UPI",
            rawDescription = "Manual UPI • UTR: 555444333222 • Payment verification pending.",
            rawStatus = "PENDING",
            rawAmount = 200.0,
            rawBalanceType = "MAIN",
            rawOrderId = "555444333222",
            rawDepositId = "dep_dup_pending",
            rawRequestId = "req_200",
            createdAt = day0
        )
        val rawAdminAcceptedTx = com.example.data.repository.TournamentRepository.normalizeTransactionFields(
            id = "admin_dep_accept_tx_99",
            userId = userId,
            rawType = "DEPOSIT_ACCEPTED",
            rawTitle = "Deposit Accepted",
            rawDescription = "Approved by Admin",
            rawStatus = "PENDING", // even if rawStatus was left as PENDING, DEPOSIT_ACCEPTED infers SUCCESS
            rawAmount = 200.0,
            rawBalanceType = "MAIN",
            createdAt = day3
        )
        assertEquals("SUCCESS", rawAdminAcceptedTx.status)

        // Case 5a: Both duplicate Deposit docs exist + both Transaction docs exist -> 1 single SUCCESS row
        val dupDepositDocsLedger = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(rawPendingDepositTx, rawAdminAcceptedTx),
            withdrawals = emptyList(),
            deposits = listOf(depPendingDoc, depAcceptedCloneDoc)
        )
        assertEquals("Duplicate deposit docs for the same UTR must produce only 1 transaction row", 1, dupDepositDocsLedger.size)
        assertEquals("SUCCESS", dupDepositDocsLedger[0].status)
        assertEquals("555444333222", dupDepositDocsLedger[0].orderId)

        // Case 5b: Even if the Deposit doc in `deposits` is still PENDING (lagging listener),
        // an Admin approval transaction doc must upgrade the single row to SUCCESS instead of staying PENDING or splitting
        val laggingDepositDocLedger = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(rawPendingDepositTx, rawAdminAcceptedTx),
            withdrawals = emptyList(),
            deposits = listOf(depPendingDoc)
        )
        assertEquals("Lagging pending deposit doc + admin accepted tx must still produce 1 single SUCCESS row", 1, laggingDepositDocLedger.size)
        assertEquals("SUCCESS", laggingDepositDocLedger[0].status)
    }

    @Test
    fun promoCode_adminPanelPromoCodesCollectionFieldMappingAndAllValidationMessages() {
        val nowMillis = 1_750_000_000_000L
        val pastMillis = nowMillis - 86_400_000L
        val futureMillis = nowMillis + 86_400_000L

        // 1. Admin creates promo code in `promoCodes` with auto-generated document ID and Admin Panel field variants:
        //    normalizedCode, active, amount, balanceType, maxUses, maxUsesPerUser, usedCount, startAt, expiresAt, minRequirement
        val adminDoc1 = com.example.data.model.PromoCode.fromAdminMap(
            docId = "auto_gen_doc_9821",
            data = mapOf(
                "code" to "  moin50  ",
                "normalizedCode" to "MOIN50",
                "active" to true,
                "amount" to 50,
                "balanceType" to "MAIN",
                "maxUses" to 10,
                "maxUsesPerUser" to 1,
                "usedCount" to 2,
                "startAt" to pastMillis,
                "expiresAt" to futureMillis,
                "minRequirement" to 100.0,
                "status" to "ACTIVE"
            )
        )
        assertEquals("auto_gen_doc_9821", adminDoc1.id)
        assertEquals("MOIN50", adminDoc1.code)
        assertEquals("MOIN50", adminDoc1.normalizedCode)
        assertEquals("MOIN50", adminDoc1.canonicalCode)
        assertEquals(50.0, adminDoc1.rewardAmount, 0.001)
        assertEquals("MAIN", adminDoc1.rewardType)
        assertEquals(10, adminDoc1.userLimit)
        assertEquals(1, adminDoc1.perUserLimit)
        assertEquals(2, adminDoc1.redemptionCount)
        assertEquals(100.0, adminDoc1.minDeposit, 0.001)
        assertTrue(adminDoc1.enabled)
        assertFalse(adminDoc1.isNotStartedYetAt(nowMillis))
        assertFalse(adminDoc1.isExpiredAt(nowMillis))

        // Case-insensitive + whitespace-trimmed input passes when user meets minimum deposit
        assertNull(
            adminDoc1.validateRedemptionEligibility(
                inputCode = "  mOiN50  ",
                userId = "user_ok",
                userTotalDeposit = 150.0,
                nowMillis = nowMillis
            )
        )

        // Minimum deposit not met -> "Minimum Deposit Required: ₹100"
        assertEquals(
            "Minimum Deposit Required: ₹100",
            adminDoc1.validateRedemptionEligibility(
                inputCode = "moin50",
                userId = "user_low_dep",
                userTotalDeposit = 50.0,
                nowMillis = nowMillis
            )
        )

        // Wrong code -> "Invalid Promo Code"
        assertEquals(
            "Invalid Promo Code",
            adminDoc1.validateRedemptionEligibility(
                inputCode = "WRONG50",
                userId = "user_ok",
                userTotalDeposit = 150.0,
                nowMillis = nowMillis
            )
        )

        // 2. Alternate Admin field variants: rewardAmount, rewardType, maxRedemptions, perUserLimit, redemptionCount, startDate, expiryDate, minimumDeposit, isActive, enabled
        val adminDoc2 = com.example.data.model.PromoCode.fromAdminMap(
            docId = "random_id_777",
            data = mapOf(
                "normalizedCode" to "WELCOME25",
                "isActive" to true,
                "enabled" to true,
                "rewardAmount" to "25.5",
                "rewardType" to "BONUS",
                "maxRedemptions" to 5,
                "perUserLimit" to 2,
                "redemptionCount" to 1,
                "redeemedBy" to listOf("u_once"),
                "minimumDeposit" to 0
            )
        )
        assertEquals("WELCOME25", adminDoc2.canonicalCode)
        assertEquals(25.5, adminDoc2.rewardAmount, 0.001)
        assertEquals("BONUS", adminDoc2.rewardType)
        assertEquals(5, adminDoc2.userLimit)
        assertEquals(2, adminDoc2.perUserLimit)
        assertEquals(1, adminDoc2.redemptionCount)
        assertTrue(adminDoc2.usedByUsers.contains("u_once"))
        // User who used it once can still redeem when perUserLimit == 2
        assertNull(
            adminDoc2.validateRedemptionEligibility(
                inputCode = "welcome25",
                userId = "u_once",
                nowMillis = nowMillis
            )
        )
        // Once used twice, returns "Already Redeemed"
        val adminDoc2UsedTwice = adminDoc2.copy(usedByUsers = listOf("u_once", "u_once"))
        assertEquals(
            "Already Redeemed",
            adminDoc2UsedTwice.validateRedemptionEligibility(
                inputCode = "welcome25",
                userId = "u_once",
                nowMillis = nowMillis
            )
        )

        // 3. Disabled / inactive / future startDate -> "Promo Code Not Active"
        val disabledDoc = com.example.data.model.PromoCode.fromAdminMap(
            docId = "disabled_id",
            data = mapOf("code" to "OFF10", "amount" to 10, "active" to false)
        )
        assertEquals(
            "Promo Code Not Active",
            disabledDoc.validateRedemptionEligibility("OFF10", "u1", nowMillis = nowMillis)
        )

        val futureStartDoc = com.example.data.model.PromoCode.fromAdminMap(
            docId = "future_id",
            data = mapOf("code" to "SOON10", "amount" to 10, "active" to true, "startDate" to futureMillis)
        )
        assertEquals(
            "Promo Code Not Active",
            futureStartDoc.validateRedemptionEligibility("SOON10", "u1", nowMillis = nowMillis)
        )

        // 4. Expired code -> "Promo Code Expired"
        val expiredDoc = com.example.data.model.PromoCode.fromAdminMap(
            docId = "exp_id",
            data = mapOf("code" to "OLD10", "amount" to 10, "active" to true, "expiryDate" to pastMillis)
        )
        assertEquals(
            "Promo Code Expired",
            expiredDoc.validateRedemptionEligibility("OLD10", "u1", nowMillis = nowMillis)
        )

        // 5. Usage limit reached -> "Usage Limit Reached"
        val maxedDoc = com.example.data.model.PromoCode.fromAdminMap(
            docId = "max_id",
            data = mapOf("code" to "FULL10", "amount" to 10, "active" to true, "maxUses" to 3, "usedCount" to 3)
        )
        assertEquals(
            "Usage Limit Reached",
            maxedDoc.validateRedemptionEligibility("FULL10", "u_new", nowMillis = nowMillis)
        )
    }

    @Test
    fun cumulativeLeaderboard_usesEachMatchOwnKillRate_moinTwoMatchExample() {
        val nowMillis = 1760000000000L
        val moinProfile = com.example.data.model.UserProfile(
            id = "uid_moin",
            userId = "uid_moin",
            ffName = "Moin",
            ffUid = "555111222"
        )
        // Match 1: ₹2 per kill × 2 kills = ₹4
        val match1 = com.example.data.model.VerifiedWinning(
            id = "m1_uid_moin",
            userId = "uid_moin",
            ffName = "Moin",
            ffUid = "555111222",
            tournamentId = "match_1",
            tournamentTitle = "Bermuda Classic",
            amount = 0.0, // Even if amount is omitted, perKillRate × kills computes ₹4
            kills = 2,
            perKillRate = 2.0,
            status = "approved",
            createdAt = com.google.firebase.Timestamp((nowMillis - 3600_000L) / 1000L, 0),
            updatedAt = com.google.firebase.Timestamp((nowMillis - 3600_000L) / 1000L, 0),
            sourcePriority = 4
        )
        // Match 2: ₹5 per kill × 3 kills = ₹15
        val match2 = com.example.data.model.VerifiedWinning(
            id = "m2_uid_moin",
            userId = "uid_moin",
            ffName = "Moin",
            ffUid = "555111222",
            tournamentId = "match_2",
            tournamentTitle = "Purgatory Pro",
            amount = 0.0, // Resolved from tournamentPerKillRates map (₹5/kill × 3 = ₹15)
            kills = 3,
            perKillRate = 0.0,
            status = "approved",
            createdAt = com.google.firebase.Timestamp((nowMillis - 1800_000L) / 1000L, 0),
            updatedAt = com.google.firebase.Timestamp((nowMillis - 1800_000L) / 1000L, 0),
            sourcePriority = 4
        )
        val rates = mapOf("match_1" to 2.0, "match_2" to 5.0)
        val merged = com.example.data.repository.TournamentRepository.mergeAllWinningSources(
            verifiedWinnings = emptyList(),
            matchResults = listOf(match1, match2),
            tournamentPerKillRates = rates
        )
        assertEquals(2, merged.size)

        val leaderboard = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "All Time",
            winnings = merged,
            usersById = mapOf("uid_moin" to moinProfile),
            nowMillis = nowMillis,
            tournamentPerKillRates = rates
        )
        assertEquals(1, leaderboard.size)
        val moin = leaderboard[0]
        assertEquals("uid_moin", moin.userId)
        assertEquals(2, moin.matchesPlayed)
        assertEquals(5, moin.totalKills)
        assertEquals(19.0, moin.totalEarnings, 0.001)
    }

    @Test
    fun cumulativeLeaderboard_recalculatesDownwardOnAdminEditAndExcludesRejectedMatch() {
        val nowMillis = 1760000000000L
        // Stale higher user doc totalWon must NOT inflate once authoritative matchResults exist
        val staleUser = com.example.data.model.UserProfile(
            id = "uid_moin",
            userId = "uid_moin",
            ffName = "Moin",
            totalKills = 99,
            totalWon = 999.0
        )
        val match1Old = com.example.data.model.VerifiedWinning(
            id = "reg_m1",
            userId = "uid_moin",
            ffName = "Moin",
            tournamentId = "match_1",
            amount = 10.0,
            kills = 5,
            perKillRate = 2.0,
            status = "approved",
            createdAt = com.google.firebase.Timestamp((nowMillis - 7200_000L) / 1000L, 0),
            updatedAt = com.google.firebase.Timestamp((nowMillis - 7200_000L) / 1000L, 0),
            sourcePriority = 2
        )
        // Admin later edits match_1 downward to 2 kills @ ₹2/kill = ₹4
        val match1Edited = com.example.data.model.VerifiedWinning(
            id = "match_1_uid_moin",
            userId = "uid_moin",
            ffName = "Moin",
            tournamentId = "match_1",
            amount = 4.0,
            kills = 2,
            perKillRate = 2.0,
            status = "approved",
            createdAt = com.google.firebase.Timestamp((nowMillis - 7200_000L) / 1000L, 0),
            updatedAt = com.google.firebase.Timestamp((nowMillis - 1000_000L) / 1000L, 0),
            sourcePriority = 4
        )
        // Admin rejects match_2 -> must be excluded from cumulative totals
        val match2Rejected = com.example.data.model.VerifiedWinning(
            id = "match_2_uid_moin",
            userId = "uid_moin",
            ffName = "Moin",
            tournamentId = "match_2",
            amount = 15.0,
            kills = 3,
            perKillRate = 5.0,
            status = "rejected",
            createdAt = com.google.firebase.Timestamp((nowMillis - 3600_000L) / 1000L, 0),
            updatedAt = com.google.firebase.Timestamp((nowMillis - 500_000L) / 1000L, 0),
            sourcePriority = 4
        )

        val merged = com.example.data.repository.TournamentRepository.mergeAllWinningSources(
            verifiedWinnings = emptyList(),
            paidRegistrations = listOf(match1Old),
            matchResults = listOf(match1Edited, match2Rejected),
            tournamentPerKillRates = mapOf("match_1" to 2.0, "match_2" to 5.0)
        )
        val leaderboard = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "All Time",
            winnings = merged,
            usersById = mapOf("uid_moin" to staleUser),
            nowMillis = nowMillis,
            tournamentPerKillRates = mapOf("match_1" to 2.0, "match_2" to 5.0)
        )
        assertEquals(1, leaderboard.size)
        assertEquals(1, leaderboard[0].matchesPlayed)
        assertEquals(2, leaderboard[0].totalKills)
        assertEquals(4.0, leaderboard[0].totalEarnings, 0.001)
    }

    @Test
    fun cumulativeLeaderboard_syncsAdminWebPanelLeaderboardEntriesAndClassifiesTestAndAdminAccounts() {
        val nowMillis = 1760000000000L
        val webPanelEntry = com.example.data.model.LeaderboardPlayer(
            userId = "uid_web_player",
            ffName = "WebSyncedPro",
            totalKills = 8,
            totalEarnings = 40.0,
            totalWins = 1,
            matchesPlayed = 2
        )
        val leaderboard = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "All Time",
            winnings = emptyList(),
            usersById = emptyMap(),
            nowMillis = nowMillis,
            adminLeaderboardEntries = listOf(webPanelEntry)
        )
        assertEquals(1, leaderboard.size)
        assertEquals("uid_web_player", leaderboard[0].userId)
        assertEquals(8, leaderboard[0].totalKills)
        assertEquals(40.0, leaderboard[0].totalEarnings, 0.001)

        // Verify Test User and Admin account classification flags
        assertTrue(com.example.data.model.UserProfile(isTestUser = true).isTestAccount)
        assertTrue(com.example.data.model.UserProfile(accountType = "TEST").isTestAccount)
        assertTrue(com.example.data.model.UserProfile(role = "test_user").isTestAccount)
        assertFalse(com.example.data.model.UserProfile(accountType = "REAL", isTestUser = false).isTestAccount)

        assertTrue(com.example.data.model.UserProfile(isAdmin = true).isAdminAccount)
        assertTrue(com.example.data.model.UserProfile(role = "super_admin").isAdminAccount)
        assertTrue(com.example.data.model.UserProfile(role = "admin").isAdminAccount)
        assertFalse(com.example.data.model.UserProfile(role = "user").isAdminAccount)

        assertTrue(com.example.data.model.Deposit(isTestUser = true).isFromTestUser)
        assertTrue(com.example.data.model.Deposit(accountType = "test").isFromTestUser)
        assertTrue(com.example.data.model.Withdrawal(isTestUser = true).isFromTestUser)
        assertFalse(com.example.data.model.Withdrawal(accountType = "REAL", isTestUser = false).isFromTestUser)
    }

    @Test
    fun userProfile_isAccountBlocked_detectsAllBlockedStatusesAndBackwardCompatFlag() {
        // Active user is not blocked
        val activeUser = com.example.data.model.UserProfile(
            userId = "u_active",
            accountStatus = "active",
            isBlocked = false
        )
        assertFalse(activeUser.isAccountBlocked)

        // Blocked via canonical accountStatus field (case-insensitive)
        assertTrue(activeUser.copy(accountStatus = "blocked").isAccountBlocked)
        assertTrue(activeUser.copy(accountStatus = "BLOCKED").isAccountBlocked)
        assertTrue(activeUser.copy(accountStatus = "  Blocked  ").isAccountBlocked)
        assertTrue(activeUser.copy(accountStatus = "suspended").isAccountBlocked)
        assertTrue(activeUser.copy(accountStatus = "banned").isAccountBlocked)

        // Blocked via backward-compatible isBlocked boolean even if accountStatus is missing/active
        assertTrue(activeUser.copy(accountStatus = "active", isBlocked = true).isAccountBlocked)
        assertTrue(activeUser.copy(accountStatus = "", isBlocked = true).isAccountBlocked)

        // Unblocked state restores active access
        val unblocked = activeUser.copy(
            accountStatus = "active",
            isBlocked = false,
            blockReason = ""
        )
        assertFalse(unblocked.isAccountBlocked)
    }

    @Test
    fun blockedAccountState_preservesActualReasonAndSupportEmail() {
        val withReason = com.example.data.model.BlockedAccountState(
            userId = "uid_blocked_1",
            email = "player@example.com",
            reason = "Match fixing / teaming in tournament",
            blockedBy = "admin@moinbattle.com"
        )
        assertEquals("Match fixing / teaming in tournament", withReason.reason)
        assertEquals("moinbattlehelp@gmail.com", withReason.supportEmail)
        assertEquals("admin@moinbattle.com", withReason.blockedBy)

        val defaultState = com.example.data.model.BlockedAccountState(userId = "uid_blocked_2")
        assertEquals("moinbattlehelp@gmail.com", defaultState.supportEmail)
        assertTrue(defaultState.reason.isNotBlank())
    }

    @Test
    fun reconcileTransactionsWithWithdrawals_collapsesDuplicateSuccessWithdrawalDocsIntoSingleRow() {
        val userId = "user_wd_dup_1"
        val withdrawal = com.example.data.model.Withdrawal(
            id = "w_dup_555",
            userId = userId,
            amount = 200.0,
            amountPaise = 20000L,
            upiId = "realplayer@upi",
            payoutMethod = "UPI",
            status = "SUCCESS",
            paymentReference = "UTR9988776655",
            transactionId = "withdrawal_w_dup_555",
            requestId = "req_dup_555",
            createdAt = com.google.firebase.Timestamp(1700000000L, 0),
            updatedAt = com.google.firebase.Timestamp(1700000120L, 0)
        )
        // Original pending withdrawal tx updated to SUCCESS
        val originalSuccessTx = com.example.data.model.WalletTransaction(
            id = "withdrawal_w_dup_555",
            userId = userId,
            type = "WITHDRAWAL",
            amount = 200.0,
            balanceType = "WINNING",
            title = "Withdrawal to UPI",
            description = "UPI: realplayer@upi",
            status = "SUCCESS",
            withdrawalId = "w_dup_555",
            requestId = "req_dup_555",
            createdAt = com.google.firebase.Timestamp(1700000000L, 0)
        )
        // Duplicate second SUCCESS tx erroneously created by an external Admin Web Panel
        val duplicateAdminSuccessTx = com.example.data.model.WalletTransaction(
            id = "admin_auto_tx_999",
            userId = userId,
            type = "WITHDRAWAL",
            amount = 200.0,
            balanceType = "WINNING",
            title = "Withdrawal Approved",
            description = "Paid ref UTR9988776655",
            status = "SUCCESS",
            withdrawalId = "w_dup_555",
            orderId = "UTR9988776655",
            createdAt = com.google.firebase.Timestamp(1700000120L, 0)
        )

        val reconciled = com.example.data.repository.TournamentRepository.reconcileTransactionsWithWithdrawals(
            userId = userId,
            rawTransactions = listOf(originalSuccessTx, duplicateAdminSuccessTx),
            withdrawals = listOf(withdrawal)
        )

        assertEquals("Must collapse duplicate SUCCESS withdrawal transactions into strictly 1 row", 1, reconciled.size)
        assertEquals("WITHDRAWAL", reconciled[0].type)
        assertEquals("SUCCESS", reconciled[0].status)
        assertEquals(200.0, reconciled[0].amount, 0.001)
    }

    @Test
    fun supportTicket_normalizedStatusAndClosedLockBehavior() {
        val openTicket = com.example.data.model.SupportTicket(
            id = "t_100",
            userId = "u_100",
            subject = "Deposit pending",
            message = "Submitted UTR 10 mins ago",
            status = "In Progress",
            lastMessage = "Admin: Checking with bank"
        )
        assertEquals("IN_PROGRESS", openTicket.normalizedStatus)
        assertFalse(openTicket.isClosed)
        assertEquals("Admin: Checking with bank", openTicket.effectiveLastMessage)
        assertEquals("u_100", openTicket.effectiveUserId)

        val closedTicket = openTicket.copy(status = "closed")
        assertEquals("CLOSED", closedTicket.normalizedStatus)
        assertTrue(closedTicket.isClosed)
        assertEquals("CLOSED", closedTicket.displayStatusLabel)
    }

    @Test
    fun tournamentPrizeCalculator_autoUpdatesKillPrizeFromMatchPrizePool() {
        assertEquals(25, com.example.data.model.TournamentPrizeCalculator.calculateAutoPerKill(1200, 48))
        assertEquals(50, com.example.data.model.TournamentPrizeCalculator.calculateAutoPerKill(2400, 48))
        assertEquals(100, com.example.data.model.TournamentPrizeCalculator.calculateAutoPerKill(200, 2))
        assertEquals(0, com.example.data.model.TournamentPrizeCalculator.calculateAutoPerKill(0, 48))
        assertEquals(0, com.example.data.model.TournamentPrizeCalculator.calculateAutoPerKill(1000, 0))

        // Kill prize calculation from per-kill rate
        assertEquals(125, com.example.data.model.TournamentPrizeCalculator.calculateKillPrize(5, 25))
        assertEquals(0, com.example.data.model.TournamentPrizeCalculator.calculateKillPrize(-2, 25))

        // When Admin sets only prizePool (perKillReward = 0), effectivePerKillReward auto-updates
        val autoKillTournament = Tournament(
            id = "t_auto_kill",
            title = "Evening BR",
            prizePool = 1440,
            perKillReward = 0,
            totalSlots = 48
        )
        assertEquals(30, autoKillTournament.effectivePerKillReward)

        // When Admin sets an explicit perKillReward, it is respected
        val customKillTournament = autoKillTournament.copy(perKillReward = 45)
        assertEquals(45, customKillTournament.effectivePerKillReward)
    }

    @Test
    fun leaderboard_autoUpdatesTodayWhenAdminAwardsKillAndPrizeToJoinedPlayer() {
        val nowMillis = 1765200000_000L // Reference current time
        val threeDaysAgoTs = com.google.firebase.Timestamp((nowMillis - 3L * 24L * 3600L * 1000L) / 1000L, 0)
        val todayTs = com.google.firebase.Timestamp((nowMillis - 60_000L) / 1000L, 0)
        val tournamentCompletedLaterTs = com.google.firebase.Timestamp((nowMillis - 10_000L) / 1000L, 0)

        // Joined player received 6 kills (rate ₹25/kill -> ₹150) today for a match joined 3 days ago
        val matchResult = com.example.data.model.VerifiedWinning(
            id = "m1_player1",
            userId = "player1",
            ffName = "MoinPro",
            ffUid = "1234567890",
            tournamentId = "m1",
            amount = 0.0, // Auto-calculate from perKillRate
            kills = 6,
            perKillRate = 25.0,
            status = "approved",
            createdAt = threeDaysAgoTs,
            updatedAt = todayTs,
            sourcePriority = 3
        )
        // Newer zero-value embedded tournament snapshot (e.g., tournament doc marked completed later)
        val staleEmbeddedZero = com.example.data.model.VerifiedWinning(
            id = "embedded_m1_player1",
            userId = "player1",
            ffName = "MoinPro",
            ffUid = "1234567890",
            tournamentId = "m1",
            amount = 0.0,
            kills = 0,
            perKillRate = 25.0,
            status = "approved",
            createdAt = tournamentCompletedLaterTs,
            updatedAt = tournamentCompletedLaterTs,
            sourcePriority = 0
        )

        val merged = com.example.data.repository.TournamentRepository.mergeAllWinningSources(
            verifiedWinnings = emptyList(),
            paidRegistrations = emptyList(),
            tournamentResults = listOf(staleEmbeddedZero),
            matchResults = listOf(matchResult),
            tournamentPerKillRates = mapOf("m1" to 25.0)
        )
        assertEquals(1, merged.size)
        assertEquals(6, merged[0].kills)
        assertEquals(150.0, merged[0].amount, 0.01)

        // Daily, Weekly, and Monthly leaderboards must ALL reflect the player immediately
        for (filter in listOf("Daily", "Weekly", "Monthly")) {
            val board = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
                filter = filter,
                winnings = merged,
                nowMillis = nowMillis,
                tournamentPerKillRates = mapOf("m1" to 25.0)
            )
            assertEquals("Expected player on $filter leaderboard", 1, board.size)
            assertEquals("player1", board[0].userId)
            assertEquals(6, board[0].totalKills)
            assertEquals(150.0, board[0].totalEarnings, 0.01)
        }
    }

    @Test
    fun promoRuleHelpers_matchStrictFirestoreRuleCountRewardAndListPreservation() {
        // 1. String count field must not desync promoUsedCount(incoming) == promoUsedCount(existing) + 1
        val promoWithStringCount = mapOf<String, Any?>(
            "code" to "MOIN50",
            "rewardAmount" to "999", // String -> ignored by Firestore promoReward()
            "amount" to 25.0,        // Numeric -> authoritative reward in rules
            "redemptionCount" to 0L,
            "usedCount" to "5",      // String -> ignored by Firestore promoUsedCount()
            "usedByUsers" to listOf(12345L, "old_uid"), // Mixed legacy types must be preserved for hasAll()
            "enabled" to true
        )
        assertEquals(25.0, com.example.data.repository.TournamentRepository.extractStrictRulePromoReward(promoWithStringCount), 0.001)
        assertEquals(0.0, com.example.data.repository.TournamentRepository.extractStrictRulePromoUsedCount(promoWithStringCount), 0.001)
        assertTrue(com.example.data.repository.TournamentRepository.isStrictRulePromoEnabled(promoWithStringCount))

        val promoUpdates = com.example.data.repository.TournamentRepository.buildRuleSafePromoUpdates(promoWithStringCount, "uid_new")
        assertEquals(1L, promoUpdates["redemptionCount"])
        assertEquals(1L, promoUpdates["usedCount"])
        val updatedList = promoUpdates["usedByUsers"] as List<*>
        assertTrue("Legacy non-String elements must remain intact for Firestore hasAll()", updatedList.contains(12345L))
        assertTrue(updatedList.contains("old_uid"))
        assertTrue(updatedList.contains("uid_new"))

        // 2. Strict boolean enabled check catches non-boolean or false alias flags
        assertFalse(com.example.data.repository.TournamentRepository.isStrictRulePromoEnabled(mapOf("enabled" to true, "active" to false)))
        assertFalse(com.example.data.repository.TournamentRepository.isStrictRulePromoEnabled(mapOf("enabled" to "true")))
        assertFalse(com.example.data.repository.TournamentRepository.isStrictRulePromoEnabled(mapOf("disabled" to true)))
        assertFalse(com.example.data.repository.TournamentRepository.isStrictRulePromoEnabled(mapOf("status" to "Inactive")))
    }

    @Test
    fun promoRuleHelpers_walletAndUserUpdatesKeepBalanceTransitionValidWithLegacyAndStringFields() {
        // 1. Wallet with corrupt non-number String mainBalance ("100") must sanitize mainBalance to 0.0
        //    so Firestore rule `incoming().mainBalance is number && >= 0` passes without blowing up delta
        val legacyWallet = mapOf<String, Any?>(
            "uid" to "",
            "mainBalance" to "100",
            "bonusBalance" to 5.0,
            "winningBalance" to 20.0
        )
        val walletUpdates = com.example.data.repository.TournamentRepository.buildRuleSafeWalletPromoUpdates(
            walletData = legacyWallet,
            effectiveUserId = "uid_1",
            promoId = "MOIN10",
            rewardAmount = 10.0,
            rewardType = "BONUS"
        )
        assertEquals("uid_1", walletUpdates["uid"])
        assertEquals(15.0, walletUpdates["bonusBalance"] as Double, 0.001)
        assertEquals(0.0, walletUpdates["mainBalance"] as Double, 0.001)
        assertFalse("Valid numeric winningBalance should stay untouched", walletUpdates.containsKey("winningBalance"))
        assertTrue(
            "Wallet delta must strictly satisfy Firestore isValidWalletBalanceTransition",
            com.example.data.repository.TournamentRepository.isStrictRulePromoBalanceTransitionValid(
                existingData = legacyWallet,
                updates = walletUpdates,
                ruleReward = 10.0
            )
        )

        // 2. Minimal legacy promo schema only writes primary list + primary count + updatedAt
        val dualFieldPromo = mapOf<String, Any?>(
            "usedByUsers" to listOf("old_u"),
            "usedBy" to listOf("old_u"),
            "redemptionCount" to 1L,
            "usedCount" to 1L
        )
        val minimalPromoUpdates = com.example.data.repository.TournamentRepository.buildRuleSafePromoUpdates(
            promoData = dualFieldPromo,
            effectiveUserId = "uid_1",
            minimalLegacySchema = true
        )
        assertEquals(setOf("usedByUsers", "redemptionCount", "updatedAt"), minimalPromoUpdates.keys)
        assertEquals(2L, minimalPromoUpdates["redemptionCount"])

        // 3. User doc with String mainBalance + numeric balance + mismatched uid must stay within rule delta
        val legacyUser = mapOf<String, Any?>(
            "uid" to "wrong_uid",
            "mainBalance" to "200",
            "bonusBalance" to 0.0,
            "balance" to 50.0
        )
        val userUpdates = com.example.data.repository.TournamentRepository.buildRuleSafeUserPromoUpdates(
            userData = legacyUser,
            effectiveUserId = "uid_1",
            promoId = "MOIN10",
            rewardAmount = 10.0,
            rewardType = "BONUS"
        )
        assertEquals("uid_1", userUpdates["uid"])
        assertEquals(10.0, userUpdates["bonusBalance"] as Double, 0.001)
        assertEquals(60.0, userUpdates["balance"] as Double, 0.001)
        assertTrue(
            "User delta must strictly satisfy Firestore isValidUserBalanceTransition",
            com.example.data.repository.TournamentRepository.isStrictRulePromoBalanceTransitionValid(
                existingData = legacyUser,
                updates = userUpdates,
                ruleReward = 10.0
            )
        )
    }

    @Test
    fun leaderboard_onlyIncludesMatchPrizesAndStrictlyFiltersDailyWeeklyMonthly() {
        val dayMs = 24L * 60L * 60L * 1000L
        // Anchor at 2026-12-15 15:00:00 IST
        val nowMillis = com.example.util.MatchTimeHelper.parseAnyTimestampMillis("2026-12-15 15:00:00")!!
        fun tsDaysAgo(days: Long, extraMinusMs: Long = 0L) =
            com.google.firebase.Timestamp(java.util.Date(nowMillis - days * dayMs - extraMinusMs))

        val winToday = com.example.data.model.VerifiedWinning(
            id = "m_today_u1",
            userId = "u_today",
            ffName = "TodayWinner",
            tournamentId = "m_today",
            amount = 50.0,
            kills = 5,
            status = "approved",
            createdAt = tsDaysAgo(0, 60_000L),
            updatedAt = tsDaysAgo(0, 60_000L),
            sourcePriority = 3
        )
        val winYesterday = com.example.data.model.VerifiedWinning(
            id = "m_yest_u2",
            userId = "u_week",
            ffName = "WeekWinner",
            tournamentId = "m_yest",
            amount = 80.0,
            kills = 4,
            status = "approved",
            createdAt = tsDaysAgo(1),
            updatedAt = tsDaysAgo(1),
            sourcePriority = 3
        )
        val winSixDaysAgo = com.example.data.model.VerifiedWinning(
            id = "m_6d_u2",
            userId = "u_week",
            ffName = "WeekWinner",
            tournamentId = "m_6d",
            amount = 20.0,
            kills = 2,
            status = "approved",
            createdAt = tsDaysAgo(6),
            updatedAt = tsDaysAgo(6),
            sourcePriority = 3
        )
        val winTenDaysAgo = com.example.data.model.VerifiedWinning(
            id = "m_10d_u3",
            userId = "u_month",
            ffName = "MonthWinner",
            tournamentId = "m_10d",
            amount = 120.0,
            kills = 6,
            status = "approved",
            createdAt = tsDaysAgo(10),
            updatedAt = tsDaysAgo(10),
            sourcePriority = 3
        )
        // Lower-priority embedded tournament edit today MUST NOT pull 10-day-old match result into Daily/Weekly!
        val embeddedTenDaysAgoEditedToday = com.example.data.model.VerifiedWinning(
            id = "embedded_m_10d_u3",
            userId = "u_month",
            ffName = "MonthWinner",
            tournamentId = "m_10d",
            amount = 120.0,
            kills = 6,
            status = "approved",
            createdAt = tsDaysAgo(0, 10_000L),
            updatedAt = tsDaysAgo(0, 10_000L),
            sourcePriority = 0
        )
        val winOld35DaysAgo = com.example.data.model.VerifiedWinning(
            id = "m_old_u4",
            userId = "u_old",
            ffName = "OldWinner",
            tournamentId = "m_old",
            amount = 500.0,
            kills = 20,
            status = "approved",
            createdAt = tsDaysAgo(35),
            updatedAt = tsDaysAgo(35),
            sourcePriority = 3
        )
        // Non-match admin credit & undated records must NEVER appear
        val adminCreditRecord = com.example.data.model.VerifiedWinning(
            id = "admin_credit_u5",
            userId = "u_admin_bal",
            ffName = "AdminCredited",
            tournamentId = "",
            tournamentTitle = "Admin Balance Credit",
            amount = 1000.0,
            kills = 0,
            status = "approved",
            createdAt = tsDaysAgo(0, 30_000L),
            updatedAt = tsDaysAgo(0, 30_000L),
            sourcePriority = 2
        )
        val undatedRecord = com.example.data.model.VerifiedWinning(
            id = "m_undated_u6",
            userId = "u_undated",
            ffName = "UndatedPlayer",
            tournamentId = "m_undated",
            amount = 300.0,
            kills = 10,
            status = "approved",
            createdAt = null,
            updatedAt = null,
            sourcePriority = 2
        )
        val adminBalanceOnlyUsers = mapOf(
            "u_admin_bal" to com.example.data.model.UserProfile(
                id = "u_admin_bal",
                userId = "u_admin_bal",
                ffName = "AdminCredited",
                winningBalance = 999.0,
                totalWon = 999.0,
                updatedAt = tsDaysAgo(0, 10_000L)
            )
        )
        val staleAdminLbEntry = listOf(
            com.example.data.model.LeaderboardPlayer(
                userId = "u_stale_lb",
                ffName = "StaleAllTime",
                totalEarnings = 777.0,
                totalKills = 30
            )
        )

        val merged = com.example.data.repository.TournamentRepository.mergeAllWinningSources(
            verifiedWinnings = listOf(adminCreditRecord, undatedRecord),
            tournamentResults = listOf(embeddedTenDaysAgoEditedToday),
            matchResults = listOf(winToday, winYesterday, winSixDaysAgo, winTenDaysAgo, winOld35DaysAgo)
        )

        // 1. DAILY: strictly TODAY only (u_today = ₹50)
        val daily = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "Daily",
            winnings = merged,
            usersById = adminBalanceOnlyUsers,
            nowMillis = nowMillis,
            adminLeaderboardEntries = staleAdminLbEntry
        )
        assertEquals(listOf("u_today"), daily.map { it.userId })
        assertEquals(50.0, daily[0].totalEarnings, 0.01)

        // 2. WEEKLY: strictly last 1 week / 7 days (u_week = ₹80+₹20 = ₹100, u_today = ₹50)
        val weekly = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "Weekly",
            winnings = merged,
            usersById = adminBalanceOnlyUsers,
            nowMillis = nowMillis,
            adminLeaderboardEntries = staleAdminLbEntry
        )
        assertEquals(listOf("u_week", "u_today"), weekly.map { it.userId })
        assertEquals(100.0, weekly[0].totalEarnings, 0.01)
        assertEquals(50.0, weekly[1].totalEarnings, 0.01)

        // 3. MONTHLY: strictly last 1 month / 30 days (u_month = ₹120, u_week = ₹100, u_today = ₹50; excludes 35d old & admin balance!)
        val monthly = com.example.data.repository.TournamentRepository.buildLeaderboardPlayers(
            filter = "Monthly",
            winnings = merged,
            usersById = adminBalanceOnlyUsers,
            nowMillis = nowMillis,
            adminLeaderboardEntries = staleAdminLbEntry
        )
        assertEquals(listOf("u_month", "u_week", "u_today"), monthly.map { it.userId })
        assertEquals(120.0, monthly[0].totalEarnings, 0.01)
        assertEquals(100.0, monthly[1].totalEarnings, 0.01)
        assertEquals(50.0, monthly[2].totalEarnings, 0.01)

        // Confirm non-match credit text detector rejects admin/bonus/deposit/promo/spin but allows match/booyah prizes
        assertTrue(com.example.data.repository.TournamentRepository.isNonMatchCreditText("ADMIN_CREDIT"))
        assertTrue(com.example.data.repository.TournamentRepository.isNonMatchCreditText("DEPOSIT"))
        assertTrue(com.example.data.repository.TournamentRepository.isNonMatchCreditText("SIGNUP_BONUS"))
        assertFalse(com.example.data.repository.TournamentRepository.isNonMatchCreditText("MATCH_WIN"))
        assertFalse(com.example.data.repository.TournamentRepository.isNonMatchCreditText("Booyah Bonus"))
    }
}






