package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.ads.FreeMatchAdJoinPhase
import com.example.ads.FreeMatchAdJoinState
import com.example.data.model.AppSettings
import com.example.data.model.InAppAnnouncement
import com.example.data.model.Registration
import com.example.data.model.SliderBanner
import com.example.data.model.SliderImageUrlValidator
import com.example.data.model.Tournament
import com.example.data.model.TournamentCategories
import com.example.data.model.UserProfile
import com.example.data.model.VerifiedWinning
import com.example.data.model.Wallet
import com.example.data.model.hasSufficientBalanceForMatch
import com.example.data.model.resolveAuthoritativeWalletBalance
import com.example.data.model.resolveDefaultIngameName
import com.example.ui.components.CopyablePill
import com.example.ui.components.RoomCredentialsCard
import com.example.ui.components.GamingCard
import com.example.ui.components.GamingPullToRefreshBox
import com.example.ui.components.HomeBannerShimmerCard
import com.example.ui.components.HomeMatchTypesShimmerRow
import com.example.ui.components.HomeStatusTabsShimmerBar
import com.example.ui.components.MatchShimmerCard
import com.example.ui.components.RealTimeMatchStatusBadge
import com.example.ui.components.RealTimeMatchStatusBar
import com.example.ui.components.ShimmerBlock
import com.example.ui.components.StatusBadge
import com.example.ui.components.rememberGamingShimmerBrush
import com.example.ui.theme.*
import com.example.util.MatchTimeHelper

@Composable
fun HomeScreen(
    wallet: Wallet?,
    tournaments: List<Tournament>,
    registrations: List<Registration>,
    selectedCategory: String,
    selectedMap: String = "All",
    appSettings: AppSettings,
    verifiedWinnings: List<VerifiedWinning> = emptyList(),
    userProfile: UserProfile? = null,
    announcements: List<InAppAnnouncement> = emptyList(),
    sliders: List<SliderBanner> = emptyList(),
    isRefreshing: Boolean = false,
    joiningTournamentId: String? = null,
    freeMatchAdJoinState: FreeMatchAdJoinState = FreeMatchAdJoinState(),
    serverTimeSyncVersion: Long = 0L,
    onRefresh: () -> Unit = {},
    onCategorySelect: (String) -> Unit,
    onMapSelect: (String) -> Unit = {},
    onAddBalanceClick: () -> Unit,
    onWithdrawClick: () -> Unit,
    onLeaderboardClick: () -> Unit = {},
    onViewRulesClick: () -> Unit = {},
    onSupportChatClick: () -> Unit = {},
    onJoinTournament: (Tournament, Int, String, String) -> Unit,
    onRetryFreeMatchJoin: (Tournament) -> Unit = {},
    onOpenBannerLink: ((String) -> Unit)? = null
) {
    var selectedTournamentForJoin by remember { mutableStateOf<Tournament?>(null) }
    var selectedTournamentForRoom by remember { mutableStateOf<Tournament?>(null) }
    var selectedTournamentForResults by remember { mutableStateOf<Tournament?>(null) }
    var selectedStatus by remember { mutableStateOf("Upcoming") }
    var showRulesSheet by remember { mutableStateOf(false) }

    var serverNowMillis by remember(serverTimeSyncVersion) {
        mutableLongStateOf(MatchTimeHelper.currentServerTimeMillis())
    }
    LaunchedEffect(serverTimeSyncVersion) {
        serverNowMillis = MatchTimeHelper.currentServerTimeMillis()
        while (true) {
            delay(1000L)
            serverNowMillis = MatchTimeHelper.currentServerTimeMillis()
        }
    }

    val categories = listOf("All") + TournamentCategories.MATCH_TYPES
    val mapTypes = listOf("All") + TournamentCategories.MAP_TYPES
    val statusFilters = listOf("Upcoming", "Live", "Completed")

    val joinedTournamentIds = remember(registrations) {
        registrations.mapNotNull { reg ->
            reg.tournamentId.ifBlank { reg.matchId }.takeIf { it.isNotBlank() }
        }.toSet()
    }

    val filteredTournaments = remember(tournaments, selectedCategory, selectedMap, selectedStatus, joinedTournamentIds, serverTimeSyncVersion) {
        tournaments.filter { t ->
            if (!t.isPublished || !t.visible || !t.active) return@filter false
            val matchesCategory = if (selectedCategory == "All") true else {
                t.matchesCategoryFilter(selectedCategory)
            }
            val matchesMap = t.matchesMapFilter(selectedMap)
            val isUpcomingTab = selectedStatus.equals("Upcoming", ignoreCase = true)
            val isLiveTab = selectedStatus.equals("Live", ignoreCase = true)
            val isCompletedTab = selectedStatus.equals("Completed", ignoreCase = true)

            val matchesStatus = when {
                isUpcomingTab -> {
                    // Show all upcoming matches including joined ones
                    t.status.equals("upcoming", ignoreCase = true) ||
                            (!t.status.equals("live", ignoreCase = true) && !t.isHistoryMatch)
                }
                isLiveTab -> t.status.equals("live", ignoreCase = true) || (t.roomReleased && !t.isHistoryMatch)
                isCompletedTab -> t.isCompletedMatch
                else -> t.status.equals(selectedStatus, ignoreCase = true)
            }
            matchesCategory && matchesMap && matchesStatus
        }.sortedWith(
            compareBy<Tournament> {
                if (selectedStatus.equals("Upcoming", ignoreCase = true)) {
                    MatchTimeHelper.getScheduledEpochMillis(it, serverNowMillis)
                } else {
                    -MatchTimeHelper.getScheduledEpochMillis(it, serverNowMillis)
                }
            }
        )
    }

    val activeSliders = remember(sliders) {
        SliderImageUrlValidator.filterActiveForHome(sliders)
    }

    GamingPullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBg)
                .testTag("home_lazy_column"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (isRefreshing) {
                item(key = "home_full_banner_shimmer") {
                    val shimmerBrush = rememberGamingShimmerBrush()
                    HomeBannerShimmerCard(brush = shimmerBrush)
                }
                item(key = "home_full_match_types_shimmer") {
                    val shimmerBrush = rememberGamingShimmerBrush()
                    HomeMatchTypesShimmerRow(brush = shimmerBrush)
                }
                item(key = "home_full_status_tabs_shimmer") {
                    val shimmerBrush = rememberGamingShimmerBrush()
                    HomeStatusTabsShimmerBar(brush = shimmerBrush)
                }
                items(3, key = { "home_shimmer_$it" }) { idx ->
                    val shimmerBrush = rememberGamingShimmerBrush()
                    MatchShimmerCard(
                        brush = shimmerBrush,
                        modifier = if (idx == 0) Modifier.testTag("home_matches_shimmer_list") else Modifier
                    )
                }
            } else {
                // Realtime Firestore Active Sliders (Strict 16:9 Carousel; gracefully hidden when empty)
                if (activeSliders.isNotEmpty()) {
                    item(key = "home_slider_carousel") {
                        HomeSlideBannerCarousel(
                            sliders = activeSliders,
                            onOpenBannerLink = onOpenBannerLink
                        )
                    }
                }

                // Match Types & Map Filter Chips (kept tightly stacked with no MAP TYPE header)
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                        Text(
                            text = "MATCH TYPE",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextSecondary,
                            letterSpacing = 1.sp
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            categories.forEach { cat ->
                                val isSelected = selectedCategory.equals(cat, ignoreCase = true)
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { onCategorySelect(cat) },
                                    label = {
                                        Text(
                                            text = cat,
                                            fontSize = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = NeonGreen,
                                        selectedLabelColor = ObsidianBg,
                                        containerColor = CardSurface,
                                        labelColor = TextSecondary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = isSelected,
                                        borderColor = if (isSelected) NeonGreen else CardBorder
                                    ),
                                    modifier = Modifier.testTag("category_chip_${cat.lowercase().replace(" ", "_")}")
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            mapTypes.forEach { mapName ->
                                val isSelected = selectedMap.equals(mapName, ignoreCase = true)
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { onMapSelect(mapName) },
                                    leadingIcon = if (mapName != "All") {
                                        {
                                            Icon(
                                                imageVector = Icons.Default.Terrain,
                                                contentDescription = null,
                                                tint = if (isSelected) ObsidianBg else ElectricCyan,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    } else null,
                                    label = {
                                        Text(
                                            text = mapName,
                                            fontSize = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ElectricCyan,
                                        selectedLabelColor = ObsidianBg,
                                        containerColor = CardSurface,
                                        labelColor = TextSecondary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = isSelected,
                                        borderColor = if (isSelected) ElectricCyan else CardBorder
                                    ),
                                    modifier = Modifier.testTag("map_chip_${mapName.lowercase().replace(" ", "_")}")
                                )
                            }
                        }
                    }
                }

                // Status Tabs List (Upcoming, Live, Completed) between Map chips and Available Tournaments
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp)),
                        color = DarkSurface,
                        border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            statusFilters.forEach { status ->
                                val isSelected = selectedStatus.equals(status, ignoreCase = true)
                                val activeColor = when (status) {
                                    "Upcoming" -> NeonGreen
                                    "Live" -> CrimsonRed
                                    else -> ElectricCyan
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isSelected) activeColor.copy(alpha = 0.2f) else Color.Transparent)
                                        .border(
                                            width = if (isSelected) 1.dp else 0.dp,
                                            color = if (isSelected) activeColor else Color.Transparent,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .clickable { selectedStatus = status }
                                        .padding(vertical = 10.dp)
                                        .testTag("status_tab_${status.lowercase()}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        if (status == "Live") {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(CrimsonRed)
                                            )
                                        }
                                        Text(
                                            text = status.uppercase(),
                                            fontSize = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.Black else FontWeight.Bold,
                                            color = if (isSelected) activeColor else TextSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Section Title: Available Tournaments
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${selectedStatus.uppercase()} TOURNAMENTS",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = "${filteredTournaments.size} Matches",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Normal,
                            color = NeonGreen
                        )
                    }
                }

                if (filteredTournaments.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SportsEsports,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(48.dp)
                        )
                        val emptyFilterLabel = if (selectedMap.equals("All", ignoreCase = true)) {
                            selectedCategory
                        } else {
                            "$selectedCategory • $selectedMap"
                        }
                        Text(
                            text = "No $selectedStatus matches found in $emptyFilterLabel",
                            color = TextSecondary,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        } else {
            items(filteredTournaments, key = { it.id }) { tournament ->
                val isJoined = joinedTournamentIds.contains(tournament.id) ||
                    tournament.isUserJoined(userProfile?.userId ?: "")
                TournamentCard(
                    tournament = tournament,
                    isJoined = isJoined,
                    isJoining = joiningTournamentId == tournament.id,
                    isJoinBusy = joiningTournamentId != null || freeMatchAdJoinState.isRunning,
                    freeMatchAdJoinState = freeMatchAdJoinState,
                    serverNowMillis = serverNowMillis,
                    serverTimeSyncVersion = serverTimeSyncVersion,
                    userProfile = userProfile,
                    wallet = wallet,
                    onJoinClick = { selectedTournamentForJoin = tournament },
                    onRetryFreeMatchJoin = { onRetryFreeMatchJoin(tournament) },
                    onRoomClick = { selectedTournamentForRoom = tournament },
                    onResultsClick = { selectedTournamentForResults = tournament }
                )
            }
        }
            }
        }
    }

    // Join Match Dialog (always bind to latest live tournament snapshot so slots stay synced)
    selectedTournamentForJoin?.let { selected ->
        val liveTournament = tournaments.find { it.id == selected.id } ?: selected
        TournamentJoinDialog(
            tournament = liveTournament,
            wallet = wallet,
            userProfile = userProfile,
            isJoining = joiningTournamentId == liveTournament.id,
            serverNowMillis = serverNowMillis,
            onDismiss = { selectedTournamentForJoin = null },
            onConfirmJoin = { slot, ign, teamMembers ->
                onJoinTournament(liveTournament, slot, ign, teamMembers)
                selectedTournamentForJoin = null
            },
            onAddBalance = {
                selectedTournamentForJoin = null
                onAddBalanceClick()
            },
            onViewRules = {
                showRulesSheet = true
            }
        )
    }

    // Room Info Dialog (always bind to latest live tournament snapshot)
    selectedTournamentForRoom?.let { selected ->
        val liveTournament = tournaments.find { it.id == selected.id } ?: selected
        RoomDetailsDialog(
            tournament = liveTournament,
            isJoined = joinedTournamentIds.contains(liveTournament.id) || liveTournament.isUserJoined(userProfile?.userId ?: ""),
            onDismiss = { selectedTournamentForRoom = null }
        )
    }

    // Match Results & Standings Dialog
    selectedTournamentForResults?.let { t ->
        val matchWinnings = remember(verifiedWinnings, t) {
            verifiedWinnings.filter { it.tournamentId == t.id }
        }
        MatchResultsDialog(
            tournament = t,
            winnings = matchWinnings,
            onDismiss = { selectedTournamentForResults = null }
        )
    }

    // Rules Bottom Sheet
    if (showRulesSheet) {
        RulesBottomSheet(
            onDismiss = { showRulesSheet = false }
        )
    }
}

@Composable
private fun BalanceItem(
    label: String,
    amount: Double,
    accentColor: Color
) {
    Column {
        Text(
            text = label,
            fontSize = 11.sp,
            color = TextSecondary
        )
        Text(
            text = "₹${String.format("%.2f", amount)}",
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = accentColor
        )
    }
}

@Composable
fun TournamentCard(
    tournament: Tournament,
    isJoined: Boolean,
    isJoining: Boolean = false,
    isJoinBusy: Boolean = false,
    freeMatchAdJoinState: FreeMatchAdJoinState = FreeMatchAdJoinState(),
    serverNowMillis: Long = MatchTimeHelper.currentServerTimeMillis(),
    serverTimeSyncVersion: Long = 0L,
    userProfile: UserProfile? = null,
    wallet: Wallet? = null,
    onJoinClick: () -> Unit,
    onRetryFreeMatchJoin: () -> Unit = {},
    onRoomClick: () -> Unit,
    onResultsClick: () -> Unit = {}
) {
    GamingCard(
        borderColor = if (isJoined) NeonGreen.copy(alpha = 0.6f) else CardBorder,
        backgroundColor = CardSurface
    ) {
        // Header Row: Map & Mode + Status Badge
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
                        .clip(RoundedCornerShape(6.dp))
                        .background(ObsidianBg)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = tournament.displayBadge,
                        color = ElectricCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (isJoined) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(NeonGreen.copy(alpha = 0.2f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "JOINED",
                            color = NeonGreen,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }
            }

            RealTimeMatchStatusBadge(status = tournament.status)
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Tournament Title
        Text(
            text = tournament.displayTitle,
            fontSize = 16.sp,
            fontWeight = FontWeight.Black,
            color = TextPrimary
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Match Time & Live Countdown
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
                    imageVector = Icons.Default.AccessTime,
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "${tournament.matchDate} at ${tournament.matchTime}",
                    fontSize = 12.sp,
                    color = TextSecondary
                )
            }

            MatchCountdownBadge(
                tournament = tournament,
                serverNowMillis = serverNowMillis,
                serverTimeSyncVersion = serverTimeSyncVersion
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Stats Matrix: Entry Fee, Prize Pool, Per Kill (BR only — hidden in CS & Lone Wolf), and Admin-toggleable Booyah
        val showPerKillColumn = tournament.supportsPerKillReward
        val showBooyahColumn = tournament.booyahEnabled
        val isCompactMatrix = showPerKillColumn && showBooyahColumn
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ObsidianBg)
                .padding(horizontal = if (isCompactMatrix) 6.dp else 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MatrixColumn(
                label = "ENTRY FEE",
                value = if (tournament.isFreeMatch) "FREE" else "₹${tournament.entryFee}",
                valueColor = if (tournament.isFreeMatch) NeonGreen else TextPrimary,
                compact = isCompactMatrix,
                modifier = Modifier.weight(1f)
            )
            MatrixColumn(
                label = "PRIZE POOL",
                value = "₹${tournament.prizePool}",
                valueColor = NeonGreen,
                compact = isCompactMatrix,
                modifier = Modifier.weight(1f)
            )
            if (showPerKillColumn) {
                MatrixColumn(
                    label = "PER KILL",
                    value = "₹${tournament.effectivePerKillReward}",
                    valueColor = ElectricCyan,
                    compact = isCompactMatrix,
                    modifier = Modifier.weight(1f)
                )
            }
            if (showBooyahColumn) {
                MatrixColumn(
                    label = "BOOYAH",
                    value = "₹${tournament.effectiveBooyahPrize}",
                    valueColor = AmberGold,
                    compact = isCompactMatrix,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Slots Progress (uses effectiveJoinedSlots & effectiveTotalSlots consistently)
        val totalSlotsCount = tournament.effectiveTotalSlots
        val joinedSlotsCount = (if (isJoined) maxOf(tournament.effectiveJoinedSlots, 1) else tournament.effectiveJoinedSlots)
            .coerceAtMost(totalSlotsCount)
        val emptySlotsCount = (totalSlotsCount - joinedSlotsCount).coerceAtLeast(0)
        val isMatchFull = joinedSlotsCount >= totalSlotsCount
        val progress = if (totalSlotsCount > 0) {
            (joinedSlotsCount.toFloat() / totalSlotsCount.toFloat()).coerceIn(0f, 1f)
        } else 0f

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Joined: $joinedSlotsCount/$totalSlotsCount",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextSecondary
            )
            Text(
                text = if (isMatchFull) "FULL" else "$emptySlotsCount Empty",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (isMatchFull) CrimsonRed else NeonGreen
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = if (progress >= 0.9f) CrimsonRed else NeonGreen,
            trackColor = CardBorder
        )
        Spacer(modifier = Modifier.height(10.dp))

        RealTimeMatchStatusBar(
            status = tournament.status,
            matchDate = tournament.matchDate,
            matchTime = tournament.matchTime,
            roomReleased = tournament.roomReleased
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Action Buttons
        if (tournament.status.equals("completed", ignoreCase = true)) {
            Button(
                onClick = onResultsClick,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberGold,
                    contentColor = ObsidianBg
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .testTag("view_results_${tournament.id}")
            ) {
                Icon(imageVector = Icons.Default.EmojiEvents, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("VIEW RESULTS & PRIZES", fontWeight = FontWeight.Black, fontSize = 12.sp)
            }
        } else if (isJoined) {
            // Player has joined this match
            val isMatchActive = tournament.status.lowercase(java.util.Locale.US).trim() !in listOf("completed", "cancelled", "finished")
            val canShowRoomCredentials = (tournament.roomReleased || tournament.status.equals("live", ignoreCase = true)) &&
                tournament.roomId.isNotBlank() && isMatchActive
            if (canShowRoomCredentials) {
                // Directly show clear Room ID & Password ONLY for joined players
                RoomCredentialsCard(
                    matchId = tournament.id,
                    roomId = tournament.roomId,
                    roomPassword = tournament.roomPassword,
                    isLive = tournament.status.equals("live", ignoreCase = true),
                    modifier = Modifier.testTag("live_room_card_${tournament.id}")
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onRoomClick,
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .testTag("view_room_${tournament.id}")
                ) {
                    Icon(imageVector = Icons.Default.Info, contentDescription = null, modifier = Modifier.size(14.dp), tint = TextSecondary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("MATCH RULES & DETAILS", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                FilledTonalButton(
                    onClick = onRoomClick,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = NeonGreen.copy(alpha = 0.15f),
                        contentColor = NeonGreen
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .testTag("view_room_${tournament.id}")
                ) {
                    Icon(imageVector = Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("JOINED • ROOM PENDING", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        } else {
            // Non-joined player — centralized validation determines enabled state & button label
            val effectiveCardBalance = resolveAuthoritativeWalletBalance(wallet, userProfile)
            val joinability = remember(tournament, serverNowMillis, userProfile, effectiveCardBalance) {
                MatchTimeHelper.canJoinMatch(
                    match = tournament,
                    user = userProfile,
                    currentServerTimeMillis = serverNowMillis,
                    currentUserId = userProfile?.userId ?: "",
                    walletBalance = effectiveCardBalance,
                    logDecision = false
                ).toJoinabilityResult()
            }
            val isThisFreeAdState = tournament.isFreeMatch && freeMatchAdJoinState.tournamentId == tournament.id
            val isFreeAdRunning = isThisFreeAdState && freeMatchAdJoinState.isRunning
            val isFreeAdFailed = isThisFreeAdState && freeMatchAdJoinState.phase == FreeMatchAdJoinPhase.FAILED

            if (isFreeAdRunning) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = freeMatchAdJoinState.statusLabel.ifBlank { "Loading Ad..." },
                            color = ElectricCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${freeMatchAdJoinState.progressPercent}%",
                            color = NeonGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.testTag("free_match_ad_percent_${tournament.id}")
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (freeMatchAdJoinState.progressPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .testTag("free_match_ad_progress_${tournament.id}"),
                        color = NeonGreen,
                        trackColor = CardBorder
                    )
                }
            }

            Button(
                onClick = onJoinClick,
                enabled = !isJoinBusy && !isFreeAdRunning && joinability.joinable,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (joinability.joinable) NeonGreen else CardBorder,
                    contentColor = if (joinability.joinable) ObsidianBg else TextSecondary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .testTag("join_match_${tournament.id}")
            ) {
                if (isFreeAdRunning || isJoining) {
                    CircularProgressIndicator(
                        color = ObsidianBg,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isFreeAdRunning) {
                            freeMatchAdJoinState.statusLabel
                                .ifBlank { "${freeMatchAdJoinState.progressPercent}% • LOADING AD..." }
                                .uppercase(java.util.Locale.US)
                        } else {
                            "JOINING..."
                        },
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp
                    )
                } else {
                    Text(
                        text = if (tournament.isFreeMatch && joinability.joinable) {
                            "FREE JOIN"
                        } else {
                            joinability.buttonLabel
                        },
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp
                    )
                }
            }

            if (isFreeAdFailed && !freeMatchAdJoinState.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = CrimsonRed.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("free_match_ad_error_${tournament.id}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            if (freeMatchAdJoinState.progressPercent > 0) {
                                Text(
                                    text = "Progress: ${freeMatchAdJoinState.progressPercent}%",
                                    color = AmberGold,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                            Text(
                                text = freeMatchAdJoinState.errorMessage,
                                color = Color(0xFFFCA5A5),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 14.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(
                            onClick = onRetryFreeMatchJoin,
                            enabled = !isJoinBusy,
                            colors = ButtonDefaults.textButtonColors(contentColor = NeonGreen),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("retry_free_match_${tournament.id}")
                        ) {
                            Text(
                                text = "RETRY",
                                fontWeight = FontWeight.Black,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MatrixColumn(
    label: String,
    value: String,
    valueColor: Color,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            fontSize = if (compact) 9.sp else 10.sp,
            color = TextSecondary,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            fontSize = if (compact) 13.sp else 14.sp,
            fontWeight = FontWeight.Black,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun TournamentJoinDialog(
    tournament: Tournament,
    wallet: Wallet?,
    userProfile: UserProfile? = null,
    isJoining: Boolean = false,
    serverNowMillis: Long = MatchTimeHelper.currentServerTimeMillis(),
    onDismiss: () -> Unit,
    onConfirmJoin: (selectedSlot: Int, ingameName: String, teamMembers: String) -> Unit,
    onAddBalance: () -> Unit,
    onViewRules: () -> Unit = {},
    liveRegistrationsOverride: List<Registration>? = null
) {
    val availableBalance = resolveAuthoritativeWalletBalance(wallet, userProfile)
    val hasEnoughBalance = hasSufficientBalanceForMatch(availableBalance, tournament.entryFee)

    val joinability = remember(tournament, serverNowMillis, userProfile, availableBalance) {
        MatchTimeHelper.canJoinMatch(
            match = tournament,
            user = userProfile,
            currentServerTimeMillis = serverNowMillis,
            currentUserId = userProfile?.userId ?: "",
            walletBalance = availableBalance,
            logDecision = false
        ).toJoinabilityResult()
    }
    LaunchedEffect(tournament.id) {
        MatchTimeHelper.canJoinMatch(
            match = tournament,
            user = userProfile,
            currentServerTimeMillis = serverNowMillis,
            currentUserId = userProfile?.userId ?: "",
            walletBalance = availableBalance,
            logDecision = true
        )
    }
    val defaultIngameName = remember(userProfile) { resolveDefaultIngameName(userProfile) }
    var hasEditedIngameName by remember(tournament.id) { mutableStateOf(false) }
    var ingameName by remember(tournament.id) { mutableStateOf(defaultIngameName) }
    LaunchedEffect(defaultIngameName) {
        if (!hasEditedIngameName && ingameName.isBlank() && defaultIngameName.isNotBlank()) {
            ingameName = defaultIngameName
        }
    }
    var teamMembers by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val totalSlots = tournament.effectiveTotalSlots
    var liveJoinRegistrations by remember(tournament.id) { mutableStateOf<List<Registration>>(emptyList()) }

    val dialogContext = LocalContext.current
    DisposableEffect(tournament.id, liveRegistrationsOverride) {
        if (liveRegistrationsOverride != null) {
            onDispose { }
        } else {
            val canSyncLive = try {
                com.google.firebase.FirebaseApp.getApps(dialogContext).isNotEmpty() &&
                    com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null
            } catch (_: Throwable) {
                false
            }
            val db = if (canSyncLive) {
                try {
                    com.google.firebase.firestore.FirebaseFirestore.getInstance()
                } catch (_: Throwable) {
                    null
                }
            } else {
                null
            }
            val listener = try {
                db?.collection("registrations")
                    ?.whereEqualTo("tournamentId", tournament.id)
                    ?.addSnapshotListener { snap, _ ->
                        if (snap != null) {
                            liveJoinRegistrations = snap.documents.mapNotNull { doc ->
                                try {
                                    val uid = (doc.getString("userId") ?: doc.getString("uid") ?: "").trim()
                                    if (uid == "8CYOebeMHvZuWfJuPLTwoPP8swg1" || uid == "NOpgt7WXX5WDh9gHqYjKcsgUaee2") {
                                        null
                                    } else {
                                        Registration(
                                            id = doc.id,
                                            tournamentId = doc.getString("tournamentId") ?: tournament.id,
                                            userId = uid,
                                            userName = doc.getString("userName") ?: "",
                                            ffName = doc.getString("ffName") ?: doc.getString("ingameName") ?: "",
                                            ingameName = doc.getString("ingameName") ?: doc.getString("ffName") ?: "",
                                            selectedSlot = doc.getLong("selectedSlot")?.toInt()
                                                ?: doc.getLong("slotNumber")?.toInt()
                                                ?: 0,
                                            teamMembers = (doc.get("teamMembers") as? String) ?: ""
                                        )
                                    }
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                        }
                    }
            } catch (_: Throwable) {
                null
            }
            onDispose {
                listener?.remove()
            }
        }
    }

    val effectiveLiveRegistrations = liveRegistrationsOverride ?: liveJoinRegistrations
    val mergedOccupiedSlots = remember(tournament.occupiedSlots, effectiveLiveRegistrations, totalSlots) {
        val merged = LinkedHashMap<Int, com.example.data.model.MatchSlotOccupant>()
        val representedUserIds = mutableSetOf<String>()

        tournament.occupiedSlots.entries
            .sortedBy { it.key.toIntOrNull() ?: it.value.slotNumber }
            .forEach { (slotKey, occupant) ->
                val slotNum = occupant.slotNumber.takeIf { it in 1..totalSlots }
                    ?: slotKey.toIntOrNull()?.takeIf { it in 1..totalSlots }
                    ?: slotKey.filter { it.isDigit() }.toIntOrNull()?.takeIf { it in 1..totalSlots }
                    ?: return@forEach
                merged[slotNum] = occupant.copy(slotNumber = slotNum)
                if (occupant.userId.isNotBlank()) {
                    representedUserIds.add(occupant.userId)
                }
            }

        effectiveLiveRegistrations.forEach { reg ->
            val regName = reg.ingameName.trim()
                .ifBlank { reg.ffName.trim() }
                .ifBlank { reg.userName.trim() }
                .ifBlank { "Player" }
            val explicitSlot = reg.selectedSlot.takeIf { it in 1..totalSlots }
            if (explicitSlot != null) {
                val existing = merged[explicitSlot]
                if (existing == null || existing.ingameName.isBlank()) {
                    merged[explicitSlot] = com.example.data.model.MatchSlotOccupant(
                        slotNumber = explicitSlot,
                        userId = reg.userId,
                        ingameName = regName,
                        teamMembers = reg.teamMembers.trim()
                    )
                }
                if (reg.userId.isNotBlank()) {
                    representedUserIds.add(reg.userId)
                }
            } else if (reg.userId.isBlank() || !representedUserIds.contains(reg.userId)) {
                val fallbackSlot = (1..totalSlots).firstOrNull { !merged.containsKey(it) }
                if (fallbackSlot != null) {
                    merged[fallbackSlot] = com.example.data.model.MatchSlotOccupant(
                        slotNumber = fallbackSlot,
                        userId = reg.userId,
                        ingameName = regName,
                        teamMembers = reg.teamMembers.trim()
                    )
                    if (reg.userId.isNotBlank()) {
                        representedUserIds.add(reg.userId)
                    }
                }
            }
        }
        merged
    }

    val joinedSlotsCount = maxOf(tournament.effectiveJoinedSlots, mergedOccupiedSlots.size).coerceAtMost(totalSlots)
    val emptySlotsCount = (totalSlots - joinedSlotsCount).coerceAtLeast(0)
    val slotFillProgress = if (totalSlots > 0) {
        (joinedSlotsCount.toFloat() / totalSlots.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val firstAvailableSlot = remember(mergedOccupiedSlots, totalSlots) {
        (1..totalSlots).firstOrNull { !mergedOccupiedSlots.containsKey(it) } ?: 1
    }
    var selectedSlot by remember(tournament.id) { mutableIntStateOf(firstAvailableSlot) }
    LaunchedEffect(mergedOccupiedSlots, totalSlots) {
        if (mergedOccupiedSlots.containsKey(selectedSlot)) {
            val nextFree = (1..totalSlots).firstOrNull { !mergedOccupiedSlots.containsKey(it) }
            if (nextFree != null) {
                selectedSlot = nextFree
            }
        }
    }

    val isTeamMatch = tournament.category.contains("Duo", true) ||
            tournament.category.contains("Squad", true) ||
            tournament.category.contains("2vs2", true) ||
            tournament.category.contains("4vs4", true) ||
            tournament.category.contains("2 vs 2", true)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Text(
                text = "Join ${tournament.displayTitle}",
                fontWeight = FontWeight.Black,
                color = TextPrimary,
                fontSize = 17.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val modeDisplay = tournament.canonicalMatchType.replace("Clash Squad", "CS")
                Text(
                    text = "Mode: $modeDisplay • Map: ${tournament.map}",
                    color = ElectricCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )

                // Cost & Usable Balance Summary
                GamingCard(backgroundColor = ObsidianBg) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Entry Fee:", color = TextSecondary, fontSize = 12.sp)
                        Text(
                            text = if (tournament.isFreeMatch) "FREE" else "₹${tournament.entryFee}",
                            color = NeonGreen,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Your Usable Balance:", color = TextSecondary, fontSize = 12.sp)
                        Text("₹${String.format(java.util.Locale.US, "%.2f", availableBalance)}", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }

                // Mandatory Ingame Name Field
                OutlinedTextField(
                    value = ingameName,
                    onValueChange = {
                        hasEditedIngameName = true
                        ingameName = it
                        errorMessage = null
                    },
                    label = { Text("Free Fire Ingame Name *", fontSize = 12.sp) },
                    placeholder = { Text("Enter your exact Ingame Name", fontSize = 11.sp) },
                    singleLine = true,
                    isError = errorMessage != null,
                    supportingText = {
                        if (errorMessage != null) {
                            Text(text = errorMessage!!, color = CrimsonRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Text(text = "Required: Enter exact name to receive room credentials", color = TextMuted, fontSize = 10.sp)
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = NeonGreen
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_ingame_name")
                )

                // Interactive Slot Grid (Solo single boxes; Duo/2vs2 2-slot team boxes; Squad/4vs4 4-slot team boxes)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val slotsPerBox = tournament.slotsPerTeamBox.coerceIn(1, 4)
                    val teamSlotGroups = remember(totalSlots, slotsPerBox) {
                        (1..totalSlots).toList().chunked(slotsPerBox)
                    }

                    if (slotsPerBox == 1) {
                        val columnsCount = when {
                            totalSlots <= 4 -> 2
                            totalSlots <= 12 -> 3
                            else -> 4
                        }
                        val slotRows = remember(totalSlots, columnsCount) {
                            (1..totalSlots).toList().chunked(columnsCount)
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("join_slots_grid"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            slotRows.forEach { rowSlots ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    rowSlots.forEach { slot ->
                                        val occupant = mergedOccupiedSlots[slot]
                                        val isOccupied = occupant != null
                                        val isSelected = !isOccupied && selectedSlot == slot
                                        JoinSlotOptionBox(
                                            slot = slot,
                                            occupant = occupant,
                                            isSelected = isSelected,
                                            compact = columnsCount >= 4,
                                            onSelect = {
                                                selectedSlot = slot
                                                errorMessage = null
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(columnsCount - rowSlots.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("join_slots_grid"),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            teamSlotGroups.forEachIndexed { groupIndex, groupSlots ->
                                val teamNumber = groupIndex + 1
                                val occupiedInTeam = groupSlots.count { mergedOccupiedSlots.containsKey(it) }
                                val isTeamFull = occupiedInTeam >= groupSlots.size
                                val hasSelectedInTeam = groupSlots.any { slot ->
                                    !mergedOccupiedSlots.containsKey(slot) && selectedSlot == slot
                                }

                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("slot_team_box_$teamNumber"),
                                    shape = RoundedCornerShape(10.dp),
                                    color = ObsidianBg,
                                    border = androidx.compose.foundation.BorderStroke(
                                        width = if (hasSelectedInTeam) 1.5.dp else 1.dp,
                                        color = when {
                                            hasSelectedInTeam -> NeonGreen.copy(alpha = 0.8f)
                                            isTeamFull -> CrimsonRed.copy(alpha = 0.45f)
                                            else -> CardBorder
                                        }
                                    )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 7.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Team $teamNumber: $occupiedInTeam/${groupSlots.size}",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Black,
                                                color = when {
                                                    hasSelectedInTeam -> NeonGreen
                                                    isTeamFull -> CrimsonRed
                                                    else -> AmberGold
                                                },
                                                letterSpacing = 0.4.sp,
                                                modifier = Modifier.testTag("slot_team_count_$teamNumber")
                                            )
                                            Text(
                                                text = if (isTeamFull) "FULL ($occupiedInTeam/${groupSlots.size})" else "$occupiedInTeam/${groupSlots.size} Joined",
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isTeamFull) CrimsonRed else TextSecondary
                                            )
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(if (slotsPerBox >= 4) 4.dp else 6.dp)
                                        ) {
                                            groupSlots.forEach { slot ->
                                                val occupant = mergedOccupiedSlots[slot]
                                                val isOccupied = occupant != null
                                                val isSelected = !isOccupied && selectedSlot == slot
                                                JoinSlotOptionBox(
                                                    slot = slot,
                                                    occupant = occupant,
                                                    isSelected = isSelected,
                                                    compact = slotsPerBox >= 4,
                                                    onSelect = {
                                                        selectedSlot = slot
                                                        errorMessage = null
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            repeat(slotsPerBox - groupSlots.size) {
                                                Spacer(modifier = Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onViewRules() }
                        .testTag("dialog_view_rules_button"),
                    shape = RoundedCornerShape(8.dp),
                    color = ObsidianBg,
                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.MenuBook,
                                contentDescription = null,
                                tint = NeonGreen,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "View Scoring Rules & Guidelines",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        }
                        Text(
                            text = "RULES >",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = NeonGreen
                        )
                    }
                }

                if (!joinability.joinable) {
                    Text(
                        text = "⚠️ ${joinability.userMessage}",
                        color = CrimsonRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                } else if (!hasEnoughBalance) {
                    Text(
                        text = com.example.data.model.INSUFFICIENT_WALLET_BALANCE_JOIN_MESSAGE,
                        color = CrimsonRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("join_insufficient_balance_warning")
                    )
                } else if (tournament.isFreeMatch) {
                    Text(
                        text = "Free Match: Watch 2 short ads to unlock your slot (0% → 50% → 100%). No wallet balance will be deducted.",
                        color = ElectricCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    Text(
                        text = "₹${tournament.entryFee} entry fee will be deducted from your wallet upon confirmation.",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        },
        confirmButton = {
            if (hasEnoughBalance) {
                Button(
                    onClick = {
                        if (!joinability.joinable) {
                            errorMessage = joinability.userMessage
                            return@Button
                        }
                        val trimmed = ingameName.trim()
                        if (trimmed.isBlank()) {
                            errorMessage = "Please input name"
                            return@Button
                        }
                        if (emptySlotsCount <= 0 || mergedOccupiedSlots.containsKey(selectedSlot)) {
                            errorMessage = if (emptySlotsCount <= 0) {
                                "All slots are full for this match."
                            } else {
                                "This slot has already been taken. Please select another available slot."
                            }
                            return@Button
                        }
                        onConfirmJoin(selectedSlot, trimmed, teamMembers)
                    },
                    enabled = !isJoining && joinability.joinable && emptySlotsCount > 0,
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                    modifier = Modifier.testTag("confirm_join_match_button")
                ) {
                    Text(
                        text = when {
                            isJoining -> "JOINING..."
                            !joinability.joinable -> joinability.buttonLabel
                            tournament.isFreeMatch -> "FREE JOIN • SLOT $selectedSlot"
                            else -> "Confirm Slot $selectedSlot & Pay ₹${tournament.entryFee}"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                Button(
                    onClick = onAddBalance,
                    colors = ButtonDefaults.buttonColors(containerColor = AmberGold, contentColor = ObsidianBg),
                    modifier = Modifier.testTag("join_add_balance_button")
                ) {
                    Text("Add Balance", fontWeight = FontWeight.Bold)
                }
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
private fun JoinSlotOptionBox(
    slot: Int,
    occupant: com.example.data.model.MatchSlotOccupant?,
    isSelected: Boolean,
    compact: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isOccupied = occupant != null
    Surface(
        modifier = modifier
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = !isOccupied) { onSelect() }
            .testTag("slot_option_$slot"),
        shape = RoundedCornerShape(8.dp),
        color = when {
            isOccupied -> CrimsonRed.copy(alpha = 0.12f)
            isSelected -> NeonGreen.copy(alpha = 0.18f)
            else -> CardSurface
        },
        border = androidx.compose.foundation.BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = when {
                isSelected -> NeonGreen
                isOccupied -> CrimsonRed.copy(alpha = 0.45f)
                else -> ElectricCyan.copy(alpha = 0.35f)
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 3.dp else 5.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "S$slot",
                fontSize = if (compact) 11.sp else 12.sp,
                fontWeight = FontWeight.Black,
                color = when {
                    isSelected -> NeonGreen
                    isOccupied -> CrimsonRed
                    else -> TextPrimary
                },
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = when {
                    isOccupied -> occupant?.ingameName?.trim()?.ifBlank { "Joined" } ?: "Joined"
                    isSelected -> "SELECTED ✓"
                    else -> "AVAILABLE"
                },
                fontSize = if (compact) 7.5.sp else 8.5.sp,
                fontWeight = FontWeight.Bold,
                color = when {
                    isSelected -> NeonGreen
                    isOccupied -> Color(0xFFFCA5A5)
                    else -> ElectricCyan
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (isOccupied) {
                val uidText = occupant?.ffUid?.trim().orEmpty()
                Text(
                    text = if (uidText.isNotBlank()) "UID:$uidText" else "Joined",
                    fontSize = if (compact) 6.5.sp else 7.5.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private data class JoinedMatchPlayerEntry(
    val slotNumber: Int,
    val ingameName: String,
    val teamMembers: String
)

@Composable
fun RoomDetailsDialog(
    tournament: Tournament,
    isJoined: Boolean,
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Players, 1 = Rules
    var liveRegistrations by remember { mutableStateOf<List<Registration>>(emptyList()) }
    var currentTime by remember { mutableLongStateOf(MatchTimeHelper.currentServerTimeMillis()) }

    LaunchedEffect(tournament.id) {
        while (true) {
            delay(1000L)
            currentTime = MatchTimeHelper.currentServerTimeMillis()
        }
    }

    DisposableEffect(tournament.id) {
        val db = try {
            com.google.firebase.firestore.FirebaseFirestore.getInstance()
        } catch (_: Exception) {
            null
        }
        val listener = db?.collection("registrations")
            ?.whereEqualTo("tournamentId", tournament.id)
            ?.addSnapshotListener { snap, _ ->
                if (snap != null) {
                    liveRegistrations = snap.documents.mapNotNull { doc ->
                        try {
                            val uid = (doc.getString("userId") ?: doc.getString("uid") ?: "").trim()
                            if (uid == "8CYOebeMHvZuWfJuPLTwoPP8swg1" || uid == "NOpgt7WXX5WDh9gHqYjKcsgUaee2") {
                                null
                            } else {
                                Registration(
                                    id = doc.id,
                                    tournamentId = doc.getString("tournamentId") ?: tournament.id,
                                    userId = uid,
                                    userName = doc.getString("userName") ?: "",
                                    ffName = doc.getString("ffName") ?: doc.getString("ingameName") ?: "",
                                    ingameName = doc.getString("ingameName") ?: doc.getString("ffName") ?: "",
                                    selectedSlot = doc.getLong("selectedSlot")?.toInt() ?: 0,
                                    teamMembers = (doc.get("teamMembers") as? String) ?: ""
                                )
                            }
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }
        onDispose {
            listener?.remove()
        }
    }

    val joinedPlayersList = remember(tournament.occupiedSlots, liveRegistrations) {
        val mapBySlotOrUser = LinkedHashMap<String, JoinedMatchPlayerEntry>()
        // 1. Add from occupiedSlots on tournament
        tournament.occupiedSlots.entries
            .sortedBy { it.key.toIntOrNull() ?: it.value.slotNumber }
            .forEach { (slotKey, occupant) ->
                val slotNum = occupant.slotNumber.takeIf { it > 0 } ?: (slotKey.toIntOrNull() ?: 0)
                val name = occupant.ingameName.trim().ifBlank { "Player" }
                val key = if (occupant.userId.isNotBlank()) occupant.userId else "slot_$slotNum"
                mapBySlotOrUser[key] = JoinedMatchPlayerEntry(
                    slotNumber = slotNum,
                    ingameName = name,
                    teamMembers = occupant.teamMembers.trim()
                )
            }
        // 2. Merge from registrations collection
        liveRegistrations.forEachIndexed { idx, reg ->
            val key = reg.userId.ifBlank { "reg_${reg.id}_$idx" }
            val existing = mapBySlotOrUser[key]
            val slotNum = reg.selectedSlot.takeIf { it > 0 } ?: existing?.slotNumber ?: (idx + 1)
            val name = reg.ingameName.ifBlank { reg.ffName.ifBlank { reg.userName.ifBlank { existing?.ingameName ?: "Player" } } }
            val mates = reg.teamMembers.ifBlank { existing?.teamMembers ?: "" }
            mapBySlotOrUser[key] = JoinedMatchPlayerEntry(
                slotNumber = slotNum,
                ingameName = name,
                teamMembers = mates
            )
        }
        mapBySlotOrUser.values.sortedBy { if (it.slotNumber > 0) it.slotNumber else 999 }
    }

    val totalJoinedCount = maxOf(tournament.effectiveJoinedSlots, joinedPlayersList.size)
    val releaseTimeFormatted = remember(tournament.id, tournament.matchDate, tournament.matchTime, tournament.scheduledTimestamp) {
        MatchTimeHelper.getRoomReleaseTimeFormatted(tournament)
    }
    val releaseEpochMillis = remember(tournament.id, tournament.matchDate, tournament.matchTime, tournament.scheduledTimestamp) {
        MatchTimeHelper.getRoomReleaseEpochMillis(tournament)
    }
    val releaseCountdown = remember(currentTime, releaseEpochMillis) {
        MatchTimeHelper.computeCountdown(releaseEpochMillis, currentTime)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (isJoined) Icons.Default.VpnKey else Icons.Default.Lock,
                    contentDescription = null,
                    tint = if (isJoined) NeonGreen else CrimsonRed
                )
                Text(
                    text = if (isJoined) "Room Credentials" else "Access Restricted",
                    fontWeight = FontWeight.Black,
                    color = TextPrimary,
                    fontSize = 18.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!isJoined) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ObsidianBg)
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = CrimsonRed,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "LOCKED TO REGISTERED PLAYERS",
                                fontWeight = FontWeight.Black,
                                color = CrimsonRed,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "Only players who have joined this tournament can view the Room ID and Password.",
                                color = TextSecondary,
                                fontSize = 12.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                } else {
                    // 1. Room Credentials Status Section (strictly inside isJoined == true branch)
                    val canShowDialogRoom = (tournament.roomReleased || tournament.status.equals("live", ignoreCase = true)) &&
                        tournament.roomId.isNotBlank()
                    if (canShowDialogRoom) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Enter Free Fire custom room with the credentials below:",
                                color = NeonGreen,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            RoomCredentialsCard(
                                matchId = tournament.id,
                                roomId = tournament.roomId,
                                roomPassword = tournament.roomPassword,
                                isLive = tournament.status.equals("live", ignoreCase = true),
                                modifier = Modifier.testTag("dialog_room_card_${tournament.id}")
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ObsidianBg)
                                .border(1.dp, AmberGold.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                .padding(14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(imageVector = Icons.Default.Lock, contentDescription = null, tint = AmberGold, modifier = Modifier.size(28.dp))
                                Text(
                                    text = "Room details not released yet",
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary,
                                    fontSize = 14.sp
                                )
                                Text(
                                    text = "Room ID & Password will be published 15 minutes before match start (${tournament.matchTime.ifBlank { "TBA" }}).",
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                                Surface(
                                    color = CardSurface,
                                    shape = RoundedCornerShape(6.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
                                ) {
                                    Text(
                                        text = if (!releaseCountdown.isExpired) {
                                            "Expected Release: $releaseTimeFormatted (in ${releaseCountdown.formatted})"
                                        } else {
                                            "Expected Release: $releaseTimeFormatted (Releasing shortly)"
                                        },
                                        color = AmberGold,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    // 2. Two Tabs: Players | Rules
                    Surface(
                        color = ObsidianBg,
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val tabs = listOf("Players ($totalJoinedCount/${tournament.effectiveTotalSlots})", "Rules")
                            tabs.forEachIndexed { idx, title ->
                                val isSelected = selectedTab == idx
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isSelected) NeonGreen.copy(alpha = 0.2f) else Color.Transparent)
                                        .border(
                                            width = if (isSelected) 1.dp else 0.dp,
                                            color = if (isSelected) NeonGreen else Color.Transparent,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .clickable { selectedTab = idx }
                                        .padding(vertical = 8.dp)
                                        .testTag(if (idx == 0) "joined_match_tab_players" else "joined_match_tab_rules"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = title,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Black else FontWeight.SemiBold,
                                        color = if (isSelected) NeonGreen else TextSecondary
                                    )
                                }
                            }
                        }
                    }

                    // 3. Tab Content
                    if (selectedTab == 0) {
                        // TAB 1: Players (Real-time joined players list without private data)
                        Surface(
                            color = ObsidianBg,
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "JOINED PLAYERS",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black,
                                        color = ElectricCyan,
                                        letterSpacing = 0.5.sp
                                    )
                                    Text(
                                        text = "Total Joined: $totalJoinedCount / ${tournament.effectiveTotalSlots}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = NeonGreen
                                    )
                                }

                                if (joinedPlayersList.isEmpty()) {
                                    Text(
                                        text = "Your registration is confirmed. Waiting for player slot list to sync...",
                                        color = TextSecondary,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                } else {
                                    LazyColumn(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 220.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        itemsIndexed(joinedPlayersList) { index, entry ->
                                            val displaySlot = if (entry.slotNumber > 0) entry.slotNumber else (index + 1)
                                            Surface(
                                                color = CardSurface,
                                                shape = RoundedCornerShape(8.dp),
                                                border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = entry.ingameName,
                                                            color = TextPrimary,
                                                            fontSize = 13.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        if (entry.teamMembers.isNotBlank()) {
                                                            Text(
                                                                text = "Teammates: ${entry.teamMembers}",
                                                                color = TextSecondary,
                                                                fontSize = 11.sp,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                    Surface(
                                                        color = NeonGreen.copy(alpha = 0.15f),
                                                        shape = RoundedCornerShape(6.dp),
                                                        border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.4f))
                                                    ) {
                                                        Text(
                                                            text = "SLOT $displaySlot",
                                                            color = NeonGreen,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Black,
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
                    } else {
                        // TAB 2: Rules (Dynamic tournament rules from Firebase)
                        Surface(
                            color = ObsidianBg,
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "TOURNAMENT & ROOM RULES",
                                    color = AmberGold,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 12.sp,
                                    letterSpacing = 0.5.sp
                                )
                                Text(
                                    text = tournament.rules.ifBlank {
                                        "1. Room ID & Password will be published 15 minutes before match start.\n" +
                                            "2. Sit only in your registered Slot number.\n" +
                                            "3. Emulators, scripts, and teaming are strictly prohibited."
                                    },
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
            ) {
                Text("Close", fontWeight = FontWeight.Bold)
            }
        }
    )
}

private data class PlayerStanding(
    val key: String,
    val userId: String,
    val ffName: String,
    val ffUid: String,
    val kills: Int,
    val amountWon: Double,
    val isVerified: Boolean,
    val rank: Int = 0
)

@Composable
fun MatchResultsDialog(
    tournament: Tournament,
    winnings: List<VerifiedWinning>,
    onDismiss: () -> Unit,
    liveRegistrationsOverride: List<Registration>? = null
) {
    var registrations by remember(tournament.id, liveRegistrationsOverride) {
        mutableStateOf(liveRegistrationsOverride ?: emptyList())
    }
    var liveVerifiedWinnings by remember { mutableStateOf<List<VerifiedWinning>>(emptyList()) }
    var liveMatchResults by remember { mutableStateOf<List<VerifiedWinning>>(emptyList()) }
    var liveSnakeMatchResults by remember { mutableStateOf<List<VerifiedWinning>>(emptyList()) }
    var liveAdminResults by remember { mutableStateOf<List<VerifiedWinning>>(emptyList()) }
    var liveEmbeddedResults by remember(tournament.embeddedResults) { mutableStateOf(tournament.embeddedResults) }
    var isLoadingRegs by remember(liveRegistrationsOverride) { mutableStateOf(liveRegistrationsOverride == null) }

    DisposableEffect(tournament.id, liveRegistrationsOverride) {
        if (liveRegistrationsOverride != null) {
            registrations = liveRegistrationsOverride
            isLoadingRegs = false
            return@DisposableEffect onDispose {}
        }
        val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
        var regsLoaded = false
        var winsLoaded = false

        fun parseDocNum(doc: com.google.firebase.firestore.DocumentSnapshot, vararg keys: String): Double {
            var best: Double? = null
            for (k in keys) {
                val raw = doc.get(k) ?: continue
                val parsed = when (raw) {
                    is Number -> raw.toDouble()
                    is String -> raw.trim().replace("₹", "").replace(",", "").toDoubleOrNull()
                    else -> null
                }
                if (parsed != null) {
                    if (parsed > 0.0) return parsed
                    if (best == null) best = parsed
                }
            }
            return best ?: 0.0
        }

        fun parseDocCombinedPrize(doc: com.google.firebase.firestore.DocumentSnapshot, kills: Int, rate: Double): Triple<Double, Double, Double> {
            val explicitTotal = parseDocNum(
                doc,
                "totalPrize", "totalWinnings", "totalEarnings", "matchEarnings",
                "prizeWon", "prize", "prizeAmount", "prizeMoney", "cashPrize",
                "matchPrize", "amount", "winning", "winAmount", "winningAmount",
                "earnings", "reward", "rewardAmount", "paidAmount", "payout",
                "winnings", "totalWon", "rewardCredited"
            )
            val killPrize = parseDocNum(doc, "killPrize", "killReward", "killAmount", "killsPrize", "killEarnings", "kill_prize")
            val booyahPrize = parseDocNum(
                doc,
                "booyahPrize", "booyahReward", "booyahAmount", "booyahBonus",
                "rankPrize", "positionPrize", "placementPrize", "winPrize", "winnerPrize",
                "booyah_prize", "rank_prize", "position_prize", "placement_prize"
            )
            val total = com.example.data.model.TournamentPrizeCalculator.resolveCombinedMatchPrize(
                explicitTotalAmount = explicitTotal,
                killPrize = killPrize,
                booyahPrize = booyahPrize,
                kills = kills,
                perKillRate = rate
            )
            return Triple(total, killPrize, booyahPrize)
        }

        val regSub = db.collection("registrations")
            .whereEqualTo("tournamentId", tournament.id)
            .addSnapshotListener { snap, _ ->
                if (snap != null) {
                    registrations = snap.documents.mapNotNull { doc ->
                        try {
                            val kills = parseDocNum(
                                doc,
                                "kills", "kill", "approvedKills", "totalKills", "killCount",
                                "matchKills", "playerKills", "kill_count", "approved_kills", "total_kills"
                            ).toInt()
                            val rate = parseDocNum(
                                doc,
                                "rewardPerKill", "perKillRate", "perKillReward", "perKill", "killRate", "perKillPrize"
                            ).takeIf { it > 0.0 } ?: tournament.effectivePerKillReward.toDouble()
                            val (prize, _, _) = parseDocCombinedPrize(doc, kills, rate)
                            val rawStatus = (doc.getString("status") ?: doc.getString("resultStatus") ?: "CONFIRMED").trim()
                            val rawPayStatus = (doc.getString("paymentStatus") ?: doc.getString("payoutStatus") ?: "SUCCESS").trim()
                            val isPaid = (doc.getBoolean("isPaid") == true) ||
                                (doc.getBoolean("paid") == true) ||
                                rawStatus.lowercase(java.util.Locale.US) in setOf("paid", "winner", "completed", "approved", "credited") ||
                                rawPayStatus.lowercase(java.util.Locale.US) in setOf("paid", "completed", "credited") ||
                                prize > 0.0
                            val uid = (doc.getString("userId") ?: doc.getString("uid") ?: "").trim()
                            if (uid == "8CYOebeMHvZuWfJuPLTwoPP8swg1" || uid == "NOpgt7WXX5WDh9gHqYjKcsgUaee2") {
                                return@mapNotNull null
                            }
                            Registration(
                                id = doc.id,
                                tournamentId = doc.getString("tournamentId") ?: doc.getString("matchId") ?: "",
                                userId = uid,
                                userName = (doc.getString("userName") ?: doc.getString("name") ?: "").trim(),
                                ffName = (doc.getString("ffName") ?: doc.getString("ingameName") ?: doc.getString("freeFireName") ?: "").trim(),
                                ffUid = (doc.getString("ffUid") ?: doc.getString("freeFireUid") ?: "").trim(),
                                category = (doc.get("category") as? String) ?: "Solo",
                                teamMembers = (doc.get("teamMembers") as? String) ?: "",
                                entryFeePaid = doc.getLong("entryFeePaid")?.toInt() ?: 0,
                                status = rawStatus,
                                paymentStatus = rawPayStatus,
                                kills = kills,
                                prizeWon = prize,
                                isPaid = isPaid,
                                joinedAt = doc.getTimestamp("joinedAt")
                            )
                        } catch (_: Exception) { null }
                    }
                }
                regsLoaded = true
                if (regsLoaded && winsLoaded) isLoadingRegs = false
            }

        fun parseWinningSnap(snap: com.google.firebase.firestore.QuerySnapshot, priority: Int): List<VerifiedWinning> {
            return snap.documents.mapNotNull { doc ->
                try {
                    val rawKills = parseDocNum(
                        doc,
                        "kills", "kill", "approvedKills", "totalKills", "killCount",
                        "matchKills", "playerKills", "numKills", "killsCount", "elims", "eliminations", "frags",
                        "kill_count", "approved_kills", "total_kills"
                    ).toInt()
                    val rate = parseDocNum(
                        doc,
                        "rewardPerKill", "perKillRate", "perKillReward", "perKill", "killRate", "perKillPrize"
                    ).takeIf { it > 0.0 } ?: tournament.effectivePerKillReward.toDouble()
                    val (amt, kp, bp) = parseDocCombinedPrize(doc, rawKills, rate)
                    val effectiveKills = com.example.data.model.TournamentPrizeCalculator.resolveEffectiveKills(
                        explicitKills = rawKills,
                        totalAmount = amt,
                        killPrize = kp,
                        booyahPrize = bp,
                        perKillRate = rate
                    )
                    val parsedRank = parseDocNum(
                        doc,
                        "rank", "position", "placement", "matchRank", "place", "number", "rankNumber"
                    ).toInt().coerceAtLeast(0)
                    val isBooyahFlag = (try { doc.getBoolean("isBooyah") == true || doc.getBoolean("booyah") == true } catch (_: Throwable) { false }) || bp > 0.0
                    VerifiedWinning(
                        id = doc.id,
                        userId = (doc.getString("userId") ?: doc.getString("uid") ?: doc.getString("playerId") ?: "").trim(),
                        ffName = (doc.getString("ffName") ?: doc.getString("freeFireName") ?: doc.getString("ingameName") ?: doc.getString("userName") ?: doc.getString("playerName") ?: "").trim(),
                        ffUid = (doc.getString("ffUid") ?: doc.getString("freeFireUid") ?: "").trim(),
                        avatarUrl = (doc.getString("avatarUrl") ?: "").trim(),
                        tournamentId = (doc.getString("tournamentId") ?: doc.getString("matchId") ?: "").trim(),
                        tournamentTitle = (doc.getString("tournamentTitle") ?: "").trim(),
                        amount = amt,
                        kills = effectiveKills,
                        perKillRate = rate,
                        status = (doc.getString("status") ?: "approved").trim(),
                        createdAt = doc.getTimestamp("createdAt") ?: doc.getTimestamp("paidAt"),
                        updatedAt = doc.getTimestamp("updatedAt") ?: doc.getTimestamp("paidAt") ?: doc.getTimestamp("createdAt"),
                        sourcePriority = priority,
                        killPrize = kp,
                        booyahPrize = bp,
                        isBooyah = isBooyahFlag,
                        rank = parsedRank
                    )
                } catch (_: Exception) { null }
            }
        }

        val winSub = db.collection("verifiedWinnings")
            .whereEqualTo("tournamentId", tournament.id)
            .addSnapshotListener { snap, _ ->
                if (snap != null) {
                    liveVerifiedWinnings = parseWinningSnap(snap, priority = 2)
                }
                winsLoaded = true
                if (regsLoaded && winsLoaded) isLoadingRegs = false
            }

        val matchResSub = db.collection("matchResults")
            .whereEqualTo("tournamentId", tournament.id)
            .addSnapshotListener { snap, _ ->
                if (snap != null) {
                    liveMatchResults = parseWinningSnap(snap, priority = 3)
                }
            }

        val snakeMatchResSub = db.collection("match_results")
            .whereEqualTo("tournamentId", tournament.id)
            .addSnapshotListener { snap, _ ->
                if (snap != null) {
                    liveSnakeMatchResults = parseWinningSnap(snap, priority = 3)
                }
            }

        val adminResSub = db.collection("results")
            .whereEqualTo("tournamentId", tournament.id)
            .addSnapshotListener { snap, _ ->
                if (snap != null) {
                    liveAdminResults = parseWinningSnap(snap, priority = 3)
                }
            }

        onDispose {
            regSub.remove()
            winSub.remove()
            matchResSub.remove()
            snakeMatchResSub.remove()
            adminResSub.remove()
        }
    }

    LaunchedEffect(tournament.embeddedResults) {
        liveEmbeddedResults = tournament.embeddedResults
    }

    val allPlayerStandings = remember(
        winnings,
        liveVerifiedWinnings,
        liveMatchResults,
        liveSnakeMatchResults,
        liveAdminResults,
        liveEmbeddedResults,
        registrations,
        tournament.effectivePerKillReward
    ) {
        val effectiveRate = tournament.effectivePerKillReward.toDouble()
        val rateMap = if (effectiveRate > 0.0) mapOf(tournament.id to effectiveRate) else emptyMap()
        val mergedWinnings = com.example.data.repository.TournamentRepository.mergeAllWinningSources(
            verifiedWinnings = winnings + liveVerifiedWinnings,
            paidRegistrations = registrations.mapNotNull { reg ->
                if (reg.prizeWon > 0.0 || reg.kills > 0 || reg.isPaid) {
                    VerifiedWinning(
                        id = "reg_${reg.id}",
                        userId = reg.userId,
                        ffName = reg.ffName.ifBlank { reg.userName },
                        ffUid = reg.ffUid,
                        tournamentId = tournament.id,
                        amount = reg.prizeWon,
                        kills = reg.kills,
                        perKillRate = effectiveRate,
                        status = "approved",
                        sourcePriority = 1
                    )
                } else null
            },
            tournamentResults = liveEmbeddedResults,
            matchResults = liveMatchResults + liveSnakeMatchResults + liveAdminResults,
            tournamentPerKillRates = rateMap
        )
        val winningMap = mergedWinnings.associateBy {
            it.userId.ifBlank { it.ffUid }.ifBlank { it.ffName }
        }
        val playerList = mutableListOf<PlayerStanding>()
        val seenKeys = mutableSetOf<String>()

        for (reg in registrations) {
            val lookupKey = reg.userId.ifBlank { reg.ffUid }.ifBlank { reg.ffName }
            val win = winningMap[reg.userId]
                ?: winningMap[reg.ffUid]
                ?: winningMap[lookupKey]
            val ffName = if (win?.ffName?.isNotBlank() == true) win.ffName else reg.ffName.ifBlank { reg.userName }
            val ffUid = if (win?.ffUid?.isNotBlank() == true) win.ffUid else reg.ffUid
            val explicitKills = maxOf(win?.kills ?: 0, reg.kills)
            val rawAmount = maxOf(win?.amount ?: 0.0, reg.prizeWon)
            val amount = if (rawAmount > 0.0) {
                rawAmount
            } else {
                com.example.data.model.TournamentPrizeCalculator.calculateKillPrizeDouble(explicitKills, effectiveRate)
            }
            val resolvedKills = com.example.data.model.TournamentPrizeCalculator.resolveEffectiveKills(
                explicitKills = explicitKills,
                totalAmount = amount,
                killPrize = win?.killPrize ?: 0.0,
                booyahPrize = win?.booyahPrize ?: 0.0,
                perKillRate = effectiveRate
            )
            playerList.add(
                PlayerStanding(
                    key = reg.id.ifBlank { "reg_${lookupKey}" },
                    userId = reg.userId,
                    ffName = ffName.ifBlank { "Player" },
                    ffUid = ffUid,
                    kills = resolvedKills,
                    amountWon = amount,
                    isVerified = win != null || reg.isPaid || amount > 0.0 || resolvedKills > 0,
                    rank = win?.rank ?: 0
                )
            )
            if (reg.userId.isNotBlank()) seenKeys.add(reg.userId)
            if (ffUid.isNotBlank()) seenKeys.add(ffUid)
            if (lookupKey.isNotBlank()) seenKeys.add(lookupKey)
        }

        for (win in mergedWinnings) {
            val key = win.userId.ifBlank { win.ffUid }.ifBlank { win.ffName }
            val alreadySeen = (win.userId.isNotBlank() && seenKeys.contains(win.userId)) ||
                (win.ffUid.isNotBlank() && seenKeys.contains(win.ffUid)) ||
                (key.isNotBlank() && seenKeys.contains(key))
            if (!alreadySeen) {
                val resolvedKills = com.example.data.model.TournamentPrizeCalculator.resolveEffectiveKills(
                    explicitKills = win.kills,
                    totalAmount = win.amount,
                    killPrize = win.killPrize,
                    booyahPrize = win.booyahPrize,
                    perKillRate = effectiveRate
                )
                playerList.add(
                    PlayerStanding(
                        key = win.id.ifBlank { "win_${key}" },
                        userId = win.userId,
                        ffName = win.ffName.ifBlank { "Player" },
                        ffUid = win.ffUid,
                        kills = resolvedKills,
                        amountWon = win.amount,
                        isVerified = true,
                        rank = win.rank
                    )
                )
                if (win.userId.isNotBlank()) seenKeys.add(win.userId)
                if (win.ffUid.isNotBlank()) seenKeys.add(win.ffUid)
                if (key.isNotBlank()) seenKeys.add(key)
            }
        }

        playerList.sortedWith(
            compareBy<PlayerStanding> { if (it.rank > 0) it.rank else Int.MAX_VALUE }
                .thenByDescending { it.amountWon }
                .thenByDescending { it.kills }
                .thenBy { it.ffName }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(imageVector = Icons.Default.EmojiEvents, contentDescription = null, tint = AmberGold)
                Text(
                    text = "Match Results & Prizes",
                    fontWeight = FontWeight.Black,
                    color = TextPrimary,
                    fontSize = 18.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Match Summary Header Box
                val totalMatchKills = allPlayerStandings.sumOf { it.kills }
                val totalMatchPrizes = allPlayerStandings.sumOf { it.amountWon }
                Surface(
                    color = ObsidianBg,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = tournament.displayTitle,
                            fontWeight = FontWeight.Black,
                            fontSize = 14.sp,
                            color = TextPrimary
                        )
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = tournament.displayBadge,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ElectricCyan
                            )
                            Text(
                                text = buildString {
                                    append("Pool: ₹${tournament.prizePool} | Kill: ₹${tournament.effectivePerKillReward}")
                                    if (tournament.booyahEnabled && tournament.effectiveBooyahPrize > 0) {
                                        append(" | Booyah: ₹${tournament.effectiveBooyahPrize}")
                                    }
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = NeonGreen
                            )
                        }
                        if (allPlayerStandings.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("match_results_totals_row"),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = CrimsonRed.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(6.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.35f)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("match_results_total_kills")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.GpsFixed,
                                            contentDescription = "Total Kills",
                                            tint = CrimsonRed,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "$totalMatchKills Kills",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Black,
                                            color = CrimsonRed
                                        )
                                    }
                                }
                                Surface(
                                    color = NeonGreen.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(6.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.35f)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("match_results_total_prizes")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = "₹${String.format(java.util.Locale.US, "%.0f", totalMatchPrizes)} Prize",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Black,
                                            color = NeonGreen
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (isLoadingRegs && allPlayerStandings.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = NeonGreen, strokeWidth = 2.dp)
                    }
                } else if (allPlayerStandings.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ObsidianBg)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SportsEsports,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "No Players Found",
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary,
                                fontSize = 14.sp
                            )
                            Text(
                                text = "No registered players recorded for this tournament.",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ALL JOINED PLAYERS (${allPlayerStandings.size})",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextSecondary,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = "Kills & Prizes",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = NeonGreen
                        )
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(allPlayerStandings, key = { _, item -> item.key }) { index, player ->
                            val rank = index + 1
                            val rankColor = when (rank) {
                                1 -> AmberGold
                                2 -> Color(0xFFC0C0C0)
                                3 -> Color(0xFFCD7F32)
                                else -> TextSecondary
                            }
                            Surface(
                                color = ObsidianBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                                border = if (rank <= 3 && (player.kills > 0 || player.amountWon > 0)) androidx.compose.foundation.BorderStroke(1.dp, rankColor.copy(alpha = 0.5f)) else null
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.weight(1f, fill = false)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .background(rankColor.copy(alpha = 0.2f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "$rank",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Black,
                                                color = rankColor
                                            )
                                        }

                                        Column {
                                            Text(
                                                text = player.ffName,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                color = TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (player.ffUid.isNotBlank()) {
                                                Text(
                                                    text = "UID: ${player.ffUid}",
                                                    fontSize = 10.sp,
                                                    color = TextMuted
                                                )
                                            }
                                        }
                                    }

                                    Column(horizontalAlignment = Alignment.End) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.GpsFixed,
                                                contentDescription = null,
                                                tint = if (player.kills > 0) CrimsonRed else TextMuted,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Text(
                                                text = "${player.kills} Kills",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (player.kills > 0) CrimsonRed else TextMuted
                                            )
                                        }

                                        Text(
                                            text = if (player.amountWon > 0) "₹${String.format(java.util.Locale.US, "%.0f", player.amountWon)} Won" else "₹0",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Black,
                                            color = if (player.amountWon > 0) NeonGreen else TextMuted
                                        )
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
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg)
            ) {
                Text("Close", fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun MatchCountdownBadge(
    tournament: Tournament,
    serverNowMillis: Long? = null,
    serverTimeSyncVersion: Long = 0L
) {
    val status = tournament.status
    if (status.equals("live", ignoreCase = true)) {
        Surface(
            color = CrimsonRed.copy(alpha = 0.15f),
            shape = RoundedCornerShape(8.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.6f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(CrimsonRed)
                )
                Text(
                    text = "LIVE NOW",
                    color = CrimsonRed,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black
                )
            }
        }
    } else if (tournament.isCompletedMatch) {
        Surface(
            color = CardSurface,
            shape = RoundedCornerShape(8.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
        ) {
            Text(
                text = "FINISHED",
                color = TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    } else if (tournament.isCancelledMatch) {
        Surface(
            color = CrimsonRed.copy(alpha = 0.14f),
            shape = RoundedCornerShape(8.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.5f))
        ) {
            Text(
                text = "CANCELLED",
                color = CrimsonRed,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    } else {
        val fallbackTickerNowMillis by produceState(
            initialValue = serverNowMillis ?: MatchTimeHelper.currentServerTimeMillis(),
            key1 = tournament.id,
            key2 = serverTimeSyncVersion,
            key3 = serverNowMillis == null
        ) {
            if (serverNowMillis == null) {
                value = MatchTimeHelper.currentServerTimeMillis()
                while (true) {
                    delay(1000L)
                    value = MatchTimeHelper.currentServerTimeMillis()
                }
            }
        }
        val effectiveNowMillis = serverNowMillis ?: fallbackTickerNowMillis

        val targetMillis = remember(
            tournament.id,
            tournament.matchDate,
            tournament.matchTime,
            tournament.scheduledTimestamp,
            tournament.matchStartTime,
            tournament.createdAt,
            serverTimeSyncVersion
        ) {
            MatchTimeHelper.getScheduledEpochMillis(tournament, effectiveNowMillis)
        }

        val countdown = remember(effectiveNowMillis, targetMillis) {
            MatchTimeHelper.computeCountdown(targetMillis, effectiveNowMillis)
        }

        if (countdown.isExpired) {
            Surface(
                color = ElectricCyan.copy(alpha = 0.15f),
                shape = RoundedCornerShape(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f))
            ) {
                Text(
                    text = "STARTING SOON",
                    color = ElectricCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        } else {
            Surface(
                color = ObsidianBg,
                shape = RoundedCornerShape(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, AmberGold.copy(alpha = 0.65f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Timer,
                        contentDescription = null,
                        tint = AmberGold,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = countdown.formatted,
                        color = AmberGold,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
        }
    }
}

internal fun resolveSliderClickUrl(rawLink: String): String? {
    val trimmed = rawLink.trim()
    if (trimmed.isBlank()) return null
    val lower = trimmed.lowercase(java.util.Locale.US)
    return when {
        lower.startsWith("https://") ||
            lower.startsWith("http://") ||
            lower.startsWith("tg://") ||
            lower.startsWith("whatsapp://") ||
            lower.startsWith("mailto:") ||
            lower.startsWith("tel:") -> trimmed
        !trimmed.contains(" ") && trimmed.contains(".") -> "https://$trimmed"
        else -> null
    }
}

@Composable
private fun HomeSlideBannerCarousel(
    sliders: List<SliderBanner>,
    onOpenBannerLink: ((String) -> Unit)? = null
) {
    if (sliders.isEmpty()) return

    val context = LocalContext.current
    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { sliders.size }
    )

    // Safely clamp currentPage if sliders list shrinks in real time (e.g. admin deactivates/deletes a slide)
    LaunchedEffect(sliders.size) {
        if (sliders.isNotEmpty() && pagerState.currentPage >= sliders.size) {
            try {
                pagerState.scrollToPage(0)
            } catch (_: Throwable) {}
        }
    }

    LaunchedEffect(pagerState, sliders.size) {
        if (sliders.size <= 1) return@LaunchedEffect
        while (true) {
            try {
                delay(4000L)
                if (!pagerState.isScrollInProgress && sliders.size > 1) {
                    val nextPage = (pagerState.currentPage + 1) % sliders.size
                    pagerState.animateScrollToPage(nextPage)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                // Keep pager resilient if scroll or realtime update interrupts animation
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_slide_banner"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        HorizontalPager(
            state = pagerState,
            key = { page -> sliders.getOrNull(page)?.let { "${it.id}_${it.imageUrl}" } ?: "slide_$page" },
            pageSpacing = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .testTag("home_slide_banner_pager")
        ) { page ->
            val slide = sliders.getOrNull(page) ?: return@HorizontalPager
            val hasCaption = slide.title.isNotBlank() || slide.subtitle.isNotBlank()
            val resolvedLink = remember(slide.link) { resolveSliderClickUrl(slide.link) }
            val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
            val imageRequest = remember(slide.id, slide.imageUrl, slide.updatedAtMillis) {
                val cacheKey = "${slide.id}_${slide.imageUrl}_${slide.updatedAtMillis}"
                ImageRequest.Builder(context)
                    .data(slide.imageUrl)
                    .memoryCacheKey(cacheKey)
                    .diskCacheKey(cacheKey)
                    .crossfade(true)
                    .build()
            }

            fun openAdminBannerLink() {
                val target = resolvedLink ?: return
                if (onOpenBannerLink != null) {
                    onOpenBannerLink(target)
                    return
                }
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                } catch (intentErr: Throwable) {
                    try {
                        uriHandler.openUri(target)
                    } catch (t: Throwable) {
                        android.util.Log.w("MOIN_SLIDER_UI", "Failed to open slider link $target: ${t.message}")
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .testTag("home_slide_banner_card_$page"),
                shape = RoundedCornerShape(16.dp),
                color = DarkSurface,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    Brush.horizontalGradient(
                        listOf(
                            NeonGreen.copy(alpha = 0.65f),
                            CardBorder,
                            ElectricCyan.copy(alpha = 0.45f)
                        )
                    )
                )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (resolvedLink != null) {
                                Modifier.clickable(
                                    onClickLabel = "Open banner link",
                                    onClick = { openAdminBannerLink() }
                                )
                            } else {
                                Modifier
                            }
                        )
                        .testTag("home_slide_banner_tap_area_$page")
                ) {
                    SubcomposeAsyncImage(
                        model = imageRequest,
                        contentDescription = slide.title.ifBlank { "Promotional Banner ${page + 1}" },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("home_slide_banner_image_$page"),
                        onError = { errorState ->
                            android.util.Log.w(
                                "MOIN_SLIDER_UI",
                                "Failed to load slider image id=${slide.id} url=${slide.imageUrl}: ${errorState.result.throwable.message}"
                            )
                        },
                        loading = {
                            val shimmerBrush = rememberGamingShimmerBrush()
                            ShimmerBlock(
                                brush = shimmerBrush,
                                cornerRadius = 0.dp,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("home_slide_banner_loading_$page")
                            )
                        },
                        error = {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(DarkSurface, CardSurface, ObsidianBg)
                                        )
                                    )
                                    .testTag("home_slide_banner_error_$page"),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(16.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.BrokenImage,
                                        contentDescription = "Banner unavailable",
                                        tint = TextMuted,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    if (!hasCaption) {
                                        Text(
                                            text = "MOIN BATTLE",
                                            color = TextSecondary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    )

                    if (hasCaption) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomStart)
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            ObsidianBg.copy(alpha = 0.72f),
                                            ObsidianBg.copy(alpha = 0.92f)
                                        )
                                    )
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (slide.title.isNotBlank()) {
                                    Text(
                                        text = slide.title,
                                        color = TextPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (slide.subtitle.isNotBlank()) {
                                    Text(
                                        text = slide.subtitle,
                                        color = TextSecondary,
                                        fontSize = 11.5.sp,
                                        lineHeight = 15.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (sliders.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("home_slide_banner_indicators"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                sliders.forEachIndexed { idx, _ ->
                    val isSelected = pagerState.currentPage == idx
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .height(6.dp)
                            .width(if (isSelected) 22.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) NeonGreen
                                else TextMuted.copy(alpha = 0.45f)
                            )
                    )
                }
            }
        }
    }
}


