package com.example.ui.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.Locale
import java.util.UUID

private const val TAG = "SupportChatVM"

enum class MessageSender {
    USER,
    ASSISTANT,
    SYSTEM
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val sender: MessageSender,
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isStreaming: Boolean = false,
    val isError: Boolean = false
)

class SupportChatViewModel(application: Application) : AndroidViewModel(application) {

    private val systemPrompt = """
        You are the official MOIN BATTLE 24/7 Live Support & Tournament Referee Specialist for the MOIN BATTLE Free Fire esports platform.
        Your job is to provide accurate, authoritative, polite, and rapid answers to players regarding tournaments, rules, wallet, and fair play in English and Hindi/Hinglish.

        MOIN BATTLE Platform Details:
        1. Tournament Types: Solo, Duo, Squad, 1v1, 2v2 (Clash Squad), Custom Matches on Bermuda, Purgatory, Kalahari, Alpine, and NexTerra.
        2. Room Credentials:
           - Custom Room ID and Password are automatically updated and released in the 'My Matches' section exactly 15 minutes before match start.
           - Players must ensure their in-game Free Fire UID and Nickname exactly match their registered MOIN BATTLE profile.
           - Any player joining with an unregistered UID or account will be kicked from the room without refund.
        3. Match Results, Kills & Prize Pool:
           - Winners and standings are decided strictly by Kills & Match Prize Pool.
           - Each Kill earns the match's Per-Kill Cash Reward (e.g. ₹20, ₹30, ₹50 per kill) as shown on the tournament card.
           - Final prizes are credited directly to your Winning Balance after referee verification.
        4. 2v2 & Clash Squad Rules:
           - Best of 7 rounds (first to 4 or 7 rounds depending on tournament settings).
           - Standard competitive store weapons. Gun attributes are disabled (no pay-to-win skin bonuses).
           - Grenade spamming or roof glitching is prohibited.
        5. Anti-Cheat & Fair Play (Zero Tolerance):
           - Strict ban on emulators (PC / BlueStacks / LDPlayer) unless explicitly marked as an 'Emulator Tournament'.
           - Aimbots, antenna hacks, speed hacks, scripts, headshot configs, or teaming up with enemies results in immediate permanent device + account ban and forfeiture of wallet balance.
        6. Wallet & Payments:
           - 3 Wallet Balances: Main Balance (deposited cash for entry fees), Bonus Balance (welcome and referral rewards), and Winning Balance (winnings from matches and kills).
           - Adding Balance: Scan Official QR code or pay to official UPI ID (e.g. moinbattle@upi), copy 12-digit UTR/Transaction ID, and submit. Officials manually verify and approve within 10-30 minutes.
           - Withdrawals: Players can withdraw Winning Balance to UPI or Bank Transfer. Minimum withdrawal is ₹100. Processing typically takes 1-2 hours.
           - Referral program: Earn ₹20 bonus cash for every invited friend who joins with your referral code.
        7. Official Human Support Desk:
           - Support Email: moinbattlehelp@gmail.com
           - Response Time: Within 1-2 hours

        Tone and Response Rules:
        - Speak as a friendly, sharp, professional Free Fire esports referee.
        - Keep answers structured with short bullet points and bold highlights for quick mobile reading.
        - Support both English and Hindi/Hinglish questions.
    """.trimIndent()

    private val initialGreeting = ChatMessage(
        sender = MessageSender.ASSISTANT,
        text = "👋 **Welcome to MOIN BATTLE 24/7 Live Support!**\n\nI am your instant Tournament Referee & Support specialist. How can I assist you today?\n\n• 🔑 **Room ID & Password Release (15m before match)**\n• 🏆 **Match Kills & Prize Pool Rewards**\n• 💳 **UPI Deposit & UTR Verification (10-30m)**\n• 💸 **Withdrawal Processing & Limits (Min ₹100)**\n• ⚔️ **2v2 & Clash Squad Guidelines**\n• 🛡️ **Fair Play, Anti-Cheat & UID Verification**\n\n💬 *Ask any query in English or Hindi, or tap a quick question below!*"
    )

    private val _messages = MutableStateFlow<List<ChatMessage>>(listOf(initialGreeting))
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val aiModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            systemInstruction = content { text(systemPrompt) }
        )
    }

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val safeExceptionHandler = com.example.error.GlobalCrashHandler.createCoroutineExceptionHandler(
        screenProvider = { "SUPPORT_CHAT" },
        onUnexpectedError = { _, _ ->
            _isGenerating.value = false
            _errorMessage.value = com.example.error.ErrorSanitizer.GENERIC_USER_ERROR
        }
    )

    fun sendMessage(userText: String) {
        val trimmed = userText.trim()
        if (trimmed.isEmpty() || _isGenerating.value) return

        val userMessage = ChatMessage(
            sender = MessageSender.USER,
            text = trimmed
        )
        _messages.value = _messages.value + userMessage
        _errorMessage.value = null

        viewModelScope.launch(safeExceptionHandler) {
            _isGenerating.value = true
            val botMessageId = UUID.randomUUID().toString()
            val initialBotMsg = ChatMessage(
                id = botMessageId,
                sender = MessageSender.ASSISTANT,
                text = "",
                isStreaming = true
            )
            _messages.value = _messages.value + initialBotMsg

            try {
                var responseText = ""

                // Attempt online Firebase AI Logic first if available
                try {
                    withTimeout(30_000L) {
                        val resp = aiModel.generateContent(trimmed)
                        val generated = resp.text.orEmpty()
                        if (generated.isNotBlank()) {
                            responseText = generated
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    com.example.error.AppLogger.w(TAG, "AI support fallback engaged", e)
                }

                // If Firebase AI was unavailable, use the smart built-in referee
                if (responseText.isBlank()) {
                    delay(400)
                    responseText = generateInstantSupportAnswer(trimmed)
                }

                updateMessage(botMessageId, responseText, isStreaming = false, isError = false)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                com.example.error.CrashReporter.recordNonFatal(
                    throwable = t,
                    screen = "SUPPORT_CHAT",
                    action = "SEND_MESSAGE"
                )
                updateMessage(
                    botMessageId,
                    "Our live support assistant is momentarily busy. Please try again in a few seconds.",
                    isStreaming = false,
                    isError = true
                )
            } finally {
                _isGenerating.value = false
            }
        }
    }

    /**
     * Comprehensive, resilient built-in Live Support & Free Fire Tournament Referee Engine.
     * Provides instant, highly accurate answers to all common player questions in both English and Hindi/Hinglish.
     */
    private fun generateInstantSupportAnswer(query: String): String {
        val q = query.lowercase(Locale.ROOT)

        // 1. Room ID & Password queries
        if (q.contains("room") || q.contains("password") || q.contains("id kab") || q.contains("timing") || q.contains("pass") || q.contains("credentials")) {
            return """
                🔑 **Custom Room ID & Password Release Details:**

                • **Release Time:** Exactly **15 minutes before** the tournament start time.
                • **Where to Find:** Go to the bottom bar → Open **'Matches'** (My Matches) tab.
                • **Status:** The room details card will display the **Custom Room ID** and **Password** with a 1-tap Copy button.
                • ⚠️ **Important:** Ensure your in-game Free Fire UID & Nickname match your MOIN BATTLE profile. Unregistered players will be kicked from the custom room without refund.
            """.trimIndent()
        }

        // 2. Match Kills & Prize Rewards
        if (q.contains("prize") || q.contains("booyah") || q.contains("kill reward") || q.contains("ranking") || q.contains("result")) {
            return """
                🏆 **Match Results, Kills & Prize Rewards:**

                • 💰 **Prize Pool:** Winners receive cash prizes based on the tournament's listed Prize Pool.
                • 🎯 **Per-Kill Cash Reward:** Every verified elimination earns the exact Per-Kill Reward displayed on the tournament card.
                • 📊 **Match Standings:** Players are ranked by total Prize Won and verified Kills.

                *Final cash prizes are credited automatically to your Winning Balance after official verification.*
            """.trimIndent()
        }

        // 3. 2v2 & Clash Squad Rules
        if (q.contains("2v2") || q.contains("2 vs 2") || q.contains("clash squad") || q.contains("cs rules") || q.contains("custom rule") || q.contains("gun skin")) {
            return """
                ⚔️ **2v2 & Clash Squad Official Rules:**

                • **Match Format:** Best of 7 Rounds (first to win 4 rounds) or Best of 13 depending on room setup.
                • **Gun Attributes:** Strictly **DISABLED** (Gun skins have zero damage/rate-of-fire boost for pure skill competition).
                • **Weapons:** Standard CS competitive store weapons only.
                • 🚫 **Strictly Banned:** Grenade spamming, character skill abuse (e.g., Chrono/Skyler if room rules state character skills OFF), roof glitching, or exiting match boundaries.
                • 📸 **Winner Proof:** Winning team must capture a screenshot of the final victory scoreboard and submit it in the 'My Matches' tab.
            """.trimIndent()
        }

        // 4. Deposit / Add Cash / UPI / UTR
        if (q.contains("deposit") || q.contains("add money") || q.contains("add cash") || q.contains("utr") || q.contains("qr") || q.contains("payment") || q.contains("paise") || q.contains("balance")) {
            return """
                💳 **How to Add Money via UPI:**

                1. Tap the **Wallet** icon in the top header.
                2. Tap **'Add Cash'** and select/enter your amount.
                3. Scan the official **QR Code** or copy the official **UPI ID** in your payment app (Google Pay, PhonePe, Paytm, BHIM).
                4. Complete the transaction and copy the **12-digit UTR / Ref Number**.
                5. Enter the UTR number in MOIN BATTLE and tap **Submit**.
                ⏱️ **Verification Time:** Officials verify and credit your balance within **10 to 30 minutes**.
                
                *If delay exceeds 30 minutes, send your UTR to:* **moinbattlehelp@gmail.com**
            """.trimIndent()
        }

        // 5. Withdrawal / Payout
        if (q.contains("withdraw") || q.contains("nikal") || q.contains("cashout") || q.contains("payout") || q.contains("bank") || q.contains("winning")) {
            return """
                💸 **Withdrawal Guidelines & Limits:**

                • **Minimum Withdrawal:** **₹100**
                • **Eligible Balance:** Only **Winning Balance** can be withdrawn (Main deposited balance is for match entry fees only).
                • **Payout Methods:** Direct **UPI ID** or **Bank Account (Account Number + IFSC)**.
                • ⏱️ **Processing Speed:** Withdrawals are processed and transferred within **1 to 2 hours**.
                • 🛡️ Make sure your UPI ID / Bank details are accurate to avoid transfer rejection.
            """.trimIndent()
        }

        // 6. Emulator / PC / Hacks / Fair Play
        if (q.contains("emulator") || q.contains("pc") || q.contains("bluestacks") || q.contains("hack") || q.contains("cheat") || q.contains("aimbot") || q.contains("fair play") || q.contains("ban")) {
            return """
                🛡️ **Anti-Cheat & Fair Play Policy (Zero Tolerance):**

                • 🚫 **Emulators Banned:** PC Emulators (BlueStacks, LDPlayer, Nox, MSI) are strictly prohibited unless the tournament title specifically includes **'[Emulator]'**.
                • 🚫 **Cheats & Configs:** Aimbots, antenna hacks, headshot files, speed modifications, or radar hacks are permanently banned.
                • 🚫 **Teaming:** Teaming up with opponents in Solo/Duo/Squad will lead to immediate match disqualification.
                • ⚖️ **Penalty:** Permanent device and account ban + immediate forfeiture of entire wallet balance.
            """.trimIndent()
        }

        // 7. Kill Proof / Screenshot Submission
        if (q.contains("proof") || q.contains("screenshot") || q.contains("kill count") || q.contains("submit proof") || q.contains("result")) {
            return """
                📸 **How to Submit Match Results & Kill Proof:**

                1. Take a clean screenshot of the **Free Fire post-match scoreboard** showing your Nickname, UID, and Kills.
                2. Open the **'Matches'** tab in MOIN BATTLE.
                3. Locate the completed match and tap **'Submit Kill Proof'**.
                4. Enter your exact kill count and attach your screenshot.
                5. Tap Submit. Results are verified by the referee team and prizes are credited promptly!
            """.trimIndent()
        }

        // 8. UID or Profile change
        if (q.contains("uid") || q.contains("nickname") || q.contains("name change") || q.contains("profile")) {
            return """
                🎮 **Free Fire UID & Profile Verification:**

                • Your in-game Free Fire UID must match your registered profile UID in MOIN BATTLE.
                • If you recently changed your Free Fire name or UID, visit the **Profile** tab to verify your details.
                • Joining custom rooms with a different UID will result in being kicked by the custom room referee before match launch.
            """.trimIndent()
        }

        // 9. Contact Human Support / Helpdesk
        if (q.contains("contact") || q.contains("human") || q.contains("official") || q.contains("email") || q.contains("call") || q.contains("helpdesk") || q.contains("support")) {
            return """
                📞 **MOIN BATTLE Official Human Support:**

                • 📧 **Email:** **moinbattlehelp@gmail.com**
                • 🕒 **Support Hours:** 24x7 Active Helpdesk
                • ⚡ **Average Response:** 1 to 2 hours
                • 📝 *When emailing, please include your registered Email, Free Fire UID, and transaction UTR (if payment query) for instant resolution.*
            """.trimIndent()
        }

        // 10. Greetings & General Inquiries
        if (q == "hi" || q == "hello" || q == "hey" || q == "namaste" || q == "bhai" || q.contains("khelna") || q.contains("how to play")) {
            return """
                👋 **Hello Gamer! Welcome to MOIN BATTLE Live Support.**

                How can I assist you with your Free Fire esports experience today?
                
                • 🔑 Ask about **Room ID & Password timing**
                • 🏆 Ask about **Kills & Prize Pool Rewards**
                • 💳 Ask about **Deposit via UPI & UTR verification**
                • 💸 Ask about **Withdrawal processing (Min ₹100)**
                • ⚔️ Ask about **2v2 & Clash Squad competitive rules**
                • 📧 Email human support directly at **moinbattlehelp@gmail.com**
            """.trimIndent()
        }

        // Default intelligent fallback
        return """
            🎮 **MOIN BATTLE 24/7 Live Support**

            Thank you for reaching out! Regarding: *"$query"*

            • 🔑 **Room IDs & Passwords:** Released in **'My Matches'** exactly 15 minutes before match start.
            • 💳 **Deposits & Payments:** Verified by officials within 10-30 minutes after submitting your 12-digit UTR.
            • 💸 **Withdrawals:** Minimum ₹100 to UPI/Bank, processed within 1-2 hours.
            • 🛡️ **Fair Play:** Emulators and hacks are strictly banned.
            
            Need human referee intervention? Contact us directly at:
            📧 **moinbattlehelp@gmail.com**
        """.trimIndent()
    }

    private fun updateMessage(id: String, text: String, isStreaming: Boolean, isError: Boolean = false) {
        _messages.value = _messages.value.map { msg ->
            if (msg.id == id) {
                msg.copy(text = text, isStreaming = isStreaming, isError = isError)
            } else {
                msg
            }
        }
    }

    fun clearChat() {
        _messages.value = listOf(initialGreeting)
        _errorMessage.value = null
    }

    fun retryLastMessage() {
        val lastUserMsg = _messages.value.lastOrNull { it.sender == MessageSender.USER } ?: return
        val lastMsg = _messages.value.lastOrNull()
        if (lastMsg?.sender == MessageSender.ASSISTANT && lastMsg.isError) {
            _messages.value = _messages.value.dropLast(1)
        }
        sendMessage(lastUserMsg.text)
    }
}
