package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.AppSettings
import com.example.data.model.UserProfile
import com.example.ui.components.GamingCard
import com.example.ui.theme.*

const val MOIN_BATTLE_DOWNLOAD_URL = "https://moinbattle.vercel.app/"

fun buildReferralShareText(referralCode: String): String {
    val cleanCode = referralCode.trim().ifBlank { "MB772910" }
    return "🎮 Join MOIN BATTLE - Free Fire Tournament Platform! Enter daily custom matches & win real cash prizes! Use my referral code: $cleanCode to get an instant ₹5 Welcome Bonus on sign up! $MOIN_BATTLE_DOWNLOAD_URL"
}

@Composable
fun ReferScreen(
    userProfile: UserProfile?,
    appSettings: AppSettings,
    onLookupOwner: suspend (String) -> String? = { null },
    onApplyCode: (String, (Boolean, String) -> Unit) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current

    val myRefCode = userProfile?.referralCode?.ifBlank { "MB772910" } ?: "MB772910"
    val perReferBonus = 5
    val signupBonus = 5

    val shareText = buildReferralShareText(myRefCode)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Hero Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF1E1B4B), DarkSurface)
                    )
                )
                .border(1.dp, VioletAccent.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                .padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(VioletAccent.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CardGiftcard,
                        contentDescription = null,
                        tint = VioletAccent,
                        modifier = Modifier.size(32.dp)
                    )
                }

                Text(
                    text = "REFER & EARN CASH",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    color = TextPrimary
                )

                Text(
                    text = "Invite friends to play Free Fire tournaments. You get ₹$perReferBonus per refer & your friend gets ₹$signupBonus Sign-up Bonus!",
                    fontSize = 12.sp,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Copy Code Box
                Surface(
                    color = ObsidianBg,
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("YOUR REFERRAL CODE", fontSize = 10.sp, color = TextSecondary, fontWeight = FontWeight.Bold)
                            Text(myRefCode, fontSize = 20.sp, fontWeight = FontWeight.Black, color = NeonGreen)
                        }

                        IconButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Referral Code", myRefCode))
                                Toast.makeText(context, "Referral code copied!", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.testTag("copy_referral_code_button")
                        ) {
                            Icon(imageVector = Icons.Default.ContentCopy, contentDescription = "Copy", tint = NeonGreen)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = {
                        val sendIntent = Intent().apply {
                            action = Intent.ACTION_SEND
                            putExtra(Intent.EXTRA_TEXT, shareText)
                            type = "text/plain"
                        }
                        val shareIntent = Intent.createChooser(sendIntent, "Share MOIN BATTLE Invite")
                        context.startActivity(shareIntent)
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonGreen,
                        contentColor = ObsidianBg
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("share_referral_button")
                ) {
                    Icon(imageVector = Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Share with Friends", fontWeight = FontWeight.Black, fontSize = 14.sp)
                }
            }
        }

        // How it Works Card
        GamingCard(
            borderColor = CardBorder,
            backgroundColor = CardSurface
        ) {
            Text(
                text = "HOW IT WORKS",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(14.dp))

            StepRow(step = "1", title = "Share your Referral Code", desc = "Send your invite link to your Free Fire squad and friends.")
            Spacer(modifier = Modifier.height(10.dp))
            StepRow(step = "2", title = "Friend Registers with Code", desc = "Friend enters and applies your referral code during registration.")
            Spacer(modifier = Modifier.height(10.dp))
            StepRow(step = "3", title = "Earn Instant Rewards", desc = "You earn ₹$perReferBonus per refer & your friend gets ₹$signupBonus Sign-up Bonus.")
        }
    }
}

@Composable
private fun StepRow(step: String, title: String, desc: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(ElectricCyan.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center
        ) {
            Text(step, fontWeight = FontWeight.Black, color = ElectricCyan, fontSize = 12.sp)
        }
        Column {
            Text(title, fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 13.sp)
            Text(desc, color = TextSecondary, fontSize = 11.sp)
        }
    }
}
