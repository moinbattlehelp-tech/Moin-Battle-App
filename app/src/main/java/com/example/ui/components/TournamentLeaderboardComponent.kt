package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.Tournament
import com.example.data.model.TournamentParticipantScore
import com.example.data.model.UserProfile
import com.example.ui.theme.*
import java.util.Locale

@Composable
fun TournamentLeaderboardComponent(
    tournament: Tournament,
    participantScores: List<TournamentParticipantScore>,
    currentUserProfile: UserProfile? = null,
    modifier: Modifier = Modifier,
    isRealTimeActive: Boolean = true,
    onParticipantClick: ((TournamentParticipantScore) -> Unit)? = null
) {
    var searchQuery by remember { mutableStateOf("") }

    val filteredParticipants = remember(participantScores, searchQuery) {
        if (searchQuery.isBlank()) {
            participantScores
        } else {
            val q = searchQuery.trim().lowercase(Locale.US)
            participantScores.filter {
                it.ffName.lowercase(Locale.US).contains(q) ||
                it.ffUid.contains(q)
            }
        }
    }

    val currentUserId = currentUserProfile?.userId ?: ""
    val currentUserFfUid = currentUserProfile?.ffUid ?: ""
    val myScore = remember(participantScores, currentUserId, currentUserFfUid) {
        participantScores.find {
            (it.userId.isNotBlank() && it.userId == currentUserId) ||
            (it.ffUid.isNotBlank() && it.ffUid == currentUserFfUid)
        }
    }

    val totalKills = remember(participantScores) { participantScores.sumOf { it.kills } }
    val totalPrizeWon = remember(participantScores) { participantScores.sumOf { it.prizeWon } }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(DarkSurface, RoundedCornerShape(14.dp))
            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Top Header Row with Pulsing Live Sync Dot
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
                    shape = CircleShape,
                    color = NeonGreen.copy(alpha = 0.15f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.4f)),
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Leaderboard,
                            contentDescription = "Match Results",
                            tint = NeonGreen,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Column {
                    Text(
                        text = "MATCH RESULTS & STANDINGS",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Black,
                        color = TextPrimary,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = "${tournament.displayTitle} • ${tournament.displayBadge}",
                        fontSize = 10.sp,
                        color = ElectricCyan,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Real-Time Live Sync Indicator
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(ObsidianBg)
                    .border(1.dp, if (isRealTimeActive) NeonGreen.copy(alpha = 0.5f) else CardBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                if (isRealTimeActive) {
                    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
                    val alpha by infiniteTransition.animateFloat(
                        initialValue = 0.3f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(800, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "pulseAlpha"
                    )
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(NeonGreen.copy(alpha = alpha))
                    )
                }
                Text(
                    text = if (isRealTimeActive) "LIVE SYNC" else "STANDINGS",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                    color = if (isRealTimeActive) NeonGreen else TextSecondary,
                    letterSpacing = 0.5.sp
                )
            }
        }

        // Summary Statistics Ribbon (No Points - Kills & Prize only)
        Surface(
            color = ObsidianBg,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
            border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatPill(label = "PLAYERS", value = "${participantScores.size}/${tournament.effectiveTotalSlots}", tint = ElectricCyan)
                VerticalDivider(modifier = Modifier.height(24.dp), color = CardBorder)
                StatPill(label = "TOTAL KILLS", value = "$totalKills", tint = CrimsonRed)
                VerticalDivider(modifier = Modifier.height(24.dp), color = CardBorder)
                StatPill(label = "PRIZE POOL", value = "₹${tournament.prizePool}", tint = NeonGreen)
                VerticalDivider(modifier = Modifier.height(24.dp), color = CardBorder)
                StatPill(label = "ENTRY FEE", value = "₹${tournament.entryFee}", tint = AmberGold)
            }
        }

        // Search Field (Full width without Points Rules button)
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search by IGN or UID...", fontSize = 11.sp, color = TextMuted) },
            leadingIcon = {
                Icon(imageVector = Icons.Default.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(16.dp))
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(24.dp)) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "Clear", tint = TextMuted, modifier = Modifier.size(14.dp))
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .testTag("leaderboard_search_input"),
            shape = RoundedCornerShape(8.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = NeonGreen,
                unfocusedBorderColor = CardBorder,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
                cursorColor = NeonGreen
            )
        )

        // Highlight My Ranking Banner (if current user registered)
        if (myScore != null) {
            Surface(
                color = NeonGreen.copy(alpha = 0.12f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
                border = androidx.compose.foundation.BorderStroke(1.dp, NeonGreen.copy(alpha = 0.6f))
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(NeonGreen),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "#${myScore.rank}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Black,
                                color = ObsidianBg
                            )
                        }
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = myScore.ffName,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(NeonGreen)
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                ) {
                                    Text("YOU", fontSize = 8.sp, fontWeight = FontWeight.Black, color = ObsidianBg)
                                }
                            }
                            Text(
                                text = "${myScore.kills} Kills • UID: ${myScore.ffUid.ifBlank { "N/A" }}",
                                fontSize = 10.sp,
                                color = TextSecondary
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Surface(
                            color = CrimsonRed.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(4.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = "${myScore.kills} KILLS",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                color = CrimsonRed,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (myScore.prizeWon > 0) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "+₹${String.format(Locale.US, "%.0f", myScore.prizeWon)} Won",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                color = NeonGreen
                            )
                        }
                    }
                }
            }
        }

        // Top 3 Podium (Visible if at least 1 participant and not actively searching)
        if (participantScores.isNotEmpty() && searchQuery.isBlank()) {
            GamingCard(
                borderColor = AmberGold.copy(alpha = 0.4f),
                backgroundColor = ObsidianBg
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "🏆 TOP TOURNAMENT WINNERS",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        color = AmberGold,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = "Kills & Prize",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = ElectricCyan
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.Bottom
                ) {
                    // 2nd Place
                    val p2 = participantScores.getOrNull(1)
                    if (p2 != null) {
                        PodiumColumn(score = p2, rank = 2, color = Color(0xFFC0C0C0), pillarHeight = 85.dp)
                    } else {
                        Spacer(modifier = Modifier.width(76.dp))
                    }

                    // 1st Place (Booyah Champion)
                    val p1 = participantScores[0]
                    PodiumColumn(score = p1, rank = 1, color = AmberGold, pillarHeight = 110.dp, isBooyah = p1.isBooyah)

                    // 3rd Place
                    val p3 = participantScores.getOrNull(2)
                    if (p3 != null) {
                        PodiumColumn(score = p3, rank = 3, color = Color(0xFFCD7F32), pillarHeight = 70.dp)
                    } else {
                        Spacer(modifier = Modifier.width(76.dp))
                    }
                }
            }
        }

        // Participant Leaderboard List
        if (filteredParticipants.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SportsScore,
                        contentDescription = null,
                        tint = TextMuted,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = if (searchQuery.isNotBlank()) "No players match \"$searchQuery\"" else "No participants joined yet",
                        fontSize = 12.sp,
                        color = TextSecondary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        } else {
            // Header for rankings list
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "RANK & PLAYER (${filteredParticipants.size})",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextSecondary,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = "KILLS • PRIZE",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextSecondary,
                    letterSpacing = 0.8.sp
                )
            }

            // Standings list items
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                filteredParticipants.forEach { score ->
                    val isMe = (score.userId.isNotBlank() && score.userId == currentUserId) ||
                               (score.ffUid.isNotBlank() && score.ffUid == currentUserFfUid)

                    TournamentParticipantRow(
                        score = score,
                        isMe = isMe,
                        onClick = { onParticipantClick?.invoke(score) }
                    )
                }
            }
        }
    }
}

@Composable
private fun StatPill(
    label: String,
    value: String,
    tint: Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = value, fontSize = 13.sp, fontWeight = FontWeight.Black, color = tint)
        Text(text = label, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = TextMuted, letterSpacing = 0.5.sp)
    }
}

@Composable
private fun PodiumColumn(
    score: TournamentParticipantScore,
    rank: Int,
    color: Color,
    pillarHeight: androidx.compose.ui.unit.Dp,
    isBooyah: Boolean = false
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (isBooyah || rank == 1) {
            Surface(
                color = AmberGold.copy(alpha = 0.2f),
                shape = RoundedCornerShape(4.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, AmberGold)
            ) {
                Text(
                    text = "👑 BOOYAH",
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Black,
                    color = AmberGold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        } else {
            Icon(
                imageVector = Icons.Default.EmojiEvents,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(18.dp)
            )
        }

        Text(
            text = score.ffName.ifBlank { "Player $rank" },
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 80.dp)
        )

        Surface(
            color = CrimsonRed.copy(alpha = 0.18f),
            shape = RoundedCornerShape(3.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.4f))
        ) {
            Text(
                text = "${score.kills} KILLS",
                fontSize = 9.sp,
                fontWeight = FontWeight.Black,
                color = CrimsonRed,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }

        Box(
            modifier = Modifier
                .width(76.dp)
                .height(pillarHeight)
                .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(color.copy(alpha = 0.35f), ObsidianBg)
                    )
                )
                .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "#$rank",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    color = color
                )
                if (score.prizeWon > 0) {
                    Text(
                        text = "₹${score.prizeWon.toInt()}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        color = NeonGreen
                    )
                } else {
                    Text(
                        text = "${score.kills} Kills",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
fun TournamentParticipantRow(
    score: TournamentParticipantScore,
    isMe: Boolean,
    onClick: () -> Unit
) {
    val rankBadgeColor = when (score.rank) {
        1 -> AmberGold
        2 -> Color(0xFFC0C0C0)
        3 -> Color(0xFFCD7F32)
        else -> DarkSurface
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag("participant_row_${score.rank}"),
        color = if (isMe) NeonGreen.copy(alpha = 0.12f) else ObsidianBg,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (isMe) NeonGreen else CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                // Rank Circle
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(rankBadgeColor),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "#${score.rank}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        color = if (score.rank <= 3) ObsidianBg else TextSecondary
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = score.ffName.ifBlank { "Player ${score.rank}" },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isMe) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(NeonGreen)
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text("YOU", fontSize = 8.sp, fontWeight = FontWeight.Black, color = ObsidianBg)
                            }
                        }
                        if (score.isBooyah || score.rank == 1) {
                            Text("👑", fontSize = 11.sp)
                        }
                    }

                    Text(
                        text = "UID: ${score.ffUid.ifBlank { "N/A" }}",
                        fontSize = 10.sp,
                        color = TextSecondary
                    )
                }
            }

            // Right Column: Kills & Prize only (NO POINTS)
            Column(horizontalAlignment = Alignment.End) {
                Surface(
                    color = CrimsonRed.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(4.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = "${score.kills} KILLS",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        color = CrimsonRed,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }

                if (score.prizeWon > 0) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "₹${String.format(Locale.US, "%.0f", score.prizeWon)} Won",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = NeonGreen
                    )
                }
            }
        }
    }
}
