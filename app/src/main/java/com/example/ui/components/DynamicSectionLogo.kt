package com.example.ui.components

import android.util.Log
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.AdminLogoResolver
import com.example.data.model.LogoSection
import com.example.data.model.ResolvedLogo
import com.example.ui.theme.AmberGold
import com.example.ui.theme.CardBorder
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.VioletAccent

private const val LOGO_LOG_TAG = "MOIN_DYNAMIC_LOGO"

/**
 * Common built-in icon and tint registry shared by:
 * 1. Customer Support Options
 * 2. Official Social Media & Community Channels
 * 3. Legal & Policies Management
 */
object DynamicLogoRegistry {

    /**
     * Resolves a local brand vector drawable (`res/drawable/ic_social_*.xml`) when the icon key
     * corresponds to one of the official social/messaging platforms (Telegram, YouTube, Instagram,
     * WhatsApp, Discord, Facebook, X/Twitter, Website/Globe).
     *
     * Always matches `iconKey` first; only inspects `secondaryHint` when `iconKey` did not match
     * any known drawable or built-in vector icon.
     */
    @DrawableRes
    fun resolveDrawableIconRes(
        iconKey: String,
        section: LogoSection,
        secondaryHint: String = ""
    ): Int? {
        matchSocialDrawable(iconKey, section)?.let { return it }
        if (matchVectorIcon(iconKey) != null) return null
        matchSocialDrawable(secondaryHint, section)?.let { return it }
        return if (section == LogoSection.SOCIAL_CHANNEL) R.drawable.ic_social_website else null
    }

    fun resolveVectorIcon(
        iconKey: String,
        section: LogoSection,
        secondaryHint: String = ""
    ): ImageVector {
        matchVectorIcon(iconKey)?.let { return it }
        matchVectorIcon(secondaryHint)?.let { return it }
        return when (section) {
            LogoSection.CUSTOMER_SUPPORT -> Icons.Default.SupportAgent
            LogoSection.SOCIAL_CHANNEL -> Icons.Default.Public
            LogoSection.LEGAL_POLICY -> Icons.Default.Gavel
        }
    }

    /**
     * Resolves brand/category tint color. Matches `iconKey` FIRST so an explicit Admin-configured
     * platform/icon can never be tinted incorrectly by words in `secondaryHint` (e.g. channel name).
     */
    fun resolveIconTint(
        iconKey: String,
        section: LogoSection,
        secondaryHint: String = ""
    ): Color {
        matchIconTint(iconKey)?.let { return it }
        matchIconTint(secondaryHint)?.let { return it }
        return when (section) {
            LogoSection.LEGAL_POLICY -> AmberGold
            else -> ElectricCyan
        }
    }

    @DrawableRes
    private fun matchSocialDrawable(rawKey: String, section: LogoSection): Int? {
        val canonical = AdminLogoResolver.canonicalSocialPlatform(rawKey)
        if (canonical != null) {
            return when (canonical) {
                "telegram" -> R.drawable.ic_social_telegram
                "youtube" -> R.drawable.ic_social_youtube
                "instagram" -> R.drawable.ic_social_instagram
                "whatsapp" -> R.drawable.ic_social_whatsapp
                "discord" -> R.drawable.ic_social_discord
                "facebook" -> R.drawable.ic_social_facebook
                "twitter" -> R.drawable.ic_social_x
                "website" -> R.drawable.ic_social_website
                else -> null
            }
        }
        val key = AdminLogoResolver.normalizeKey(rawKey)
        if (key.isBlank()) return null
        return when (key) {
            "send" -> R.drawable.ic_social_telegram
            "smart_display", "video" -> R.drawable.ic_social_youtube
            "photo_camera", "camera" -> R.drawable.ic_social_instagram
            "forum" -> R.drawable.ic_social_discord
            "share" -> if (section == LogoSection.SOCIAL_CHANNEL) R.drawable.ic_social_x else null
            "link", "url" -> if (section == LogoSection.SOCIAL_CHANNEL) R.drawable.ic_social_website else null
            else -> when {
                key.contains("whatsapp") -> R.drawable.ic_social_whatsapp
                key.contains("telegram") -> R.drawable.ic_social_telegram
                key.contains("youtube") -> R.drawable.ic_social_youtube
                key.contains("instagram") -> R.drawable.ic_social_instagram
                key.contains("discord") -> R.drawable.ic_social_discord
                key.contains("facebook") -> R.drawable.ic_social_facebook
                key.contains("twitter") -> R.drawable.ic_social_x
                key.contains("website") || key.contains("globe") -> R.drawable.ic_social_website
                else -> null
            }
        }
    }

    private fun matchIconTint(rawKey: String): Color? {
        val canonical = AdminLogoResolver.canonicalSocialPlatform(rawKey)
        if (canonical != null) {
            return when (canonical) {
                "whatsapp" -> NeonGreen
                "telegram" -> ElectricCyan
                "youtube" -> CrimsonRed
                "instagram" -> VioletAccent
                "discord" -> Color(0xFF5865F2)
                "facebook" -> Color(0xFF1877F2)
                "twitter" -> TextPrimary
                "website" -> ElectricCyan
                else -> null
            }
        }
        val key = AdminLogoResolver.normalizeKey(rawKey)
        if (key.isBlank()) return null
        return when {
            key.contains("whatsapp") || key.contains("wa_support") -> NeonGreen
            key.contains("telegram") || key == "send" -> ElectricCyan
            key.contains("youtube") || key.contains("smart_display") || key.contains("video") -> CrimsonRed
            key.contains("instagram") || key.contains("insta") || key.contains("camera") -> VioletAccent
            key.contains("discord") || key.contains("forum") -> Color(0xFF5865F2)
            key.contains("facebook") || key == "fb" -> Color(0xFF1877F2)
            key.contains("twitter") || key == "x" || key == "x_twitter" || key == "twitter_x" -> TextPrimary
            key.contains("website") || key == "web" || key == "globe" || key == "public" -> ElectricCyan
            key.contains("call") || key.contains("phone") || key.contains("helpline") -> NeonGreen
            key.contains("ticket") || key.contains("confirmation_number") -> AmberGold
            key.contains("privacy") || key.contains("lock") -> VioletAccent
            key.contains("shield") || key.contains("security") || key.contains("verified") ||
                key.contains("fair_play") || key.contains("fairplay") || key.contains("anti_cheat") -> AmberGold
            key.contains("restore") || key.contains("refund") || key.contains("cancel") -> NeonGreen
            key.contains("warning") || key.contains("alert") || key.contains("responsible") || key.contains("18") -> CrimsonRed
            key.contains("email") || key.contains("mail") -> ElectricCyan
            key.contains("live_chat") || key.contains("chat") -> NeonGreen
            else -> null
        }
    }

    private fun matchVectorIcon(rawKey: String): ImageVector? {
        val key = AdminLogoResolver.normalizeKey(rawKey)
        if (key.isBlank()) return null

        // Exact key matches first
        val exact = when (key) {
            // Customer Support
            "whatsapp", "wa", "whatsapp_support", "whatsapp_helpline", "whatsapp_channel" -> Icons.Default.Chat
            "email", "mail", "gmail", "support_email", "email_support", "envelope" -> Icons.Default.Email
            "ticket", "support_ticket", "tickets", "confirmation_number", "raise_ticket" -> Icons.Default.ConfirmationNumber
            "live_chat", "livechat", "chat", "support_agent", "agent", "headset", "headset_mic", "support", "chat_support" -> Icons.Default.HeadsetMic
            "call", "call_desk", "calldesk", "phone", "helpline", "telephone", "hotline", "voice_call", "call_support" -> Icons.Default.Phone
            "help", "help_center", "helpcenter", "faq", "faqs", "guide", "help_desk" -> Icons.Default.Help

            // Social Media & Community Channels
            "telegram", "tg", "send", "telegram_channel" -> Icons.AutoMirrored.Filled.Send
            "instagram", "insta", "ig", "photo_camera", "camera" -> Icons.Default.PhotoCamera
            "youtube", "yt", "video", "smart_display", "youtube_channel" -> Icons.Default.SmartDisplay
            "facebook", "fb", "facebook_page", "public", "web", "website", "globe" -> Icons.Default.Public
            "discord", "discord_server", "forum", "community", "group" -> Icons.Default.Forum
            "twitter", "x", "x_twitter", "twitter_x", "share" -> Icons.Default.Share
            "link", "url" -> Icons.Default.Link

            // Legal & Policies
            "terms", "terms_and_conditions", "terms_conditions", "tnc", "gavel", "balance", "rules", "agreement" -> Icons.Default.Gavel
            "privacy", "privacy_policy", "lock", "data_privacy", "confidential" -> Icons.Default.Lock
            "refund", "refund_policy", "cancellation", "refund_cancellation", "restore", "undo" -> Icons.Default.Restore
            "fair_play", "fairplay", "anti_cheat", "anticheat", "shield", "security" -> Icons.Default.Security
            "verified", "verified_user" -> Icons.Default.VerifiedUser
            "responsible_gaming", "responsible", "age", "18_plus", "warning", "alert", "notice" -> Icons.Default.Warning
            "policy", "legal", "document", "description", "disclaimer", "guidelines" -> Icons.Default.Description
            else -> null
        }
        if (exact != null) return exact

        // Substring fallback for human-readable labels / hints (e.g. "Privacy Policy", "Call Desk", "Support Ticket")
        return when {
            key.contains("whatsapp") -> Icons.Default.Chat
            key.contains("telegram") -> Icons.AutoMirrored.Filled.Send
            key.contains("youtube") -> Icons.Default.SmartDisplay
            key.contains("instagram") -> Icons.Default.PhotoCamera
            key.contains("discord") -> Icons.Default.Forum
            key.contains("facebook") -> Icons.Default.Public
            key.contains("twitter") -> Icons.Default.Share
            key.contains("website") || key.contains("globe") -> Icons.Default.Public
            key.contains("ticket") -> Icons.Default.ConfirmationNumber
            key.contains("call") || key.contains("phone") || key.contains("helpline") -> Icons.Default.Phone
            key.contains("email") || key.contains("mail") -> Icons.Default.Email
            key.contains("help_center") || key.contains("faq") -> Icons.Default.Help
            key.contains("live_chat") -> Icons.Default.HeadsetMic
            key.contains("privacy") -> Icons.Default.Lock
            key.contains("refund") || key.contains("cancel") -> Icons.Default.Restore
            key.contains("fair_play") || key.contains("fairplay") || key.contains("anti_cheat") || key.contains("cheat") -> Icons.Default.Security
            key.contains("responsible") || key.contains("18") || key.contains("warning") -> Icons.Default.Warning
            key.contains("term") || key.contains("gavel") || key.contains("rule") -> Icons.Default.Gavel
            key.contains("policy") || key.contains("legal") -> Icons.Default.Description
            key.contains("support") || key.contains("chat") -> Icons.Default.HeadsetMic
            else -> null
        }
    }
}

/**
 * Common reusable logo renderer for Customer Support, Official Social Channels, and Legal & Policies.
 * Preserves the exact 38.dp rounded container design while handling:
 * - Admin custom HTTPS / Firebase Storage / inline base64 logos via Coil
 * - Crisp local brand vector drawables for official social/messaging platforms
 * - Built-in Material vector icons for Support & Legal presets
 * - Cache busting when URL or `updatedAt` changes
 * - Smooth placeholder while loading and crash-safe built-in icon / emoji fallback on error
 * - Structured `[LOGO]` debug logging
 */
@Composable
fun DynamicSectionLogo(
    section: LogoSection,
    itemId: String,
    title: String,
    resolvedLogo: ResolvedLogo,
    fallbackIcon: ImageVector,
    iconTint: Color,
    cacheVersion: Long = 0L,
    logoTestTag: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val resolvedUrl = resolvedLogo.imageUrl
    val emojiIcon = resolvedLogo.emojiIcon
    val brandDrawableRes = remember(resolvedLogo.iconKey, section) {
        DynamicLogoRegistry.resolveDrawableIconRes(resolvedLogo.iconKey, section)
    }

    LaunchedEffect(section, itemId, title, resolvedUrl, resolvedLogo.iconKey, resolvedLogo.source, cacheVersion) {
        runCatching {
            Log.d(
                LOGO_LOG_TAG,
                "[LOGO] ${section.logPrefix} logo loading (id=$itemId, title='$title', source=${resolvedLogo.source}, iconKey='${resolvedLogo.iconKey}')"
            )
            if (resolvedUrl.isNotBlank()) {
                Log.d(
                    LOGO_LOG_TAG,
                    "[LOGO] Logo URL received (${section.logPrefix}, id=$itemId, title='$title'): $resolvedUrl"
                )
            } else if (!resolvedLogo.rejectedUrl.isNullOrBlank()) {
                Log.w(
                    LOGO_LOG_TAG,
                    "[LOGO] Logo load failed (${section.logPrefix}, id=$itemId, title='$title'): invalid or unsupported URL '${resolvedLogo.rejectedUrl}'"
                )
            }
        }
    }

    Box(
        modifier = modifier
            .size(38.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(ObsidianBg)
            .border(1.dp, CardBorder, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (resolvedUrl.isNotBlank()) {
            val imageRequest = remember(resolvedUrl, cacheVersion, context) {
                val inlineBytes = AdminLogoResolver.decodeDataImageBytes(resolvedUrl)
                val builder = ImageRequest.Builder(context)
                    .crossfade(true)
                if (inlineBytes != null) {
                    builder.data(inlineBytes)
                } else {
                    val cacheKey = if (cacheVersion > 0L) "$resolvedUrl|$cacheVersion" else resolvedUrl
                    builder
                        .data(resolvedUrl)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .memoryCacheKey(cacheKey)
                        .diskCacheKey(cacheKey)
                }
                builder.build()
            }
            SubcomposeAsyncImage(
                model = imageRequest,
                contentDescription = "$title logo",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(3.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .then(if (logoTestTag != null) Modifier.testTag(logoTestTag) else Modifier),
                onSuccess = {
                    runCatching {
                        Log.d(
                            LOGO_LOG_TAG,
                            "[LOGO] Logo loaded successfully (${section.logPrefix}, id=$itemId, title='$title', url=$resolvedUrl)"
                        )
                    }
                },
                onError = { errorState ->
                    val throwable = errorState.result.throwable
                    val reason = throwable.message?.takeIf { it.isNotBlank() } ?: throwable.javaClass.simpleName
                    runCatching {
                        Log.w(
                            LOGO_LOG_TAG,
                            "[LOGO] Logo load failed (${section.logPrefix}, id=$itemId, title='$title', url=$resolvedUrl): $reason"
                        )
                    }
                },
                loading = {
                    if (brandDrawableRes != null) {
                        Icon(
                            painter = painterResource(id = brandDrawableRes),
                            contentDescription = null,
                            tint = iconTint.copy(alpha = 0.45f),
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(
                            imageVector = fallbackIcon,
                            contentDescription = null,
                            tint = iconTint.copy(alpha = 0.45f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                },
                error = {
                    if (!emojiIcon.isNullOrBlank()) {
                        Text(text = emojiIcon, fontSize = 18.sp)
                    } else if (brandDrawableRes != null) {
                        Icon(
                            painter = painterResource(id = brandDrawableRes),
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        Icon(
                            imageVector = fallbackIcon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            )
        } else if (!emojiIcon.isNullOrBlank()) {
            Text(
                text = emojiIcon,
                fontSize = 18.sp,
                modifier = if (logoTestTag != null) Modifier.testTag("${logoTestTag}_emoji") else Modifier
            )
        } else if (brandDrawableRes != null) {
            Icon(
                painter = painterResource(id = brandDrawableRes),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier
                    .size(20.dp)
                    .then(if (logoTestTag != null) Modifier.testTag("${logoTestTag}_fallback") else Modifier)
            )
        } else {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier
                    .size(20.dp)
                    .then(if (logoTestTag != null) Modifier.testTag("${logoTestTag}_fallback") else Modifier)
            )
        }
    }
}
