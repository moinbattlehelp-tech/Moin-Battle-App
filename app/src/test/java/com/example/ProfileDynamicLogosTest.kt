package com.example

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import com.example.data.model.AdminLogoResolver
import com.example.data.model.AppSettings
import com.example.data.model.DynamicContentParser
import com.example.data.model.LegalPolicy
import com.example.data.model.LogoResolutionSource
import com.example.data.model.LogoSection
import com.example.data.model.SocialChannel
import com.example.data.model.SupportItem
import com.example.data.model.UserProfile
import com.example.ui.components.DynamicLogoRegistry
import com.example.ui.screens.ProfileScreen
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.VioletAccent
import androidx.compose.ui.graphics.Color
import com.example.ui.theme.MoinBattleTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h920dp-xxhdpi")
class ProfileDynamicLogosTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun adminLogoResolver_handlesUrlsStoragePathsBase64AndRejectsInvalidSchemesAndLocalPaths() {
        val httpsUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/logos%2Fsupport.png?alt=media"
        assertEquals(httpsUrl, AdminLogoResolver.resolveLogoSource(httpsUrl))

        val gsResolved = AdminLogoResolver.resolveLogoSource("gs://moinbattle.firebasestorage.app/socialChannels/tg/logo.png")
        assertEquals(
            "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/socialChannels%2Ftg%2Flogo.png?alt=media",
            gsResolved
        )

        val relativeResolved = AdminLogoResolver.resolveLogoSource("legalPolicies/terms/logo.png")
        assertEquals(
            "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/legalPolicies%2Fterms%2Flogo.png?alt=media",
            relativeResolved
        )

        // Falls back to `icon` when admin saved URL directly inside `icon`
        assertEquals(httpsUrl, AdminLogoResolver.resolveLogoSource("", httpsUrl))

        // Rejects local/temporary/cleartext URLs, local file paths, and plain preset icon names
        assertEquals("", AdminLogoResolver.resolveLogoSource("blob:https://admin.moinbattle.app/123"))
        assertEquals("", AdminLogoResolver.resolveLogoSource("file:///storage/emulated/0/logo.png"))
        assertEquals("", AdminLogoResolver.resolveLogoSource("content://media/external/images/1"))
        assertEquals("", AdminLogoResolver.resolveLogoSource("http://insecure.example.com/logo.png"))
        assertEquals("", AdminLogoResolver.resolveLogoSource("javascript:alert(1)"))
        assertEquals("", AdminLogoResolver.resolveLogoSource("/storage/emulated/0/Download/logo.png"))
        assertEquals("", AdminLogoResolver.resolveLogoSource("/Users/admin/Desktop/logo.png"))
        assertEquals("", AdminLogoResolver.resolveLogoSource("C:\\fakepath\\whatsapp.png"))
        assertEquals("", AdminLogoResolver.resolveLogoSource("telegram"))

        // Supports inline base64 raster data URI
        val tinyPngBase64 = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        assertEquals(tinyPngBase64, AdminLogoResolver.resolveLogoSource(tinyPngBase64))
        val decoded = AdminLogoResolver.decodeDataImageBytes(tinyPngBase64)
        assertNotNull(decoded)
        assertTrue(decoded!!.isNotEmpty())

        // Extracts emoji icon when no image URL is set
        assertEquals("💬", AdminLogoResolver.extractEmojiIcon("💬"))
        assertNull(AdminLogoResolver.extractEmojiIcon("support_agent"))
    }

    @Test
    fun adminLogoResolver_enforcesStrictPriorityOrder() {
        val customUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/logos%2Fcustom.png?alt=media&token=abc"

        // Priority 1: logoType == "custom" + valid HTTPS logoUrl
        val customResolved = AdminLogoResolver.resolve(
            section = LogoSection.CUSTOMER_SUPPORT,
            logoType = "custom",
            logoKey = "whatsapp",
            rawLogoUrl = customUrl,
            rawIcon = "support_agent"
        )
        assertEquals(customUrl, customResolved.imageUrl)
        assertEquals(LogoResolutionSource.CUSTOM_URL, customResolved.source)
        assertEquals("whatsapp", customResolved.iconKey)

        // Priority 2: Legacy/existing image URL when logoType is absent
        val legacyResolved = AdminLogoResolver.resolve(
            section = LogoSection.SOCIAL_CHANNEL,
            logoType = "",
            logoKey = "",
            rawLogoUrl = customUrl,
            rawIcon = "telegram"
        )
        assertEquals(customUrl, legacyResolved.imageUrl)
        assertEquals(LogoResolutionSource.LEGACY_URL, legacyResolved.source)

        // Switching to built-in ignores stale logoUrl and uses logoKey
        val builtInOverride = AdminLogoResolver.resolve(
            section = LogoSection.CUSTOMER_SUPPORT,
            logoType = "builtin",
            logoKey = "call_desk",
            rawLogoUrl = customUrl,
            rawIcon = "support_agent"
        )
        assertEquals("", builtInOverride.imageUrl)
        assertEquals("call_desk", builtInOverride.iconKey)
        assertEquals(LogoResolutionSource.BUILT_IN_ICON, builtInOverride.source)

        // Priority 3: logoType == "custom" with invalid blob URL falls back to logoKey without crashing
        val invalidCustomFallback = AdminLogoResolver.resolve(
            section = LogoSection.LEGAL_POLICY,
            logoType = "custom",
            logoKey = "privacy_policy",
            rawLogoUrl = "blob:https://admin.moinbattle.app/temp-123",
            rawIcon = "gavel"
        )
        assertEquals("", invalidCustomFallback.imageUrl)
        assertEquals("privacy_policy", invalidCustomFallback.iconKey)
        assertEquals("blob:https://admin.moinbattle.app/temp-123", invalidCustomFallback.rejectedUrl)
        assertEquals(LogoResolutionSource.BUILT_IN_ICON, invalidCustomFallback.source)

        // Priority 4: Empty doc falls back to section default icon
        val defaultFallback = AdminLogoResolver.resolve(
            section = LogoSection.LEGAL_POLICY,
            logoType = "",
            logoKey = "",
            rawLogoUrl = "",
            rawIcon = "",
            fallbackIconHint = ""
        )
        assertEquals("", defaultFallback.imageUrl)
        assertEquals("gavel", defaultFallback.iconKey)
        assertEquals(LogoResolutionSource.DEFAULT_FALLBACK, defaultFallback.source)
    }

    @Test
    fun dynamicContentParser_readsAllAdminLogoFieldAliasesAcrossAllThreeSections() {
        val supportDoc = DynamicContentParser.parseSupportItem(
            docId = "sup_1",
            data = mapOf(
                "title" to "WhatsApp Support",
                "subtitle" to "Fast reply",
                "logoType" to "custom",
                "logoKey" to "whatsapp",
                "iconUrl" to "https://cdn.moinbattle.app/logos/whatsapp.png",
                "action_type" to "whatsapp",
                "link" to "+919999999999",
                "isActive" to true,
                "sortOrder" to 2
            )
        )
        assertEquals("https://cdn.moinbattle.app/logos/whatsapp.png", supportDoc.resolvedLogoUrl)
        assertEquals("custom", supportDoc.logoType)
        assertEquals("whatsapp", supportDoc.logoKey)
        assertEquals(LogoResolutionSource.CUSTOM_URL, supportDoc.resolvedLogo.source)
        assertEquals("WhatsApp Support", supportDoc.title)
        assertEquals("Fast reply", supportDoc.description)
        assertEquals(2, supportDoc.displayOrder)
        assertTrue(supportDoc.enabled)

        // Built-in mode ignores stale logoUrl and selects logoKey
        val supportBuiltInDoc = DynamicContentParser.parseSupportItem(
            docId = "sup_builtin",
            data = mapOf(
                "title" to "Call Desk",
                "logoType" to "builtin",
                "logoKey" to "call_desk",
                "logoUrl" to "https://cdn.moinbattle.app/logos/old-logo.png",
                "enabled" to true
            )
        )
        assertEquals("", supportBuiltInDoc.resolvedLogoUrl)
        assertEquals("call_desk", supportBuiltInDoc.resolvedIconKey)
        assertEquals(LogoResolutionSource.BUILT_IN_ICON, supportBuiltInDoc.resolvedLogo.source)

        val socialDoc = DynamicContentParser.parseSocialChannel(
            docId = "soc_1",
            data = mapOf(
                "title" to "Official Telegram",
                "description" to "Room passwords daily",
                "logo_url" to "socialChannels/soc_1/telegram.png",
                "url" to "https://t.me/moinbattle",
                "enabled" to true,
                "order" to 1
            )
        )
        assertEquals(
            "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/socialChannels%2Fsoc_1%2Ftelegram.png?alt=media",
            socialDoc.resolvedLogoUrl
        )
        assertEquals("Official Telegram", socialDoc.name)

        // Nested logo object & legacy `image` / `iconType`
        val discordNestedDoc = DynamicContentParser.parseSocialChannel(
            docId = "soc_nested",
            data = mapOf(
                "name" to "Discord Community",
                "platform" to "discord",
                "logo" to mapOf(
                    "type" to "custom",
                    "key" to "discord",
                    "url" to "https://cdn.moinbattle.app/logos/discord.png"
                )
            )
        )
        assertEquals("https://cdn.moinbattle.app/logos/discord.png", discordNestedDoc.resolvedLogoUrl)
        assertEquals("custom", discordNestedDoc.logoType)
        assertEquals("discord", discordNestedDoc.logoKey)

        val policyDoc = DynamicContentParser.parseLegalPolicy(
            docId = "pol_1",
            data = mapOf(
                "title" to "Privacy Policy",
                "summary" to "How we protect player data",
                "icon" to "https://cdn.moinbattle.app/logos/privacy-shield.png",
                "body" to "Full privacy policy text",
                "published" to true,
                "display_order" to 3
            )
        )
        assertEquals("https://cdn.moinbattle.app/logos/privacy-shield.png", policyDoc.resolvedLogoUrl)
        assertEquals("Privacy Policy", policyDoc.title)
        assertEquals("Full privacy policy text", policyDoc.content)
        assertEquals(3, policyDoc.displayOrder)

        // Legal policy with `iconType` and invalid local path falls back cleanly to built-in icon
        val policyFallbackDoc = DynamicContentParser.parseLegalPolicy(
            docId = "pol_fallback",
            data = mapOf(
                "title" to "Refund Policy",
                "logoType" to "custom",
                "iconType" to "refund_policy",
                "image" to "file:///Users/admin/refund.png",
                "content" to "Refund rules"
            )
        )
        assertEquals("", policyFallbackDoc.resolvedLogoUrl)
        assertEquals("refund_policy", policyFallbackDoc.resolvedIconKey)
    }

    @Test
    fun dynamicLogoRegistry_mapsAllBuiltInSupportSocialAndLegalIcons() {
        // Support icons
        assertEquals(Icons.Default.Chat, DynamicLogoRegistry.resolveVectorIcon("whatsapp", LogoSection.CUSTOMER_SUPPORT))
        assertEquals(Icons.Default.Email, DynamicLogoRegistry.resolveVectorIcon("email", LogoSection.CUSTOMER_SUPPORT))
        assertEquals(Icons.Default.ConfirmationNumber, DynamicLogoRegistry.resolveVectorIcon("Support Ticket", LogoSection.CUSTOMER_SUPPORT))
        assertEquals(Icons.Default.HeadsetMic, DynamicLogoRegistry.resolveVectorIcon("live_chat", LogoSection.CUSTOMER_SUPPORT))
        assertEquals(Icons.Default.Phone, DynamicLogoRegistry.resolveVectorIcon("Call Desk", LogoSection.CUSTOMER_SUPPORT))
        assertEquals(Icons.AutoMirrored.Filled.Send, DynamicLogoRegistry.resolveVectorIcon("telegram", LogoSection.CUSTOMER_SUPPORT))
        assertEquals(Icons.Default.PhotoCamera, DynamicLogoRegistry.resolveVectorIcon("instagram", LogoSection.CUSTOMER_SUPPORT))
        assertEquals(Icons.Default.Help, DynamicLogoRegistry.resolveVectorIcon("help_center", LogoSection.CUSTOMER_SUPPORT))

        // Social icons
        assertEquals(Icons.AutoMirrored.Filled.Send, DynamicLogoRegistry.resolveVectorIcon("telegram", LogoSection.SOCIAL_CHANNEL))
        assertEquals(Icons.Default.PhotoCamera, DynamicLogoRegistry.resolveVectorIcon("instagram", LogoSection.SOCIAL_CHANNEL))
        assertEquals(Icons.Default.SmartDisplay, DynamicLogoRegistry.resolveVectorIcon("youtube", LogoSection.SOCIAL_CHANNEL))
        assertEquals(Icons.Default.Public, DynamicLogoRegistry.resolveVectorIcon("facebook", LogoSection.SOCIAL_CHANNEL))
        assertEquals(Icons.Default.Chat, DynamicLogoRegistry.resolveVectorIcon("whatsapp", LogoSection.SOCIAL_CHANNEL))
        assertEquals(Icons.Default.Forum, DynamicLogoRegistry.resolveVectorIcon("discord", LogoSection.SOCIAL_CHANNEL))

        // Legal & Policies icons
        assertEquals(Icons.Default.Gavel, DynamicLogoRegistry.resolveVectorIcon("terms", LogoSection.LEGAL_POLICY))
        assertEquals(Icons.Default.Lock, DynamicLogoRegistry.resolveVectorIcon("Privacy Policy", LogoSection.LEGAL_POLICY))
        assertEquals(Icons.Default.Restore, DynamicLogoRegistry.resolveVectorIcon("refund_policy", LogoSection.LEGAL_POLICY))
        assertEquals(Icons.Default.Security, DynamicLogoRegistry.resolveVectorIcon("Fair Play", LogoSection.LEGAL_POLICY))
        assertEquals(Icons.Default.Warning, DynamicLogoRegistry.resolveVectorIcon("Responsible Gaming", LogoSection.LEGAL_POLICY))

        // All 8 official social platforms map to local brand vector drawables and brand tints
        assertEquals(R.drawable.ic_social_telegram, DynamicLogoRegistry.resolveDrawableIconRes("TELEGRAM", LogoSection.SOCIAL_CHANNEL))
        assertEquals(ElectricCyan, DynamicLogoRegistry.resolveIconTint("TELEGRAM", LogoSection.SOCIAL_CHANNEL))

        assertEquals(R.drawable.ic_social_youtube, DynamicLogoRegistry.resolveDrawableIconRes("YOUTUBE", LogoSection.SOCIAL_CHANNEL))
        assertEquals(CrimsonRed, DynamicLogoRegistry.resolveIconTint("YOUTUBE", LogoSection.SOCIAL_CHANNEL))

        assertEquals(R.drawable.ic_social_instagram, DynamicLogoRegistry.resolveDrawableIconRes("INSTAGRAM", LogoSection.SOCIAL_CHANNEL))
        assertEquals(VioletAccent, DynamicLogoRegistry.resolveIconTint("INSTAGRAM", LogoSection.SOCIAL_CHANNEL))

        assertEquals(R.drawable.ic_social_whatsapp, DynamicLogoRegistry.resolveDrawableIconRes("WHATSAPP", LogoSection.SOCIAL_CHANNEL))
        assertEquals(NeonGreen, DynamicLogoRegistry.resolveIconTint("WHATSAPP", LogoSection.SOCIAL_CHANNEL))

        assertEquals(R.drawable.ic_social_discord, DynamicLogoRegistry.resolveDrawableIconRes("DISCORD", LogoSection.SOCIAL_CHANNEL))
        assertEquals(Color(0xFF5865F2), DynamicLogoRegistry.resolveIconTint("DISCORD", LogoSection.SOCIAL_CHANNEL))

        assertEquals(R.drawable.ic_social_facebook, DynamicLogoRegistry.resolveDrawableIconRes("FACEBOOK", LogoSection.SOCIAL_CHANNEL))
        assertEquals(Color(0xFF1877F2), DynamicLogoRegistry.resolveIconTint("FACEBOOK", LogoSection.SOCIAL_CHANNEL))

        assertEquals(R.drawable.ic_social_x, DynamicLogoRegistry.resolveDrawableIconRes("X", LogoSection.SOCIAL_CHANNEL))
        assertEquals(R.drawable.ic_social_x, DynamicLogoRegistry.resolveDrawableIconRes("TWITTER", LogoSection.SOCIAL_CHANNEL))
        assertEquals(TextPrimary, DynamicLogoRegistry.resolveIconTint("X", LogoSection.SOCIAL_CHANNEL))

        assertEquals(R.drawable.ic_social_website, DynamicLogoRegistry.resolveDrawableIconRes("WEBSITE", LogoSection.SOCIAL_CHANNEL))
        assertEquals(ElectricCyan, DynamicLogoRegistry.resolveIconTint("WEBSITE", LogoSection.SOCIAL_CHANNEL))
    }

    @Test
    fun socialChannelAndSupportIcons_prioritizeAdminFirestorePlatformAndFixWhatsAppBug() {
        // Bug regression: WhatsApp Channel with stale icon="telegram" or "send" MUST render WhatsApp green, NOT Telegram blue!
        val whatsappWithStaleTelegramIcon = DynamicContentParser.parseSocialChannel(
            docId = "soc_wa_1",
            data = mapOf(
                "name" to "WhatsApp Channel",
                "platform" to "WHATSAPP",
                "icon" to "telegram",
                "url" to "https://whatsapp.com/channel/0029VaMoinBattle",
                "enabled" to true
            )
        )
        assertEquals("whatsapp", whatsappWithStaleTelegramIcon.resolvedIconKey)
        assertEquals(
            R.drawable.ic_social_whatsapp,
            DynamicLogoRegistry.resolveDrawableIconRes(whatsappWithStaleTelegramIcon.resolvedIconKey, LogoSection.SOCIAL_CHANNEL)
        )
        assertEquals(
            NeonGreen,
            DynamicLogoRegistry.resolveIconTint(whatsappWithStaleTelegramIcon.resolvedIconKey, LogoSection.SOCIAL_CHANNEL, whatsappWithStaleTelegramIcon.platform)
        )

        // Admin Firestore `platform` MUST override misleading channel name (never guess from name when platform exists)
        val youtubeNamedTelegram = DynamicContentParser.parseSocialChannel(
            docId = "soc_yt_misleading",
            data = mapOf(
                "name" to "Telegram Highlights Hub",
                "platform" to "YOUTUBE",
                "url" to "https://youtube.com/@moinbattle",
                "enabled" to true
            )
        )
        assertEquals("youtube", youtubeNamedTelegram.resolvedIconKey)
        assertEquals(
            R.drawable.ic_social_youtube,
            DynamicLogoRegistry.resolveDrawableIconRes(youtubeNamedTelegram.resolvedIconKey, LogoSection.SOCIAL_CHANNEL)
        )
        assertEquals(
            CrimsonRed,
            DynamicLogoRegistry.resolveIconTint(youtubeNamedTelegram.resolvedIconKey, LogoSection.SOCIAL_CHANNEL, youtubeNamedTelegram.platform)
        )

        // Missing platform & icon falls back cleanly from URL/name -> WhatsApp or Website/Globe (never blindly Telegram!)
        val missingPlatformWhatsApp = DynamicContentParser.parseSocialChannel(
            docId = "soc_wa_fallback",
            data = mapOf(
                "name" to "Official Updates",
                "url" to "https://whatsapp.com/channel/abc",
                "enabled" to true
            )
        )
        assertEquals("whatsapp", missingPlatformWhatsApp.resolvedIconKey)

        val missingPlatformWebsite = DynamicContentParser.parseSocialChannel(
            docId = "soc_web_fallback",
            data = mapOf(
                "name" to "Official Portal",
                "url" to "https://moinbattle.com",
                "enabled" to true
            )
        )
        assertEquals("website", missingPlatformWebsite.resolvedIconKey)
        assertEquals(
            R.drawable.ic_social_website,
            DynamicLogoRegistry.resolveDrawableIconRes(missingPlatformWebsite.resolvedIconKey, LogoSection.SOCIAL_CHANNEL)
        )

        // Seeded Support WhatsApp Helpline (icon="chat", actionType="whatsapp") MUST render WhatsApp brand icon, NOT HeadsetMic!
        val seededWhatsAppSupport = DynamicContentParser.parseSupportItem(
            docId = "sup_wa_seeded",
            data = mapOf(
                "title" to "WhatsApp Helpline",
                "icon" to "chat",
                "actionType" to "whatsapp",
                "actionValue" to "+919876543210",
                "enabled" to true
            )
        )
        assertEquals("whatsapp", seededWhatsAppSupport.resolvedIconKey)
        assertEquals(
            R.drawable.ic_social_whatsapp,
            DynamicLogoRegistry.resolveDrawableIconRes(seededWhatsAppSupport.resolvedIconKey, LogoSection.CUSTOMER_SUPPORT)
        )
        assertEquals(
            NeonGreen,
            DynamicLogoRegistry.resolveIconTint(seededWhatsAppSupport.resolvedIconKey, LogoSection.CUSTOMER_SUPPORT, seededWhatsAppSupport.actionType)
        )
    }

    @Test
    fun profileScreen_rendersAdminProvidedLogosAndUpdatesDynamicallyAcrossAllThreeSections() {
        val supportState = mutableStateOf(
            listOf(
                SupportItem(
                    id = "sup_custom",
                    title = "Live Help Desk",
                    description = "Admin custom logo",
                    icon = "support_agent",
                    logoType = "custom",
                    logoKey = "live_chat",
                    logoUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/logos%2Fsupport.png?alt=media",
                    enabled = true,
                    displayOrder = 1
                ),
                SupportItem(
                    id = "sup_fallback",
                    title = "Email Desk",
                    description = "Default vector icon",
                    icon = "email",
                    logoType = "builtin",
                    logoKey = "email",
                    logoUrl = "https://stale.example.com/should-be-ignored.png",
                    enabled = true,
                    displayOrder = 2
                ),
                SupportItem(
                    id = "sup_invalid_blob",
                    title = "Call Desk",
                    description = "Invalid blob URL falls back safely",
                    icon = "call_desk",
                    logoType = "custom",
                    logoKey = "call_desk",
                    logoUrl = "blob:https://admin.moinbattle.app/temp-logo",
                    enabled = true,
                    displayOrder = 3
                )
            )
        )
        val socialChannels = listOf(
            SocialChannel(
                id = "soc_custom",
                name = "Telegram Official",
                description = "Daily custom rooms",
                platform = "telegram",
                icon = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/logos%2Ftelegram.png?alt=media",
                url = "https://t.me/moinbattle",
                enabled = true,
                displayOrder = 1
            )
        )
        val legalPolicies = listOf(
            LegalPolicy(
                id = "pol_custom",
                title = "Terms & Conditions",
                description = "Tournament guidelines",
                icon = "gavel",
                logoType = "custom",
                logoKey = "terms",
                logoUrl = "legalPolicies/pol_custom/terms_logo.png",
                content = "Official terms content",
                enabled = true,
                displayOrder = 1
            )
        )

        composeRule.setContent {
            MoinBattleTheme {
                ProfileScreen(
                    userProfile = UserProfile(
                        id = "user_1",
                        userId = "user_1",
                        email = "player@moinbattle.com",
                        ffName = "MoinPro",
                        ffUid = "123456789"
                    ),
                    appSettings = AppSettings(),
                    isAdmin = false,
                    supportItems = supportState.value,
                    socialChannels = socialChannels,
                    legalPolicies = legalPolicies,
                    onAdminClick = {},
                    onSignOut = {}
                )
            }
        }

        composeRule.onNodeWithTag("support_item_logo_sup_custom", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("support_item_logo_sup_fallback_fallback", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("support_item_logo_sup_invalid_blob_fallback", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("social_channel_logo_soc_custom", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("legal_policy_logo_pol_custom", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()

        // Simulate real-time Firestore update: Admin switches `sup_fallback` from built-in to custom HTTPS logo
        composeRule.runOnUiThread {
            supportState.value = supportState.value.map { item ->
                if (item.id == "sup_fallback") {
                    item.copy(
                        logoType = "custom",
                        logoUrl = "https://firebasestorage.googleapis.com/v0/b/moinbattle.firebasestorage.app/o/logos%2Femail_new.png?alt=media"
                    )
                } else item
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("support_item_logo_sup_fallback", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
    }
}
