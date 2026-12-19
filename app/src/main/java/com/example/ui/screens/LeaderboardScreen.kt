package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.MilitaryTech
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.LeaderboardPlayer
import com.example.data.model.Tournament
import com.example.data.model.UserProfile
import com.example.ui.components.GamingCard
import com.example.ui.components.GamingPullToRefreshBox
import com.example.ui.components.RankHeaderAndFilterShimmerCard
import com.example.ui.components.RankPodiumShimmerCard
import com.example.ui.components.RankRowShimmerCard
import com.example.ui.components.rememberGamingShimmerBrush
import com.example.ui.theme.*
import java.util.Locale

@Composable
fun LeaderboardScreen(
    userProfile: UserProfile?,
    leaderboardPlayers: List<LeaderboardPlayer>,
    selectedFilter: String = "Weekly",
    onFilterChange: (String) -> Unit = {},
    tournaments: List<Tournament> = emptyList(),
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {}
) {
    val filters = listOf("Daily", "Weekly", "Monthly")
    val top99Players = remember(leaderboardPlayers) {
        leaderboardPlayers.take(99)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        GamingPullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("leaderboard_list"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (isRefreshing) {
                    item(key = "rank_header_shimmer_item") {
                        val shimmerBrush = rememberGamingShimmerBrush()
                        RankHeaderAndFilterShimmerCard(brush = shimmerBrush)
                    }
                    item(key = "rank_podium_shimmer_item") {
                        val shimmerBrush = rememberGamingShimmerBrush()
                        RankPodiumShimmerCard(
                            brush = shimmerBrush,
                            modifier = Modifier.testTag("ranks_shimmer_list")
                        )
                    }
                    items(5, key = { "rank_shimmer_$it" }) {
                        val shimmerBrush = rememberGamingShimmerBrush()
                        RankRowShimmerCard(brush = shimmerBrush)
                    }
                } else {
                    // Header + Styled Daily / Weekly / Monthly Selector
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = AmberGold.copy(alpha = 0.16f),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, AmberGold.copy(alpha = 0.5f)),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.EmojiEvents,
                                                contentDescription = "Global Champions",
                                                tint = AmberGold,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                    Column {
                                        Text(
                                            text = "GLOBAL CHAMPIONS",
                                            fontWeight = FontWeight.Black,
                                            fontSize = 18.sp,
                                            color = TextPrimary,
                                            letterSpacing = 1.sp
                                        )
                                        Text(
                                            text = "Top 99 Players • Kills & Prize",
                                            fontSize = 11.5.sp,
                                            color = TextSecondary
                                        )
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = NeonGreen.copy(alpha = 0.14f),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.45f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(NeonGreen)
                                            )
                                            Text(
                                                text = "LIVE",
                                                color = NeonGreen,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Black,
                                                letterSpacing = 0.8.sp
                                            )
                                        }
                                    }
                                }
                            }

                            // Segmented Daily / Weekly / Monthly Style Bar
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = DarkSurface,
                                border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    filters.forEach { filter ->
                                        val isSelected = selectedFilter.equals(filter, ignoreCase = true)
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 42.dp)
                                                .clip(RoundedCornerShape(9.dp))
                                                .background(
                                                    if (isSelected) {
                                                        Brush.horizontalGradient(
                                                            listOf(AmberGold, Color(0xFFFFD54F))
                                                        )
                                                    } else {
                                                        Brush.horizontalGradient(
                                                            listOf(Color.Transparent, Color.Transparent)
                                                        )
                                                    }
                                                )
                                                .clickable { onFilterChange(filter) }
                                                .testTag("filter_$filter"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = filter.uppercase(Locale.US),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Black,
                                                letterSpacing = 0.6.sp,
                                                color = if (isSelected) ObsidianBg else TextSecondary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (top99Players.isEmpty()) {
                    item {
                        GamingCard {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MilitaryTech,
                                        contentDescription = null,
                                        tint = TextMuted,
                                        modifier = Modifier.size(44.dp)
                                    )
                                    Text(
                                        text = "No tournament results available yet for $selectedFilter.",
                                        fontSize = 13.sp,
                                        color = TextSecondary,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Stepped 2-1-3 Champions Podium (#2 Left < #1 Center Top > #3 Right)
                    item {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("leaderboard_podium"),
                            shape = RoundedCornerShape(16.dp),
                            color = CardSurface,
                            border = androidx.compose.foundation.BorderStroke(1.dp, AmberGold.copy(alpha = 0.45f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                AmberGold.copy(alpha = 0.12f),
                                                DarkSurface.copy(alpha = 0.85f),
                                                CardSurface
                                            )
                                        )
                                    )
                                    .padding(horizontal = 12.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "🏆 ${selectedFilter.uppercase(Locale.US)} PODIUM LEADERS",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Black,
                                        color = AmberGold,
                                        letterSpacing = 1.sp
                                    )
                                    Text(
                                        text = "2 • 1 • 3",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TextMuted
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.Bottom
                                ) {
                                    // LEFT = Rank #2 (lower than #1)
                                    val p2 = top99Players.getOrNull(1)
                                    if (p2 != null) {
                                        PodiumPillar(
                                            player = p2,
                                            rank = 2,
                                            crownColor = Color(0xFFD6DCE5),
                                            targetHeight = 114.dp,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("podium_rank_2")
                                        )
                                    } else {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }

                                    // CENTER = Rank #1 (tallest / top)
                                    val p1 = top99Players[0]
                                    PodiumPillar(
                                        player = p1,
                                        rank = 1,
                                        crownColor = AmberGold,
                                        targetHeight = 152.dp,
                                        modifier = Modifier
                                            .weight(1.08f)
                                            .testTag("podium_rank_1")
                                    )

                                    // RIGHT = Rank #3 (lower than #2)
                                    val p3 = top99Players.getOrNull(2)
                                    if (p3 != null) {
                                        PodiumPillar(
                                            player = p3,
                                            rank = 3,
                                            crownColor = Color(0xFFE08D4F),
                                            targetHeight = 84.dp,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("podium_rank_3")
                                        )
                                    } else {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "TOP ${top99Players.size} PLAYER RANKINGS",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Black,
                                color = TextPrimary,
                                letterSpacing = 1.sp
                            )
                            Text(
                                text = "Kills • Prize",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextSecondary
                            )
                        }
                    }

                    items(
                        items = top99Players,
                        key = { "${it.rank}_${it.userId.ifBlank { it.ffName }}" }
                    ) { player ->
                        val isMe = player.userId == (userProfile?.userId ?: "") ||
                            (player.ffUid.isNotBlank() && player.ffUid == (userProfile?.ffUid ?: ""))

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("leaderboard_row_${player.rank}"),
                            color = if (isMe) NeonGreen.copy(alpha = 0.12f) else CardSurface,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                when {
                                    isMe -> NeonGreen
                                    player.rank == 1 -> AmberGold.copy(alpha = 0.45f)
                                    else -> CardBorder
                                }
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when (player.rank) {
                                                    1 -> AmberGold
                                                    2 -> Color(0xFFD6DCE5)
                                                    3 -> Color(0xFFE08D4F)
                                                    else -> DarkSurface
                                                }
                                            )
                                            .border(
                                                1.dp,
                                                if (player.rank <= 3) Color.Transparent else CardBorder,
                                                CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "#${player.rank}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Black,
                                            color = if (player.rank <= 3) ObsidianBg else TextPrimary
                                        )
                                    }

                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = player.ffName.ifBlank { "Player ${player.rank}" },
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (isMe) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(NeonGreen)
                                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                                ) {
                                                    Text(
                                                        text = "YOU",
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Black,
                                                        color = ObsidianBg
                                                    )
                                                }
                                            }
                                        }

                                        if (player.ffUid.isNotBlank()) {
                                            Text(
                                                text = "UID: ${player.ffUid}",
                                                fontSize = 11.sp,
                                                color = TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.End,
                                        modifier = Modifier.testTag("leaderboard_row_kills_${player.rank}")
                                    ) {
                                        Text(
                                            text = "${player.totalKills}",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Black,
                                            color = if (player.totalKills > 0) CrimsonRed else TextSecondary
                                        )
                                        Text(
                                            text = "Kills",
                                            fontSize = 10.sp,
                                            color = TextSecondary
                                        )
                                    }

                                    Column(
                                        horizontalAlignment = Alignment.End,
                                        modifier = Modifier.testTag("leaderboard_row_prize_${player.rank}")
                                    ) {
                                        Text(
                                            text = "₹${String.format(Locale.US, "%.0f", player.totalEarnings)}",
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Black,
                                            color = NeonGreen
                                        )
                                        Text(
                                            text = "Prize",
                                            fontSize = 10.sp,
                                            color = TextSecondary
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
    }
}

@Composable
private fun PodiumPillar(
    player: LeaderboardPlayer,
    rank: Int,
    crownColor: Color,
    targetHeight: Dp,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = if (rank == 1) Icons.Default.WorkspacePremium else Icons.Default.EmojiEvents,
            contentDescription = "Rank $rank",
            tint = crownColor,
            modifier = Modifier.size(if (rank == 1) 28.dp else 22.dp)
        )
        Text(
            text = player.ffName.ifBlank { "Player $rank" },
            fontSize = if (rank == 1) 12.5.sp else 11.5.sp,
            fontWeight = FontWeight.Black,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        Text(
            text = "₹${String.format(Locale.US, "%.0f", player.totalEarnings)}",
            fontSize = if (rank == 1) 14.sp else 12.5.sp,
            fontWeight = FontWeight.Black,
            color = NeonGreen,
            maxLines = 1
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(targetHeight)
                .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            crownColor.copy(alpha = if (rank == 1) 0.42f else 0.30f),
                            DarkSurface
                        )
                    )
                )
                .border(
                    1.2.dp,
                    crownColor.copy(alpha = 0.7f),
                    RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                )
                .padding(horizontal = 6.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "#$rank",
                    fontSize = when (rank) {
                        1 -> 28.sp
                        2 -> 24.sp
                        else -> 20.sp
                    },
                    fontWeight = FontWeight.Black,
                    color = crownColor
                )
                Text(
                    text = "${player.totalKills} Kills",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (player.totalKills > 0) AmberGold else TextSecondary,
                    maxLines = 1
                )
                Text(
                    text = "${player.totalWins} Wins",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextSecondary,
                    maxLines = 1
                )
            }
        }
    }
}
