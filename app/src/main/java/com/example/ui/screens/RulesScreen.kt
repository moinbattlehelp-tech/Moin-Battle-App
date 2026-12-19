package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.GamingCard
import com.example.ui.theme.*

data class RuleItem(
    val title: String,
    val summary: String,
    val details: List<String>,
    val icon: ImageVector,
    val tag: String,
    val isCritical: Boolean = false
)

data class ScoringRank(
    val rank: String,
    val points: String,
    val description: String,
    val highlightColor: Color = TextPrimary
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesScreen(
    onBackClick: () -> Unit,
    onContactSupportClick: () -> Unit = {}
) {
    var selectedCategoryIndex by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }

    val categories = listOf(
        "Guidelines",
        "Prize & Kills",
        "Fair Play",
        "Payouts & Proof"
    )

    Scaffold(
        topBar = {
            Surface(
                color = DarkSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding(),
                tonalElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    IconButton(
                        onClick = onBackClick,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(CardSurface)
                            .testTag("rules_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "TOURNAMENT RULES",
                            fontWeight = FontWeight.Black,
                            fontSize = 17.sp,
                            letterSpacing = 1.sp,
                            color = TextPrimary
                        )
                        Text(
                            text = "Standardized Guidelines & Fair Play",
                            fontSize = 11.sp,
                            color = NeonGreen,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(NeonGreen.copy(alpha = 0.15f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = NeonGreen,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "OFFICIAL",
                                color = NeonGreen,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
            }
        },
        containerColor = ObsidianBg
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Search Input
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("rules_search_field"),
                placeholder = {
                    Text(
                        "Search rules (e.g. UID, Kills, Prize, Emulator, Slot)...",
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Search",
                        tint = ElectricCyan,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear",
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NeonGreen,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedContainerColor = CardSurface,
                    unfocusedContainerColor = CardSurface
                ),
                shape = RoundedCornerShape(12.dp)
            )

            // Category Chips (Only if search is empty)
            if (searchQuery.isBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    categories.forEachIndexed { index, title ->
                        val isSelected = selectedCategoryIndex == index
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedCategoryIndex = index },
                            label = {
                                Text(
                                    text = title,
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
                            modifier = Modifier.testTag("rules_tab_$index")
                        )
                    }
                }
            }

            // Main Content Area
            RulesContentBody(
                categoryIndex = selectedCategoryIndex,
                searchQuery = searchQuery,
                onContactSupport = onContactSupportClick
            )
        }
    }
}

@Composable
fun RulesContentBody(
    categoryIndex: Int,
    searchQuery: String,
    onContactSupport: () -> Unit = {}
) {
    val allRules = remember { getAllRules() }
    val scoringTable = remember { getScoringTable() }
    val clashSquadRules = remember { getClashSquadRules() }

    val filteredRules = remember(searchQuery, categoryIndex) {
        if (searchQuery.isNotBlank()) {
            val q = searchQuery.lowercase().trim()
            allRules.filter {
                it.title.lowercase().contains(q) ||
                        it.summary.lowercase().contains(q) ||
                        it.details.any { d -> d.lowercase().contains(q) } ||
                        it.tag.lowercase().contains(q)
            }
        } else {
            when (categoryIndex) {
                0 -> allRules.filter { it.tag == "guidelines" }
                1 -> allRules.filter { it.tag == "scoring" }
                2 -> allRules.filter { it.tag == "fairplay" }
                3 -> allRules.filter { it.tag == "payouts" }
                else -> allRules
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rules_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Special Banner for Fair Play Zero Tolerance
        if (categoryIndex == 2 || searchQuery.contains("hack") || searchQuery.contains("cheat")) {
            item {
                ZeroToleranceBanner()
            }
        }

        // Battle Royale Prize & Kill System if on Prize & Kills Tab
        if ((categoryIndex == 1 && searchQuery.isBlank()) || searchQuery.contains("prize") || searchQuery.contains("kill") || searchQuery.contains("booyah")) {
            item {
                ScoringTableCard(scoringTable = scoringTable)
            }

            item {
                ClashSquadScoringCard(rules = clashSquadRules)
            }
        }

        // Render Filtered Rule Cards
        if (filteredRules.isEmpty()) {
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
                            imageVector = Icons.Default.SearchOff,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(48.dp)
                        )
                        Text(
                            text = "No matching rules found for \"$searchQuery\"",
                            color = TextSecondary,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        } else {
            items(filteredRules) { rule ->
                RuleExpandableCard(rule = rule)
            }
        }

        // Transparency & Fair Play Commitment Card
        item {
            GamingCard(
                borderColor = CardBorder,
                backgroundColor = CardSurface
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(VioletAccent.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = VioletAccent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "PLAYER TRANSPARENCY PROMISE",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = TextPrimary
                        )
                        Text(
                            text = "All match room credentials, kill proofs, and official rulings are audited and archived. Need dispute assistance?",
                            fontSize = 11.sp,
                            color = TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun RuleExpandableCard(rule: RuleItem) {
    var expanded by remember { mutableStateOf(rule.isCritical) }

    GamingCard(
        borderColor = if (rule.isCritical) CrimsonRed.copy(alpha = 0.6f) else CardBorder,
        backgroundColor = CardSurface,
        modifier = Modifier.clickable { expanded = !expanded }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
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
                        .background(
                            if (rule.isCritical) CrimsonRed.copy(alpha = 0.2f)
                            else NeonGreen.copy(alpha = 0.15f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = rule.icon,
                        contentDescription = null,
                        tint = if (rule.isCritical) CrimsonRed else NeonGreen,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = rule.title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = TextPrimary
                        )
                        if (rule.isCritical) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(CrimsonRed.copy(alpha = 0.2f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "STRICT",
                                    color = CrimsonRed,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }
                    }
                    Text(
                        text = rule.summary,
                        fontSize = 11.sp,
                        color = TextSecondary,
                        maxLines = if (expanded) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HorizontalDivider(color = CardBorder, thickness = 0.8.dp)
                Spacer(modifier = Modifier.height(4.dp))
                rule.details.forEach { detail ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(if (rule.isCritical) CrimsonRed else ElectricCyan)
                        )
                        Text(
                            text = detail,
                            fontSize = 12.sp,
                            color = TextSecondary,
                            lineHeight = 17.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ZeroToleranceBanner() {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp)),
        color = CrimsonRed.copy(alpha = 0.12f),
        border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.GppBad,
                contentDescription = "Zero Tolerance",
                tint = CrimsonRed,
                modifier = Modifier.size(32.dp)
            )
            Column {
                Text(
                    text = "ZERO TOLERANCE ANTI-CHEAT POLICY",
                    fontWeight = FontWeight.Black,
                    fontSize = 13.sp,
                    color = CrimsonRed,
                    letterSpacing = 0.5.sp
                )
                Text(
                    text = "Any player detected using mods, scripts, config files, or teaming will face an immediate permanent ban and total wallet balance forfeiture.",
                    fontSize = 11.sp,
                    color = TextPrimary,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

@Composable
fun ScoringTableCard(scoringTable: List<ScoringRank>) {
    GamingCard(
        borderColor = NeonGreen.copy(alpha = 0.5f),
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
                Icon(
                    imageVector = Icons.Default.EmojiEvents,
                    contentDescription = null,
                    tint = AmberGold,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "PRIZE & KILL REWARD SYSTEM",
                    fontWeight = FontWeight.Black,
                    fontSize = 13.sp,
                    color = TextPrimary,
                    letterSpacing = 0.5.sp
                )
            }
            Text(
                text = "Official Rulebook",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = NeonGreen
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Final match rewards are calculated as: Placement Prize + (Total Kills × Per Kill Reward).",
            fontSize = 11.sp,
            color = TextSecondary
        )
        Spacer(modifier = Modifier.height(12.dp))

        // Table Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(ObsidianBg)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("PLACEMENT / RANK", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TextMuted)
            Text("PRIZE / REWARD", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TextMuted)
        }

        Spacer(modifier = Modifier.height(4.dp))

        scoringTable.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(row.highlightColor)
                    )
                    Text(
                        text = row.rank,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = row.highlightColor
                    )
                }
                Text(
                    text = row.points,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black,
                    color = NeonGreen
                )
            }
            HorizontalDivider(color = CardBorder.copy(alpha = 0.4f), thickness = 0.5.dp)
        }
    }
}

@Composable
fun ClashSquadScoringCard(rules: List<String>) {
    GamingCard(
        borderColor = ElectricCyan.copy(alpha = 0.4f),
        backgroundColor = CardSurface
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Groups,
                contentDescription = null,
                tint = ElectricCyan,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = "CLASH SQUAD & 2 VS 2 RULES",
                fontWeight = FontWeight.Black,
                fontSize = 13.sp,
                color = TextPrimary
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        rules.forEach { r ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(ElectricCyan)
                )
                Text(
                    text = r,
                    fontSize = 12.sp,
                    color = TextSecondary,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

/**
 * Reusable Bottom Sheet for quick access to Tournament Rules from any screen
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesBottomSheet(
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ObsidianBg,
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = TextSecondary)
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .padding(horizontal = 16.dp)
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
                        imageVector = Icons.Default.MenuBook,
                        contentDescription = null,
                        tint = NeonGreen,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "TOURNAMENT GUIDELINES",
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp,
                        color = TextPrimary
                    )
                }

                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            RulesContentBody(
                categoryIndex = 0,
                searchQuery = ""
            )
        }
    }
}

// Data Providers for Rules & Guidelines
private fun getAllRules(): List<RuleItem> {
    return listOf(
        RuleItem(
            title = "Room ID & Password Delivery",
            summary = "Credentials appear in My Matches 15 minutes before kick-off.",
            details = listOf(
                "Room ID & Password will be released inside the MOIN BATTLE app 10 to 15 minutes before the match start time.",
                "Players must tap the 'Matches' tab and find their registered tournament to view the Room ID and Password.",
                "Do not share Room ID or password with non-registered players. Sharing credentials causes immediate team disqualification without refund."
            ),
            icon = Icons.Default.Key,
            tag = "guidelines"
        ),
        RuleItem(
            title = "Free Fire UID & Name Verification",
            summary = "Your in-game UID must strictly match your MOIN BATTLE profile.",
            details = listOf(
                "Your registered Free Fire UID and Player Name in MOIN BATTLE must exactly match the character joining the custom room.",
                "Unregistered UIDs will be immediately kicked from the custom room by the room referee.",
                "If you change your Free Fire name, update your MOIN BATTLE profile before the tournament begins."
            ),
            icon = Icons.Default.Badge,
            tag = "guidelines",
            isCritical = true
        ),
        RuleItem(
            title = "Slot Number Allocation",
            summary = "Sit only in your assigned slot number in the custom room.",
            details = listOf(
                "Each registration is assigned a specific slot number displayed under your match details.",
                "Players must move to their designated slot immediately upon entering the custom room.",
                "Sitting in another squad's slot may result in being kicked by the referee prior to launch."
            ),
            icon = Icons.Default.AirlineSeatReclineNormal,
            tag = "guidelines"
        ),
        RuleItem(
            title = "Punctuality & Match Launch",
            summary = "Matches start on the scheduled minute. No waiting for late arrivals.",
            details = listOf(
                "The room referee will start the match precisely at the scheduled time.",
                "Players failing to enter the custom room on time forfeit their entry fee and cannot claim a refund.",
                "Disconnections caused by client network instability will not trigger a match restart."
            ),
            icon = Icons.Default.Schedule,
            tag = "guidelines"
        ),
        RuleItem(
            title = "Per Kill Calculation & Verification",
            summary = "Earn rewards for every confirmed kill in competitive matches.",
            details = listOf(
                "Every eliminated enemy player yields the tournament's designated Per-Kill cash reward (e.g. ₹20, ₹30, ₹50).",
                "Kills are verified using the official custom room end-game match stats and submitted kill screenshots.",
                "Suicides, playzone eliminations, and self-grenades do not count as kills."
            ),
            icon = Icons.Default.GpsFixed,
            tag = "scoring"
        ),
        RuleItem(
            title = "Tie-Breaker Criteria",
            summary = "How winners are decided in the event of equal kills or tied rank.",
            details = listOf(
                "Primary Tie-Breaker: Total number of confirmed eliminations (kills) across the tournament.",
                "Secondary Tie-Breaker: Highest single round placement (Booyah priority).",
                "Tertiary Tie-Breaker: Overall damage dealt in the match."
            ),
            icon = Icons.Default.Equalizer,
            tag = "scoring"
        ),
        RuleItem(
            title = "Anti-Cheat & Third-Party Scripts",
            summary = "Strict ban for aimbot, antenna, wall-hacks, and modified game files.",
            details = listOf(
                "Use of mods, scripts, GFX config changes, auto-aim, radar, or third-party overlay tools is completely forbidden.",
                "All player match telemetry is cross-referenced with Free Fire server logs.",
                "Guilty accounts face an irrevocable permanent ban and their remaining wallet balance will be confiscated."
            ),
            icon = Icons.Default.BugReport,
            tag = "fairplay",
            isCritical = true
        ),
        RuleItem(
            title = "Mobile-Only Device Policy",
            summary = "Only genuine mobile devices (Android / iOS) are permitted.",
            details = listOf(
                "Emulators (BlueStacks, LDPlayer, Nox, MSI, etc.) and root bypass tools are strictly forbidden in standard matches.",
                "Only tournaments explicitly tagged as 'Emulator Friendly' allow PC play.",
                "Using keyboard/mouse converters on mobile is treated as an emulator violation."
            ),
            icon = Icons.Default.Smartphone,
            tag = "fairplay",
            isCritical = true
        ),
        RuleItem(
            title = "Teaming & Match-Fixing Prohibition",
            summary = "Teaming up with enemy squads triggers immediate disqualification.",
            details = listOf(
                "Colluding, sharing loot, or refusing to engage an opposing squad will be treated as match-fixing.",
                "Both offending teams will be disqualified and forfeit all match rewards.",
                "Spectator replays are reviewed if teaming is suspected by referees."
            ),
            icon = Icons.Default.Handshake,
            tag = "fairplay",
            isCritical = true
        ),
        RuleItem(
            title = "Kill Proof Submission Guidelines",
            summary = "Submit clear end-game scoreboard screenshots within 30 minutes.",
            details = listOf(
                "Winners and top fraggers must submit an end-game screenshot in the 'Matches' tab within 30 minutes of match completion.",
                "Screenshots must clearly show: your Free Fire UID, total kills, and match placement.",
                "Cropped, blurry, or tampered images will be rejected by officials."
            ),
            icon = Icons.Default.AddPhotoAlternate,
            tag = "payouts"
        ),
        RuleItem(
            title = "Prize Pool Distribution & Settlement",
            summary = "Winnings credited directly to your Winning Balance within 1 hour.",
            details = listOf(
                "Once the referee verifies the match scoreboard, prizes are credited to your Winning Balance.",
                "Winning Balance can be withdrawn anytime via instant UPI or Bank Transfer with a minimum of ₹50.",
                "Disputes must be raised within 60 minutes of result declaration."
            ),
            icon = Icons.Default.Payments,
            tag = "payouts"
        )
    )
}

private fun getScoringTable(): List<ScoringRank> {
    return listOf(
        ScoringRank("Rank 1 (Booyah)", "Champion Share", "1st Place Winner", AmberGold),
        ScoringRank("Rank 2", "Runner Up Share", "2nd Place Winner", ElectricCyan),
        ScoringRank("Rank 3", "3rd Place Share", "Top 3 Podium", ElectricCyan),
        ScoringRank("Rank 4 - 6", "Placement Prize", "Top Placement", TextPrimary),
        ScoringRank("Rank 7 - 10", "Participation Winnings", "Qualified", TextSecondary),
        ScoringRank("Each Kill", "Per-Kill Cash Reward", "Instant cash credit per kill", NeonGreen)
    )
}

private fun getClashSquadRules(): List<String> {
    return listOf(
        "Standard Clash Squad is played on Bermuda / Alpine / NexTerra with First to 7 Rounds victory condition.",
        "2 vs 2 Duels are played in custom room format with 13 rounds maximum (First to 7 wins).",
        "Limited ammo: Yes or No as specified in the tournament title/details.",
        "Character Skill: Enabled by default unless marked 'No Skill' in tournament description.",
        "Gun Attributes: Default is 'No Gun Attributes' to ensure 100% fair competitive esports."
    )
}
