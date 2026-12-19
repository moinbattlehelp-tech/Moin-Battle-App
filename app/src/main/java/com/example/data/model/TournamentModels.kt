package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp

@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val fullName: String = "",
    val ffName: String = "",
    val ffUid: String = "",
    val mobileNumber: String = "",
    val referralCode: String = "",
    val referredBy: String = "",
    val isBlocked: Boolean = false,
    val accountStatus: String = "active", // active, blocked, deleted (server/admin controlled)
    val blockReason: String = "",
    val blockedAt: Timestamp? = null,
    val blockedBy: String = "",
    val role: String = "user",
    val isAdmin: Boolean = false,
    val isTestUser: Boolean = false,
    val accountType: String = "REAL", // REAL or TEST (server/admin controlled)
    val avatarUrl: String = "",
    val kycStatus: String = "not_submitted", // not_submitted, pending, verified, rejected
    val balance: Double = 0.0,
    val walletBalance: Double = 0.0,
    val mainBalance: Double = 0.0,
    val winningBalance: Double = 0.0,
    val bonusBalance: Double = 0.0,
    val totalDeposited: Double = 0.0,
    val totalWithdrawn: Double = 0.0,
    val totalWon: Double = 0.0,
    val totalKills: Int = 0,
    val totalWins: Int = 0,
    val matchesPlayed: Int = 0,
    val ffNameLastChangedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    companion object {
        const val FF_NAME_CHANGE_COOLDOWN_DAYS = 60L
        const val FF_NAME_CHANGE_COOLDOWN_MILLIS = FF_NAME_CHANGE_COOLDOWN_DAYS * 24L * 60L * 60L * 1000L
        private const val ONE_DAY_MILLIS = 24L * 60L * 60L * 1000L
        val BLOCKED_ACCOUNT_STATUSES = setOf("blocked", "suspended", "banned")
    }

    val isAccountBlocked: Boolean
        get() = isBlocked ||
            accountStatus.trim().lowercase(java.util.Locale.US) in BLOCKED_ACCOUNT_STATUSES

    val isTestAccount: Boolean
        get() = isTestUser ||
            accountType.trim().uppercase(java.util.Locale.US) in setOf("TEST", "TEST_USER", "DEMO", "SANDBOX") ||
            role.trim().lowercase(java.util.Locale.US) in setOf("test", "test_user", "tester", "demo")

    val isAdminAccount: Boolean
        get() = isAdmin ||
            role.trim().lowercase(java.util.Locale.US) in setOf("admin", "superadmin", "super_admin")

    val effectiveBalance: Double
        get() = when {
            walletBalance > 0.0 -> walletBalance
            balance > 0.0 -> balance
            (mainBalance + winningBalance + bonusBalance) > 0.0 -> mainBalance + winningBalance + bonusBalance
            else -> walletBalance.coerceAtLeast(balance)
        }

    fun canChangeFfName(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (ffName.isBlank()) return true
        val lastChangedMillis = ffNameLastChangedAt?.toDate()?.time ?: return true
        return (nowMillis - lastChangedMillis) >= FF_NAME_CHANGE_COOLDOWN_MILLIS
    }

    fun daysUntilFfNameChange(nowMillis: Long = System.currentTimeMillis()): Int {
        if (canChangeFfName(nowMillis)) return 0
        val lastChangedMillis = ffNameLastChangedAt?.toDate()?.time ?: return 0
        val remainingMillis = (lastChangedMillis + FF_NAME_CHANGE_COOLDOWN_MILLIS - nowMillis).coerceAtLeast(0L)
        return kotlin.math.ceil(remainingMillis.toDouble() / ONE_DAY_MILLIS.toDouble())
            .toInt()
            .coerceIn(1, FF_NAME_CHANGE_COOLDOWN_DAYS.toInt())
    }
}

data class BlockedAccountState(
    val userId: String = "",
    val email: String = "",
    val reason: String = "Policy violation or suspicious activity detected by Admin.",
    val blockedBy: String = "",
    val blockedAtMillis: Long? = null,
    val supportEmail: String = "moinbattlehelp@gmail.com"
)

@IgnoreExtraProperties
data class Wallet(
    @DocumentId val id: String = "",
    val userId: String = "",
    val mainBalance: Double = 0.0,
    val bonusBalance: Double = 0.0,
    val winningBalance: Double = 0.0,
    val totalDeposited: Double = 0.0,
    val totalWithdrawn: Double = 0.0,
    val totalWon: Double = 0.0,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val totalBalance: Double get() = mainBalance + bonusBalance + winningBalance
    // MAIN BALANCE = TOTAL USABLE WALLET BALANCE
    val displayMainBalance: Double get() = (mainBalance + bonusBalance + winningBalance).coerceAtLeast(mainBalance)
    val depositBalance: Double get() = mainBalance
}

@IgnoreExtraProperties
data class MatchSlotOccupant(
    val slotNumber: Int = 0,
    val userId: String = "",
    val ingameName: String = "",
    val ffUid: String = "",
    val teamMembers: String = "",
    val kills: Int = 0,
    val prizeWon: Double = 0.0,
    val isPaid: Boolean = false,
    @ServerTimestamp val joinedAt: Timestamp? = null
)

enum class JoinMatchErrorCode {
    AUTH_REQUIRED,
    INSUFFICIENT_BALANCE,
    SLOT_TAKEN,
    MATCH_FULL,
    ALREADY_JOINED,
    MATCH_NOT_OPEN,
    REGISTRATION_CLOSED,
    DEADLINE_PASSED,
    INVALID_TOURNAMENT,
    RATE_LIMITED,
    NETWORK_ERROR,
    PERMISSION_DENIED,
    SERVER_ERROR
}

const val INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE =
    "Insufficient Wallet Balance. Please Add Money to Join This Match."

class JoinMatchException(
    val code: JoinMatchErrorCode,
    override val message: String,
    cause: Throwable? = null
) : Exception(message, cause)

data class MatchJoinSuccessDetails(
    val tournamentId: String = "",
    val matchTitle: String = "",
    val matchType: String = "",
    val map: String = "",
    val matchDate: String = "",
    val matchTime: String = "",
    val slotNumber: Int = 0,
    val ingameName: String = "",
    val entryFee: Int = 0,
    val remainingBalance: Double = 0.0
)

object TournamentPrizeCalculator {
    fun calculateAutoPerKill(prizePool: Int, totalSlots: Int): Int {
        if (prizePool <= 0 || totalSlots <= 0) return 0
        return (prizePool / totalSlots).coerceAtLeast(0)
    }

    fun calculateKillPrize(kills: Int, perKillReward: Int): Int {
        return (kills.coerceAtLeast(0) * perKillReward.coerceAtLeast(0))
    }

    fun calculateKillPrizeDouble(kills: Int, perKillReward: Double): Double {
        return (kills.coerceAtLeast(0).toDouble() * perKillReward.coerceAtLeast(0.0))
    }

    fun resolveCombinedMatchPrize(
        explicitTotalAmount: Double,
        killPrize: Double = 0.0,
        booyahPrize: Double = 0.0,
        kills: Int = 0,
        perKillRate: Double = 0.0
    ): Double {
        val safeExplicit = explicitTotalAmount.coerceAtLeast(0.0)
        val safeKillPrize = if (killPrize > 0.0) {
            killPrize
        } else {
            calculateKillPrizeDouble(kills, perKillRate)
        }
        val safeBooyahPrize = booyahPrize.coerceAtLeast(0.0)
        val combinedComponents = safeKillPrize + safeBooyahPrize
        return maxOf(safeExplicit, combinedComponents)
    }

    /**
     * Resolves a player's effective kills for a match result.
     * Uses explicit kills when recorded (> 0). When Admin/Web Panel only saved the cash prize
     * (kills == 0, amount > 0) for a match with a known per-kill rate, derives kills accurately
     * from the kill-prize portion (totalAmount - booyahPrize) / perKillRate.
     */
    fun resolveEffectiveKills(
        explicitKills: Int,
        totalAmount: Double,
        killPrize: Double = 0.0,
        booyahPrize: Double = 0.0,
        perKillRate: Double = 0.0
    ): Int {
        val safeExplicit = explicitKills.coerceAtLeast(0)
        if (safeExplicit > 0) return safeExplicit
        val safeRate = perKillRate.coerceAtLeast(0.0)
        if (safeRate <= 0.0) return 0
        val killPortion = when {
            killPrize > 0.0 -> killPrize
            totalAmount > 0.0 -> (totalAmount - booyahPrize.coerceAtLeast(0.0)).coerceAtLeast(0.0)
            else -> 0.0
        }
        if (killPortion + 0.001 < safeRate) return 0
        return kotlin.math.floor((killPortion + 0.001) / safeRate).toInt().coerceAtLeast(0)
    }

    /**
     * Per-match win-rate contribution based on finishing rank/number (#1, #2, #3, ...).
     * Higher rank increases Win Rate (#1 = 100%), lower rank decreases Win Rate (#2 = 80%, #3 = 65%, ...),
     * and non-winning finishes drop Win Rate (0%).
     */
    fun winRateScoreForRank(rank: Int, isWinner: Boolean): Double {
        if (!isWinner) return 0.0
        return when {
            rank <= 1 -> 100.0
            rank == 2 -> 80.0
            rank == 3 -> 65.0
            rank == 4 -> 50.0
            rank == 5 -> 40.0
            rank == 6 -> 35.0
            rank == 7 -> 30.0
            rank == 8 -> 25.0
            rank == 9 -> 20.0
            rank == 10 -> 15.0
            else -> 10.0
        }
    }
}

/**
 * Single authoritative wallet balance resolver for match entry checks.
 * When a live Wallet document exists, ALWAYS trust Wallet.totalBalance (never inflate by
 * taking maxOf against stale UserProfile balance fields or double-counting components).
 */
internal fun resolveAuthoritativeWalletBalance(
    wallet: Wallet?,
    userProfile: UserProfile?
): Double {
    if (wallet != null) {
        return wallet.totalBalance.coerceAtLeast(0.0)
    }
    return (userProfile?.effectiveBalance ?: 0.0).coerceAtLeast(0.0)
}

internal fun hasSufficientBalanceForMatch(
    availableBalance: Double,
    entryFee: Int
): Boolean {
    if (entryFee <= 0) return true
    if (!availableBalance.isFinite() || availableBalance < 0.0) return false
    val availablePaise = kotlin.math.round(availableBalance * 100.0).toLong()
    val requiredPaise = entryFee.toLong() * 100L
    return availablePaise >= requiredPaise
}

data class ProfileMatchStats(
    val matches: Int = 0,
    val wins: Int = 0,
    val kills: Int = 0,
    val winRatePercent: Int = 0
)

private data class MergedProfileMatchOutcome(
    val kills: Int = 0,
    val prize: Double = 0.0,
    val isWin: Boolean = false,
    val matchRank: Int = 0,
    val hasAuthoritativeResult: Boolean = false
)

internal fun calculateProfileMatchStats(
    userProfile: UserProfile?,
    registrations: List<Registration>,
    matchResults: List<VerifiedWinning> = emptyList(),
    tournaments: List<Tournament> = emptyList()
): ProfileMatchStats {
    val tournamentPerKillRates = HashMap<String, Double>(tournaments.size)
    for (t in tournaments) {
        val rate = t.effectivePerKillReward.toDouble()
        if (t.id.isNotBlank() && rate > 0.0) {
            tournamentPerKillRates[t.id.trim()] = rate
        }
    }

    val targetUid = userProfile?.userId?.trim().orEmpty()
    val targetFfUid = userProfile?.ffUid?.trim().orEmpty()
    val rejectedResultStatuses = setOf("rejected", "declined", "cancelled", "canceled", "failed", "pending", "unpaid", "invalid")

    // Compute each player's 1-based rank/number (#1, #2, #3...) per tournament from ALL match results
    val rankByTournamentAndPlayer = HashMap<String, Map<String, Int>>()
    val resultsByTournament = LinkedHashMap<String, MutableList<VerifiedWinning>>()
    for (res in matchResults) {
        val st = res.status.trim().lowercase(java.util.Locale.US)
        if (st in rejectedResultStatuses) continue
        val tId = res.tournamentId.trim()
        if (tId.isBlank()) continue
        resultsByTournament.getOrPut(tId) { mutableListOf() }.add(res)
    }
    for ((tId, tResults) in resultsByTournament) {
        val matchRate = tournamentPerKillRates[tId] ?: 0.0
        val dedupByPlayer = LinkedHashMap<String, VerifiedWinning>()
        for (res in tResults) {
            val pKey = res.userId.trim().ifBlank { res.ffUid.trim() }.ifBlank { res.ffName.trim().lowercase(java.util.Locale.US) }.ifBlank { res.id }
            if (pKey.isBlank()) continue
            val rate = res.perKillRate.takeIf { it > 0.0 } ?: matchRate
            val resolvedAmt = TournamentPrizeCalculator.resolveCombinedMatchPrize(
                explicitTotalAmount = res.amount,
                killPrize = res.killPrize,
                booyahPrize = res.booyahPrize,
                kills = res.kills,
                perKillRate = rate
            )
            val resolvedKills = TournamentPrizeCalculator.resolveEffectiveKills(
                explicitKills = res.kills,
                totalAmount = resolvedAmt,
                killPrize = res.killPrize,
                booyahPrize = res.booyahPrize,
                perKillRate = rate
            )
            val normalized = res.copy(amount = resolvedAmt, kills = resolvedKills, perKillRate = rate)
            val prev = dedupByPlayer[pKey]
            if (prev == null || normalized.amount > prev.amount || normalized.kills > prev.kills) {
                dedupByPlayer[pKey] = normalized
            }
        }
        val sortedStandings = dedupByPlayer.values.sortedWith(
            compareBy<VerifiedWinning> { if (it.rank > 0) it.rank else Int.MAX_VALUE }
                .thenByDescending { it.amount }
                .thenByDescending { it.kills }
                .thenByDescending { if (it.isBooyah || it.booyahPrize > 0.0) 1 else 0 }
                .thenBy { it.ffName.lowercase(java.util.Locale.US) }
        )
        val playerRankMap = HashMap<String, Int>()
        sortedStandings
            .filter { it.rank > 0 || it.amount > 0.0 || it.isBooyah || it.booyahPrize > 0.0 }
            .forEachIndexed { index, entry ->
                val effectiveRank = if (entry.rank > 0) entry.rank else (index + 1)
                if (entry.userId.isNotBlank()) playerRankMap[entry.userId.trim()] = effectiveRank
                if (entry.ffUid.isNotBlank()) playerRankMap[entry.ffUid.trim()] = effectiveRank
                if (entry.ffName.isNotBlank()) playerRankMap[entry.ffName.trim().lowercase(java.util.Locale.US)] = effectiveRank
            }
        rankByTournamentAndPlayer[tId] = playerRankMap
    }

    val activeRegs = registrations.filter { reg ->
        val st = reg.status.trim().lowercase(java.util.Locale.US)
        st !in setOf("cancelled", "canceled", "rejected", "refunded")
    }
    val byMatch = LinkedHashMap<String, MergedProfileMatchOutcome>()
    for (reg in activeRegs) {
        val key = reg.tournamentId.ifBlank { reg.matchId }.ifBlank { reg.id }
        val st = reg.status.trim().lowercase(java.util.Locale.US)
        val regWin = reg.prizeWon > 0.0 || reg.isPaid || st in setOf("paid", "winner", "won")
        val matchRate = tournamentPerKillRates[key.trim()] ?: 0.0
        val regKills = TournamentPrizeCalculator.resolveEffectiveKills(
            explicitKills = reg.kills,
            totalAmount = reg.prizeWon,
            perKillRate = matchRate
        )
        val standingsForMatch = rankByTournamentAndPlayer[key.trim()]
        val computedRank = standingsForMatch?.get(targetUid)
            ?: standingsForMatch?.get(targetFfUid)
            ?: 0
        val existing = byMatch[key]
        if (existing == null || reg.prizeWon > existing.prize || regKills > existing.kills) {
            byMatch[key] = MergedProfileMatchOutcome(
                kills = maxOf(existing?.kills ?: 0, regKills),
                prize = maxOf(existing?.prize ?: 0.0, reg.prizeWon.coerceAtLeast(0.0)),
                isWin = (existing?.isWin == true) || regWin,
                matchRank = if (computedRank > 0) computedRank else (existing?.matchRank ?: 0),
                hasAuthoritativeResult = existing?.hasAuthoritativeResult == true
            )
        }
    }

    var matchedResultCount = 0
    for (res in matchResults) {
        val belongsToUser = when {
            targetUid.isBlank() && targetFfUid.isBlank() -> true
            targetUid.isNotBlank() && res.userId.trim() == targetUid -> true
            targetFfUid.isNotBlank() && res.ffUid.trim() == targetFfUid -> true
            else -> false
        }
        if (!belongsToUser) continue

        val st = res.status.trim().lowercase(java.util.Locale.US)
        if (st in rejectedResultStatuses) continue

        matchedResultCount++
        val key = res.tournamentId.trim().ifBlank { res.id.trim() }
        if (key.isBlank()) continue

        val rate = res.perKillRate.takeIf { it > 0.0 } ?: (tournamentPerKillRates[key] ?: 0.0)
        val resolvedPrize = TournamentPrizeCalculator.resolveCombinedMatchPrize(
            explicitTotalAmount = res.amount,
            killPrize = res.killPrize,
            booyahPrize = res.booyahPrize,
            kills = res.kills,
            perKillRate = rate
        )
        val resultKills = TournamentPrizeCalculator.resolveEffectiveKills(
            explicitKills = res.kills,
            totalAmount = resolvedPrize,
            killPrize = res.killPrize,
            booyahPrize = res.booyahPrize,
            perKillRate = rate
        )
        val resultWin = res.isBooyah || res.booyahPrize > 0.0 || resolvedPrize > 0.0 || st in setOf("paid", "winner", "won")
        val standingsForMatch = rankByTournamentAndPlayer[key]
        val resolvedRank = res.rank.takeIf { it > 0 }
            ?: standingsForMatch?.get(res.userId.trim())
            ?: standingsForMatch?.get(res.ffUid.trim())
            ?: standingsForMatch?.get(targetUid)
            ?: standingsForMatch?.get(targetFfUid)
            ?: if (res.isBooyah || res.booyahPrize > 0.0) 1 else 0

        val existing = byMatch[key]
        if (existing == null) {
            byMatch[key] = MergedProfileMatchOutcome(
                kills = resultKills,
                prize = resolvedPrize,
                isWin = resultWin,
                matchRank = resolvedRank,
                hasAuthoritativeResult = true
            )
        } else {
            byMatch[key] = MergedProfileMatchOutcome(
                kills = maxOf(existing.kills, resultKills),
                prize = maxOf(existing.prize, resolvedPrize),
                isWin = resultWin || existing.isWin,
                matchRank = resolvedRank.takeIf { it > 0 } ?: existing.matchRank,
                hasAuthoritativeResult = true
            )
        }
    }

    val mergedMatches = byMatch.size
    val mergedWins = byMatch.values.count { it.isWin }
    val mergedKills = byMatch.values.sumOf { it.kills.coerceAtLeast(0) }

    val profileMatches = (userProfile?.matchesPlayed ?: 0).coerceAtLeast(0)
    val profileWins = (userProfile?.totalWins ?: 0).coerceAtLeast(0)
    val profileKills = (userProfile?.totalKills ?: 0).coerceAtLeast(0)

    val hasResultRecords = matchedResultCount > 0 || byMatch.values.any { it.prize > 0.0 || it.kills > 0 || it.isWin }
    val totalMatches = maxOf(mergedMatches, profileMatches, if (hasResultRecords) mergedWins else maxOf(mergedWins, profileWins))
    val totalWins = if (matchedResultCount > 0 && mergedMatches >= profileMatches) {
        mergedWins.coerceAtMost(totalMatches)
    } else {
        maxOf(mergedWins, profileWins).coerceAtMost(totalMatches)
    }
    val totalKills = if (matchedResultCount > 0 && mergedMatches >= profileMatches) {
        mergedKills
    } else {
        maxOf(mergedKills, profileKills)
    }

    // Rank/Number-aware Win Rate:
    // Increases when player finishes #1 (100%), decreases when player finishes #2 (80%), #3 (65%), #4 (50%), #5 (40%), or loses (0%).
    val winRate = if (totalMatches > 0) {
        val perMatchScoreSum = byMatch.values.sumOf { outcome ->
            val effectiveRank = when {
                outcome.matchRank > 0 -> outcome.matchRank
                outcome.isWin -> 1
                else -> 0
            }
            TournamentPrizeCalculator.winRateScoreForRank(
                rank = effectiveRank,
                isWinner = outcome.isWin
            )
        }
        val extraLegacyWins = (totalWins - mergedWins).coerceAtLeast(0)
        val combinedScore = perMatchScoreSum + (extraLegacyWins * 100.0)
        Math.round(combinedScore / totalMatches.toDouble()).toInt().coerceIn(0, 100)
    } else {
        0
    }
    return ProfileMatchStats(
        matches = totalMatches,
        wins = totalWins,
        kills = totalKills,
        winRatePercent = winRate
    )
}

internal fun mergeTournamentWithActiveRegistrations(
    tournament: Tournament,
    activeRegistrations: List<Registration>
): Tournament {
    val validRegs = activeRegistrations.filter { reg ->
        val statusLower = reg.status.trim().lowercase(java.util.Locale.US)
        statusLower !in setOf("cancelled", "canceled", "rejected", "refunded")
    }
    if (validRegs.isEmpty()) return tournament

    val maxSlots = tournament.effectiveTotalSlots.coerceAtLeast(1)
    val mergedOccupied = LinkedHashMap<String, MatchSlotOccupant>(tournament.occupiedSlots)
    val uniqueParticipants = LinkedHashSet<String>()

    tournament.occupiedSlots.forEach { (key, occ) ->
        val participantKey = occ.userId.trim().ifBlank { "slot_$key" }
        uniqueParticipants.add(participantKey)
    }

    for (reg in validRegs) {
        val uid = reg.userId.trim()
        val participantKey = uid.ifBlank { reg.id.trim().ifBlank { "reg_${reg.selectedSlot}_${reg.ingameName}" } }
        uniqueParticipants.add(participantKey)

        val alreadyInOccupied = uid.isNotBlank() && mergedOccupied.values.any { it.userId.trim() == uid }
        if (!alreadyInOccupied) {
            val preferredSlot = reg.selectedSlot.takeIf { it in 1..maxSlots && !mergedOccupied.containsKey(it.toString()) }
                ?: (1..maxSlots).firstOrNull { !mergedOccupied.containsKey(it.toString()) }
            if (preferredSlot != null) {
                mergedOccupied[preferredSlot.toString()] = MatchSlotOccupant(
                    slotNumber = preferredSlot,
                    userId = uid,
                    ingameName = reg.ingameName.ifBlank { reg.ffName }.ifBlank { reg.userName }.ifBlank { "Player $preferredSlot" },
                    ffUid = reg.ffUid.ifBlank { reg.freeFireUid },
                    teamMembers = reg.teamMembers,
                    kills = reg.kills,
                    prizeWon = reg.prizeWon,
                    isPaid = reg.isPaid,
                    joinedAt = reg.joinedAt
                )
            }
        }
    }

    val syncedJoinedSlots = maxOf(
        tournament.joinedSlots,
        mergedOccupied.size,
        uniqueParticipants.size
    ).coerceAtMost(maxSlots)

    return tournament.copy(
        joinedSlots = syncedJoinedSlots,
        occupiedSlots = mergedOccupied
    )
}

@IgnoreExtraProperties
data class Tournament(
    @DocumentId val id: String = "",
    val title: String = "",
    val category: String = "Solo", // Solo, Duo, Squad, 1v1, Clash Squad, Custom Matches
    val map: String = "Bermuda", // Bermuda, Purgatory, Kalahari, Alpine, NexTerra
    val posterUrl: String = "",
    val matchDate: String = "",
    val matchTime: String = "",
    val entryFee: Int = 0,
    val prizePool: Int = 0,
    val perKillReward: Int = 0,
    val booyahPrize: Int = 0,
    val booyahPrizeExplicit: Boolean = false,
    val booyahEnabled: Boolean = true,
    val totalSlots: Int = 48,
    val joinedSlots: Int = 0,
    val status: String = "upcoming", // upcoming, live, completed, cancelled
    val roomId: String = "",
    val roomPassword: String = "",
    val roomReleased: Boolean = false,
    val rules: String = "Emulators not allowed. Hackers will be permanently banned. Room credentials released 15 mins before match start.",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    val scheduledTimestamp: Timestamp? = null,
    val gameMode: String = "",
    val matchType: String = "",
    val format: String = "",
    val occupiedSlots: Map<String, MatchSlotOccupant> = emptyMap(),
    val isPublished: Boolean = true,
    val visible: Boolean = true,
    val active: Boolean = true,
    val registrationOpen: Boolean = true,
    val registrationDeadline: Timestamp? = null,
    val registrationDeadlineExplicit: Boolean = false,
    val registrationCutoffMinutes: Int = 0,
    val matchStartTime: Timestamp? = null,
    val rawStatus: String = "",
    val tournamentStatus: String = "",
    val registrationStatus: String = "",
    val isRegistrationOpen: Boolean? = null,
    val embeddedResults: List<VerifiedWinning> = emptyList()
) {
    val effectiveTotalSlots: Int
        get() {
            val resolved = canonicalMatchType
            return when {
                resolved == "Clash Squad 1vs1" || resolved == "Lone Wolf 1vs1" -> if (totalSlots in 1..4) totalSlots else 2
                resolved == "Clash Squad 2vs2" || resolved == "Lone Wolf 2vs2" -> if (totalSlots in 1..8) totalSlots else 4
                resolved == "Clash Squad 4vs4" -> if (totalSlots in 1..16) totalSlots else 8
                totalSlots > 0 -> totalSlots
                else -> 48
            }
        }

    /**
     * Number of player slots grouped inside a single visual Team Box:
     * - 1 for Solo / 1vs1 (BR Solo, CS 1vs1, Lone Wolf 1vs1) -> single box per slot
     * - 2 for Duo / 2vs2 (BR Duo, CS 2vs2, Lone Wolf 2vs2) -> 2 slots inside 1 box
     * - 4 for Squad / 4vs4 (BR Squad, CS 4vs4) -> 4 slots inside 1 box
     */
    val slotsPerTeamBox: Int
        get() = when (canonicalMatchType) {
            "BR Full Map Solo", "Clash Squad 1vs1", "Lone Wolf 1vs1" -> 1
            "BR Full Map Duos", "Clash Squad 2vs2", "Lone Wolf 2vs2" -> 2
            "BR Full Map Squads", "Clash Squad 4vs4" -> 4
            else -> {
                val combined = "${category.lowercase(java.util.Locale.US)} ${matchType.lowercase(java.util.Locale.US)} ${format.lowercase(java.util.Locale.US)}"
                val withoutClashSquad = combined.replace("clash squad", "")
                when {
                    withoutClashSquad.contains("4vs4") || withoutClashSquad.contains("4v4") || withoutClashSquad.contains("squad") -> 4
                    withoutClashSquad.contains("2vs2") || withoutClashSquad.contains("2v2") || withoutClashSquad.contains("duo") -> 2
                    else -> 1
                }
            }
        }

    val effectiveJoinedSlots: Int
        get() = maxOf(joinedSlots, occupiedSlots.size)

    val isFull: Boolean get() = effectiveJoinedSlots >= effectiveTotalSlots
    val availableSlots: Int get() = (effectiveTotalSlots - effectiveJoinedSlots).coerceAtLeast(0)
    val isFreeMatch: Boolean get() = entryFee <= 0
    val isClashSquadMatch: Boolean
        get() = canonicalMatchType.startsWith("Clash Squad", ignoreCase = true)
    val isLoneWolfMatch: Boolean
        get() = canonicalMatchType.startsWith("Lone Wolf", ignoreCase = true)
    val supportsPerKillReward: Boolean
        get() = !isClashSquadMatch && !isLoneWolfMatch
    val effectivePerKillReward: Int
        get() = if (!supportsPerKillReward) {
            0
        } else if (perKillReward > 0) {
            perKillReward
        } else {
            TournamentPrizeCalculator.calculateAutoPerKill(prizePool, effectiveTotalSlots)
        }
    val effectiveBooyahPrize: Int
        get() = when {
            booyahPrizeExplicit -> booyahPrize.coerceAtLeast(0)
            booyahPrize > 0 -> booyahPrize
            else -> prizePool.coerceAtLeast(0)
        }

    fun isSlotOccupied(slot: Int): Boolean = occupiedSlots.containsKey(slot.toString())

    fun getSlotOccupant(slot: Int): MatchSlotOccupant? = occupiedSlots[slot.toString()]

    fun getUserJoinedSlot(uid: String): Int? {
        if (uid.isBlank()) return null
        return occupiedSlots.values.firstOrNull { it.userId == uid }?.slotNumber
    }

    fun isUserJoined(uid: String): Boolean {
        if (uid.isBlank()) return false
        return getUserJoinedSlot(uid) != null
    }

    val canonicalMatchType: String
        get() {
            val gm = gameMode.trim().lowercase(java.util.Locale.US)
            val mt = matchType.trim().lowercase(java.util.Locale.US)
            val fmt = format.trim().lowercase(java.util.Locale.US)
            val cat = category.trim().lowercase(java.util.Locale.US)
            val combined = "$cat $mt $gm $fmt"

            val isClashSquad = combined.contains("clash") ||
                combined.contains("cs ") ||
                combined.endsWith("cs") ||
                cat.startsWith("cs")
            val isLoneWolf = combined.contains("lone") || combined.contains("wolf")
            val isBR = combined.contains("br") || combined.contains("battle") || combined.contains("full map")

            return when {
                isClashSquad -> {
                    when {
                        combined.contains("1vs1") || combined.contains("1v1") || fmt == "1" || mt == "1" || totalSlots == 2 -> "Clash Squad 1vs1"
                        combined.contains("2vs2") || combined.contains("2v2") || fmt == "2" || mt == "2" || totalSlots == 4 -> "Clash Squad 2vs2"
                        combined.contains("4vs4") || combined.contains("4v4") || fmt == "4" || mt == "4" || totalSlots == 8 || combined.contains("squad") -> "Clash Squad 4vs4"
                        else -> "Clash Squad 2vs2"
                    }
                }
                isLoneWolf -> {
                    when {
                        combined.contains("2vs2") || combined.contains("2v2") || fmt == "2" || mt == "2" || totalSlots == 4 -> "Lone Wolf 2vs2"
                        else -> "Lone Wolf 1vs1"
                    }
                }
                isBR -> {
                    when {
                        combined.contains("solo") || combined.contains("1vs1") || combined.contains("1v1") || totalSlots == 1 -> "BR Full Map Solo"
                        combined.contains("duo") || combined.contains("2vs2") || combined.contains("2v2") -> "BR Full Map Duos"
                        else -> "BR Full Map Squads"
                    }
                }
                cat.equals("solo", ignoreCase = true) || fmt == "solo" -> "BR Full Map Solo"
                cat.equals("duo", ignoreCase = true) || cat.equals("duos", ignoreCase = true) || fmt == "duo" -> "BR Full Map Duos"
                cat.equals("squad", ignoreCase = true) || cat.equals("squads", ignoreCase = true) || fmt == "squad" -> "BR Full Map Squads"
                cat.equals("clash squad 1vs1", ignoreCase = true) || cat.equals("cs 1vs1", ignoreCase = true) -> "Clash Squad 1vs1"
                cat.equals("clash squad 2vs2", ignoreCase = true) || cat.equals("cs 2vs2", ignoreCase = true) -> "Clash Squad 2vs2"
                cat.equals("clash squad 4vs4", ignoreCase = true) || cat.equals("cs 4vs4", ignoreCase = true) -> "Clash Squad 4vs4"
                cat.equals("lone wolf 1vs1", ignoreCase = true) -> "Lone Wolf 1vs1"
                cat.equals("lone wolf 2vs2", ignoreCase = true) -> "Lone Wolf 2vs2"
                cat.equals("br full map solo", ignoreCase = true) -> "BR Full Map Solo"
                cat.equals("br full map duos", ignoreCase = true) -> "BR Full Map Duos"
                cat.equals("br full map squads", ignoreCase = true) -> "BR Full Map Squads"
                else -> category.ifBlank { "BR Full Map Squads" }
            }
        }

    fun matchesCategoryFilter(filter: String): Boolean {
        if (filter.equals("All", ignoreCase = true) || filter.isBlank()) return true
        val resolved = canonicalMatchType
        if (resolved.equals(filter, ignoreCase = true)) return true

        val filterLower = filter.lowercase(java.util.Locale.US).trim()
        val isFilterCS = filterLower.contains("clash") || filterLower == "cs" || filterLower.startsWith("cs ") || filterLower.contains(" cs")
        val isFilterBR = filterLower.contains("br") || filterLower.contains("battle")
        val isFilterLW = filterLower.contains("lone")

        val myCombined = "${category.lowercase(java.util.Locale.US)} ${gameMode.lowercase(java.util.Locale.US)} ${matchType.lowercase(java.util.Locale.US)} ${format.lowercase(java.util.Locale.US)}"
        val isMyCS = myCombined.contains("clash") ||
            myCombined.startsWith("cs ") ||
            myCombined.contains(" cs ") ||
            resolved.contains("Clash", ignoreCase = true) ||
            resolved.startsWith("CS ", ignoreCase = true)
        val isMyBR = (myCombined.contains("br") || myCombined.contains("battle") || resolved.contains("BR", ignoreCase = true)) && !isMyCS
        val isMyLW = myCombined.contains("lone") || resolved.contains("Lone", ignoreCase = true)

        // Strict cross-mode protection: A BR tournament MUST NEVER match a Clash Squad filter, and vice versa!
        if (isFilterCS && !isMyCS) return false
        if (isFilterBR && !isMyBR) return false
        if (isFilterLW && !isMyLW) return false

        if (isFilterCS && isMyCS) {
            if (filterLower.contains("1vs1") || filterLower.contains("1v1")) {
                return resolved == "Clash Squad 1vs1" || myCombined.contains("1vs1") || myCombined.contains("1v1")
            }
            if (filterLower.contains("2vs2") || filterLower.contains("2v2")) {
                return resolved == "Clash Squad 2vs2" || myCombined.contains("2vs2") || myCombined.contains("2v2")
            }
            if (filterLower.contains("4vs4") || filterLower.contains("4v4")) {
                return resolved == "Clash Squad 4vs4" || myCombined.contains("4vs4") || myCombined.contains("4v4")
            }
        }

        if (isFilterLW && isMyLW) {
            if (filterLower.contains("1vs1") || filterLower.contains("1v1")) {
                return resolved == "Lone Wolf 1vs1" || myCombined.contains("1vs1") || myCombined.contains("1v1")
            }
            if (filterLower.contains("2vs2") || filterLower.contains("2v2")) {
                return resolved == "Lone Wolf 2vs2" || myCombined.contains("2vs2") || myCombined.contains("2v2")
            }
        }

        if (isFilterBR && isMyBR) {
            if (filterLower.contains("solo") || filterLower.contains("1vs1") || filterLower.contains("1v1")) {
                return resolved == "BR Full Map Solo" || myCombined.contains("solo")
            }
            if (filterLower.contains("duo") || filterLower.contains("2vs2") || filterLower.contains("2v2")) {
                return resolved == "BR Full Map Duos" || myCombined.contains("duo")
            }
            if (filterLower.contains("squad") || filterLower.contains("4vs4") || filterLower.contains("4v4")) {
                return resolved == "BR Full Map Squads" || myCombined.contains("squad")
            }
        }

        return false
    }

    fun matchesMapFilter(filter: String): Boolean {
        if (filter.equals("All", ignoreCase = true) || filter.isBlank()) return true
        val normalizedFilter = filter.trim().lowercase(java.util.Locale.US).replace(Regex("[^a-z0-9]"), "")
        val normalizedMap = map.trim().ifBlank { "Bermuda" }.lowercase(java.util.Locale.US).replace(Regex("[^a-z0-9]"), "")
        return normalizedMap == normalizedFilter || normalizedMap.contains(normalizedFilter)
    }

    val isCompletedMatch: Boolean
        get() = status.trim().lowercase(java.util.Locale.US) in setOf("completed", "finished")

    val isCancelledMatch: Boolean
        get() = status.trim().lowercase(java.util.Locale.US) in setOf("cancelled", "canceled")

    val isHistoryMatch: Boolean
        get() = isCompletedMatch || isCancelledMatch

    val displayBadge: String
        get() {
            val mapUpper = map.trim().ifBlank { "Bermuda" }.uppercase(java.util.Locale.US)
            val resolved = canonicalMatchType
            return when (resolved) {
                "Clash Squad 1vs1" -> "CS 1vs1 • $mapUpper"
                "Clash Squad 2vs2" -> "CS 2vs2 • $mapUpper"
                "Clash Squad 4vs4" -> "CS 4vs4 • $mapUpper"
                "Lone Wolf 1vs1" -> "LONE WOLF 1vs1 • $mapUpper"
                "Lone Wolf 2vs2" -> "LONE WOLF 2vs2 • $mapUpper"
                "BR Full Map Solo" -> "BR SOLO • $mapUpper"
                "BR Full Map Duos" -> "BR 2vs2 • $mapUpper"
                "BR Full Map Squads" -> "BR 4vs4 • $mapUpper"
                else -> {
                    val catUpper = category.trim().uppercase(java.util.Locale.US)
                    when {
                        catUpper.contains("CLASH") && catUpper.contains("2") -> "CS 2vs2 • $mapUpper"
                        catUpper.contains("CLASH") && catUpper.contains("1") -> "CS 1vs1 • $mapUpper"
                        catUpper.contains("CLASH") -> "CS 4vs4 • $mapUpper"
                        catUpper.contains("BR") || catUpper.contains("SQUAD") -> "BR 4vs4 • $mapUpper"
                        catUpper.contains("DUO") -> "BR 2vs2 • $mapUpper"
                        catUpper.contains("SOLO") -> "BR SOLO • $mapUpper"
                        else -> "$catUpper • $mapUpper"
                    }
                }
            }
        }

    val displayTitle: String
        get() {
            val rawTitle = title.trim()
            val resolved = canonicalMatchType
            if (rawTitle.isNotBlank() && (
                    rawTitle.contains("Clash Squad", ignoreCase = true) ||
                    rawTitle.contains("CS ", ignoreCase = true) ||
                    rawTitle.contains("BR", ignoreCase = true) ||
                    rawTitle.contains("Lone Wolf", ignoreCase = true) ||
                    rawTitle.length > 20
                )) {
                return rawTitle
            }

            val prefix = when (resolved) {
                "Clash Squad 1vs1" -> "Clash Squad 1vs1"
                "Clash Squad 2vs2" -> "Clash Squad 2vs2"
                "Clash Squad 4vs4" -> "Clash Squad 4vs4"
                "Lone Wolf 1vs1" -> "Lone Wolf 1vs1"
                "Lone Wolf 2vs2" -> "Lone Wolf 2vs2"
                "BR Full Map Solo" -> "BR Full map Solo"
                "BR Full Map Duos" -> "BR Full map 2vs2"
                "BR Full Map Squads" -> "BR Full map 4vs4"
                else -> resolved
            }

            return if (rawTitle.isNotBlank()) {
                if (rawTitle.startsWith("Match #", ignoreCase = true) || rawTitle.startsWith("#")) {
                    "$prefix ~ $rawTitle"
                } else {
                    rawTitle
                }
            } else {
                "$prefix ~ Match #1"
            }
        }
}

@IgnoreExtraProperties
data class Registration(
    @DocumentId val id: String = "",
    val tournamentId: String = "",
    val matchId: String = "",
    val userId: String = "",
    val userName: String = "",
    val ffName: String = "",
    val ingameName: String = "",
    val ffUid: String = "",
    val freeFireUid: String = "",
    val selectedSlot: Int = 0,
    val category: String = "Solo",
    val teamMembers: String = "", // Teammate Ingame Names
    val entryFee: Int = 0,
    val entryFeePaid: Int = 0,
    val paymentStatus: String = "SUCCESS",
    val status: String = "CONFIRMED",
    val kills: Int = 0,
    val prizeWon: Double = 0.0,
    val isPaid: Boolean = false,
    @ServerTimestamp val joinedAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@IgnoreExtraProperties
data class Deposit(
    @DocumentId val id: String = "",
    val depositId: String = "",
    val userId: String = "",
    val userEmail: String = "",
    val userName: String = "",
    val freeFireName: String = "",
    val freeFireUid: String = "",
    val amount: Double = 0.0,
    val utr: String = "",
    val utrNumber: String = "",
    val paymentMethod: String = "UPI",
    val screenshotUrl: String = "",
    val note: String = "",
    val status: String = "PENDING", // PENDING, APPROVED, REJECTED (case-insensitive)
    val balanceCredited: Boolean = false,
    val rejectionReason: String = "",
    val adminRemark: String = "",
    val amountPaise: Long = 0L,
    val requestId: String = "",
    val transactionId: String = "",
    val normalizedUtr: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    @ServerTimestamp val processedAt: Timestamp? = null,
    @ServerTimestamp val approvedAt: Timestamp? = null,
    val approvedBy: String = "",
    @ServerTimestamp val reviewedAt: Timestamp? = null,
    val reviewedBy: String = "",
    val isTestUser: Boolean = false,
    val accountType: String = "REAL",
    val gateway: String = "",
    val orderId: String = "",
    val paymentUrl: String = ""
) {
    val isFromTestUser: Boolean
        get() = isTestUser ||
            accountType.trim().uppercase(java.util.Locale.US) in setOf("TEST", "TEST_USER", "DEMO", "SANDBOX")
    val effectiveGateway: ActivePaymentGateway
        get() = ActivePaymentGateway.fromWireValue(gateway)
            ?: ActivePaymentGateway.fromWireValue(paymentMethod)
            ?: ActivePaymentGateway.MANUAL_UPI
    val gatewayDisplayName: String
        get() = effectiveGateway.displayName
    val isLumoupi: Boolean
        get() = effectiveGateway == ActivePaymentGateway.LUMOUPI
    val isOnlineGateway: Boolean
        get() = effectiveGateway.isOnlineGateway
    val effectiveOrderId: String get() = orderId.ifBlank { depositId.ifBlank { id } }
    val effectiveUtr: String get() = utrNumber.ifBlank { utr }
    val effectiveAdminRemark: String get() = adminRemark.ifBlank { rejectionReason }
    val isPending: Boolean get() = status.equals("pending", ignoreCase = true) || status.equals("processing", ignoreCase = true)
    val isApproved: Boolean get() = status.equals("approved", ignoreCase = true) || status.equals("success", ignoreCase = true) || balanceCredited
    val isRejected: Boolean get() = status.equals("rejected", ignoreCase = true) || status.equals("failed", ignoreCase = true)
    val displayStatusText: String
        get() = when {
            isApproved -> "Approved"
            isRejected -> "Rejected"
            else -> "Pending"
        }
}

object WithdrawalStatus {
    const val PENDING = "PENDING"
    const val PROCESSING = "PROCESSING"
    const val SUCCESS = "SUCCESS"
    const val REJECTED = "REJECTED"
    const val FAILED = "FAILED"

    fun normalize(raw: String?): String = when (raw?.trim()?.lowercase(java.util.Locale.US).orEmpty()) {
        "processing", "in_progress", "in progress" -> PROCESSING
        "success", "successful", "approved", "paid", "completed", "done" -> SUCCESS
        "rejected", "declined", "cancelled", "reject", "failed" -> REJECTED
        else -> PENDING
    }

    fun isTerminal(raw: String?): Boolean {
        val norm = normalize(raw)
        return norm == SUCCESS || norm == REJECTED || norm == FAILED
    }
}

@IgnoreExtraProperties
data class Withdrawal(
    @DocumentId val id: String = "",
    val userId: String = "",
    val userName: String = "",
    val amount: Double = 0.0,
    val amountPaise: Long = 0L,
    val requestId: String = "",
    val referenceId: String = "",
    val upiId: String = "",
    val payoutMethod: String = "UPI",
    val accountHolderName: String = "",
    val bankAccount: String = "",
    val ifscCode: String = "",
    val status: String = WithdrawalStatus.PENDING, // PENDING, PROCESSING, SUCCESS, REJECTED
    val rejectionReason: String = "",
    val paymentReference: String = "",
    val transactionId: String = "",
    val refundProcessed: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    val isTestUser: Boolean = false,
    val accountType: String = "REAL"
) {
    val isFromTestUser: Boolean
        get() = isTestUser ||
            accountType.trim().uppercase(java.util.Locale.US) in setOf("TEST", "TEST_USER", "DEMO", "SANDBOX")

    val normalizedStatus: String
        get() = WithdrawalStatus.normalize(status)

    val isPending: Boolean
        get() = normalizedStatus == WithdrawalStatus.PENDING

    val isProcessing: Boolean
        get() = normalizedStatus == WithdrawalStatus.PROCESSING

    val isSuccess: Boolean
        get() = normalizedStatus == WithdrawalStatus.SUCCESS

    val isRejected: Boolean
        get() = normalizedStatus == WithdrawalStatus.REJECTED || normalizedStatus == WithdrawalStatus.FAILED

    val isFailed: Boolean
        get() = isRejected

    val canAdminProcess: Boolean
        get() = isPending || isProcessing
}

@IgnoreExtraProperties
data class WalletTransaction(
    @DocumentId val id: String = "",
    val userId: String = "",
    val type: String = "DEPOSIT", // DEPOSIT, WITHDRAWAL, MATCH_ENTRY, MATCH_WINNING, REFERRAL_BONUS, REFUND, MATCH_REFUND, WITHDRAWAL_REFUND
    val amount: Double = 0.0,
    val amountPaise: Long = 0L,
    val balanceType: String = "MAIN", // MAIN, BONUS, WINNING
    val title: String = "",
    val description: String = "",
    val status: String = "SUCCESS", // SUCCESS, PENDING, PROCESSING, FAILED, REJECTED
    val orderId: String = "",
    val updatedBalance: Double = 0.0,
    val rejectionReason: String = "",
    val withdrawalId: String = "",
    val depositId: String = "",
    val requestId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    val transactionId: String = id,
    val referenceId: String = orderId,
    val transactionType: String = type,
    val walletType: String = balanceType,
    val direction: String = inferDirection(type, title),
    val processedAt: Timestamp? = createdAt,
    val idempotencyKey: String = requestId.ifBlank { id },
    val tournamentId: String = "",
    val gateway: String = "",
    val paymentMethod: String = ""
) {
    val effectiveGateway: ActivePaymentGateway
        get() = ActivePaymentGateway.fromWireValue(gateway)
            ?: ActivePaymentGateway.fromWireValue(paymentMethod)
            ?: when {
                title.contains("PayU", ignoreCase = true) -> ActivePaymentGateway.PAYU
                title.contains("Razorpay", ignoreCase = true) -> ActivePaymentGateway.RAZORPAY
                title.contains("Cashfree", ignoreCase = true) -> ActivePaymentGateway.CASHFREE
                title.contains("Lumoupi", ignoreCase = true) -> ActivePaymentGateway.LUMOUPI
                else -> ActivePaymentGateway.MANUAL_UPI
            }

    val gatewayDisplayName: String
        get() = effectiveGateway.displayName

    val isLumoupi: Boolean
        get() = effectiveGateway == ActivePaymentGateway.LUMOUPI

    val isOnlineGateway: Boolean
        get() = effectiveGateway.isOnlineGateway

    val isDebit: Boolean
        get() = direction.equals("DEBIT", ignoreCase = true) || isDebitTransactionType(type, title)

    val isCredit: Boolean
        get() = !isDebit

    companion object {
        fun isDebitTransactionType(rawType: String, rawTitle: String = ""): Boolean {
            val upperType = rawType.trim().uppercase()
            val lowerTitle = rawTitle.trim().lowercase()
            if (upperType == "WITHDRAWAL_REFUND" || upperType == "MATCH_REFUND" || upperType == "REFUND") {
                return false
            }
            if (lowerTitle.contains("refund")) {
                return false
            }
            return upperType == "WITHDRAWAL" ||
                upperType == "WITHDRAWAL_PAYMENT" ||
                upperType == "WITHDRAW_PAYMENT" ||
                upperType == "PAYOUT" ||
                upperType == "PAYOUT_PAYMENT" ||
                upperType == "PAYOUT_COMPLETED" ||
                upperType == "UPI_PAYOUT" ||
                upperType == "BANK_PAYOUT" ||
                upperType == "MATCH_ENTRY" ||
                upperType == "ENTRY_FEE" ||
                upperType == "DEBIT" ||
                lowerTitle.contains("withdrawal payment") ||
                lowerTitle.contains("withdrawal to ") ||
                (lowerTitle.contains("withdraw") && !lowerTitle.contains("refund"))
        }

        fun inferDirection(rawType: String, rawTitle: String = ""): String {
            return if (isDebitTransactionType(rawType, rawTitle)) "DEBIT" else "CREDIT"
        }
    }
}

data class WalletReconciliationReport(
    val userId: String,
    val openingBalance: Double,
    val totalCredits: Double,
    val totalDebits: Double,
    val expectedBalance: Double,
    val actualWalletBalance: Double,
    val discrepancy: Double,
    val isBalanced: Boolean,
    val duplicateTransactionIds: List<String> = emptyList(),
    val falsePositiveWithdrawalCreditIds: List<String> = emptyList(),
    val anomalies: List<String> = emptyList()
)

object WalletLedgerVerifier {
    /**
     * Audits the authoritative transaction ledger against the current wallet balance:
     * Opening Balance + Effective Credits - Effective Debits = Expected Balance.
     *
     * Rules:
     * - Never blindly overwrites wallet balance.
     * - Detects duplicate withdrawal records, false-positive "Withdrawal Payment" credit entries,
     *   duplicate deposit credits, and duplicate match entry fee deductions.
     * - Pending/Processing/Success withdrawals count as DEBIT (-amount) because winningBalance
     *   is deducted immediately at withdrawal request creation.
     * - Rejected withdrawals without a separate WITHDRAWAL_REFUND row have net 0 debit impact
     *   (initial deduction was restored upon rejection). If a separate WITHDRAWAL_REFUND credit
     *   row is present in the input list, the rejected withdrawal debit + refund credit also net to 0.
     * - Pending/Rejected deposits have 0 credit impact; only SUCCESS/APPROVED deposits add to credits.
     */
    fun verifyLedgerAndWallet(
        userId: String,
        openingBalance: Double = 0.0,
        actualWalletBalance: Double,
        rawTransactions: List<WalletTransaction>,
        reconciledTransactions: List<WalletTransaction> = rawTransactions
    ): WalletReconciliationReport {
        val anomalies = mutableListOf<String>()
        val duplicateIds = mutableListOf<String>()
        val falseCreditIds = mutableListOf<String>()

        // 1. Detect false-positive "Withdrawal Payment" credit entries in raw transactions
        for (rawTx in rawTransactions) {
            val lowerTitle = rawTx.title.trim().lowercase()
            val upperType = rawTx.type.trim().uppercase()
            val isWithdrawalPaymentLike = lowerTitle.contains("withdrawal payment") ||
                upperType == "WITHDRAWAL_PAYMENT" ||
                upperType == "WITHDRAW_PAYMENT" ||
                (lowerTitle.contains("withdraw") && !lowerTitle.contains("refund") && upperType == "CREDIT")
            if (isWithdrawalPaymentLike) {
                falseCreditIds.add(rawTx.id)
                anomalies.add(
                    "Detected payout record '${rawTx.id}' (title='${rawTx.title}', type='${rawTx.type}', amount=₹${rawTx.amount}) that must be treated as a withdrawal DEBIT duplicate, never a wallet CREDIT."
                )
            }
        }

        // 2. Detect duplicate transaction documents sharing the same withdrawalId, depositId, or idempotencyKey
        val byWithdrawalId = rawTransactions.filter { it.withdrawalId.isNotBlank() && it.type != "WITHDRAWAL_REFUND" }
            .groupBy { it.withdrawalId }
        for ((wId, list) in byWithdrawalId) {
            if (list.size > 1) {
                val extraIds = list.drop(1).map { it.id }
                duplicateIds.addAll(extraIds)
                anomalies.add("Duplicate withdrawal ledger records for withdrawalId=$wId: ${list.map { it.id }}")
            }
        }

        val byDepositId = rawTransactions.filter { it.depositId.isNotBlank() }
            .groupBy { it.depositId }
        for ((dId, list) in byDepositId) {
            if (list.size > 1) {
                val extraIds = list.drop(1).map { it.id }
                duplicateIds.addAll(extraIds)
                anomalies.add("Duplicate deposit ledger records for depositId=$dId: ${list.map { it.id }}")
            }
        }

        val byIdempotencyKey = rawTransactions.filter { it.idempotencyKey.isNotBlank() && it.idempotencyKey != it.id }
            .groupBy { "${it.type}_${it.idempotencyKey}" }
        for ((key, list) in byIdempotencyKey) {
            if (list.size > 1) {
                val extraIds = list.drop(1).map { it.id }
                duplicateIds.addAll(extraIds)
                anomalies.add("Duplicate idempotencyKey records for key=$key: ${list.map { it.id }}")
            }
        }

        // 3. Calculate authoritative Credits and Debits from reconciled transactions
        var totalCreditsPaise = 0L
        var totalDebitsPaise = 0L

        val hasStandaloneWithdrawalRefunds = reconciledTransactions.any {
            it.type.equals("WITHDRAWAL_REFUND", ignoreCase = true)
        }

        for (tx in reconciledTransactions) {
            val amtPaise = if (tx.amountPaise > 0L) tx.amountPaise else MoneyUtils.doubleToPaise(kotlin.math.abs(tx.amount))
            val statusUpper = tx.status.trim().uppercase()
            val typeUpper = tx.type.trim().uppercase()

            if (tx.isDebit) {
                when (typeUpper) {
                    "WITHDRAWAL" -> {
                        when (statusUpper) {
                            "PENDING", "PROCESSING", "SUCCESS", "APPROVED", "PAID", "COMPLETED" -> {
                                totalDebitsPaise += amtPaise
                            }
                            "REJECTED", "FAILED", "CANCELLED" -> {
                                // If standalone WITHDRAWAL_REFUND credit exists in reconciled list, count both initial debit and refund credit
                                if (hasStandaloneWithdrawalRefunds) {
                                    totalDebitsPaise += amtPaise
                                }
                            }
                        }
                    }
                    else -> {
                        if (statusUpper == "SUCCESS" || statusUpper == "COMPLETED" || statusUpper == "APPROVED") {
                            totalDebitsPaise += amtPaise
                        }
                    }
                }
            } else {
                // CREDIT entry (DEPOSIT, MATCH_WINNING, SPIN_REWARD, PROMO_CODE, REFERRAL_BONUS, MATCH_REFUND, WITHDRAWAL_REFUND)
                if (statusUpper == "SUCCESS" || statusUpper == "COMPLETED" || statusUpper == "APPROVED" || statusUpper == "CREDITED") {
                    totalCreditsPaise += amtPaise
                }
            }
        }

        val openingPaise = MoneyUtils.doubleToPaise(openingBalance)
        val expectedPaise = openingPaise + totalCreditsPaise - totalDebitsPaise
        val actualPaise = MoneyUtils.doubleToPaise(actualWalletBalance)
        val discrepancyPaise = actualPaise - expectedPaise

        val totalCredits = MoneyUtils.paiseToRupeesDouble(totalCreditsPaise)
        val totalDebits = MoneyUtils.paiseToRupeesDouble(totalDebitsPaise)
        val expectedBalance = MoneyUtils.paiseToRupeesDouble(expectedPaise)
        val discrepancy = MoneyUtils.paiseToRupeesDouble(discrepancyPaise)
        val isBalanced = kotlin.math.abs(discrepancyPaise) <= 1L

        if (!isBalanced) {
            anomalies.add(
                "Balance discrepancy detected for userId=$userId: expected=₹$expectedBalance (opening=₹$openingBalance + credits=₹$totalCredits - debits=₹$totalDebits), actual=₹$actualWalletBalance (diff=₹$discrepancy)"
            )
        }

        return WalletReconciliationReport(
            userId = userId,
            openingBalance = openingBalance,
            totalCredits = totalCredits,
            totalDebits = totalDebits,
            expectedBalance = expectedBalance,
            actualWalletBalance = actualWalletBalance,
            discrepancy = discrepancy,
            isBalanced = isBalanced,
            duplicateTransactionIds = duplicateIds.distinct(),
            falsePositiveWithdrawalCreditIds = falseCreditIds.distinct(),
            anomalies = anomalies
        )
    }
}

@IgnoreExtraProperties
data class KycRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val fullName: String = "",
    val dob: String = "",
    val idProofType: String = "AADHAAR", // AADHAAR, PAN, DRIVING_LICENSE, VOTER_ID
    val idNumber: String = "",
    val idProofImage: String = "",
    val selfieImage: String = "",
    val status: String = "pending", // pending, verified, rejected
    val rejectionReason: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@IgnoreExtraProperties
data class KillProof(
    @DocumentId val id: String = "",
    val tournamentId: String = "",
    val tournamentTitle: String = "",
    val userId: String = "",
    val ffUid: String = "",
    val ffName: String = "",
    val claimedKills: Int = 0,
    val screenshotUrl: String = "",
    val status: String = "pending", // pending, approved, rejected
    val approvedKills: Int = 0,
    val rewardCredited: Int = 0,
    val rejectionReason: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@IgnoreExtraProperties
data class AppSettings(
    @DocumentId val id: String = "global",
    val appName: String = "MOIN BATTLE",
    val announcement: String = "🔥 Welcome to MOIN BATTLE! Join daily Free Fire tournaments and win real cash rewards!",
    val primaryColorHex: String = "#10B981",
    val secondaryColorHex: String = "#06B6D4",
    val referralBonus: Int = 5,
    val minWithdrawal: Int = 100,
    val maxWithdrawal: Int = 50000,
    val upiId: String = "",
    val qrCodeUrl: String = "",
    val supportEmail: String = "moinbattlehelp@gmail.com",
    val supportWhatsapp: String = "+919876543210",
    val antiCheatPolicy: String = "Strict zero-tolerance policy against hacking, scripting, emulators, or teaming up. Violators will face permanent device and account ban with balance forfeiture.",
    val termsPolicy: String = "Players must be 18+ to enter paid cash tournaments. Entry fees are non-refundable once the match begins.",
    val telegramChannelName: String = "Moin Battle Official",
    val telegramChannelLink: String = "https://t.me/moinbattleofficial",
    val telegramAnnouncement: String = "",
    val telegramPromotionEnabled: Boolean = true,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

object PromoCodeFormatUtils {
    fun formatAmount(amount: Double): String {
        if (amount.isNaN() || amount.isInfinite()) return "0"
        val rounded = kotlin.math.round(amount * 100.0) / 100.0
        return if (kotlin.math.abs(rounded - rounded.toLong().toDouble()) < 0.0001) {
            rounded.toLong().toString()
        } else {
            String.format(java.util.Locale.US, "%.2f", rounded)
        }
    }
}

object PromoCodeDateParser {
    private val DATE_TIME_PATTERNS = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'" to true,
        "yyyy-MM-dd'T'HH:mm:ss'Z'" to true,
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX" to false,
        "yyyy-MM-dd'T'HH:mm:ssXXX" to false,
        "yyyy-MM-dd'T'HH:mm:ss.SSS" to false,
        "yyyy-MM-dd'T'HH:mm:ss" to false,
        "yyyy-MM-dd'T'HH:mm" to false,
        "yyyy-MM-dd HH:mm:ss" to false,
        "yyyy-MM-dd HH:mm" to false
    )

    private val DATE_ONLY_PATTERNS = listOf(
        "yyyy-MM-dd",
        "dd/MM/yyyy",
        "dd-MM-yyyy",
        "yyyy/MM/dd"
    )

    fun parseExpiryMillis(raw: Any?): Long? = parseDateMillis(raw, endOfDayForDateOnly = true)

    fun parseStartMillis(raw: Any?): Long? = parseDateMillis(raw, endOfDayForDateOnly = false)

    private fun parseDateMillis(raw: Any?, endOfDayForDateOnly: Boolean): Long? {
        if (raw == null) return null
        return when (raw) {
            is Timestamp -> raw.toDate().time
            is java.util.Date -> raw.time
            is Number -> {
                val value = raw.toLong()
                if (value <= 0L) null
                else if (value < 1_000_000_000_000L) value * 1000L
                else value
            }
            is Map<*, *> -> {
                val secs = (raw["_seconds"] ?: raw["seconds"]) as? Number
                val nanos = (raw["_nanoseconds"] ?: raw["nanoseconds"]) as? Number
                if (secs != null && secs.toLong() > 0L) {
                    secs.toLong() * 1000L + ((nanos?.toLong() ?: 0L) / 1_000_000L)
                } else null
            }
            is String -> parseDateString(raw, endOfDayForDateOnly)
            else -> null
        }
    }

    private fun parseDateString(raw: String, endOfDayForDateOnly: Boolean): Long? {
        val text = raw.trim()
        if (text.isBlank()) return null

        // Numeric epoch string
        text.toLongOrNull()?.let { num ->
            if (num > 0L) {
                return if (num < 1_000_000_000_000L) num * 1000L else num
            }
        }

        // Date-time strings with explicit time component
        if (text.contains('T') || text.contains(':')) {
            for ((pattern, isUtc) in DATE_TIME_PATTERNS) {
                try {
                    val sdf = java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply {
                        isLenient = false
                        if (isUtc) timeZone = java.util.TimeZone.getTimeZone("UTC")
                    }
                    val parsed = sdf.parse(text)
                    if (parsed != null) return parsed.time
                } catch (_: Exception) {}
            }
        }

        // Date-only strings (start of day 00:00:00.000 for startDate; end of day 23:59:59.999 for expiryDate)
        for (pattern in DATE_ONLY_PATTERNS) {
            try {
                val sdf = java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply {
                    isLenient = false
                }
                val parsed = sdf.parse(text)
                if (parsed != null) {
                    val cal = java.util.Calendar.getInstance().apply {
                        time = parsed
                        if (endOfDayForDateOnly) {
                            set(java.util.Calendar.HOUR_OF_DAY, 23)
                            set(java.util.Calendar.MINUTE, 59)
                            set(java.util.Calendar.SECOND, 59)
                            set(java.util.Calendar.MILLISECOND, 999)
                        } else {
                            set(java.util.Calendar.HOUR_OF_DAY, 0)
                            set(java.util.Calendar.MINUTE, 0)
                            set(java.util.Calendar.SECOND, 0)
                            set(java.util.Calendar.MILLISECOND, 0)
                        }
                    }
                    return cal.timeInMillis
                }
            } catch (_: Exception) {}
        }

        return null
    }
}

@IgnoreExtraProperties
data class PromoCode(
    @DocumentId val id: String = "",
    val code: String = "",
    val normalizedCode: String = "",
    val rewardAmount: Double = 0.0,
    val rewardType: String = "BONUS", // "BONUS" or "MAIN"
    val userLimit: Int = 0, // 0 for unlimited (maps maxUses / maxRedemptions / userLimit)
    val redemptionCount: Int = 0, // maps usedCount / redemptionCount
    val expiryDate: String = "",
    val startDate: String = "",
    val enabled: Boolean = true,
    // Telegram Promotion Section
    val telegramChannelName: String = "Moin Battle Official",
    val telegramChannelLink: String = "https://t.me/moinbattleofficial",
    val telegramAnnouncement: String = "",
    val telegramPromotionEnabled: Boolean = true,
    val usedByUsers: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    val minDeposit: Double = 0.0, // maps minimumDeposit / minRequirement / minDeposit
    val minAmount: Double = 0.0,
    val expiryMillis: Long? = null,
    val startMillis: Long? = null,
    val status: String = "",
    val perUserLimit: Int = 1, // maps maxUsesPerUser / perUserLimit
    val allowedUsers: List<String> = emptyList()
) {
    val canonicalCode: String
        get() = normalizedCode.trim().uppercase(java.util.Locale.US)
            .ifBlank { code.trim().uppercase(java.util.Locale.US) }

    fun isNotStartedYetAt(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val resolvedStart = startMillis ?: PromoCodeDateParser.parseStartMillis(startDate)
        return resolvedStart != null && nowMillis < resolvedStart
    }

    fun isExpiredAt(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (status.equals("expired", ignoreCase = true)) return true
        val resolvedExpiry = expiryMillis ?: PromoCodeDateParser.parseExpiryMillis(expiryDate)
        return resolvedExpiry != null && nowMillis > resolvedExpiry
    }

    val isExpired: Boolean
        get() = isExpiredAt(System.currentTimeMillis())

    val isLimitReached: Boolean
        get() = userLimit > 0 && redemptionCount >= userLimit

    val isValidForUse: Boolean
        get() = enabled && !isNotStartedYetAt() && !isExpired && !isLimitReached && rewardAmount > 0.0

    fun validateRedemptionEligibility(
        inputCode: String,
        userId: String,
        userTotalDeposit: Double = 0.0,
        userCurrentBalance: Double = 0.0,
        alreadyRedeemedByTxOrWallet: Boolean = false,
        nowMillis: Long = System.currentTimeMillis()
    ): String? {
        val cleanInput = inputCode.trim().uppercase(java.util.Locale.US)
        if (cleanInput.isBlank() || canonicalCode.isBlank() || cleanInput != canonicalCode) {
            return "Invalid Promo Code"
        }
        if (!enabled) {
            return "Promo Code Not Active"
        }
        if (isNotStartedYetAt(nowMillis)) {
            return "Promo Code Not Active"
        }
        if (isExpiredAt(nowMillis)) {
            return "Promo Code Expired"
        }
        if (rewardAmount <= 0.0) {
            return "Invalid Promo Code"
        }
        if (allowedUsers.isNotEmpty() && !allowedUsers.contains(userId)) {
            return "Invalid Promo Code"
        }
        val userUsageCount = usedByUsers.count { it == userId }
        if ((alreadyRedeemedByTxOrWallet && perUserLimit <= 1) || userUsageCount >= perUserLimit) {
            return "Already Redeemed"
        }
        if (isLimitReached) {
            return "Usage Limit Reached"
        }
        if (minDeposit > 0.0 && userTotalDeposit + 0.0001 < minDeposit) {
            return "Minimum Deposit Required: ₹${PromoCodeFormatUtils.formatAmount(minDeposit)}"
        }
        if (minAmount > 0.0 && userCurrentBalance + 0.0001 < minAmount) {
            return "Minimum balance of ₹${PromoCodeFormatUtils.formatAmount(minAmount)} is required for this promo code"
        }
        return null
    }

    companion object {
        private fun extractMapNumber(data: Map<String, Any?>, vararg keys: String): Double {
            for (key in keys) {
                val raw = data[key] ?: continue
                val num = when (raw) {
                    is Number -> raw.toDouble()
                    is String -> raw.trim().replace("₹", "").replace(",", "").toDoubleOrNull()
                    else -> null
                }
                if (num != null && !num.isNaN() && !num.isInfinite() && num > 0.0) {
                    return num
                }
            }
            return 0.0
        }

        private fun extractMapMaxInt(data: Map<String, Any?>, vararg keys: String): Int {
            var maxVal = 0
            for (key in keys) {
                val raw = data[key] ?: continue
                val parsed = when (raw) {
                    is Number -> raw.toInt()
                    is String -> raw.trim().toDoubleOrNull()?.toInt()
                    else -> null
                }
                if (parsed != null && parsed > maxVal) {
                    maxVal = parsed
                }
            }
            return maxVal
        }

        private fun extractMapOptionalBoolean(data: Map<String, Any?>, key: String): Boolean? {
            if (!data.containsKey(key)) return null
            return when (val raw = data[key]) {
                is Boolean -> raw
                is Number -> raw.toInt() != 0
                is String -> when (raw.trim().lowercase(java.util.Locale.US)) {
                    "true", "1", "yes", "active", "enabled" -> true
                    "false", "0", "no", "inactive", "disabled" -> false
                    else -> null
                }
                else -> null
            }
        }

        private fun extractMapStringList(data: Map<String, Any?>, vararg keys: String): List<String> {
            val result = mutableListOf<String>()
            for (key in keys) {
                when (val raw = data[key]) {
                    is List<*> -> raw.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotBlank() } }
                        .forEach { result.add(it) }
                    is String -> raw.trim().takeIf { it.isNotBlank() }?.let { result.add(it) }
                }
            }
            return result.distinct()
        }

        fun fromAdminMap(docId: String, data: Map<String, Any?>): PromoCode {
            val rawCodeStr = (data["code"] as? String)?.trim()?.takeIf { it.isNotBlank() }
                ?: (data["normalizedCode"] as? String)?.trim()?.takeIf { it.isNotBlank() }
                ?: (data["promoCode"] as? String)?.trim()?.takeIf { it.isNotBlank() }
                ?: docId.trim()
            val canonicalCode = ((data["normalizedCode"] as? String)?.trim()?.takeIf { it.isNotBlank() } ?: rawCodeStr)
                .uppercase(java.util.Locale.US)

            val rewardAmount = extractMapNumber(
                data,
                "rewardAmount", "bonusAmount", "amount", "reward",
                "value", "bonus", "cashAmount", "discountAmount"
            ).coerceAtLeast(0.0)

            val rawRewardType = listOf("rewardType", "balanceType", "walletType", "creditTo", "rewardWallet")
                .firstNotNullOfOrNull { key ->
                    data[key]?.toString()?.trim()?.takeIf { it.isNotBlank() }
                }?.uppercase(java.util.Locale.US) ?: "BONUS"
            val rewardType = when (rawRewardType) {
                "MAIN", "MAIN_BALANCE", "DEPOSIT", "DEPOSIT_BALANCE", "CASH", "WALLET" -> "MAIN"
                else -> "BONUS"
            }

            val userLimit = extractMapNumber(
                data,
                "userLimit", "usageLimit", "maxUses", "maxRedemptions",
                "maxLimit", "totalLimit", "limit"
            ).toInt().coerceAtLeast(0)

            val redemptionCount = extractMapMaxInt(
                data,
                "redemptionCount", "usedCount", "usageCount", "redeemedCount"
            )

            val expiryKeys = arrayOf(
                "expiryDate", "expiresAt", "expiryAt", "validUntil",
                "endDate", "expireAt", "validTill", "expirationDate", "expiry"
            )
            var expiryMillis: Long? = null
            var expiryLabel = ""
            for (key in expiryKeys) {
                val raw = data[key] ?: continue
                val millis = PromoCodeDateParser.parseExpiryMillis(raw)
                val label = when (raw) {
                    is String -> raw.trim()
                    is Timestamp -> try {
                        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(raw.toDate())
                    } catch (_: Exception) { "" }
                    else -> if (millis != null) {
                        try {
                            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(millis))
                        } catch (_: Exception) { "" }
                    } else ""
                }
                if (millis != null || label.isNotBlank()) {
                    expiryMillis = millis
                    expiryLabel = label
                    break
                }
            }

            val startKeys = arrayOf(
                "startDate", "startAt", "startsAt", "validFrom", "activeFrom", "fromDate"
            )
            var startMillis: Long? = null
            var startLabel = ""
            for (key in startKeys) {
                val raw = data[key] ?: continue
                val millis = PromoCodeDateParser.parseStartMillis(raw)
                val label = when (raw) {
                    is String -> raw.trim()
                    is Timestamp -> try {
                        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(raw.toDate())
                    } catch (_: Exception) { "" }
                    else -> if (millis != null) {
                        try {
                            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(millis))
                        } catch (_: Exception) { "" }
                    } else ""
                }
                if (millis != null || label.isNotBlank()) {
                    startMillis = millis
                    startLabel = label
                    break
                }
            }

            val status = (data["status"]?.toString() ?: "").trim()
            val statusLower = status.lowercase(java.util.Locale.US)
            val isStatusDisabled = statusLower in setOf(
                "disabled", "inactive", "paused", "expired", "revoked", "draft", "scheduled", "upcoming", "archived"
            )
            val enabledFlag = extractMapOptionalBoolean(data, "enabled")
            val isActiveFlag = extractMapOptionalBoolean(data, "isActive")
            val activeFlag = extractMapOptionalBoolean(data, "active")
            val disabledFlag = extractMapOptionalBoolean(data, "disabled")
            val isDisabledFlag = extractMapOptionalBoolean(data, "isDisabled")
            val isEnabled = (enabledFlag != false) &&
                (isActiveFlag != false) &&
                (activeFlag != false) &&
                (disabledFlag != true) &&
                (isDisabledFlag != true) &&
                !isStatusDisabled

            val combinedUsedUsers = extractMapStringList(
                data,
                "usedByUsers", "usedBy", "redeemedBy", "redeemedUsers"
            )

            val minDeposit = extractMapNumber(
                data,
                "minimumDeposit", "minDeposit", "minRequirement", "minimumRequirement",
                "minDepositAmount", "minimumDepositAmount"
            ).coerceAtLeast(0.0)
            val minAmount = extractMapNumber(
                data,
                "minAmount", "minimumAmount", "minEntry", "minBalance", "minimumEntry"
            ).coerceAtLeast(0.0)
            val perUserLimit = extractMapNumber(
                data,
                "perUserLimit", "maxUsesPerUser", "userMaxUses"
            ).toInt().let { if (it > 0) it else 1 }
            val allowedUsers = extractMapStringList(
                data,
                "allowedUsers", "applicableUsers", "targetUserIds", "eligibleUsers", "targetUserId", "allowedUserId"
            )

            return PromoCode(
                id = docId,
                code = canonicalCode,
                normalizedCode = canonicalCode,
                rewardAmount = rewardAmount,
                rewardType = rewardType,
                userLimit = userLimit,
                redemptionCount = redemptionCount,
                expiryDate = expiryLabel,
                startDate = startLabel,
                enabled = isEnabled,
                telegramChannelName = (data["telegramChannelName"] as? String) ?: "Moin Battle Official",
                telegramChannelLink = (data["telegramChannelLink"] as? String) ?: "https://t.me/moinbattleofficial",
                telegramAnnouncement = (data["telegramAnnouncement"] as? String) ?: "",
                telegramPromotionEnabled = extractMapOptionalBoolean(data, "telegramPromotionEnabled") ?: true,
                usedByUsers = combinedUsedUsers,
                createdAt = data["createdAt"] as? Timestamp,
                updatedAt = data["updatedAt"] as? Timestamp,
                minDeposit = minDeposit,
                minAmount = minAmount,
                expiryMillis = expiryMillis,
                startMillis = startMillis,
                status = status,
                perUserLimit = perUserLimit,
                allowedUsers = allowedUsers
            )
        }
    }
}

object TelegramLinkValidator {
    fun isValid(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return false
        val regex = Regex("^(https?://)?(www\\.)?(t\\.me|telegram\\.me)/[a-zA-Z0-9_]{4,}(/.*)?$", RegexOption.IGNORE_CASE)
        return regex.matches(trimmed)
    }

    fun normalize(url: String): String {
        var trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed = "https://$trimmed"
        }
        return trimmed
    }
}

data class PromoCodeRedemptionResult(
    val code: String,
    val amount: Double,
    val balanceType: String
)

@IgnoreExtraProperties
data class InAppNotification(
    @DocumentId val id: String = "",
    val userId: String = "", // specific UID, "all", or "ALL"
    val title: String = "",
    val message: String = "",
    val type: String = "SYSTEM", // MATCH, WALLET, KYC, SYSTEM, BROADCAST
    val targetScreen: String = "",
    val targetId: String = "",
    val read: Boolean = false,
    val isBroadcast: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@IgnoreExtraProperties
data class InAppAnnouncement(
    @DocumentId val id: String = "",
    val title: String = "Announcement",
    val message: String = "",
    val active: Boolean = true,
    val priority: Int = 1,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

object DepositConfig {
    val ALLOWED_AMOUNTS = listOf(50, 100, 150, 200, 250, 300, 350, 400, 450, 500)
    const val MIN_UTR_DIGITS: Int = 12
    const val UTR_EXACT_DIGITS: Int = 12
    const val VERIFICATION_TIMEOUT_SECONDS: Long = 300L

    fun isValidAmount(amount: Int): Boolean = amount in ALLOWED_AMOUNTS

    fun isValidAmount(amount: Double): Boolean {
        val intAmount = amount.toInt()
        return amount == intAmount.toDouble() && intAmount in ALLOWED_AMOUNTS
    }

    fun normalizeUtr(rawUtr: String): String =
        rawUtr.replace("\\s+".toRegex(), "").uppercase(java.util.Locale.US)

    fun extractUtrDigits(rawUtr: String): String =
        rawUtr.filter { it.isDigit() }

    fun validateUtr(rawUtr: String): String? {
        val trimmed = rawUtr.trim()
        if (trimmed.isEmpty()) {
            return "12-digit UTR number dalna zaroori hai."
        }
        val compact = trimmed.replace("\\s+".toRegex(), "")
        if (!compact.all { it.isDigit() }) {
            return "UTR number mein sirf 12 digits (0-9) hone chahiye."
        }
        if (compact.length != UTR_EXACT_DIGITS) {
            return "UTR number sirf 12 digits ka hona chahiye (abhi ${compact.length} digits hain)."
        }
        return null
    }

    fun safeUtrDocId(normalizedUtr: String): String =
        normalizedUtr.replace("/", "_").replace(".", "_")
}

object WithdrawalConfig {
    const val MIN_WITHDRAWAL_RUPEES: Int = 100
    const val MAX_WITHDRAWAL_RUPEES: Int = 50_000
    const val MIN_WITHDRAWAL_PAISE: Long = 10_000L
    const val MAX_WITHDRAWAL_PAISE: Long = 5_000_000L

    fun effectiveMaxWithdrawalRupees(configuredMax: Int): Int {
        return configuredMax.takeIf { it in MIN_WITHDRAWAL_RUPEES..MAX_WITHDRAWAL_RUPEES }
            ?: MAX_WITHDRAWAL_RUPEES
    }

    fun isValidAmount(
        amount: Int,
        minRequired: Int = MIN_WITHDRAWAL_RUPEES,
        maxAllowed: Int = MAX_WITHDRAWAL_RUPEES
    ): Boolean {
        val effectiveMin = minRequired.coerceAtLeast(MIN_WITHDRAWAL_RUPEES)
        val effectiveMax = effectiveMaxWithdrawalRupees(maxAllowed)
        return amount in effectiveMin..effectiveMax
    }
}

object MoneyUtils {
    fun rupeesToPaise(rupees: Int): Long? = rupeesToPaise(rupees.toLong())

    fun rupeesToPaise(rupees: Long): Long? {
        if (rupees < 0L || rupees > 100_000_000L) return null
        return try {
            Math.multiplyExact(rupees, 100L)
        } catch (_: ArithmeticException) {
            null
        }
    }

    fun doubleToPaise(rupees: Double): Long {
        if (!rupees.isFinite() || rupees <= 0.0) return 0L
        return kotlin.math.round(rupees * 100.0).toLong().coerceAtLeast(0L)
    }

    fun paiseToRupeesDouble(paise: Long): Double = paise.toDouble() / 100.0

    fun formatPaiseAsRupees(paise: Long): String {
        val clamped = paise.coerceAtLeast(0L)
        return String.format(java.util.Locale.US, "%.2f", clamped / 100.0)
    }

    fun parseStrictRupeesInputToPaise(rawInput: String, maxRupees: Int = WithdrawalConfig.MAX_WITHDRAWAL_RUPEES): Long? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || trimmed.length > 9) return null
        if (!trimmed.all { it.isDigit() }) return null
        val rupees = trimmed.toLongOrNull() ?: return null
        if (rupees <= 0L || rupees > maxRupees.toLong()) return null
        return rupeesToPaise(rupees)
    }
}

fun resolveDefaultIngameName(userProfile: UserProfile?, fallbackName: String = ""): String {
    return userProfile?.ffName?.trim()?.takeIf { it.isNotBlank() }
        ?: userProfile?.fullName?.trim()?.takeIf { it.isNotBlank() }
        ?: fallbackName.trim()
}

@IgnoreExtraProperties
data class LeaderboardPlayer(
    val userId: String = "",
    val ffName: String = "",
    val ffUid: String = "",
    val avatarUrl: String = "",
    val totalWins: Int = 0,
    val totalKills: Int = 0,
    val matchesPlayed: Int = 0,
    val totalEarnings: Double = 0.0,
    val rank: Int = 1,
    val totalPoints: Int = 0
)

@IgnoreExtraProperties
data class TournamentParticipantScore(
    val userId: String = "",
    val ffName: String = "",
    val ffUid: String = "",
    val rank: Int = 1,
    val kills: Int = 0,
    val placementPoints: Int = 0,
    val killPoints: Int = 0,
    val totalPoints: Int = 0,
    val prizeWon: Double = 0.0,
    val isBooyah: Boolean = false,
    val teamMembers: String = "",
    val verifiedAt: Timestamp? = null
)

object FreeFirePointsCalculator {
    fun getPlacementPoints(rank: Int): Int = when (rank) {
        1 -> 12 // Booyah!
        2 -> 9
        3 -> 8
        4 -> 7
        5 -> 6
        6 -> 5
        7 -> 4
        8 -> 3
        9 -> 2
        10 -> 1
        else -> 0
    }

    fun calculateKillPoints(kills: Int, pointsPerKill: Int = 1): Int {
        return kills.coerceAtLeast(0) * pointsPerKill
    }

    fun calculateTotalPoints(placementRank: Int, kills: Int, pointsPerKill: Int = 1): Int {
        return getPlacementPoints(placementRank) + calculateKillPoints(kills, pointsPerKill)
    }
}

@IgnoreExtraProperties
data class VerifiedWinning(
    @DocumentId val id: String = "",
    val userId: String = "",
    val ffName: String = "",
    val ffUid: String = "",
    val avatarUrl: String = "",
    val tournamentId: String = "",
    val tournamentTitle: String = "",
    val amount: Double = 0.0,
    val kills: Int = 0,
    val status: String = "approved",
    @ServerTimestamp val createdAt: Timestamp? = null,
    val perKillRate: Double = 0.0,
    val updatedAt: Timestamp? = null,
    val sourcePriority: Int = 0,
    val killPrize: Double = 0.0,
    val booyahPrize: Double = 0.0,
    val isBooyah: Boolean = false,
    val rank: Int = 0
)

@IgnoreExtraProperties
data class MatchResultRecord(
    @DocumentId val resultId: String = "",
    val matchId: String = "",
    val tournamentId: String = "",
    val tournamentTitle: String = "",
    val userId: String = "",
    val ffName: String = "",
    val ffUid: String = "",
    val kills: Int = 0,
    val rewardPerKill: Double = 0.0,
    val booyahPrize: Double = 0.0,
    val matchEarnings: Double = 0.0,
    val status: String = "approved",
    val walletCredited: Boolean = false,
    val walletCreditedAmount: Double = 0.0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@IgnoreExtraProperties
data class SupportTicket(
    @DocumentId val id: String = "",
    val userId: String = "",
    val uid: String = "",
    val userName: String = "",
    val userEmail: String = "",
    val category: String = "Deposit Issue",
    val subject: String = "",
    val message: String = "",
    val status: String = "OPEN", // OPEN, IN_PROGRESS, RESOLVED, CLOSED
    val adminReply: String = "",
    val lastMessage: String = "",
    val lastSenderRole: String = "USER",
    val unreadByAdmin: Boolean = false,
    val unreadByUser: Boolean = false,
    val closedAt: Timestamp? = null,
    val closedBy: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val effectiveUserId: String
        get() = userId.ifBlank { uid }

    val normalizedStatus: String
        get() = when (status.trim().uppercase(java.util.Locale.US).replace(' ', '_')) {
            "CLOSED", "CLOSE" -> "CLOSED"
            "RESOLVED" -> "RESOLVED"
            "IN_PROGRESS", "INPROGRESS", "ANSWERED" -> "IN_PROGRESS"
            else -> "OPEN"
        }

    val isClosed: Boolean
        get() = normalizedStatus == "CLOSED"

    val displayStatusLabel: String
        get() = when (normalizedStatus) {
            "CLOSED" -> "CLOSED"
            "RESOLVED" -> "RESOLVED"
            "IN_PROGRESS" -> "IN PROGRESS"
            else -> "OPEN"
        }

    val effectiveLastMessage: String
        get() = lastMessage.ifBlank { adminReply.ifBlank { message } }
}

@IgnoreExtraProperties
data class SupportMessage(
    @DocumentId val id: String = "",
    val ticketId: String = "",
    val senderId: String = "",
    val senderRole: String = "USER", // USER or ADMIN
    val senderName: String = "",
    val message: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    val isFromAdmin: Boolean
        get() = senderRole.trim().equals("ADMIN", ignoreCase = true)
}

@IgnoreExtraProperties
data class SupportItem(
    @DocumentId val id: String = "",
    val title: String = "",
    val description: String = "",
    val icon: String = "support_agent", // support_agent, chat, ticket, whatsapp, email, phone, call_desk, live_chat, help_center
    val buttonText: String = "HELP", // ONLINE, OPEN, CHAT, CONTACT, HELP
    val actionType: String = "live_chat", // live_chat, ticket, whatsapp, email, url, phone
    val actionValue: String = "", // URL, phone number, email address, etc.
    val enabled: Boolean = true,
    val displayOrder: Int = 1,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    val logoUrl: String = "",
    val logoType: String = "",
    val logoKey: String = ""
) {
    val resolvedLogo: ResolvedLogo
        get() = AdminLogoResolver.resolve(
            section = LogoSection.CUSTOMER_SUPPORT,
            logoType = logoType,
            logoKey = logoKey,
            rawLogoUrl = logoUrl,
            rawIcon = icon,
            preferredPlatform = actionType,
            fallbackIconHint = title
        )

    val resolvedLogoUrl: String
        get() = resolvedLogo.imageUrl

    val resolvedEmojiIcon: String?
        get() = resolvedLogo.emojiIcon

    val resolvedIconKey: String
        get() = resolvedLogo.iconKey

    val updatedAtMillis: Long
        get() = updatedAt?.toDate()?.time ?: createdAt?.toDate()?.time ?: 0L
}

@IgnoreExtraProperties
data class SocialChannel(
    @DocumentId val id: String = "",
    val name: String = "",
    val description: String = "",
    val platform: String = "", // telegram, youtube, instagram, whatsapp, discord, facebook, twitter, website
    val icon: String = "",
    val buttonText: String = "JOIN", // JOIN, WATCH, FOLLOW, VISIT
    val url: String = "",
    val enabled: Boolean = true,
    val displayOrder: Int = 1,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    val logoUrl: String = "",
    val logoType: String = "",
    val logoKey: String = ""
) {
    val resolvedLogo: ResolvedLogo
        get() = AdminLogoResolver.resolve(
            section = LogoSection.SOCIAL_CHANNEL,
            logoType = logoType,
            logoKey = logoKey,
            rawLogoUrl = logoUrl,
            rawIcon = icon,
            preferredPlatform = platform,
            fallbackIconHint = AdminLogoResolver.inferSocialPlatformFromUrlOrName(url, name).orEmpty()
        )

    val resolvedLogoUrl: String
        get() = resolvedLogo.imageUrl

    val resolvedEmojiIcon: String?
        get() = resolvedLogo.emojiIcon

    val resolvedIconKey: String
        get() = resolvedLogo.iconKey

    val updatedAtMillis: Long
        get() = updatedAt?.toDate()?.time ?: createdAt?.toDate()?.time ?: 0L
}

@IgnoreExtraProperties
data class LegalPolicy(
    @DocumentId val id: String = "",
    val title: String = "",
    val description: String = "",
    val icon: String = "gavel", // gavel, shield, privacy, refund, restore, warning, fair_play, responsible_gaming, description, support
    val content: String = "",
    val enabled: Boolean = true,
    val displayOrder: Int = 1,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    val logoUrl: String = "",
    val logoType: String = "",
    val logoKey: String = ""
) {
    val resolvedLogo: ResolvedLogo
        get() = AdminLogoResolver.resolve(
            section = LogoSection.LEGAL_POLICY,
            logoType = logoType,
            logoKey = logoKey,
            rawLogoUrl = logoUrl,
            rawIcon = icon,
            fallbackIconHint = title
        )

    val resolvedLogoUrl: String
        get() = resolvedLogo.imageUrl

    val resolvedEmojiIcon: String?
        get() = resolvedLogo.emojiIcon

    val resolvedIconKey: String
        get() = resolvedLogo.iconKey

    val updatedAtMillis: Long
        get() = updatedAt?.toDate()?.time ?: createdAt?.toDate()?.time ?: 0L
}

object TournamentCategories {
    val MATCH_TYPES = listOf(
        "BR Full Map Solo",
        "BR Full Map Duos",
        "BR Full Map Squads",
        "CS 1vs1",
        "CS 2vs2",
        "CS 4vs4",
        "Lone Wolf 1vs1",
        "Lone Wolf 2vs2"
    )

    val MAP_TYPES = listOf(
        "Bermuda",
        "Purgatory",
        "Kalahari",
        "Alpine",
        "Nexterra"
    )
}

@Keep
@IgnoreExtraProperties
data class SliderBanner(
    @DocumentId val id: String = "",
    val imageUrl: String = "",
    val title: String = "",
    val subtitle: String = "",
    val link: String = "",
    @get:PropertyName("isActive")
    @PropertyName("isActive")
    val isActive: Boolean = true,
    val sortOrder: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val updatedAtMillis: Long
        get() = updatedAt?.toDate()?.time ?: createdAt?.toDate()?.time ?: 0L
}

object SliderImageUrlValidator {
    const val RECOMMENDED_SIZE_LABEL = "Recommended Size: 1920 × 1080 (16:9)"
    const val SLIDERS_COLLECTION = "sliders"
    const val BANNERS_COLLECTION = "banners"
    const val APP_SETTINGS_COLLECTION = "appSettings"
    const val APP_SETTINGS_SLIDERS_DOC = "sliders"
    const val DEFAULT_STORAGE_BUCKET = "moinbattle.firebasestorage.app"

    fun normalizeUrl(rawUrl: String?): String = rawUrl?.trim().orEmpty()

    /**
     * Resolves Firebase Storage `gs://` URIs or relative storage paths (e.g. `sliders/{id}/image`)
     * into downloadable HTTPS Firebase Storage URLs while preserving normal `https://` URLs
     * and rejecting local/temporary `blob:`, `file:`, `content:`, and `data:` URLs.
     */
    fun resolveStorageHttpUrl(
        rawUrl: String?,
        storageBucket: String = DEFAULT_STORAGE_BUCKET
    ): String {
        val raw = normalizeUrl(rawUrl)
        if (raw.isBlank()) return ""
        val lower = raw.lowercase()
        if (lower.startsWith("blob:") ||
            lower.startsWith("file:") ||
            lower.startsWith("content:") ||
            lower.startsWith("data:")
        ) {
            return raw
        }
        if (lower.startsWith("https://") || lower.startsWith("http://")) {
            return raw
        }
        if (lower.startsWith("gs://")) {
            val withoutScheme = raw.substring(5).trim('/')
            val slashIdx = withoutScheme.indexOf('/')
            if (slashIdx > 0 && slashIdx < withoutScheme.length - 1) {
                val bucket = withoutScheme.substring(0, slashIdx)
                val objectPath = withoutScheme.substring(slashIdx + 1)
                return buildFirebaseStorageMediaUrl(bucket, objectPath)
            }
            return raw
        }
        // Handle relative Firebase Storage object paths such as "sliders/{sliderId}/image" or "banners/..."
        val cleanPath = raw.trimStart('/')
        if ((cleanPath.startsWith("sliders/") ||
                cleanPath.startsWith("banners/") ||
                cleanPath.startsWith("home_sliders/") ||
                cleanPath.startsWith("slider/")) &&
            !cleanPath.contains(' ')
        ) {
            return buildFirebaseStorageMediaUrl(storageBucket, cleanPath)
        }
        return raw
    }

    private fun buildFirebaseStorageMediaUrl(bucket: String, objectPath: String): String {
        val encodedPath = java.net.URLEncoder.encode(objectPath, "UTF-8")
            .replace("+", "%20")
        return "https://firebasestorage.googleapis.com/v0/b/$bucket/o/$encodedPath?alt=media"
    }

    /**
     * Validates that a slider image URL is a real remote HTTP(S) URL (such as a Firebase Storage
     * download URL) and explicitly rejects blob:, file://, content://, data:, and malformed URLs.
     */
    fun isValidRemoteImageUrl(rawUrl: String?): Boolean {
        val url = normalizeUrl(rawUrl)
        if (url.isBlank()) return false
        val lower = url.lowercase()
        if (lower.startsWith("blob:") ||
            lower.startsWith("file:") ||
            lower.startsWith("content:") ||
            lower.startsWith("data:")
        ) {
            return false
        }
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return false
        }
        val afterScheme = url.substringAfter("://", "")
        if (afterScheme.isBlank()) return false
        val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        if (host.isBlank() || host.contains(' ') || !host.contains('.')) {
            return false
        }
        return true
    }

    /**
     * Filters and deterministically orders active sliders for the User App Home screen.
     */
    fun filterActiveForHome(sliders: List<SliderBanner>): List<SliderBanner> {
        return sliders
            .map { banner ->
                val resolved = resolveStorageHttpUrl(banner.imageUrl)
                if (resolved != banner.imageUrl) banner.copy(imageUrl = resolved) else banner
            }
            .filter { banner ->
                if (!banner.isActive) return@filter false
                val valid = isValidRemoteImageUrl(banner.imageUrl)
                if (!valid && banner.imageUrl.isNotBlank()) {
                    android.util.Log.w(
                        "MOIN_SLIDER",
                        "Rejected broken/non-remote slider imageUrl for id=${banner.id}: ${banner.imageUrl}"
                    )
                }
                valid
            }
            .distinctBy { it.id.ifBlank { it.imageUrl } }
            .sortedWith(
                compareBy<SliderBanner> { it.sortOrder }
                    .thenByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                    .thenBy { it.id }
            )
    }
}

enum class LogoSection(val logPrefix: String, val defaultIconKey: String) {
    CUSTOMER_SUPPORT("Customer Support", "support_agent"),
    SOCIAL_CHANNEL("Social Channel", "website"),
    LEGAL_POLICY("Legal Policy", "gavel")
}

enum class LogoResolutionSource {
    CUSTOM_URL,
    LEGACY_URL,
    EMOJI,
    BUILT_IN_ICON,
    DEFAULT_FALLBACK
}

data class ResolvedLogo(
    val imageUrl: String = "",
    val emojiIcon: String? = null,
    val iconKey: String = "",
    val source: LogoResolutionSource = LogoResolutionSource.DEFAULT_FALLBACK,
    val rejectedUrl: String? = null
) {
    val hasImage: Boolean
        get() = imageUrl.isNotBlank()
}

object AdminLogoResolver {
    private val KNOWN_STORAGE_PREFIXES = listOf(
        "supportItems/", "support_items/", "support/",
        "socialChannels/", "social_channels/", "social/", "socials/",
        "legalPolicies/", "legal_policies/", "legal/", "policies/",
        "logos/", "logo/", "icons/", "icon/", "images/", "uploads/", "assets/", "media/"
    )

    private val BLOCKED_SCHEMES = listOf(
        "blob:", "file:", "content:", "javascript:", "about:", "filesystem:",
        "chrome-extension:", "moz-extension:", "webkit-fake-url:", "http://"
    )

    private val BLOCKED_LOCAL_PATH_PREFIXES = listOf(
        "/storage/", "/sdcard/", "/data/", "/mnt/", "/proc/", "/system/", "/vendor/",
        "/users/", "/home/", "/var/", "/tmp/", "/private/", "/etc/", "/android_asset/",
        "storage/emulated/", "sdcard/", "users/", "fakepath/"
    )

    private val CUSTOM_LOGO_TYPES = setOf(
        "custom", "custom_logo", "custom_url", "image", "url", "upload", "uploaded", "remote", "external", "photo"
    )

    private val BUILT_IN_LOGO_TYPES = setOf(
        "builtin", "built_in", "built-in", "preset", "icon", "default", "system", "vector", "standard", "none"
    )

    fun isCustomLogoType(logoType: String?): Boolean {
        val normalized = normalizeKey(logoType)
        return normalized in CUSTOM_LOGO_TYPES
    }

    fun isBuiltInLogoType(logoType: String?): Boolean {
        val normalized = normalizeKey(logoType)
        return normalized in BUILT_IN_LOGO_TYPES
    }

    fun normalizeKey(raw: String?): String {
        return raw?.trim()
            ?.lowercase()
            ?.replace("-", "_")
            ?.replace(Regex("\\s+"), "_")
            .orEmpty()
    }

    fun canonicalSocialPlatform(raw: String?): String? {
        val cleaned = raw?.trim()
            ?.lowercase()
            ?.replace("/", "_")
            ?.replace("&", "_")
            ?.replace("-", "_")
            ?.replace(Regex("\\s+"), "_")
            ?.replace(Regex("_+"), "_")
            ?.trim('_')
            .orEmpty()
        if (cleaned.isBlank() || looksLikeUrlOrFilePath(raw.orEmpty())) return null
        return when (cleaned) {
            "telegram", "tg", "telegram_channel", "telegram_group", "telegram_official" -> "telegram"
            "youtube", "yt", "youtube_channel", "youtube_official" -> "youtube"
            "instagram", "insta", "ig", "instagram_page", "instagram_channel", "instagram_official" -> "instagram"
            "whatsapp", "wa", "whatsapp_channel", "whatsapp_group", "whatsapp_support",
            "whatsapp_helpline", "wa_channel", "wa_support" -> "whatsapp"
            "discord", "discord_server", "discord_community", "discord_channel" -> "discord"
            "facebook", "fb", "facebook_page", "facebook_group" -> "facebook"
            "twitter", "x", "x_twitter", "twitter_x", "x_com" -> "twitter"
            "website", "web", "globe", "site", "official_website", "official_site", "homepage", "public" -> "website"
            else -> null
        }
    }

    /**
     * Fallback-only platform inference when Firestore social channel doc omits both `platform` and `icon`/`logoKey`.
     */
    fun inferSocialPlatformFromUrlOrName(
        url: String?,
        name: String?,
        defaultToWebsite: Boolean = true
    ): String? {
        val lowerUrl = url?.trim()?.lowercase().orEmpty()
        if (lowerUrl.isNotBlank()) {
            when {
                lowerUrl.contains("whatsapp.com") || lowerUrl.contains("wa.me") || lowerUrl.contains("wa.link") -> return "whatsapp"
                lowerUrl.contains("t.me/") || lowerUrl.contains("telegram.me") || lowerUrl.contains("telegram.org") -> return "telegram"
                lowerUrl.contains("youtube.com") || lowerUrl.contains("youtu.be") -> return "youtube"
                lowerUrl.contains("instagram.com") || lowerUrl.contains("instagr.am") -> return "instagram"
                lowerUrl.contains("discord.gg") || lowerUrl.contains("discord.com") || lowerUrl.contains("discordapp.com") -> return "discord"
                lowerUrl.contains("facebook.com") || lowerUrl.contains("fb.com") || lowerUrl.contains("fb.me") -> return "facebook"
                lowerUrl.contains("twitter.com") || lowerUrl.contains("x.com/") || lowerUrl.endsWith("x.com") -> return "twitter"
            }
        }
        val lowerName = name?.trim()?.lowercase().orEmpty()
        if (lowerName.isNotBlank()) {
            when {
                lowerName.contains("whatsapp") -> return "whatsapp"
                lowerName.contains("telegram") -> return "telegram"
                lowerName.contains("youtube") -> return "youtube"
                lowerName.contains("instagram") -> return "instagram"
                lowerName.contains("discord") -> return "discord"
                lowerName.contains("facebook") -> return "facebook"
                lowerName.contains("twitter") || Regex("(^|[\\s/(\\-])x($|[\\s/)\\-])").containsMatchIn(lowerName) -> return "twitter"
                lowerName.contains("website") || lowerName.contains("official site") || lowerName.contains("web portal") -> return "website"
            }
        }
        if (defaultToWebsite && (lowerUrl.startsWith("https://") || lowerUrl.startsWith("http://"))) {
            return "website"
        }
        return null
    }

    /**
     * Common reusable logo resolver across Customer Support, Social Media Channels, and Legal & Policies.
     *
     * Priority:
     * 1. `logoType == "custom"` AND valid HTTPS/Storage/inline-base64 `logoUrl` (or URL inside `icon`)
     * 2. Existing/legacy image URL (only when `logoType` is NOT explicitly set to a built-in/preset/default mode)
     * 3. Admin-configured `platform` / `logoKey` / `icon` (section-aware so Firestore `platform` beats stale defaults)
     * 4. `fallbackIconHint` (only when Admin data omits platform/icon) and section default fallback icon
     */
    fun resolve(
        section: LogoSection,
        logoType: String? = null,
        logoKey: String? = null,
        rawLogoUrl: String? = null,
        rawIcon: String? = null,
        fallbackIconHint: String? = null,
        storageBucket: String = SliderImageUrlValidator.DEFAULT_STORAGE_BUCKET,
        preferredPlatform: String? = null
    ): ResolvedLogo {
        val cleanLogoType = logoType?.trim().orEmpty()
        val isExplicitCustom = isCustomLogoType(cleanLogoType)
        val isExplicitBuiltIn = isBuiltInLogoType(cleanLogoType)

        val resolvedBuiltInIconKey = resolveBuiltInIconKey(
            section = section,
            preferredPlatform = preferredPlatform,
            logoKey = logoKey,
            rawIcon = rawIcon,
            fallbackIconHint = fallbackIconHint,
            sectionDefault = section.defaultIconKey
        )
        val emojiCandidate = extractEmojiIcon(logoKey) ?: extractEmojiIcon(rawIcon)

        val rawUrlCandidate = rawLogoUrl?.trim().orEmpty()
        val rawIconTrimmed = rawIcon?.trim().orEmpty()
        val resolvedFromLogoUrl = resolveSingleCandidate(rawUrlCandidate, storageBucket)
        val resolvedFromIconUrl = resolveSingleCandidate(rawIconTrimmed, storageBucket)
        val bestResolvedUrl = resolvedFromLogoUrl.ifBlank { resolvedFromIconUrl }

        val rejectedUrl = when {
            rawUrlCandidate.isNotBlank() && resolvedFromLogoUrl.isBlank() -> rawUrlCandidate
            rawIconTrimmed.isNotBlank() && looksLikeUrlOrFilePath(rawIconTrimmed) && resolvedFromIconUrl.isBlank() -> rawIconTrimmed
            else -> null
        }

        // Priority 1: Explicit custom logo with valid URL
        if (isExplicitCustom && bestResolvedUrl.isNotBlank()) {
            return ResolvedLogo(
                imageUrl = bestResolvedUrl,
                emojiIcon = emojiCandidate,
                iconKey = resolvedBuiltInIconKey,
                source = LogoResolutionSource.CUSTOM_URL,
                rejectedUrl = null
            )
        }

        // Priority 2: Legacy/existing image URL when logoType is not explicitly built-in
        if (!isExplicitBuiltIn && bestResolvedUrl.isNotBlank()) {
            return ResolvedLogo(
                imageUrl = bestResolvedUrl,
                emojiIcon = emojiCandidate,
                iconKey = resolvedBuiltInIconKey,
                source = LogoResolutionSource.LEGACY_URL,
                rejectedUrl = null
            )
        }

        // Priority 3a: Emoji icon (if configured and no valid custom image)
        if (!emojiCandidate.isNullOrBlank()) {
            return ResolvedLogo(
                imageUrl = "",
                emojiIcon = emojiCandidate,
                iconKey = resolvedBuiltInIconKey,
                source = LogoResolutionSource.EMOJI,
                rejectedUrl = if (isExplicitCustom || !isExplicitBuiltIn) rejectedUrl else null
            )
        }

        // Priority 3b & 4: Built-in icon key or section default fallback
        val hasExplicitBuiltInChoice = hasNonUrlBuiltInCandidate(preferredPlatform) ||
            hasNonUrlBuiltInCandidate(logoKey) ||
            hasNonUrlBuiltInCandidate(rawIcon) ||
            hasNonUrlBuiltInCandidate(fallbackIconHint)
        return ResolvedLogo(
            imageUrl = "",
            emojiIcon = null,
            iconKey = resolvedBuiltInIconKey,
            source = if (hasExplicitBuiltInChoice) LogoResolutionSource.BUILT_IN_ICON else LogoResolutionSource.DEFAULT_FALLBACK,
            rejectedUrl = if (isExplicitCustom || !isExplicitBuiltIn) rejectedUrl else null
        )
    }

    /**
     * Resolves an admin-provided logo source from dedicated logo/image fields or from the `icon` field
     * (in case the Admin Web Panel stored an HTTPS image URL, `gs://` URI, Firebase Storage path, or base64 data URI).
     */
    fun resolveLogoSource(
        rawLogoUrl: String?,
        rawIcon: String? = null,
        storageBucket: String = SliderImageUrlValidator.DEFAULT_STORAGE_BUCKET
    ): String {
        val fromLogo = resolveSingleCandidate(rawLogoUrl, storageBucket)
        if (fromLogo.isNotBlank()) return fromLogo
        return resolveSingleCandidate(rawIcon, storageBucket)
    }

    fun isValidHttpsLogoUrl(rawUrl: String?): Boolean {
        val url = rawUrl?.trim().orEmpty()
        if (url.isBlank()) return false
        val lower = url.lowercase()
        if (!lower.startsWith("https://")) return false
        if (isBlockedLocalOrTempSource(url)) return false
        val afterScheme = url.substringAfter("://", "")
        if (afterScheme.isBlank()) return false
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringBefore(':').lowercase()
        if (host.isBlank() || host.contains(' ') || !host.contains('.')) return false
        if (host == "localhost" || host == "127.0.0.1" || host == "0.0.0.0" || host.endsWith(".local")) return false
        return true
    }

    fun isBlockedLocalOrTempSource(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return false
        val lower = trimmed.lowercase()
        if (BLOCKED_SCHEMES.any { lower.startsWith(it) }) return true
        if (lower.contains("fakepath") || trimmed.startsWith("\\\\") || trimmed.contains('\\')) return true
        // Windows drive path such as C:\... or D:/...
        if (trimmed.length >= 3 && trimmed[0].isLetter() && trimmed[1] == ':' && (trimmed[2] == '\\' || trimmed[2] == '/')) {
            return true
        }
        if (BLOCKED_LOCAL_PATH_PREFIXES.any { lower.startsWith(it) }) return true
        return false
    }

    fun looksLikeUrlOrFilePath(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return false
        val lower = trimmed.lowercase()
        return lower.contains("://") ||
            lower.startsWith("blob:") ||
            lower.startsWith("file:") ||
            lower.startsWith("content:") ||
            lower.startsWith("data:") ||
            lower.startsWith("javascript:") ||
            lower.startsWith("//") ||
            trimmed.contains('/') ||
            trimmed.contains('\\')
    }

    private fun extractValidBuiltInKey(candidate: String?): String? {
        val trimmed = candidate?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        if (looksLikeUrlOrFilePath(trimmed)) return null
        if (extractEmojiIcon(trimmed) != null) return null
        val normalized = normalizeKey(trimmed)
        if (normalized.isBlank() || normalized == "custom" || normalized == "custom_logo") return null
        return normalized
    }

    private fun resolveBuiltInIconKey(
        section: LogoSection,
        preferredPlatform: String?,
        logoKey: String?,
        rawIcon: String?,
        fallbackIconHint: String?,
        sectionDefault: String
    ): String {
        when (section) {
            LogoSection.SOCIAL_CHANNEL -> {
                // Admin-configured `platform` takes strict precedence over stale `icon` defaults or channel name
                canonicalSocialPlatform(preferredPlatform)?.let { return it }
                canonicalSocialPlatform(logoKey)?.let { return it }
                extractValidBuiltInKey(logoKey)?.takeUnless { it == "other" || it == "default" }?.let { return it }
                canonicalSocialPlatform(rawIcon)?.let { return it }
                extractValidBuiltInKey(rawIcon)?.takeUnless { it == "other" || it == "default" }?.let { return it }
                canonicalSocialPlatform(fallbackIconHint)?.let { return it }
                extractValidBuiltInKey(fallbackIconHint)?.let { return it }
                return sectionDefault
            }

            LogoSection.CUSTOMER_SUPPORT -> {
                val genericSupportIcons = setOf("chat", "message", "link", "url", "other", "default")
                val specificActionKey = extractValidBuiltInKey(preferredPlatform)
                    ?.takeUnless { it == "url" || it == "link" || it == "other" }

                extractValidBuiltInKey(logoKey)?.let { key ->
                    if (key in genericSupportIcons && specificActionKey != null) {
                        canonicalSocialPlatform(specificActionKey)?.let { return it }
                    }
                    return canonicalSocialPlatform(key) ?: key
                }
                extractValidBuiltInKey(rawIcon)?.let { key ->
                    if (key in genericSupportIcons && specificActionKey != null) {
                        return canonicalSocialPlatform(specificActionKey) ?: specificActionKey
                    }
                    return canonicalSocialPlatform(key) ?: key
                }
                if (specificActionKey != null) {
                    return canonicalSocialPlatform(specificActionKey) ?: specificActionKey
                }
                extractValidBuiltInKey(fallbackIconHint)?.let { return it }
                return sectionDefault
            }

            LogoSection.LEGAL_POLICY -> {
                val candidates = listOf(logoKey, rawIcon, preferredPlatform, fallbackIconHint)
                for (candidate in candidates) {
                    extractValidBuiltInKey(candidate)?.let { return it }
                }
                return sectionDefault
            }
        }
    }

    private fun hasNonUrlBuiltInCandidate(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return false
        if (looksLikeUrlOrFilePath(trimmed)) return false
        if (extractEmojiIcon(trimmed) != null) return false
        val normalized = normalizeKey(trimmed)
        return normalized.isNotBlank() && normalized != "custom" && normalized != "custom_logo"
    }

    private fun resolveSingleCandidate(
        rawCandidate: String?,
        storageBucket: String
    ): String {
        val raw = rawCandidate?.trim().orEmpty()
        if (raw.isBlank()) return ""

        // Explicitly reject local/temporary/cleartext/non-loadable schemes and local file paths
        if (isBlockedLocalOrTempSource(raw)) {
            return ""
        }

        // Allow inline base64 raster data URIs (e.g. data:image/png;base64,...)
        if (isValidBase64ImageDataUri(raw)) {
            return raw
        }
        if (raw.startsWith("data:", ignoreCase = true)) {
            return ""
        }

        // Handle protocol-relative URLs (//cdn.example.com/logo.png) -> promote to https://
        val normalizedCandidate = if (raw.startsWith("//") && raw.length > 4) "https:$raw" else raw

        // Standard remote HTTPS or gs:// Firebase Storage URI
        val resolvedViaStorage = SliderImageUrlValidator.resolveStorageHttpUrl(normalizedCandidate, storageBucket)
        if (isValidHttpsLogoUrl(resolvedViaStorage)) {
            return resolvedViaStorage
        }

        // Handle known relative Firebase Storage paths for support/social/legal/logos/icons
        val cleanPath = raw.trimStart('/')
        if (!cleanPath.contains(' ') && cleanPath.contains('/') && !cleanPath.contains("..")) {
            val cleanLower = cleanPath.lowercase()
            val matchesKnownPrefix = KNOWN_STORAGE_PREFIXES.any { cleanLower.startsWith(it.lowercase()) }
            if (matchesKnownPrefix) {
                val encodedPath = java.net.URLEncoder.encode(cleanPath, "UTF-8").replace("+", "%20")
                return "https://firebasestorage.googleapis.com/v0/b/$storageBucket/o/$encodedPath?alt=media"
            }
        }

        return ""
    }

    fun isValidBase64ImageDataUri(source: String?): Boolean {
        val trimmed = source?.trim().orEmpty()
        if (!trimmed.startsWith("data:image/", ignoreCase = true)) return false
        val commaIdx = trimmed.indexOf(',')
        if (commaIdx <= 0 || commaIdx >= trimmed.length - 1) return false
        val header = trimmed.substring(0, commaIdx).lowercase()
        // Coil handles raster image bytes cleanly; skip unsupported svg unless decoded externally
        val isRaster = header.startsWith("data:image/png") ||
            header.startsWith("data:image/jpeg") ||
            header.startsWith("data:image/jpg") ||
            header.startsWith("data:image/webp") ||
            header.startsWith("data:image/gif")
        return isRaster && header.contains(";base64")
    }

    fun decodeDataImageBytes(source: String?): ByteArray? {
        if (!isValidBase64ImageDataUri(source)) return null
        val trimmed = source!!.trim()
        val commaIdx = trimmed.indexOf(',')
        val payload = trimmed.substring(commaIdx + 1).replace("\\s+".toRegex(), "")
        if (payload.isBlank()) return null
        return decodeBase64Pure(payload)
    }

    /**
     * If admin typed an emoji (e.g. "💬", "📢", "⚖️") into `icon` instead of a Material icon name or URL,
     * returns it so the UI renders the admin's chosen symbol cleanly.
     */
    fun extractEmojiIcon(rawIcon: String?): String? {
        val trimmed = rawIcon?.trim().orEmpty()
        if (trimmed.isBlank() || trimmed.length > 10) return null
        if (trimmed.contains('/') || trimmed.contains('.') || trimmed.contains(':')) return null
        val hasOnlyAsciiWordChars = trimmed.all { it.code < 128 && (it.isLetterOrDigit() || it == '_' || it == '-' || it == ' ') }
        return if (hasOnlyAsciiWordChars) null else trimmed
    }

    private fun decodeBase64Pure(input: String): ByteArray? {
        val table = IntArray(128) { -1 }
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        for (i in chars.indices) table[chars[i].code] = i
        val clean = input.trimEnd('=')
        if (clean.isEmpty()) return null
        val out = ByteArray((clean.length * 3) / 4)
        var outPos = 0
        var buffer = 0
        var bits = 0
        for (ch in clean) {
            val code = ch.code
            val value = if (code in 0..127) table[code] else -1
            if (value < 0) return null
            buffer = (buffer shl 6) or value
            bits += 6
            if (bits >= 8) {
                bits -= 8
                if (outPos < out.size) {
                    out[outPos++] = ((buffer shr bits) and 0xFF).toByte()
                }
            }
        }
        return if (outPos == out.size) out else out.copyOf(outPos)
    }
}

