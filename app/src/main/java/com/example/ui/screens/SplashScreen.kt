package com.example.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.*
import kotlin.random.Random

/**
 * 1. PREMIUM LOGO LOADING UI
 * Center Moin Battle official app logo with attractive gaming animations,
 * smooth glowing neon effects, subtle cyber particles, and animated loading bar.
 */
@Composable
fun SplashScreen(
    statusText: String = "Initializing MOIN BATTLE..."
) {
    val infiniteTransition = rememberInfiniteTransition(label = "esports_splash")

    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow_alpha"
    )

    val ringRotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(8000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring_rotation"
    )

    val shimmerOffset by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_offset"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
        contentAlignment = Alignment.Center
    ) {
        // Ambient Radial Background Glow
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            NeonGreen.copy(alpha = glowAlpha * 0.35f),
                            ElectricCyan.copy(alpha = glowAlpha * 0.15f),
                            Color.Transparent
                        ),
                        radius = 800f
                    )
                )
        )

        // Subtle ambient cyber particles
        AmbientParticles()

        // Main Center Content
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        ) {
            // Animated Glowing Logo Emblem
            Box(
                modifier = Modifier
                    .size(150.dp)
                    .scale(pulseScale),
                contentAlignment = Alignment.Center
            ) {
                // Outer Ambient Glow Aura
                Box(
                    modifier = Modifier
                        .size(145.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    NeonGreen.copy(alpha = glowAlpha * 0.5f),
                                    ElectricCyan.copy(alpha = glowAlpha * 0.2f),
                                    Color.Transparent
                                )
                            )
                        )
                )

                // Rotating Cyber Ring
                Canvas(
                    modifier = Modifier
                        .size(136.dp)
                        .graphicsLayer { rotationZ = ringRotation }
                ) {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            listOf(
                                NeonGreen.copy(alpha = 0.85f),
                                ElectricCyan.copy(alpha = 0.2f),
                                AmberGold.copy(alpha = 0.7f),
                                NeonGreen.copy(alpha = 0.85f)
                            )
                        ),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                }

                // Inner Rounded Emblem with Official Logo
                Box(
                    modifier = Modifier
                        .size(105.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(NeonGreen, ElectricCyan)
                            )
                        )
                        .padding(3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(23.dp))
                            .background(DarkSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.app_logo),
                            contentDescription = "MOIN BATTLE Official Logo",
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(23.dp))
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            // Brand Typography
            Text(
                text = "MOIN BATTLE",
                fontSize = 32.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 3.sp,
                color = TextPrimary
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "ENTER THE BATTLE",
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 2.8.sp,
                color = ElectricCyan
            )

            Spacer(modifier = Modifier.height(36.dp))

            // Animated Esports Loading Indicator
            Box(
                modifier = Modifier
                    .width(220.dp)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(DarkSurface)
                    .border(0.5.dp, NeonGreen.copy(alpha = 0.4f), RoundedCornerShape(3.dp))
            ) {
                // Moving shimmer line with safe bounds
                val shimmerX = shimmerOffset * 220f
                val shimmerBrush = Brush.horizontalGradient(
                    colors = listOf(
                        DarkSurface,
                        NeonGreen,
                        ElectricCyan,
                        DarkSurface
                    ),
                    startX = (shimmerX - 60f).coerceAtLeast(0f),
                    endX = shimmerX + 60f
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(shimmerBrush)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Dynamic stage text
            Text(
                text = statusText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = TextSecondary,
                textAlign = TextAlign.Center
            )
        }

        // Bottom Platform Badge
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = "OFFICIAL ESPORTS PLATFORM • 100% ONLINE & VERIFIED",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextMuted,
                letterSpacing = 1.sp
            )
        }
    }
}

/**
 * 2. FULL-SCREEN OFFLINE UI
 * Shown whenever no active internet connection is detected.
 * Home screen and tournaments are completely locked until online.
 */
@Composable
fun OfflineConnectionScreen(
    onRetry: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "offline_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "offline_scale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Animated Wi-Fi Disconnected Emblem
            Box(
                modifier = Modifier
                    .size(110.dp)
                    .scale(pulseScale)
                    .clip(CircleShape)
                    .background(CrimsonRed.copy(alpha = 0.15f))
                    .border(1.5.dp, CrimsonRed.copy(alpha = 0.6f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.WifiOff,
                    contentDescription = "Wi-Fi Disconnected",
                    tint = CrimsonRed,
                    modifier = Modifier.size(52.dp)
                )
            }

            Spacer(modifier = Modifier.height(28.dp))

            Text(
                text = "No Internet Connection",
                fontSize = 24.sp,
                fontWeight = FontWeight.Black,
                color = TextPrimary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Please connect to the internet to play Moin Battle.",
                fontSize = 14.sp,
                color = TextSecondary,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp
            )

            Spacer(modifier = Modifier.height(24.dp))

            // Gaming Security Notice Card
            Surface(
                color = DarkSurface,
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "ONLINE MATCH SYNCHRONIZATION",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        color = AmberGold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Active internet connection is mandatory to access tournament lobbies, real-time match credentials, and wallet funds.",
                        fontSize = 12.sp,
                        color = TextSecondary,
                        lineHeight = 17.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(32.dp))

            // Retry Button
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeonGreen,
                    contentColor = ObsidianBg
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("retry_connection_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "RETRY CONNECTION",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "⚡ App will automatically resume once connection is restored",
                fontSize = 11.sp,
                color = TextMuted,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * 3. FULL-SCREEN SERVER ERROR UI
 * Shown whenever the device is online but backend servers are temporarily unreachable.
 * Never displays raw technical/Firestore diagnostics to end users.
 */
@Composable
fun ServerConnectionErrorScreen(
    errorMessage: String,
    onRetry: () -> Unit,
    onGoHome: () -> Unit = onRetry
) {
    // Intentionally ignore raw diagnostic text on screen; render Dark Gaming Error Screen
    val safeRef = errorMessage.takeIf { Regex("""^MB-[0-9A-F]{6}$""").matches(it.trim()) }
    ProfessionalErrorScreen(
        onTryAgain = onRetry,
        onGoHome = onGoHome,
        errorRefId = safeRef
    )
}

/**
 * Ambient floating particles canvas for subtle esports atmosphere.
 */
@Composable
private fun AmbientParticles() {
    val infiniteTransition = rememberInfiniteTransition(label = "particles")
    val animProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(6000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "particle_motion"
    )

    val random = remember { Random(42) }
    val particleOffsets = remember {
        List(18) {
            Triple(
                random.nextFloat(), // x ratio
                random.nextFloat(), // y ratio
                random.nextFloat() * 3f + 1.5f // radius
            )
        }
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        particleOffsets.forEach { (xRatio, yRatio, radius) ->
            val animatedY = ((yRatio - animProgress + 1f) % 1f) * height
            val animatedX = xRatio * width
            val progressY = (animatedY / height).coerceIn(0f, 1f)
            val alpha = (0.2f + 0.4f * (1f - progressY)).coerceIn(0.05f, 0.6f)

            val pColor = if (radius > 2.5f) NeonGreen else ElectricCyan
            drawCircle(
                color = pColor.copy(alpha = alpha),
                radius = radius,
                center = Offset(animatedX, animatedY)
            )
        }
    }
}
