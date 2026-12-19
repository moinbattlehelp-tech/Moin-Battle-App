package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.*
import com.example.ui.components.GamingCard
import com.example.ui.theme.*
import java.util.Locale

@Composable
internal fun MyConsentSection(
    consentRecord: ConsentRecord?,
    isLoading: Boolean,
    isOnline: Boolean,
    onSaveConsent: (marketingConsent: Boolean, notificationConsent: Boolean) -> Unit
) {
    var marketingConsent by remember(consentRecord?.marketingConsent) {
        mutableStateOf(consentRecord?.marketingConsent ?: false)
    }
    var notificationConsent by remember(consentRecord?.notificationConsent) {
        mutableStateOf(consentRecord?.notificationConsent ?: true)
    }

    GamingCard(
        borderColor = NeonGreen.copy(alpha = 0.4f),
        backgroundColor = CardSurface
    ) {
        Text(
            text = "ESSENTIAL ACCOUNT & SERVICE PROCESSING",
            color = NeonGreen,
            fontSize = 12.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.6.sp
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Required to maintain your Moin Battle account, verify tournament slots, process deposits/withdrawals, and protect against fraud.",
            color = TextSecondary,
            fontSize = 11.5.sp,
            lineHeight = 16.5.sp
        )
        Spacer(modifier = Modifier.height(10.dp))
        ConsentStatusPillRow(
            label = "Privacy Policy & Service Terms",
            statusText = if (consentRecord?.privacyPolicyAccepted != false) "ACTIVE (REQUIRED)" else "PENDING",
            accent = NeonGreen
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Consent Version: ${consentRecord?.consentVersion ?: PrivacyConstants.CURRENT_CONSENT_VERSION}\n" +
                "Accepted: ${formatPrivacyTimestamp(consentRecord?.acceptedAt)}\n" +
                "Last Updated: ${formatPrivacyTimestamp(consentRecord?.updatedAt)}" +
                if (consentRecord?.withdrawnAt != null) {
                    "\nOptional Marketing Withdrawn: ${formatPrivacyTimestamp(consentRecord.withdrawnAt)}"
                } else {
                    ""
                },
            color = TextMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
    }

    GamingCard(
        borderColor = ElectricCyan.copy(alpha = 0.4f),
        backgroundColor = CardSurface
    ) {
        Text(
            text = "OPTIONAL CONSENT CONTROLS",
            color = ElectricCyan,
            fontSize = 12.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.6.sp
        )
        Spacer(modifier = Modifier.height(10.dp))

        PrivacyToggleRow(
            title = "Promotional & Marketing Consent (Optional)",
            subtitle = "Receive special tournament offers and promotional messages. Withdrawing this consent will NOT delete your account.",
            checked = marketingConsent,
            enabled = !isLoading && isOnline,
            testTag = "consent_marketing_switch",
            onCheckedChange = { marketingConsent = it }
        )

        HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 8.dp))

        PrivacyToggleRow(
            title = "General Match & Service Notifications",
            subtitle = "Allow operational updates for tournaments and account activity.",
            checked = notificationConsent,
            enabled = !isLoading && isOnline,
            testTag = "consent_notification_switch",
            onCheckedChange = { notificationConsent = it }
        )

        Spacer(modifier = Modifier.height(14.dp))
        Button(
            onClick = { onSaveConsent(marketingConsent, notificationConsent) },
            enabled = !isLoading && isOnline,
            colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("save_consent_btn")
        ) {
            if (isLoading) {
                CircularProgressIndicator(color = ObsidianBg, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            } else {
                Text("Save Consent Preferences", fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
        }
    }
}

@Composable
internal fun NotificationPreferencesSection(
    preferences: UserNotificationPreferences,
    isLoading: Boolean,
    isOnline: Boolean,
    onSavePreferences: (UserNotificationPreferences) -> Unit
) {
    var tournamentNotif by remember(preferences) { mutableStateOf(preferences.tournamentNotifications) }
    var matchNotif by remember(preferences) { mutableStateOf(preferences.matchNotifications) }
    var paymentNotif by remember(preferences) { mutableStateOf(preferences.paymentNotifications) }
    var promotionalNotif by remember(preferences) { mutableStateOf(preferences.promotionalNotifications) }

    GamingCard(
        borderColor = ElectricCyan.copy(alpha = 0.45f),
        backgroundColor = CardSurface
    ) {
        Text(
            text = "NOTIFICATION CONTROLS",
            color = ElectricCyan,
            fontSize = 12.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.6.sp
        )
        Spacer(modifier = Modifier.height(8.dp))

        PrivacyToggleRow(
            title = "Tournament Notifications",
            subtitle = "New tournaments, prize pool updates, and slot openings.",
            checked = tournamentNotif,
            enabled = !isLoading && isOnline,
            testTag = "notif_pref_tournament",
            onCheckedChange = { tournamentNotif = it }
        )
        HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 6.dp))

        PrivacyToggleRow(
            title = "Match Notifications",
            subtitle = "Room ID/Password release, match start reminders, and result declarations.",
            checked = matchNotif,
            enabled = !isLoading && isOnline,
            testTag = "notif_pref_match",
            onCheckedChange = { matchNotif = it }
        )
        HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 6.dp))

        PrivacyToggleRow(
            title = "Payment Notifications",
            subtitle = "Deposit approvals, withdrawal updates, and match refunds.",
            checked = paymentNotif,
            enabled = !isLoading && isOnline,
            testTag = "notif_pref_payment",
            onCheckedChange = { paymentNotif = it }
        )
        HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 6.dp))

        PrivacyToggleRow(
            title = "Security Notifications (Always Active)",
            subtitle = "Essential account security, login protection, and policy alerts cannot be disabled.",
            checked = true,
            enabled = false,
            testTag = "notif_pref_security",
            onCheckedChange = {}
        )
        HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 6.dp))

        PrivacyToggleRow(
            title = "Promotional Notifications (Optional)",
            subtitle = "Optional marketing offers and giveaways. Disabling this also withdraws optional marketing consent without affecting your account.",
            checked = promotionalNotif,
            enabled = !isLoading && isOnline,
            testTag = "notif_pref_promotional",
            onCheckedChange = { promotionalNotif = it }
        )

        Spacer(modifier = Modifier.height(14.dp))
        Button(
            onClick = {
                onSavePreferences(
                    preferences.copy(
                        tournamentNotifications = tournamentNotif,
                        matchNotifications = matchNotif,
                        paymentNotifications = paymentNotif,
                        securityNotifications = true,
                        promotionalNotifications = promotionalNotif
                    )
                )
            },
            enabled = !isLoading && isOnline,
            colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("save_notification_prefs_btn")
        ) {
            if (isLoading) {
                CircularProgressIndicator(color = ObsidianBg, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            } else {
                Text("Save Notification Preferences", fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
        }
    }
}

@Composable
internal fun RequestMyDataSection(
    existingRequests: List<DataRequestRecord>,
    isLoading: Boolean,
    isOnline: Boolean,
    onSubmitAccessRequest: () -> Unit
) {
    val hasActive = existingRequests.any { it.isActive }

    GamingCard(
        borderColor = NeonGreen.copy(alpha = 0.45f),
        backgroundColor = CardSurface
    ) {
        Text(
            text = "REQUEST A COPY OF MY DATA",
            color = NeonGreen,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.6.sp
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Submit a verifiable request for an export of your personal account details, consent records, match participation history, and wallet summary. Requests are reviewed and fulfilled by our privacy team.",
            color = TextSecondary,
            fontSize = 12.sp,
            lineHeight = 17.5.sp
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = onSubmitAccessRequest,
            enabled = !isLoading && !hasActive && isOnline,
            colors = ButtonDefaults.buttonColors(
                containerColor = NeonGreen,
                contentColor = ObsidianBg,
                disabledContainerColor = DarkSurface,
                disabledContentColor = TextMuted
            ),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("submit_data_access_btn")
        ) {
            if (isLoading) {
                CircularProgressIndicator(color = ObsidianBg, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            } else {
                Text(
                    text = if (hasActive) "Request Already In Progress" else "Submit Data Copy Request",
                    fontWeight = FontWeight.Black,
                    fontSize = 13.sp
                )
            }
        }
    }

    DataRequestHistoryCard(
        title = "MY DATA COPY REQUESTS",
        requests = existingRequests,
        emptyText = "No data copy requests submitted yet."
    )
}

@Composable
internal fun DataCorrectionSection(
    userProfile: UserProfile?,
    existingRequests: List<DataRequestRecord>,
    isLoading: Boolean,
    isOnline: Boolean,
    onSubmitCorrection: (
        field: CorrectableProfileField,
        currentValue: String,
        requestedValue: String,
        reason: String
    ) -> Unit
) {
    var selectedField by remember { mutableStateOf(CorrectableProfileField.FF_NAME) }
    var requestedValue by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    val currentValue = remember(selectedField, userProfile) {
        when (selectedField) {
            CorrectableProfileField.FF_NAME -> userProfile?.ffName.orEmpty()
            CorrectableProfileField.FF_UID -> userProfile?.ffUid.orEmpty()
            CorrectableProfileField.FULL_NAME -> userProfile?.fullName.orEmpty()
            CorrectableProfileField.MOBILE_NUMBER -> userProfile?.mobileNumber.orEmpty()
        }
    }

    GamingCard(
        borderColor = AmberGold.copy(alpha = 0.45f),
        backgroundColor = CardSurface
    ) {
        Text(
            text = "REQUEST PROFILE DATA CORRECTION",
            color = AmberGold,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.6.sp
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Select a permitted profile field below. Protected records (wallet balance, winning balance, transaction status, admin role, payment approval status, tournament/match results, and referral reward history) are strictly server-controlled and cannot be edited here.",
            color = TextSecondary,
            fontSize = 11.5.sp,
            lineHeight = 16.5.sp
        )
        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "Select Field to Correct",
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CorrectableProfileField.entries.chunked(2).forEach { rowFields ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowFields.forEach { field ->
                        val isSelected = selectedField == field
                        Surface(
                            color = if (isSelected) AmberGold.copy(alpha = 0.2f) else ObsidianBg,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (isSelected) AmberGold else CardBorder),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    selectedField = field
                                    localError = null
                                }
                                .testTag("correction_field_${field.fieldKey}")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = field.displayLabel,
                                    color = if (isSelected) AmberGold else TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Current Value: ${currentValue.ifBlank { "Not set" }}",
            color = ElectricCyan,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = requestedValue,
            onValueChange = {
                requestedValue = it.take(100)
                localError = null
            },
            label = { Text("Corrected ${selectedField.displayLabel}") },
            singleLine = true,
            enabled = !isLoading,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AmberGold,
                unfocusedBorderColor = CardBorder,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("correction_new_value_input")
        )

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = reason,
            onValueChange = {
                reason = it.take(400)
                localError = null
            },
            label = { Text("Reason for Correction (Optional)") },
            minLines = 2,
            maxLines = 4,
            enabled = !isLoading,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AmberGold,
                unfocusedBorderColor = CardBorder,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("correction_reason_input")
        )

        if (!localError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = localError!!,
                color = CrimsonRed,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = {
                val trimmed = requestedValue.trim()
                when {
                    trimmed.isBlank() -> localError = "Please enter the corrected value."
                    trimmed == currentValue.trim() -> localError = "New value must differ from the current value."
                    selectedField == CorrectableProfileField.FF_UID && !Regex("^[0-9]{10,13}$").matches(trimmed) ->
                        localError = "Free Fire UID must be 10 to 13 numeric digits."
                    selectedField == CorrectableProfileField.MOBILE_NUMBER && !Regex("^[6-9][0-9]{9}$").matches(trimmed) ->
                        localError = "Mobile Number must be a valid 10-digit number."
                    else -> {
                        onSubmitCorrection(selectedField, currentValue, trimmed, reason.trim())
                        requestedValue = ""
                        reason = ""
                    }
                }
            },
            enabled = !isLoading && isOnline,
            colors = ButtonDefaults.buttonColors(containerColor = AmberGold, contentColor = ObsidianBg),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("submit_correction_request_btn")
        ) {
            if (isLoading) {
                CircularProgressIndicator(color = ObsidianBg, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            } else {
                Text("Submit Correction Request", fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
        }
    }

    DataRequestHistoryCard(
        title = "MY CORRECTION REQUESTS",
        requests = existingRequests,
        emptyText = "No profile correction requests submitted yet."
    )
}

@Composable
internal fun DeleteAccountSection(
    existingDeletionRequests: List<DataRequestRecord>,
    isLoading: Boolean,
    isOnline: Boolean,
    onSubmitDeletion: (password: String, reason: String) -> Unit,
    onSignOutNow: () -> Unit
) {
    val activeDeletion = existingDeletionRequests.firstOrNull { it.isActive }
    var understoodConsequences by remember { mutableStateOf(false) }
    var confirmWord by remember { mutableStateOf("") }
    var currentPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var deletionReason by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    GamingCard(
        borderColor = CrimsonRed.copy(alpha = 0.65f),
        backgroundColor = CrimsonRed.copy(alpha = 0.08f)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = "Account deletion warning",
                tint = CrimsonRed,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = "BEFORE YOU DELETE YOUR ACCOUNT",
                color = CrimsonRed,
                fontSize = 13.sp,
                fontWeight = FontWeight.Black
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "• Once processed by our server/admin workflow, your account will be permanently deactivated and you will lose access to matches, rankings, and referrals.\n" +
                "• Please withdraw any eligible winning balance before submitting a deletion request.\n" +
                "• Certain financial transaction, payment, anti-fraud, and statutory audit records must be retained as required by applicable law.\n" +
                "• To protect your account from unauthorized deletion, current password re-authentication is required.",
            color = TextPrimary,
            fontSize = 11.5.sp,
            lineHeight = 17.sp
        )
    }

    if (activeDeletion != null) {
        GamingCard(
            borderColor = AmberGold.copy(alpha = 0.6f),
            backgroundColor = CardSurface
        ) {
            Text(
                text = "ACCOUNT DELETION REQUEST SUBMITTED",
                color = AmberGold,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Black
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Request ID: ${activeDeletion.requestId}\nStatus: ${activeDeletion.parsedStatus.displayLabel}\nSubmitted: ${formatPrivacyTimestamp(activeDeletion.createdAt)}",
                color = TextSecondary,
                fontSize = 12.sp,
                lineHeight = 17.5.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onSignOutNow,
                border = BorderStroke(1.dp, CrimsonRed),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonRed),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("deletion_sign_out_now_btn")
            ) {
                Text("Sign Out & Clear Local Session", fontWeight = FontWeight.Bold)
            }
        }
    } else {
        GamingCard(
            borderColor = CardBorder,
            backgroundColor = CardSurface
        ) {
            Text(
                text = "CONFIRM & RE-AUTHENTICATE",
                color = TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Black
            )
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !isLoading) {
                        understoodConsequences = !understoodConsequences
                        localError = null
                    }
                    .testTag("delete_account_understand_row"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = understoodConsequences,
                    onCheckedChange = {
                        understoodConsequences = it
                        localError = null
                    },
                    enabled = !isLoading,
                    colors = CheckboxDefaults.colors(
                        checkedColor = CrimsonRed,
                        checkmarkColor = TextPrimary
                    ),
                    modifier = Modifier.testTag("delete_account_understand_checkbox")
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "I understand my account will be deactivated and certain financial/audit records may be retained as required by law.",
                    color = TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = confirmWord,
                onValueChange = {
                    confirmWord = it.uppercase(Locale.US).take(10)
                    localError = null
                },
                label = { Text("Type DELETE to confirm") },
                singleLine = true,
                enabled = !isLoading,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CrimsonRed,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("delete_account_confirm_input")
            )

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = currentPassword,
                onValueChange = {
                    currentPassword = it
                    localError = null
                },
                label = { Text("Current Account Password (Re-authentication)") },
                singleLine = true,
                enabled = !isLoading,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Toggle password visibility",
                            tint = TextSecondary
                        )
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CrimsonRed,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("delete_account_password_input")
            )

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = deletionReason,
                onValueChange = { deletionReason = it.take(400) },
                label = { Text("Reason for Leaving (Optional)") },
                minLines = 2,
                maxLines = 3,
                enabled = !isLoading,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CardBorder,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("delete_account_reason_input")
            )

            if (!localError.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = localError!!,
                    color = CrimsonRed,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = {
                    when {
                        !understoodConsequences ->
                            localError = "Please confirm that you understand the account deletion consequences."
                        confirmWord.trim() != "DELETE" ->
                            localError = "Please type DELETE in capital letters to confirm."
                        currentPassword.isBlank() ->
                            localError = "Please enter your current password to re-authenticate."
                        else -> {
                            onSubmitDeletion(currentPassword, deletionReason.trim())
                            currentPassword = ""
                            confirmWord = ""
                        }
                    }
                },
                enabled = !isLoading && isOnline,
                colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed, contentColor = TextPrimary),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("submit_delete_account_btn")
            ) {
                if (isLoading) {
                    CircularProgressIndicator(color = TextPrimary, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Verify & Request Account Deletion", fontWeight = FontWeight.Black, fontSize = 13.sp)
                }
            }
        }
    }

    DataRequestHistoryCard(
        title = "DELETION REQUEST STATUS",
        requests = existingDeletionRequests,
        emptyText = "No account deletion requests on file."
    )
}

@Composable
private fun DataRequestHistoryCard(
    title: String,
    requests: List<DataRequestRecord>,
    emptyText: String
) {
    GamingCard(
        borderColor = CardBorder,
        backgroundColor = CardSurface
    ) {
        Text(
            text = title,
            color = TextSecondary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(8.dp))

        if (requests.isEmpty()) {
            Text(text = emptyText, color = TextMuted, fontSize = 12.sp)
        } else {
            requests.forEachIndexed { idx, req ->
                if (idx > 0) HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 8.dp))
                val status = req.parsedStatus
                val badgeColor = when (status) {
                    DataRequestStatus.PENDING -> AmberGold
                    DataRequestStatus.PROCESSING -> ElectricCyan
                    DataRequestStatus.COMPLETED -> NeonGreen
                    DataRequestStatus.REJECTED -> CrimsonRed
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = req.parsedType.label,
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        color = badgeColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.55f))
                    ) {
                        Text(
                            text = status.displayLabel.uppercase(Locale.US),
                            color = badgeColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "ID: ${req.requestId} • Submitted: ${formatPrivacyTimestamp(req.createdAt)}",
                    color = TextMuted,
                    fontSize = 10.5.sp
                )
                if (req.requestedField.isNotBlank()) {
                    Text(
                        text = "Field: ${req.requestedField} → ${req.requestedValue}",
                        color = TextSecondary,
                        fontSize = 11.5.sp
                    )
                }
                if (req.completedAt != null) {
                    Text(
                        text = "Completed: ${formatPrivacyTimestamp(req.completedAt)}",
                        color = NeonGreen,
                        fontSize = 11.sp
                    )
                }
                if (req.adminNotes.isNotBlank()) {
                    Text(
                        text = "Note: ${req.adminNotes}",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun ConsentStatusPillRow(label: String, statusText: String, accent: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        Surface(
            color = accent.copy(alpha = 0.16f),
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
        ) {
            Text(
                text = statusText,
                color = accent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun PrivacyToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = TextSecondary,
                fontSize = 11.sp,
                lineHeight = 15.5.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ObsidianBg,
                checkedTrackColor = NeonGreen,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = ObsidianBg
            ),
            modifier = Modifier.testTag(testTag)
        )
    }
}
