package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.example.data.model.Registration
import com.example.data.model.Tournament
import com.example.data.model.VerifiedWinning
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.example.ui.components.CopyablePill
import com.example.ui.components.GamingCard
import com.example.ui.components.GamingPullToRefreshBox
import com.example.ui.components.MatchShimmerCard
import com.example.ui.components.MatchesTabsShimmerBar
import com.example.ui.components.RealTimeMatchStatusBadge
import com.example.ui.components.RealTimeMatchStatusBar
import com.example.ui.components.RoomCredentialsCard
import com.example.ui.components.rememberGamingShimmerBrush
import com.example.ui.theme.*
import com.example.util.MatchTimeHelper

@Composable
fun MatchesScreen(
    registrations: List<Registration>,
    tournaments: List<Tournament>,
    verifiedWinnings: List<VerifiedWinning> = emptyList(),
    isRefreshing: Boolean = false,
    serverTimeSyncVersion: Long = 0L,
    focusedMatchId: String? = null,
    onClearFocusedMatch: () -> Unit = {},
    onRefresh: () -> Unit = {}
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0: Joined (Upcoming & Live), 1: Match History (Completed & Cancelled)
    var selectedHistoryFilter by remember { mutableStateOf("All") } // All, Completed, Cancelled
    var selectedTournamentForRoom by remember { mutableStateOf<Tournament?>(null) }
    var selectedTournamentForResults by remember { mutableStateOf<Tournament?>(null) }

    LaunchedEffect(focusedMatchId, tournaments, registrations) {
        val targetId = focusedMatchId?.trim().orEmpty()
        if (targetId.isNotEmpty() && tournaments.isNotEmpty()) {
            val joinedIds = registrations.mapNotNull { reg ->
                reg.tournamentId.ifBlank { reg.matchId }.takeIf { it.isNotBlank() }
            }.toSet()
            val matched = tournaments.find { it.id == targetId }
            if (matched != null) {
                if (matched.isCompletedMatch) {
                    selectedTab = 1
                    selectedHistoryFilter = "All"
                    selectedTournamentForResults = matched
                } else if (matched.isCancelledMatch) {
                    selectedTab = 1
                    selectedHistoryFilter = "All"
                } else if (joinedIds.contains(matched.id)) {
                    selectedTab = 0
                    selectedTournamentForRoom = matched
                }
                onClearFocusedMatch()
            }
        }
    }

    var serverNowMillis by remember(serverTimeSyncVersion) {
        mutableLongStateOf(MatchTimeHelper.currentServerTimeMillis())
    }
    LaunchedEffect(serverTimeSyncVersion) {
        serverNowMillis = MatchTimeHelper.currentServerTimeMillis()
        while (true) {
            kotlinx.coroutines.delay(1000L)
            serverNowMillis = MatchTimeHelper.currentServerTimeMillis()
        }
    }

    val registeredTournamentMap = remember(tournaments) {
        tournaments.associateBy { it.id }
    }

    val allJoinedTournaments = remember(registrations, tournaments) {
        registrations.mapNotNull { reg ->
            val matchKey = reg.tournamentId.ifBlank { reg.matchId }
            registeredTournamentMap[matchKey]
        }.distinctBy { it.id }
    }

    val historyCompletedCount = remember(allJoinedTournaments) {
        allJoinedTournaments.count { it.isCompletedMatch }
    }
    val historyCancelledCount = remember(allJoinedTournaments) {
        allJoinedTournaments.count { it.isCancelledMatch }
    }
    val historyAllCount = historyCompletedCount + historyCancelledCount

    val activeJoinedMatches = remember(allJoinedTournaments, selectedTab, selectedHistoryFilter, serverTimeSyncVersion) {
        allJoinedTournaments
            .filter { t ->
                if (selectedTab == 0) {
                    !t.isHistoryMatch
                } else {
                    when (selectedHistoryFilter) {
                        "Completed" -> t.isCompletedMatch
                        "Cancelled" -> t.isCancelledMatch
                        else -> t.isHistoryMatch
                    }
                }
            }
            .sortedWith(
                compareBy<Tournament> {
                    if (selectedTab == 0) {
                        if (it.status.equals("live", true) || it.roomReleased) 0 else 1
                    } else 0
                }.thenBy {
                    if (selectedTab == 0) {
                        MatchTimeHelper.getScheduledEpochMillis(it, serverNowMillis)
                    } else {
                        -MatchTimeHelper.getScheduledEpochMillis(it, serverNowMillis)
                    }
                }
            )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        if (isRefreshing) {
            val shimmerBrush = rememberGamingShimmerBrush()
            MatchesTabsShimmerBar(brush = shimmerBrush)
        } else {
            // Tab Row
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = DarkSurface,
                contentColor = NeonGreen,
                divider = { HorizontalDivider(color = CardBorder) }
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            "Joined Matches",
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Medium,
                            color = if (selectedTab == 0) NeonGreen else TextSecondary
                        )
                    },
                    modifier = Modifier.testTag("tab_joined_matches")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            "Match History",
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Medium,
                            color = if (selectedTab == 1) NeonGreen else TextSecondary
                        )
                    },
                    modifier = Modifier.testTag("tab_match_history")
                )
            }

            if (selectedTab == 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DarkSurface)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val historyFilters = listOf(
                        Triple("All", "All ($historyAllCount)", ElectricCyan),
                        Triple("Completed", "Completed ($historyCompletedCount)", NeonGreen),
                        Triple("Cancelled", "Cancelled ($historyCancelledCount)", CrimsonRed)
                    )
                    historyFilters.forEach { (key, label, accent) ->
                        val isSelected = selectedHistoryFilter == key
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedHistoryFilter = key },
                            label = {
                                Text(
                                    text = label,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accent.copy(alpha = 0.22f),
                                selectedLabelColor = accent,
                                containerColor = CardSurface,
                                labelColor = TextSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = if (isSelected) accent else CardBorder
                            ),
                            modifier = Modifier.testTag("history_filter_${key.lowercase()}")
                        )
                    }
                }
                HorizontalDivider(color = CardBorder)
            }
        }

        GamingPullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh
        ) {
            if (isRefreshing) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("my_matches_shimmer_list"),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(3, key = { "my_match_shimmer_$it" }) {
                        val shimmerBrush = rememberGamingShimmerBrush()
                        MatchShimmerCard(brush = shimmerBrush)
                    }
                }
            } else if (activeJoinedMatches.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SportsScore,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(54.dp)
                        )
                        Text(
                            text = when {
                                selectedTab == 0 -> "You haven't joined any active tournaments yet.\nJoin matches from the Home screen!"
                                selectedHistoryFilter == "Completed" -> "No completed matches found in your history."
                                selectedHistoryFilter == "Cancelled" -> "No cancelled matches found in your history."
                                else -> "No completed or cancelled matches found in your history."
                            },
                            color = TextSecondary,
                            fontSize = 14.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(activeJoinedMatches, key = { it.id }) { t ->
                        GamingCard(
                            borderColor = when {
                                t.status.equals("live", true) -> CrimsonRed.copy(alpha = 0.7f)
                                t.isCancelledMatch -> CrimsonRed.copy(alpha = 0.6f)
                                else -> NeonGreen.copy(alpha = 0.5f)
                            },
                            backgroundColor = CardSurface
                        ) {
                            // Header Row: Category, Map & Status
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(ObsidianBg)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                 ) {
                                    Text(
                                        text = t.displayBadge,
                                        color = ElectricCyan,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                RealTimeMatchStatusBadge(status = t.status)
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                text = t.displayTitle,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Black,
                                color = TextPrimary
                            )

                            Spacer(modifier = Modifier.height(4.dp))

                            // Date & Time + Independent Countdown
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
                                        text = "${t.matchDate} at ${t.matchTime}",
                                        fontSize = 12.sp,
                                        color = TextSecondary
                                    )
                                }

                                MatchCountdownBadge(
                                    tournament = t,
                                    serverNowMillis = serverNowMillis,
                                    serverTimeSyncVersion = serverTimeSyncVersion
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            // Room credentials card if released (shown ONLY in Joined Matches)
                            val isMatchActive = t.status.lowercase(java.util.Locale.US).trim() !in listOf("completed", "cancelled", "finished")
                            val canShowRoomCredentials = (t.roomReleased || t.status.equals("live", ignoreCase = true)) &&
                                t.roomId.isNotBlank() && isMatchActive
                            if (canShowRoomCredentials) {
                                RoomCredentialsCard(
                                    matchId = t.id,
                                    roomId = t.roomId,
                                    roomPassword = t.roomPassword,
                                    isLive = t.status.equals("live", ignoreCase = true),
                                    modifier = Modifier.testTag("live_room_card_${t.id}")
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                            } else if (selectedTab == 0) {
                                Surface(
                                    color = DarkSurface,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Info,
                                            contentDescription = null,
                                            tint = AmberGold,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "Room ID & Password will be published 15 minutes before match start (${t.matchTime}).",
                                            fontSize = 11.sp,
                                            color = TextSecondary
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                            }

                            RealTimeMatchStatusBar(
                                status = t.status,
                                matchDate = t.matchDate,
                                matchTime = t.matchTime,
                                roomReleased = t.roomReleased
                            )

                            val myReg = registrations.firstOrNull {
                                it.tournamentId == t.id || it.matchId == t.id
                            }
                            val myWinning = verifiedWinnings.firstOrNull { w ->
                                w.tournamentId == t.id && (
                                    (myReg != null && myReg.userId.isNotBlank() && w.userId == myReg.userId) ||
                                    (myReg != null && myReg.ffUid.isNotBlank() && w.ffUid == myReg.ffUid)
                                )
                            }
                            val myEmbedded = t.embeddedResults.firstOrNull { w ->
                                (myReg != null && myReg.userId.isNotBlank() && w.userId == myReg.userId) ||
                                (myReg != null && myReg.ffUid.isNotBlank() && w.ffUid == myReg.ffUid)
                            }
                            val myKills = maxOf(
                                myReg?.kills ?: 0,
                                myWinning?.kills ?: 0,
                                myEmbedded?.kills ?: 0
                            )
                            val rawMyPrize = maxOf(
                                myReg?.prizeWon ?: 0.0,
                                myWinning?.amount ?: 0.0,
                                myEmbedded?.amount ?: 0.0
                            )
                            val myPrize = if (rawMyPrize > 0.0) {
                                rawMyPrize
                            } else {
                                com.example.data.model.TournamentPrizeCalculator.calculateKillPrizeDouble(
                                    myKills,
                                    t.effectivePerKillReward.toDouble()
                                )
                            }
                            if (myKills > 0 || myPrize > 0.0) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Surface(
                                    color = NeonGreen.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("my_match_outcome_${t.id}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.EmojiEvents,
                                                contentDescription = null,
                                                tint = AmberGold,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = "YOUR KILLS: $myKills",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Black,
                                                color = CrimsonRed
                                            )
                                        }
                                        Text(
                                            text = "PRIZE WON: +₹${String.format(java.util.Locale.US, "%.0f", myPrize)}",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Black,
                                            color = NeonGreen
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            // Action button: Cancelled info, View Results, or Room Details
                            if (t.isCancelledMatch) {
                                Surface(
                                    color = CrimsonRed.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("cancelled_match_banner_${t.id}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Cancel,
                                            contentDescription = null,
                                            tint = CrimsonRed,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (t.entryFee > 0) {
                                                "MATCH CANCELLED • ₹${t.entryFee} ENTRY FEE REFUNDED"
                                            } else {
                                                "MATCH CANCELLED BY TOURNAMENT OFFICIALS"
                                            },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Black,
                                            color = CrimsonRed
                                        )
                                    }
                                }
                            } else if (selectedTab == 1 || t.isCompletedMatch) {
                                Button(
                                    onClick = { selectedTournamentForResults = t },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AmberGold,
                                        contentColor = ObsidianBg
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(42.dp)
                                        .testTag("view_results_btn_${t.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.EmojiEvents,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "VIEW RESULTS & PRIZES",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                            } else if (canShowRoomCredentials && !t.isCancelledMatch) {
                                OutlinedButton(
                                    onClick = { selectedTournamentForRoom = t },
                                    shape = RoundedCornerShape(8.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                        .testTag("room_info_btn_${t.id}")
                                ) {
                                    Icon(imageVector = Icons.Default.Info, contentDescription = null, modifier = Modifier.size(14.dp), tint = TextSecondary)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("MATCH RULES & DETAILS", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Button(
                                    onClick = { selectedTournamentForRoom = t },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ElectricCyan.copy(alpha = 0.25f),
                                        contentColor = ElectricCyan
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(42.dp)
                                        .testTag("room_info_btn_${t.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "ROOM & MATCH RULES",
                                        fontSize = 12.sp,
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

    // Room Dialog
    selectedTournamentForRoom?.let { selected ->
        val liveTournament = tournaments.find { it.id == selected.id } ?: selected
        val isJoinedSelected = allJoinedTournaments.any { it.id == liveTournament.id }
        RoomDetailsDialog(
            tournament = liveTournament,
            isJoined = isJoinedSelected,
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
}
