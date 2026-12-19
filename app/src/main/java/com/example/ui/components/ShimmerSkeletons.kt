package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CardBorder
import com.example.ui.theme.CardSurface
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.NeonGreen

/**
 * Animated electric lime-to-silver shimmer lighting brush that sweeps from bottom to top ("Niche Se Uppar Tak").
 */
@Composable
fun rememberGamingShimmerBrush(): Brush {
    val transition = rememberInfiniteTransition(label = "gaming_shimmer_lighting")
    val progress by transition.animateFloat(
        initialValue = 1.6f,
        targetValue = -0.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_sweep_bottom_to_top"
    )

    val slateBase = Color(0xFF8C96A6).copy(alpha = 0.34f)
    val coolSilver = Color(0xFFC0C7D2).copy(alpha = 0.72f)
    val lightingLime = Color(0xFFD9F936)
    val neonGlow = NeonGreen.copy(alpha = 0.92f)

    val startY = progress * 1100f
    val endY = startY - 480f

    return Brush.linearGradient(
        colors = listOf(
            slateBase,
            coolSilver,
            lightingLime,
            neonGlow,
            coolSilver,
            slateBase
        ),
        start = Offset(120f, startY),
        end = Offset(360f, endY)
    )
}

@Composable
fun ShimmerBlock(
    brush: Brush,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(brush)
    )
}

/**
 * Joined Matches / Match History tabs skeleton for full-screen Matches refresh.
 */
@Composable
fun MatchesTabsShimmerBar(
    brush: Brush = rememberGamingShimmerBrush(),
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("matches_tabs_shimmer"),
        color = DarkSurface,
        border = BorderStroke(0.5.dp, CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ShimmerBlock(
                brush = brush,
                cornerRadius = 8.dp,
                modifier = Modifier.weight(1f).height(28.dp)
            )
            ShimmerBlock(
                brush = brush,
                cornerRadius = 8.dp,
                modifier = Modifier.weight(1f).height(28.dp)
            )
        }
    }
}

/**
 * Full-width Banner Carousel skeleton loader for Home full-screen refresh.
 */
@Composable
fun HomeBannerShimmerCard(
    brush: Brush = rememberGamingShimmerBrush(),
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .testTag("home_banner_shimmer"),
        shape = RoundedCornerShape(16.dp),
        color = DarkSurface.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.2f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShimmerBlock(brush = brush, cornerRadius = 50.dp, modifier = Modifier.width(88.dp).height(22.dp))
                ShimmerBlock(brush = brush, cornerRadius = 50.dp, modifier = Modifier.width(64.dp).height(22.dp))
            }
            ShimmerBlock(brush = brush, cornerRadius = 10.dp, modifier = Modifier.fillMaxWidth(0.76f).height(24.dp))
            ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.fillMaxWidth(0.55f).height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShimmerBlock(brush = brush, cornerRadius = 10.dp, modifier = Modifier.width(120.dp).height(36.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShimmerBlock(brush = brush, cornerRadius = 50.dp, modifier = Modifier.width(18.dp).height(8.dp))
                    ShimmerBlock(brush = brush, cornerRadius = 50.dp, modifier = Modifier.size(8.dp))
                    ShimmerBlock(brush = brush, cornerRadius = 50.dp, modifier = Modifier.size(8.dp))
                }
            }
        }
    }
}

/**
 * Match Type chips row skeleton loader for Home full-screen refresh.
 */
@Composable
fun HomeMatchTypesShimmerRow(
    brush: Brush = rememberGamingShimmerBrush(),
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("home_match_types_shimmer"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ShimmerBlock(brush = brush, cornerRadius = 6.dp, modifier = Modifier.width(92.dp).height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ShimmerBlock(brush = brush, cornerRadius = 10.dp, modifier = Modifier.width(62.dp).height(34.dp))
            ShimmerBlock(brush = brush, cornerRadius = 10.dp, modifier = Modifier.width(74.dp).height(34.dp))
            ShimmerBlock(brush = brush, cornerRadius = 10.dp, modifier = Modifier.width(78.dp).height(34.dp))
            ShimmerBlock(brush = brush, cornerRadius = 10.dp, modifier = Modifier.width(84.dp).height(34.dp))
        }
    }
}

/**
 * Upcoming / Live / Completed status tabs & section header skeleton for Home full-screen refresh.
 */
@Composable
fun HomeStatusTabsShimmerBar(
    brush: Brush = rememberGamingShimmerBrush(),
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("home_status_tabs_shimmer"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = DarkSurface.copy(alpha = 0.85f),
            border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.16f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.weight(1f).height(36.dp))
                ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.weight(1f).height(36.dp))
                ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.weight(1f).height(36.dp))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.width(160.dp).height(16.dp))
            ShimmerBlock(brush = brush, cornerRadius = 50.dp, modifier = Modifier.width(86.dp).height(26.dp))
        }
    }
}

/**
 * Match card skeleton loader matching the exact 5-row structure & lighting sweep:
 * - Row 1: 3 badge/status pills
 * - Row 2: Wide match title bar
 * - Row 3: Left stat pill, center highlighted box, right stat pill
 * - Row 4: Two slim progress / release-time bars
 * - Row 5: Two side-by-side action button placeholders
 */
@Composable
fun MatchShimmerCard(
    brush: Brush = rememberGamingShimmerBrush(),
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("match_shimmer_card"),
        shape = RoundedCornerShape(14.dp),
        color = DarkSurface.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.16f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Row 1: 3 top pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShimmerBlock(
                    brush = brush,
                    cornerRadius = 50.dp,
                    modifier = Modifier.width(68.dp).height(24.dp)
                )
                ShimmerBlock(
                    brush = brush,
                    cornerRadius = 50.dp,
                    modifier = Modifier.width(60.dp).height(24.dp)
                )
                ShimmerBlock(
                    brush = brush,
                    cornerRadius = 50.dp,
                    modifier = Modifier.width(60.dp).height(24.dp)
                )
            }

            // Row 2: Title bar
            ShimmerBlock(
                brush = brush,
                cornerRadius = 10.dp,
                modifier = Modifier.fillMaxWidth(0.72f).height(20.dp)
            )

            // Row 3: 3 stat blocks (left pill, center box, right pill)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShimmerBlock(
                    brush = brush,
                    cornerRadius = 50.dp,
                    modifier = Modifier.width(74.dp).height(22.dp)
                )
                ShimmerBlock(
                    brush = brush,
                    cornerRadius = 10.dp,
                    modifier = Modifier.width(66.dp).height(46.dp)
                )
                ShimmerBlock(
                    brush = brush,
                    cornerRadius = 50.dp,
                    modifier = Modifier.width(62.dp).height(22.dp)
                )
            }

            // Row 4: Full-width slim bar + half-width slim bar
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ShimmerBlock(
                    brush = brush,
                    cornerRadius = 6.dp,
                    modifier = Modifier.fillMaxWidth().height(8.dp)
                )
                ShimmerBlock(
                    brush = brush,
                    cornerRadius = 6.dp,
                    modifier = Modifier.fillMaxWidth(0.45f).height(8.dp)
                )
            }

            // Row 5: Two side-by-side rounded action buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ShimmerBlock(
                    brush = brush,
                    cornerRadius = 10.dp,
                    modifier = Modifier.weight(1f).height(42.dp)
                )
                ShimmerBlock(
                    brush = brush,
                    cornerRadius = 10.dp,
                    modifier = Modifier.weight(1f).height(42.dp)
                )
            }
        }
    }
}

/**
 * Leaderboard header + Daily/Weekly/Monthly filter bar skeleton for full-screen Ranks refresh.
 */
@Composable
fun RankHeaderAndFilterShimmerCard(
    brush: Brush = rememberGamingShimmerBrush(),
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("rank_header_shimmer"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(modifier = Modifier.size(40.dp).clip(CircleShape).background(brush))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.width(156.dp).height(18.dp))
                    ShimmerBlock(brush = brush, cornerRadius = 6.dp, modifier = Modifier.width(124.dp).height(11.dp))
                }
            }
            ShimmerBlock(brush = brush, cornerRadius = 50.dp, modifier = Modifier.width(86.dp).height(28.dp))
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = DarkSurface.copy(alpha = 0.85f),
            border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.16f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ShimmerBlock(brush = brush, cornerRadius = 9.dp, modifier = Modifier.weight(1f).height(38.dp))
                ShimmerBlock(brush = brush, cornerRadius = 9.dp, modifier = Modifier.weight(1f).height(38.dp))
                ShimmerBlock(brush = brush, cornerRadius = 9.dp, modifier = Modifier.weight(1f).height(38.dp))
            }
        }
    }
}

/**
 * Stepped 2-1-3 Champions Podium shimmer skeleton for Leaderboard/Ranks refresh.
 */
@Composable
fun RankPodiumShimmerCard(
    brush: Brush = rememberGamingShimmerBrush(),
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("rank_podium_shimmer"),
        shape = RoundedCornerShape(16.dp),
        color = CardSurface,
        border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.22f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.width(150.dp).height(16.dp))
                ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.width(44.dp).height(14.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                // #2 Left
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.size(38.dp).clip(CircleShape).background(brush))
                    ShimmerBlock(brush = brush, cornerRadius = 10.dp, modifier = Modifier.fillMaxWidth().height(98.dp))
                }
                // #1 Center
                Column(
                    modifier = Modifier.weight(1.08f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.size(46.dp).clip(CircleShape).background(brush))
                    ShimmerBlock(brush = brush, cornerRadius = 12.dp, modifier = Modifier.fillMaxWidth().height(132.dp))
                }
                // #3 Right
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.size(36.dp).clip(CircleShape).background(brush))
                    ShimmerBlock(brush = brush, cornerRadius = 10.dp, modifier = Modifier.fillMaxWidth().height(76.dp))
                }
            }
        }
    }
}

/**
 * Single ranked player row skeleton for Leaderboard/Ranks refresh.
 */
@Composable
fun RankRowShimmerCard(
    brush: Brush = rememberGamingShimmerBrush(),
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = CardSurface,
        border = BorderStroke(1.dp, CardBorder)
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
                Box(modifier = Modifier.size(32.dp).clip(CircleShape).background(brush))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShimmerBlock(brush = brush, cornerRadius = 6.dp, modifier = Modifier.width(120.dp).height(14.dp))
                    ShimmerBlock(brush = brush, cornerRadius = 6.dp, modifier = Modifier.width(76.dp).height(10.dp))
                }
            }
            ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.width(64.dp).height(24.dp))
        }
    }
}

/**
 * Master wallet balance card + transaction filter tabs shimmer skeleton for full-screen Wallet refresh.
 */
@Composable
fun WalletBalanceMasterShimmerCard(
    brush: Brush = rememberGamingShimmerBrush(),
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("wallet_balance_shimmer"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = DarkSurface.copy(alpha = 0.85f),
            border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.2f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ShimmerBlock(brush = brush, cornerRadius = 6.dp, modifier = Modifier.width(150.dp).height(12.dp))
                ShimmerBlock(brush = brush, cornerRadius = 10.dp, modifier = Modifier.width(140.dp).height(34.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ShimmerBlock(brush = brush, cornerRadius = 10.dp, modifier = Modifier.weight(1f).height(44.dp))
                    ShimmerBlock(brush = brush, cornerRadius = 10.dp, modifier = Modifier.weight(1f).height(44.dp))
                }
                ShimmerBlock(brush = brush, cornerRadius = 4.dp, modifier = Modifier.fillMaxWidth().height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.width(86.dp).height(36.dp))
                    ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.width(86.dp).height(36.dp))
                    ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.width(86.dp).height(36.dp))
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ShimmerBlock(brush = brush, cornerRadius = 12.dp, modifier = Modifier.fillMaxWidth().height(44.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.weight(1f).height(38.dp))
                ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.weight(1f).height(38.dp))
                ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.weight(1f).height(38.dp))
            }
        }
    }
}

/**
 * Transaction row skeleton for Wallet refresh.
 */
@Composable
fun WalletTransactionShimmerRow(
    brush: Brush = rememberGamingShimmerBrush(),
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = CardSurface,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.size(36.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShimmerBlock(brush = brush, cornerRadius = 6.dp, modifier = Modifier.width(130.dp).height(14.dp))
                    ShimmerBlock(brush = brush, cornerRadius = 6.dp, modifier = Modifier.width(96.dp).height(10.dp))
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ShimmerBlock(brush = brush, cornerRadius = 6.dp, modifier = Modifier.width(56.dp).height(14.dp))
                ShimmerBlock(brush = brush, cornerRadius = 6.dp, modifier = Modifier.width(50.dp).height(18.dp))
            }
        }
    }
}

/**
 * Full-screen shimmer skeleton for Profile screen refresh.
 */
@Composable
fun ProfileFullScreenShimmer(
    brush: Brush = rememberGamingShimmerBrush(),
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("profile_shimmer_list"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = DarkSurface.copy(alpha = 0.85f),
            border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.2f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(modifier = Modifier.size(64.dp).clip(CircleShape).background(brush))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ShimmerBlock(brush = brush, cornerRadius = 8.dp, modifier = Modifier.width(150.dp).height(20.dp))
                    ShimmerBlock(brush = brush, cornerRadius = 6.dp, modifier = Modifier.width(120.dp).height(13.dp))
                    ShimmerBlock(brush = brush, cornerRadius = 50.dp, modifier = Modifier.width(96.dp).height(22.dp))
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ShimmerBlock(brush = brush, cornerRadius = 12.dp, modifier = Modifier.weight(1f).height(76.dp))
            ShimmerBlock(brush = brush, cornerRadius = 12.dp, modifier = Modifier.weight(1f).height(76.dp))
            ShimmerBlock(brush = brush, cornerRadius = 12.dp, modifier = Modifier.weight(1f).height(76.dp))
        }

        MatchShimmerCard(brush = brush)
        MatchShimmerCard(brush = brush)
    }
}
