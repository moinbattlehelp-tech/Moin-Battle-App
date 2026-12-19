package com.example.data.model

import android.util.Log
import com.google.firebase.Timestamp

/**
 * Parses Firestore documents for `supportItems`, `socialChannels`, and `legalPolicies`
 * with full backward compatibility for Admin Web Panel & in-app Admin Panel field schemas:
 * `logoType`, `logoKey`, `logoUrl`, `logo`, `image`, `imageUrl`, `icon`, `iconType`, `iconName`, `iconUrl`,
 * `gs://` Storage URIs, Firebase Storage relative paths, and inline base64 data URIs.
 */
object DynamicContentParser {
    private const val TAG = "MOIN_DYNAMIC_LOGO"

    private val LOGO_URL_KEYS = listOf(
        "logoUrl", "logo_url",
        "customLogoUrl", "custom_logo_url",
        "logo",
        "iconUrl", "icon_url",
        "customIconUrl", "custom_icon_url",
        "imageUrl", "image_url", "image",
        "photoUrl", "photo_url",
        "thumbnailUrl", "thumbnail_url",
        "badgeUrl", "badge_url",
        "mediaUrl", "avatarUrl",
        "logoPath", "iconPath", "storagePath", "downloadUrl"
    )

    private val LOGO_TYPE_KEYS = listOf(
        "logoType", "logo_type",
        "logoMode", "logo_mode",
        "iconMode", "icon_mode"
    )

    private val LOGO_KEY_KEYS = listOf(
        "logoKey", "logo_key",
        "iconKey", "icon_key",
        "iconType", "icon_type",
        "presetIcon", "preset_icon",
        "builtInIcon", "built_in_icon",
        "builtInLogo", "built_in_logo"
    )

    fun parseSupportItem(docId: String, data: Map<String, Any?>): SupportItem {
        val title = firstNonBlankString(data, "title", "name", "label", "heading") ?: ""
        val description = firstNonBlankString(data, "description", "subtitle", "subTitle", "sub_title", "caption") ?: ""
        val buttonText = firstNonBlankString(data, "buttonText", "button_text", "ctaText", "badge", "badgeText") ?: "HELP"
        val actionType = firstNonBlankString(data, "actionType", "action_type", "type") ?: "live_chat"
        val actionValue = firstNonBlankString(data, "actionValue", "action_value", "url", "link", "value", "href") ?: ""
        val supportPlatform = firstNonBlankString(
            data,
            "platform", "supportPlatform", "support_platform", "supportType", "support_type", "channelType", "channel_type"
        ) ?: actionType
        val logoType = extractLogoType(data)
        val logoKey = extractLogoKey(data)
        val rawIcon = firstNonBlankString(data, "icon", "iconName", "icon_name", "iconType", "icon_type") ?: ""
        val effectiveIcon = rawIcon.ifBlank { logoKey.ifBlank { supportPlatform.ifBlank { "support_agent" } } }

        val fallbackHint = AdminLogoResolver.inferSocialPlatformFromUrlOrName(
            url = actionValue,
            name = null,
            defaultToWebsite = false
        ) ?: title

        val resolvedLogo = extractResolvedAdminLogo(
            docId = docId,
            section = LogoSection.CUSTOMER_SUPPORT,
            data = data,
            logoType = logoType,
            logoKey = logoKey,
            rawIcon = rawIcon,
            preferredPlatform = supportPlatform,
            fallbackHint = fallbackHint
        )

        val enabledRaw = firstPresentValue(data, "enabled", "isActive", "is_active", "active", "visible", "status")
        val orderRaw = firstPresentValue(data, "displayOrder", "display_order", "sortOrder", "sort_order", "order", "priority")
        val createdAt = parseTimestampFlexible(data["createdAt"] ?: data["created_at"])
        val updatedAt = parseTimestampFlexible(data["updatedAt"] ?: data["updated_at"]) ?: createdAt

        return SupportItem(
            id = docId,
            title = title,
            description = description,
            icon = effectiveIcon,
            buttonText = buttonText,
            actionType = actionType,
            actionValue = actionValue,
            enabled = parseBooleanFlexible(enabledRaw, defaultValue = true),
            displayOrder = parseIntFlexible(orderRaw, defaultValue = 1),
            createdAt = createdAt,
            updatedAt = updatedAt,
            logoUrl = resolvedLogo.imageUrl,
            logoType = logoType,
            logoKey = logoKey
        )
    }

    fun parseSocialChannel(docId: String, data: Map<String, Any?>): SocialChannel {
        val platform = firstNonBlankString(
            data,
            "platform", "platformType", "platform_type",
            "socialPlatform", "social_platform",
            "channelType", "channel_type",
            "network", "provider", "type"
        ) ?: ""
        val name = firstNonBlankString(data, "name", "title", "label", "channelName") ?: ""
        val description = firstNonBlankString(data, "description", "subtitle", "subTitle", "sub_title", "tagline") ?: ""
        val buttonText = firstNonBlankString(data, "buttonText", "button_text", "ctaText", "badge") ?: "JOIN"
        val url = firstNonBlankString(data, "url", "link", "channelUrl", "channel_url", "actionValue", "href") ?: ""
        val logoType = extractLogoType(data)
        val logoKey = extractLogoKey(data)
        val rawIcon = firstNonBlankString(data, "icon", "iconName", "icon_name", "iconType", "icon_type") ?: ""

        val fallbackHint = AdminLogoResolver.inferSocialPlatformFromUrlOrName(
            url = url,
            name = name,
            defaultToWebsite = true
        ).orEmpty()

        val resolvedLogo = extractResolvedAdminLogo(
            docId = docId,
            section = LogoSection.SOCIAL_CHANNEL,
            data = data,
            logoType = logoType,
            logoKey = logoKey,
            rawIcon = rawIcon,
            preferredPlatform = platform,
            fallbackHint = fallbackHint
        )

        val enabledRaw = firstPresentValue(data, "enabled", "isActive", "is_active", "active", "visible", "status")
        val orderRaw = firstPresentValue(data, "displayOrder", "display_order", "sortOrder", "sort_order", "order", "priority")
        val createdAt = parseTimestampFlexible(data["createdAt"] ?: data["created_at"])
        val updatedAt = parseTimestampFlexible(data["updatedAt"] ?: data["updated_at"]) ?: createdAt

        return SocialChannel(
            id = docId,
            name = name,
            description = description,
            platform = platform,
            icon = rawIcon,
            buttonText = buttonText,
            url = url,
            enabled = parseBooleanFlexible(enabledRaw, defaultValue = true),
            displayOrder = parseIntFlexible(orderRaw, defaultValue = 1),
            createdAt = createdAt,
            updatedAt = updatedAt,
            logoUrl = resolvedLogo.imageUrl,
            logoType = logoType,
            logoKey = logoKey
        )
    }

    fun parseLegalPolicy(docId: String, data: Map<String, Any?>): LegalPolicy {
        val title = firstNonBlankString(data, "title", "name", "heading", "label") ?: ""
        val description = firstNonBlankString(data, "description", "subtitle", "subTitle", "sub_title", "summary") ?: ""
        val content = firstNonBlankString(data, "content", "body", "text", "policyText", "htmlContent") ?: ""
        val policyType = firstNonBlankString(data, "policyType", "policy_type", "category", "type") ?: ""
        val logoType = extractLogoType(data)
        val logoKey = extractLogoKey(data)
        val rawIcon = firstNonBlankString(data, "icon", "iconName", "icon_name", "iconType", "icon_type") ?: ""
        val effectiveIcon = rawIcon.ifBlank { logoKey.ifBlank { policyType.ifBlank { "gavel" } } }

        val resolvedLogo = extractResolvedAdminLogo(
            docId = docId,
            section = LogoSection.LEGAL_POLICY,
            data = data,
            logoType = logoType,
            logoKey = logoKey,
            rawIcon = rawIcon,
            preferredPlatform = policyType,
            fallbackHint = title
        )

        val enabledRaw = firstPresentValue(data, "enabled", "isActive", "is_active", "active", "visible", "published", "status")
        val orderRaw = firstPresentValue(data, "displayOrder", "display_order", "sortOrder", "sort_order", "order", "priority")
        val createdAt = parseTimestampFlexible(data["createdAt"] ?: data["created_at"])
        val updatedAt = parseTimestampFlexible(data["updatedAt"] ?: data["updated_at"]) ?: createdAt

        return LegalPolicy(
            id = docId,
            title = title,
            description = description,
            icon = effectiveIcon,
            content = content,
            enabled = parseBooleanFlexible(enabledRaw, defaultValue = true),
            displayOrder = parseIntFlexible(orderRaw, defaultValue = 1),
            createdAt = createdAt,
            updatedAt = updatedAt,
            logoUrl = resolvedLogo.imageUrl,
            logoType = logoType,
            logoKey = logoKey
        )
    }

    fun extractAdminLogoUrl(
        docId: String,
        section: String,
        data: Map<String, Any?>,
        fallbackIcon: String? = null
    ): String {
        val logoSection = when (section) {
            "supportItems" -> LogoSection.CUSTOMER_SUPPORT
            "socialChannels" -> LogoSection.SOCIAL_CHANNEL
            "legalPolicies" -> LogoSection.LEGAL_POLICY
            else -> LogoSection.CUSTOMER_SUPPORT
        }
        return extractResolvedAdminLogo(
            docId = docId,
            section = logoSection,
            data = data,
            logoType = extractLogoType(data),
            logoKey = extractLogoKey(data),
            rawIcon = fallbackIcon ?: firstNonBlankString(data, "icon", "iconName", "icon_name"),
            preferredPlatform = firstNonBlankString(data, "platform", "actionType", "policyType"),
            fallbackHint = null
        ).imageUrl
    }

    private fun extractResolvedAdminLogo(
        docId: String,
        section: LogoSection,
        data: Map<String, Any?>,
        logoType: String,
        logoKey: String,
        rawIcon: String?,
        preferredPlatform: String? = null,
        fallbackHint: String?
    ): ResolvedLogo {
        var bestValidUrl = ""
        var firstRejectedField: String? = null
        var firstRejectedValue: String? = null

        // Scan all known logo/image URL fields when not explicitly forced to built-in icon
        if (!AdminLogoResolver.isBuiltInLogoType(logoType)) {
            for (key in LOGO_URL_KEYS) {
                val rawValue = data[key] ?: continue
                val candidate = extractUrlStringFromValue(rawValue) ?: continue
                val resolved = AdminLogoResolver.resolveLogoSource(candidate)
                if (resolved.isNotBlank()) {
                    bestValidUrl = resolved
                    break
                } else if (firstRejectedValue == null && candidate.isNotBlank()) {
                    firstRejectedField = key
                    firstRejectedValue = candidate
                }
            }
        }

        val resolved = AdminLogoResolver.resolve(
            section = section,
            logoType = logoType,
            logoKey = logoKey,
            rawLogoUrl = bestValidUrl.ifBlank { firstRejectedValue.orEmpty() },
            rawIcon = extractUrlStringFromValue(data["icon"]) ?: rawIcon,
            fallbackIconHint = fallbackHint,
            preferredPlatform = preferredPlatform
        )

        if (resolved.hasImage) {
            runCatching {
                Log.d(
                    TAG,
                    "[LOGO] Logo URL received (${section.logPrefix}, doc=$docId, source=${resolved.source}): ${resolved.imageUrl}"
                )
            }
        } else if (!firstRejectedValue.isNullOrBlank() || !resolved.rejectedUrl.isNullOrBlank()) {
            val badUrl = firstRejectedValue ?: resolved.rejectedUrl.orEmpty()
            val fieldLabel = firstRejectedField ?: "logoUrl/icon"
            runCatching {
                Log.w(
                    TAG,
                    "[LOGO] Logo load failed (${section.logPrefix}, doc=$docId, field=$fieldLabel): rejected invalid/non-HTTPS/local URL '$badUrl'; falling back to '${resolved.iconKey}'"
                )
            }
        }

        return resolved
    }

    private fun extractLogoType(data: Map<String, Any?>): String {
        val direct = firstNonBlankString(data, *LOGO_TYPE_KEYS.toTypedArray())
        if (!direct.isNullOrBlank()) return direct
        val nestedLogo = data["logo"] as? Map<*, *>
        if (nestedLogo != null) {
            for (k in listOf("type", "logoType", "mode")) {
                val v = (nestedLogo[k] as? String)?.trim()
                if (!v.isNullOrBlank()) return v
            }
        }
        // Check if `iconType` explicitly indicates custom/builtin mode
        val iconTypeRaw = (data["iconType"] as? String ?: data["icon_type"] as? String)?.trim().orEmpty()
        if (AdminLogoResolver.isCustomLogoType(iconTypeRaw) || AdminLogoResolver.isBuiltInLogoType(iconTypeRaw)) {
            return iconTypeRaw
        }
        return ""
    }

    private fun extractLogoKey(data: Map<String, Any?>): String {
        for (key in LOGO_KEY_KEYS) {
            val s = (data[key] as? String)?.trim()
            if (!s.isNullOrBlank() &&
                !AdminLogoResolver.isCustomLogoType(s) &&
                !AdminLogoResolver.isBuiltInLogoType(s) &&
                !AdminLogoResolver.looksLikeUrlOrFilePath(s)
            ) {
                return s
            }
        }
        val nestedLogo = data["logo"] as? Map<*, *>
        if (nestedLogo != null) {
            for (k in listOf("key", "logoKey", "iconKey", "icon")) {
                val v = (nestedLogo[k] as? String)?.trim()
                if (!v.isNullOrBlank() && !AdminLogoResolver.looksLikeUrlOrFilePath(v)) return v
            }
        }
        return ""
    }

    private fun extractUrlStringFromValue(value: Any?): String? {
        return when (value) {
            is String -> value.trim().takeIf { it.isNotBlank() }
            is Map<*, *> -> {
                listOf("url", "downloadUrl", "src", "imageUrl", "logoUrl", "path")
                    .firstNotNullOfOrNull { k -> (value[k] as? String)?.trim()?.takeIf { it.isNotBlank() } }
            }
            else -> null
        }
    }

    private fun firstNonBlankString(data: Map<String, Any?>, vararg keys: String): String? {
        for (key in keys) {
            val s = (data[key] as? String)?.trim()
            if (!s.isNullOrBlank()) return s
        }
        return null
    }

    private fun firstPresentValue(data: Map<String, Any?>, vararg keys: String): Any? {
        for (key in keys) {
            if (data.containsKey(key) && data[key] != null) return data[key]
        }
        return null
    }

    private fun parseBooleanFlexible(raw: Any?, defaultValue: Boolean): Boolean {
        return when (raw) {
            is Boolean -> raw
            is Number -> raw.toInt() != 0
            is String -> when (raw.trim().lowercase()) {
                "true", "1", "yes", "active", "enabled", "published", "live", "visible" -> true
                "false", "0", "no", "inactive", "disabled", "unpublished", "hidden", "archived" -> false
                else -> defaultValue
            }
            else -> defaultValue
        }
    }

    private fun parseIntFlexible(raw: Any?, defaultValue: Int = 1): Int {
        return when (raw) {
            is Number -> raw.toInt()
            is String -> raw.trim().toDoubleOrNull()?.toInt() ?: defaultValue
            else -> defaultValue
        }
    }

    private fun parseTimestampFlexible(raw: Any?): Timestamp? {
        return when (raw) {
            is Timestamp -> raw
            is java.util.Date -> Timestamp(raw)
            is Number -> {
                val n = raw.toLong()
                if (n <= 0L) null
                else if (n > 10_000_000_000L) Timestamp(java.util.Date(n))
                else Timestamp(n, 0)
            }
            is Map<*, *> -> {
                val sec = (raw["seconds"] as? Number)?.toLong()
                    ?: (raw["_seconds"] as? Number)?.toLong()
                val nano = (raw["nanoseconds"] as? Number)?.toInt()
                    ?: (raw["_nanoseconds"] as? Number)?.toInt()
                    ?: 0
                if (sec != null && sec > 0L) Timestamp(sec, nano) else null
            }
            else -> null
        }
    }
}
