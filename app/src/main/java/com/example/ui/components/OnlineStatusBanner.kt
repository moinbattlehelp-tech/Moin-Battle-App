package com.example.ui.components

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*
import kotlinx.coroutines.delay

@Composable
fun OnlineStatusBanner(
    isOnline: Boolean,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {}
) {
    var wasOffline by remember { mutableStateOf(false) }
    var showReconnectedMessage by remember { mutableStateOf(false) }

    LaunchedEffect(isOnline) {
        if (!isOnline) {
            wasOffline = true
            showReconnectedMessage = false
        } else if (wasOffline) {
            showReconnectedMessage = true
            delay(2800)
            showReconnectedMessage = false
            wasOffline = false
        }
    }

    val visible = !isOnline || showReconnectedMessage

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            val bg = if (isOnline) NeonGreen.copy(alpha = 0.15f) else CrimsonRed.copy(alpha = 0.18f)
            val borderCol = if (isOnline) NeonGreen.copy(alpha = 0.6f) else CrimsonRed.copy(alpha = 0.7f)
            val icon = if (isOnline) Icons.Default.CloudDone else Icons.Default.CloudOff
            val text = if (isOnline) "Connected • Firebase Synced" else "No Connection • Offline Mode"
            val textColor = if (isOnline) NeonGreen else CrimsonRed

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(bg)
                    .border(1.dp, borderCol, RoundedCornerShape(20.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = textColor,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = text,
                    color = textColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )

                if (!isOnline) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "RETRY",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(CrimsonRed)
                            .clickable { onRetry() }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}
