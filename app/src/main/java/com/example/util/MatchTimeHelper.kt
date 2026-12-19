package com.example.util

import android.os.SystemClock
import android.util.Log
import com.example.data.model.Tournament
import com.example.data.model.UserProfile
import com.google.firebase.Timestamp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.regex.Pattern

data class CountdownState(
    val isExpired: Boolean,
    val days: Long,
    val hours: Long,
    val minutes: Long,
    val seconds: Long,
    val formatted: String,
    val totalSecondsRemaining: Long
)

enum class MatchJoinBlockReason {
    NONE,
    UNPUBLISHED_OR_HIDDEN,
    INACTIVE,
    ALREADY_JOINED,
    STATUS_NOT_OPEN,
    REGISTRATION_CLOSED,
    DEADLINE_PASSED,
    MATCH_FULL
}

data class JoinabilityResult(
    val joinable: Boolean,
    val blockReason: MatchJoinBlockReason = MatchJoinBlockReason.NONE,
    val userMessage: String = "",
    val buttonLabel: String = "",
    val matchStartMillis: Long? = null,
    val registrationDeadlineMillis: Long? = null,
    val serverTimeMillis: Long = 0L
)

data class CanJoinMatchResult(
    val canJoin: Boolean,
    val reason: String,
    val blockReason: MatchJoinBlockReason = MatchJoinBlockReason.NONE,
    val buttonLabel: String = "",
    val matchStartMillis: Long? = null,
    val registrationDeadlineMillis: Long? = null,
    val serverTimeMillis: Long = 0L
) {
    fun toJoinabilityResult(): JoinabilityResult = JoinabilityResult(
        joinable = canJoin,
        blockReason = blockReason,
        userMessage = if (canJoin) "" else reason,
        buttonLabel = buttonLabel,
        matchStartMillis = matchStartMillis,
        registrationDeadlineMillis = registrationDeadlineMillis,
        serverTimeMillis = serverTimeMillis
    )
}

object MatchTimeHelper {
    val IST_TIMEZONE: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")
    val UTC_TIMEZONE: TimeZone = TimeZone.getTimeZone("UTC")

    private const val SERVER_SYNC_STALE_MS = 60_000L

    @Volatile
    private var syncedServerEpochMillis: Long = 0L

    @Volatile
    private var syncedMonotonicMillis: Long = -1L

    @Volatile
    private var syncedOffsetMillis: Long = 0L

    private val TIME_REGEX = Pattern.compile("(?i)(\\d{1,2})[:.](\\d{2})(?::\\d{2})?\\s*(AM|PM)?")
    private val HOUR_AMPM_REGEX = Pattern.compile("(?i)\\b(\\d{1,2})\\s*(AM|PM)\\b")
    private val ISO_DATETIME_REGEX = Pattern.compile(
        "^(\\d{4}-\\d{2}-\\d{2})[T ](\\d{2}:\\d{2}(?::\\d{2})?)(?:\\.\\d{1,9})?(Z|[+-]\\d{2}:?\\d{2})?$"
    )
    private val DATE_ONLY_REGEX = Pattern.compile(
        "^(\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}|\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{4}|\\d{1,2}\\s+[A-Za-z]{3,9},?\\s+\\d{4}|[A-Za-z]{3,9}\\s+\\d{1,2},?\\s+\\d{4})$"
    )

    private val DATE_FORMATS = listOf(
        "dd MMM yyyy",
        "d MMM yyyy",
        "dd MMM, yyyy",
        "d MMM, yyyy",
        "yyyy-MM-dd",
        "yyyy/MM/dd",
        "yyyy.MM.dd",
        "dd-MM-yyyy",
        "d-M-yyyy",
        "dd/MM/yyyy",
        "d/M/yyyy",
        "dd.MM.yyyy",
        "d.M.yyyy",
        "MMM dd, yyyy",
        "MMM d, yyyy",
        "MMM dd yyyy",
        "MMM d yyyy",
        "MMMM dd, yyyy",
        "MMMM d, yyyy"
    )

    private val PARTIAL_DATE_FORMATS = listOf(
        "dd MMM",
        "d MMM",
        "MMM dd",
        "MMM d"
    )

    private val LOCAL_DATETIME_FORMATS = listOf(
        "yyyy-MM-dd hh:mm:ss a",
        "yyyy-MM-dd h:mm:ss a",
        "yyyy-MM-dd hh:mm a",
        "yyyy-MM-dd h:mm a",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy/MM/dd hh:mm a",
        "yyyy/MM/dd h:mm a",
        "yyyy/MM/dd HH:mm:ss",
        "yyyy/MM/dd HH:mm",
        "dd MMM yyyy hh:mm a",
        "d MMM yyyy h:mm a",
        "dd MMM, yyyy hh:mm a",
        "d MMM, yyyy h:mm a",
        "dd MMM yyyy HH:mm",
        "d MMM yyyy HH:mm",
        "dd-MM-yyyy hh:mm a",
        "d-M-yyyy h:mm a",
        "dd-MM-yyyy HH:mm:ss",
        "dd-MM-yyyy HH:mm",
        "dd/MM/yyyy hh:mm a",
        "d/M/yyyy h:mm a",
        "dd/MM/yyyy HH:mm:ss",
        "dd/MM/yyyy HH:mm",
        "MMM dd, yyyy hh:mm a",
        "MMM d, yyyy h:mm a",
        "MMM dd yyyy hh:mm a",
        "MMM d yyyy h:mm a"
    )

    private fun parseExactIst(pattern: String, input: String): Date? {
        return try {
            val pos = java.text.ParsePosition(0)
            val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = IST_TIMEZONE
                isLenient = false
            }
            val parsed = sdf.parse(input, pos) ?: return null
            if (pos.index != input.length) return null
            if (pattern.contains("yyyy")) {
                val cal = Calendar.getInstance(IST_TIMEZONE).apply { time = parsed }
                if (cal.get(Calendar.YEAR) < 2000) return null
            }
            parsed
        } catch (_: Exception) {
            null
        }
    }

    private fun monotonicNowMillis(): Long {
        return try {
            SystemClock.elapsedRealtime()
        } catch (_: Throwable) {
            System.currentTimeMillis()
        }
    }

    /**
     * Anchors the clock tracker to an authoritative Firestore server timestamp.
     * Uses monotonic elapsed time to resist device clock tampering mid-session.
     */
    fun updateServerTime(serverEpochMillis: Long): Long {
        if (serverEpochMillis <= 0L) return currentServerTimeMillis()
        val nowWall = System.currentTimeMillis()
        val nowMonotonic = monotonicNowMillis()
        syncedServerEpochMillis = serverEpochMillis
        syncedMonotonicMillis = nowMonotonic
        syncedOffsetMillis = serverEpochMillis - nowWall
        return syncedOffsetMillis
    }

    fun isServerTimeRecentlySynced(): Boolean {
        val lastMono = syncedMonotonicMillis
        if (lastMono < 0L || syncedServerEpochMillis <= 0L) return false
        val elapsed = (monotonicNowMillis() - lastMono).coerceAtLeast(0L)
        return elapsed < SERVER_SYNC_STALE_MS
    }

    fun isServerTimeSynced(): Boolean = syncedMonotonicMillis >= 0L && syncedServerEpochMillis > 0L

    fun getServerOffsetMillis(): Long = syncedOffsetMillis

    fun currentServerTimeMillis(): Long {
        val lastServer = syncedServerEpochMillis
        val lastMono = syncedMonotonicMillis
        return if (lastServer > 0L && lastMono >= 0L) {
            val delta = (monotonicNowMillis() - lastMono).coerceAtLeast(0L)
            lastServer + delta
        } else {
            System.currentTimeMillis()
        }
    }

    fun resetServerTimeForTesting() {
        syncedServerEpochMillis = 0L
        syncedMonotonicMillis = -1L
        syncedOffsetMillis = 0L
    }

    /**
     * Parses any Firestore value (Timestamp, Number, Date, ISO-8601 String with Z/+05:30 offset,
     * local IST date-time string, or date-only string) into epoch milliseconds.
     * - Strings ending in 'Z' are strictly parsed in UTC (never shifted by IST).
     * - ISO strings with explicit offsets (+/-HH:MM) respect the exact offset.
     * - Naive strings without timezone offset are interpreted in Asia/Kolkata (IST).
     * - Date-only deadline strings resolve to 23:59:59.999 IST instead of midnight 00:00:00.
     */
    fun parseAnyTimestampMillis(rawValue: Any?, isDeadlineDateOnly: Boolean = false): Long? {
        if (rawValue == null) return null
        return when (rawValue) {
            is Timestamp -> {
                val ms = rawValue.toDate().time
                if (ms > 0L) ms else null
            }
            is Date -> {
                val ms = rawValue.time
                if (ms > 0L) ms else null
            }
            is Number -> {
                val num = rawValue.toLong()
                when {
                    num <= 0L -> null
                    num > 100_000_000_000L -> num
                    else -> num * 1000L
                }
            }
            is String -> parseStringTimestampMillis(rawValue, isDeadlineDateOnly)
            else -> null
        }
    }

    fun parseAnyTimestamp(rawValue: Any?, isDeadlineDateOnly: Boolean = false): Timestamp? {
        if (rawValue is Timestamp) return rawValue
        val millis = parseAnyTimestampMillis(rawValue, isDeadlineDateOnly) ?: return null
        if (millis <= 0L) return null
        return Timestamp(millis / 1000L, ((millis % 1000L) * 1_000_000L).toInt())
    }

    private fun parseStringTimestampMillis(raw: String, isDeadlineDateOnly: Boolean): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.equals("TBA", ignoreCase = true) || trimmed.equals("null", ignoreCase = true)) {
            return null
        }

        val asNum = trimmed.toLongOrNull()
        if (asNum != null) {
            return when {
                asNum <= 0L -> null
                asNum > 100_000_000_000L -> asNum
                else -> asNum * 1000L
            }
        }

        // 1. ISO-8601 date-time with optional fractional seconds and optional Z / +/-HH:MM zone
        val isoMatcher = ISO_DATETIME_REGEX.matcher(trimmed)
        if (isoMatcher.matches()) {
            val datePart = isoMatcher.group(1) ?: return null
            val timeRaw = isoMatcher.group(2) ?: return null
            val timePart = if (timeRaw.length == 5) "$timeRaw:00" else timeRaw
            val zonePart = isoMatcher.group(3)

            return try {
                if (zonePart != null) {
                    val utcSdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                        timeZone = UTC_TIMEZONE
                        isLenient = false
                    }
                    val baseUtcMillis = utcSdf.parse("$datePart $timePart")?.time ?: return null
                    if (zonePart == "Z") {
                        baseUtcMillis
                    } else {
                        val sign = if (zonePart.startsWith("-")) -1 else 1
                        val digits = zonePart.substring(1).replace(":", "")
                        val offHours = digits.substring(0, 2).toIntOrNull() ?: 0
                        val offMins = digits.substring(2, 4).toIntOrNull() ?: 0
                        val totalOffsetMs = sign * ((offHours * 60L) + offMins) * 60_000L
                        baseUtcMillis - totalOffsetMs
                    }
                } else {
                    val istSdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                        timeZone = IST_TIMEZONE
                        isLenient = false
                    }
                    istSdf.parse("$datePart $timePart")?.time
                }
            } catch (_: Exception) {
                null
            }
        }

        // 2. Date-only strings (e.g., "2026-11-14", "14 Nov 2026", "14-11-2026")
        if (DATE_ONLY_REGEX.matcher(trimmed).matches()) {
            for (pattern in DATE_FORMATS) {
                val parsed = parseExactIst(pattern, trimmed) ?: continue
                val cal = Calendar.getInstance(IST_TIMEZONE).apply {
                    time = parsed
                    if (isDeadlineDateOnly) {
                        set(Calendar.HOUR_OF_DAY, 23)
                        set(Calendar.MINUTE, 59)
                        set(Calendar.SECOND, 59)
                        set(Calendar.MILLISECOND, 999)
                    } else {
                        set(Calendar.HOUR_OF_DAY, 20)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                }
                return cal.timeInMillis
            }
        }

        // 3. Local date-time strings (normalized from " at " and optional commas)
        val normalized = trimmed
            .replace(" at ", " ", ignoreCase = true)
            .replace("\\s+".toRegex(), " ")
        val candidates = listOf(normalized, normalized.replace(",", "").replace("\\s+".toRegex(), " "))
        for (candidate in candidates.distinct()) {
            for (pattern in LOCAL_DATETIME_FORMATS) {
                val parsed = parseExactIst(pattern, candidate)
                if (parsed != null) return parsed.time
            }
        }

        return null
    }

    fun formatIstDate(millis: Long): String {
        val sdf = SimpleDateFormat("dd MMM yyyy", Locale.US).apply {
            timeZone = IST_TIMEZONE
        }
        return sdf.format(Date(millis))
    }

    fun formatIstTime(millis: Long): String {
        val sdf = SimpleDateFormat("hh:mm a", Locale.US).apply {
            timeZone = IST_TIMEZONE
        }
        return sdf.format(Date(millis))
    }

    fun formatIstDateTime(millis: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).apply {
            timeZone = IST_TIMEZONE
        }
        return sdf.format(Date(millis))
    }

    fun formatIstDateKey(millis: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = IST_TIMEZONE
        }
        return sdf.format(Date(millis))
    }

    /**
     * Resolves the authoritative match start epoch millis if the match has an explicit
     * timestamp or recognizable date/time; returns null when legacy matches have no schedule set.
     */
    fun resolveMatchStartMillis(
        tournament: Tournament,
        nowMillis: Long = currentServerTimeMillis()
    ): Long? {
        val explicitStart = tournament.matchStartTime?.toDate()?.time
        if (explicitStart != null && explicitStart > 0L) return explicitStart

        val scheduledTs = tournament.scheduledTimestamp?.toDate()?.time
        if (scheduledTs != null && scheduledTs > 0L) return scheduledTs

        val dateStr = tournament.matchDate.trim()
        val timeStr = tournament.matchTime.trim()

        // If either field already carries a full date-time timestamp string (e.g. "2026-11-14 23:00"), parse directly in IST
        if (dateStr.contains(":") || dateStr.contains("T")) {
            val combinedDirect = parseStringTimestampMillis(dateStr, isDeadlineDateOnly = false)
            if (combinedDirect != null) return combinedDirect
        }
        if (timeStr.matches(Regex("^\\d{4}[-/]\\d{2}[-/]\\d{2}.*")) || timeStr.contains("T")) {
            val combinedDirect = parseStringTimestampMillis(timeStr, isDeadlineDateOnly = false)
            if (combinedDirect != null) return combinedDirect
        }

        val hasRealDate = dateStr.isNotBlank() &&
            !dateStr.equals("Today", ignoreCase = true) &&
            !dateStr.equals("TBA", ignoreCase = true)
        val hasRelativeDate = dateStr.equals("Today", ignoreCase = true) ||
            dateStr.equals("Tomorrow", ignoreCase = true)
        val hasRealTime = timeStr.isNotBlank() && !timeStr.equals("TBA", ignoreCase = true)

        if (!hasRealDate && !hasRealTime && !dateStr.equals("Tomorrow", ignoreCase = true)) {
            return null
        }

        val cal = Calendar.getInstance(IST_TIMEZONE).apply {
            timeInMillis = nowMillis
        }

        var dateRecognized = false
        if (dateStr.equals("Today", ignoreCase = true) || dateStr.isBlank()) {
            dateRecognized = true
        } else if (dateStr.equals("Tomorrow", ignoreCase = true)) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
            dateRecognized = true
        } else {
            val cleanDateStr = dateStr.replace("\\s+".toRegex(), " ").trim()
            for (pattern in DATE_FORMATS) {
                val parsed = parseExactIst(pattern, cleanDateStr)
                if (parsed != null) {
                    val parsedCal = Calendar.getInstance(IST_TIMEZONE).apply {
                        time = parsed
                    }
                    cal.set(Calendar.YEAR, parsedCal.get(Calendar.YEAR))
                    cal.set(Calendar.MONTH, parsedCal.get(Calendar.MONTH))
                    cal.set(Calendar.DAY_OF_MONTH, parsedCal.get(Calendar.DAY_OF_MONTH))
                    dateRecognized = true
                    break
                }
            }
            if (!dateRecognized) {
                for (pattern in PARTIAL_DATE_FORMATS) {
                    val parsed = parseExactIst(pattern, cleanDateStr)
                    if (parsed != null) {
                        val parsedCal = Calendar.getInstance(IST_TIMEZONE).apply {
                            time = parsed
                        }
                        cal.set(Calendar.MONTH, parsedCal.get(Calendar.MONTH))
                        cal.set(Calendar.DAY_OF_MONTH, parsedCal.get(Calendar.DAY_OF_MONTH))
                        dateRecognized = true
                        break
                    }
                }
            }
        }

        var timeRecognized = false
        if (hasRealTime) {
            val matcher = TIME_REGEX.matcher(timeStr)
            val hourAmPmMatcher = HOUR_AMPM_REGEX.matcher(timeStr)
            val (hourRaw, minute, amPm) = when {
                matcher.find() -> Triple(
                    matcher.group(1)?.toIntOrNull() ?: 12,
                    matcher.group(2)?.toIntOrNull() ?: 0,
                    matcher.group(3)?.uppercase(Locale.US)
                )
                hourAmPmMatcher.find() -> Triple(
                    hourAmPmMatcher.group(1)?.toIntOrNull() ?: 12,
                    0,
                    hourAmPmMatcher.group(2)?.uppercase(Locale.US)
                )
                else -> Triple(-1, 0, null)
            }
            if (hourRaw >= 0) {
                val hour24 = when {
                    amPm == "PM" && hourRaw in 1..11 -> hourRaw + 12
                    amPm == "AM" && hourRaw == 12 -> 0
                    amPm == null && hourRaw in 0..23 -> hourRaw
                    else -> hourRaw
                }

                cal.set(Calendar.HOUR_OF_DAY, hour24.coerceIn(0, 23))
                cal.set(Calendar.MINUTE, minute.coerceIn(0, 59))
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                timeRecognized = true
            }
        }

        if (!dateRecognized && !timeRecognized) return null

        if (!timeRecognized) {
            if (hasRelativeDate || hasRealDate) {
                // Date-only match schedule defaults to 08:00 PM IST (never 00:00 midnight)
                cal.set(Calendar.HOUR_OF_DAY, 20)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
            } else {
                return null
            }
        }

        return cal.timeInMillis
    }

    /**
     * Resolves registration deadline in epoch millis:
     * 1. When a scheduled `matchStartTime` (or date+time schedule) is present, registration
     *    remains open until `matchStartTime` unless Admin manually closes registration,
     *    releases room credentials, marks the match live/completed/cancelled, or slots fill up.
     *    (Prevents premature "REGISTRATION CLOSED" lockouts during the final 15 minutes while
     *    the match countdown is still active and spots are available.)
     * 2. Falls back to Admin's explicit `registrationDeadline` when no scheduled `matchStartTime`
     *    exists on the match document.
     */
    fun resolveRegistrationDeadlineMillis(
        tournament: Tournament,
        nowMillis: Long = currentServerTimeMillis()
    ): Long? {
        val startMillis = resolveMatchStartMillis(tournament, nowMillis)
        if (startMillis != null && startMillis > 0L) {
            return startMillis
        }

        return tournament.registrationDeadline?.toDate()?.time?.takeIf { it > 0L }
    }

    /**
     * Single centralized match join eligibility check used consistently across Home cards,
     * Match Details / Join modal, and the atomic Firestore join transaction.
     */
    fun canJoinMatch(
        match: Tournament,
        user: UserProfile? = null,
        currentServerTimeMillis: Long = currentServerTimeMillis(),
        currentUserId: String = user?.userId ?: "",
        walletBalance: Double? = user?.effectiveBalance,
        logDecision: Boolean = true
    ): CanJoinMatchResult {
        val matchStartMillis = resolveMatchStartMillis(match, currentServerTimeMillis)
        val deadlineMillis = resolveRegistrationDeadlineMillis(match, currentServerTimeMillis)
        val normStatus = match.status.trim().lowercase(Locale.US)
        val rawNorm = match.rawStatus.ifBlank { normStatus }.trim().lowercase(Locale.US)
        val tourStatusNorm = match.tournamentStatus.trim().lowercase(Locale.US)
        val regStatusNorm = match.registrationStatus.trim().lowercase(Locale.US)
        val effectiveUid = currentUserId.ifBlank { user?.userId ?: "" }
        val alreadyJoined = effectiveUid.isNotBlank() && match.isUserJoined(effectiveUid)
        val totalSlots = match.effectiveTotalSlots
        val joinedSlots = match.effectiveJoinedSlots
        val availableSlots = match.availableSlots

        val result = when {
            !match.isPublished || !match.visible || !match.active -> {
                val reason = if (!match.active) "Match is inactive." else "Match is no longer available."
                val block = if (!match.active) MatchJoinBlockReason.INACTIVE else MatchJoinBlockReason.UNPUBLISHED_OR_HIDDEN
                CanJoinMatchResult(
                    canJoin = false,
                    reason = reason,
                    blockReason = block,
                    buttonLabel = "UNAVAILABLE",
                    matchStartMillis = matchStartMillis,
                    registrationDeadlineMillis = deadlineMillis,
                    serverTimeMillis = currentServerTimeMillis
                )
            }
            alreadyJoined -> {
                CanJoinMatchResult(
                    canJoin = false,
                    reason = "You have already joined this match.",
                    blockReason = MatchJoinBlockReason.ALREADY_JOINED,
                    buttonLabel = "JOINED",
                    matchStartMillis = matchStartMillis,
                    registrationDeadlineMillis = deadlineMillis,
                    serverTimeMillis = currentServerTimeMillis
                )
            }
            normStatus in setOf("completed", "finished", "ended", "done") ||
                tourStatusNorm in setOf("completed", "finished", "ended", "done") -> {
                CanJoinMatchResult(
                    canJoin = false,
                    reason = "Match has ended.",
                    blockReason = MatchJoinBlockReason.STATUS_NOT_OPEN,
                    buttonLabel = "COMPLETED",
                    matchStartMillis = matchStartMillis,
                    registrationDeadlineMillis = deadlineMillis,
                    serverTimeMillis = currentServerTimeMillis
                )
            }
            normStatus in setOf("cancelled", "canceled") ||
                tourStatusNorm in setOf("cancelled", "canceled") -> {
                CanJoinMatchResult(
                    canJoin = false,
                    reason = "Match was cancelled.",
                    blockReason = MatchJoinBlockReason.STATUS_NOT_OPEN,
                    buttonLabel = "CANCELLED",
                    matchStartMillis = matchStartMillis,
                    registrationDeadlineMillis = deadlineMillis,
                    serverTimeMillis = currentServerTimeMillis
                )
            }
            normStatus in setOf("live", "ongoing", "started", "running", "in_progress") ||
                rawNorm in setOf("live", "ongoing", "started", "running", "in_progress") ||
                tourStatusNorm in setOf("live", "ongoing", "started", "running", "in_progress") -> {
                CanJoinMatchResult(
                    canJoin = false,
                    reason = "Match registration has closed.",
                    blockReason = MatchJoinBlockReason.STATUS_NOT_OPEN,
                    buttonLabel = "MATCH LIVE",
                    matchStartMillis = matchStartMillis,
                    registrationDeadlineMillis = deadlineMillis,
                    serverTimeMillis = currentServerTimeMillis
                )
            }
            match.roomReleased -> {
                CanJoinMatchResult(
                    canJoin = false,
                    reason = "Match registration has closed.",
                    blockReason = MatchJoinBlockReason.STATUS_NOT_OPEN,
                    buttonLabel = "REGISTRATION CLOSED",
                    matchStartMillis = matchStartMillis,
                    registrationDeadlineMillis = deadlineMillis,
                    serverTimeMillis = currentServerTimeMillis
                )
            }
            rawNorm in setOf("closed", "registration_closed") ||
                tourStatusNorm in setOf("closed", "registration_closed") ||
                regStatusNorm in setOf("closed", "disabled", "ended", "false", "0", "registration_closed") ||
                !match.registrationOpen ||
                match.isRegistrationOpen == false -> {
                CanJoinMatchResult(
                    canJoin = false,
                    reason = "Match registration has closed.",
                    blockReason = MatchJoinBlockReason.REGISTRATION_CLOSED,
                    buttonLabel = "REGISTRATION CLOSED",
                    matchStartMillis = matchStartMillis,
                    registrationDeadlineMillis = deadlineMillis,
                    serverTimeMillis = currentServerTimeMillis
                )
            }
            deadlineMillis != null && currentServerTimeMillis >= deadlineMillis -> {
                CanJoinMatchResult(
                    canJoin = false,
                    reason = "Match registration has closed.",
                    blockReason = MatchJoinBlockReason.DEADLINE_PASSED,
                    buttonLabel = "REGISTRATION CLOSED",
                    matchStartMillis = matchStartMillis,
                    registrationDeadlineMillis = deadlineMillis,
                    serverTimeMillis = currentServerTimeMillis
                )
            }
            match.isFull || availableSlots <= 0 -> {
                CanJoinMatchResult(
                    canJoin = false,
                    reason = "Match is full.",
                    blockReason = MatchJoinBlockReason.MATCH_FULL,
                    buttonLabel = "SLOTS FULL",
                    matchStartMillis = matchStartMillis,
                    registrationDeadlineMillis = deadlineMillis,
                    serverTimeMillis = currentServerTimeMillis
                )
            }
            else -> {
                CanJoinMatchResult(
                    canJoin = true,
                    reason = "OPEN",
                    blockReason = MatchJoinBlockReason.NONE,
                    buttonLabel = "JOIN MATCH (₹${match.entryFee})",
                    matchStartMillis = matchStartMillis,
                    registrationDeadlineMillis = deadlineMillis,
                    serverTimeMillis = currentServerTimeMillis
                )
            }
        }

        if (logDecision) {
            try {
                Log.i(
                    "CAN_JOIN_MATCH",
                    "matchId=${match.id} " +
                        "matchStatus=${match.rawStatus.ifBlank { match.status }} " +
                        "tournamentStatus=${match.tournamentStatus.ifBlank { match.status }} " +
                        "registrationStatus=${match.registrationStatus.ifBlank { if (match.registrationOpen) "open" else "closed" }} " +
                        "isRegistrationOpen=${match.isRegistrationOpen ?: match.registrationOpen} " +
                        "registrationOpen=${match.registrationOpen} " +
                        "startAt=${matchStartMillis?.let { "${formatIstDateTime(it)}($it)" } ?: "null"} " +
                        "registrationCloseAt=${deadlineMillis?.let { "${formatIstDateTime(it)}($it)" } ?: "null"} " +
                        "totalSlots=$totalSlots " +
                        "joinedSlots=$joinedSlots " +
                        "availableSlots=$availableSlots " +
                        "currentTime=${formatIstDateTime(currentServerTimeMillis)}($currentServerTimeMillis) " +
                        "userId=${effectiveUid.ifBlank { "anonymous" }} " +
                        "alreadyJoined=$alreadyJoined " +
                        "walletBalance=${walletBalance ?: -1.0} " +
                        "canJoin=${result.canJoin} " +
                        "blockedReason=${if (result.canJoin) "NONE" else "${result.blockReason}:${result.reason}"}"
                )
            } catch (_: Throwable) {
                // Pure JVM unit tests without Robolectric shadow Log
            }
        }

        return result
    }

    /**
     * Centralized match joinability validator delegating to [canJoinMatch].
     */
    fun isMatchJoinable(
        match: Tournament,
        currentServerTimeMillis: Long = currentServerTimeMillis(),
        currentUserId: String = "",
        logDecision: Boolean = false
    ): JoinabilityResult {
        return canJoinMatch(
            match = match,
            user = null,
            currentServerTimeMillis = currentServerTimeMillis,
            currentUserId = currentUserId,
            walletBalance = null,
            logDecision = logDecision
        ).toJoinabilityResult()
    }

    /**
     * Calculates the exact scheduled epoch millis for a tournament in Asia/Kolkata timezone
     * (used for display sorting and countdowns).
     */
    fun getScheduledEpochMillis(
        tournament: Tournament,
        nowMillis: Long = currentServerTimeMillis()
    ): Long {
        val resolved = resolveMatchStartMillis(tournament, nowMillis)
        if (resolved != null) return resolved
        val createdTs = tournament.createdAt?.toDate()?.time
        return if (createdTs != null && createdTs > 0L) createdTs else nowMillis
    }

    /**
     * Computes the live countdown state given target epoch milliseconds.
     */
    fun computeCountdown(
        targetEpochMillis: Long,
        currentEpochMillis: Long = currentServerTimeMillis()
    ): CountdownState {
        val diffMillis = targetEpochMillis - currentEpochMillis
        if (diffMillis <= 0L) {
            return CountdownState(
                isExpired = true,
                days = 0,
                hours = 0,
                minutes = 0,
                seconds = 0,
                formatted = "00:00:00",
                totalSecondsRemaining = 0
            )
        }

        val totalSeconds = diffMillis / 1000
        val days = totalSeconds / 86400
        val hours = (totalSeconds % 86400) / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60

        val formatted = if (days > 0) {
            String.format(Locale.US, "%dd %02dh %02dm", days, hours, minutes)
        } else {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        }

        return CountdownState(
            isExpired = false,
            days = days,
            hours = hours,
            minutes = minutes,
            seconds = seconds,
            formatted = formatted,
            totalSecondsRemaining = totalSeconds
        )
    }

    /**
     * Determines whether an upcoming match has actually reached or passed its scheduled start time.
     */
    fun hasMatchStarted(
        tournament: Tournament,
        nowMillis: Long = currentServerTimeMillis()
    ): Boolean {
        if (tournament.status.equals("live", true) || tournament.status.equals("completed", true)) {
            return true
        }
        val targetMillis = resolveMatchStartMillis(tournament, nowMillis) ?: return false
        return (nowMillis - targetMillis) >= 0L
    }

    /**
     * Calculates the exact epoch millis when room credentials should be released (15 minutes before match start).
     */
    fun getRoomReleaseEpochMillis(
        tournament: Tournament,
        nowMillis: Long = currentServerTimeMillis()
    ): Long {
        return getScheduledEpochMillis(tournament, nowMillis) - (15L * 60L * 1000L)
    }

    /**
     * Formats the calculated room release time (matchStartTime - 15 minutes) in Asia/Kolkata timezone (e.g., "07:45 PM").
     */
    fun getRoomReleaseTimeFormatted(
        tournament: Tournament,
        nowMillis: Long = currentServerTimeMillis()
    ): String {
        val releaseMillis = getRoomReleaseEpochMillis(tournament, nowMillis)
        return formatIstTime(releaseMillis)
    }
}
