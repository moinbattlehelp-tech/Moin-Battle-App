package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.repository.AuthValidation
import com.example.ui.theme.*

/**
 * Compact 48.dp esports dark-navy input field so the full registration form
 * fits cleanly on a single mobile viewport while preserving accessibility touch targets.
 */
@Composable
internal fun CompactAuthField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    errorText: String? = null,
    trailingBadge: String? = null,
    trailingBadgeColor: Color = ElectricCyan,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    enabled: Boolean = true,
    testTag: String,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    var isFocused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val interactionSource = remember { MutableInteractionSource() }
    val hasError = !errorText.isNullOrBlank()
    val borderColor = when {
        hasError -> CrimsonRed
        isFocused -> NeonGreen
        else -> CardBorder
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (hasError) CrimsonRed.copy(alpha = 0.08f) else DarkSurface)
                .border(
                    width = if (isFocused || hasError) 1.5.dp else 1.dp,
                    color = borderColor,
                    shape = RoundedCornerShape(10.dp)
                )
                .clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = null
                ) {
                    focusRequester.requestFocus()
                }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (hasError) CrimsonRed else if (isFocused) NeonGreen else NeonGreen.copy(alpha = 0.8f),
                modifier = Modifier.size(18.dp)
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = TextSecondary.copy(alpha = 0.75f),
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = if (enabled) TextPrimary else TextSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    cursorBrush = SolidColor(NeonGreen),
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { isFocused = it.isFocused }
                        .testTag(testTag)
                )
            }
            if (!trailingBadge.isNullOrBlank()) {
                Text(
                    text = trailingBadge,
                    color = trailingBadgeColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            } else if (hasError) {
                Icon(
                    imageVector = Icons.Default.Error,
                    contentDescription = "Input error",
                    tint = CrimsonRed,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (hasError) {
            Text(
                text = errorText!!,
                color = Color(0xFFFCA5A5),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 14.sp,
                modifier = Modifier
                    .padding(start = 4.dp, top = 2.dp)
                    .testTag("${testTag}_error")
            )
        }
    }
}

/**
 * Compact 48.dp password field with Show/Hide eye toggle (48.dp touch target).
 */
@Composable
internal fun CompactAuthPasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    errorText: String? = null,
    visible: Boolean,
    onToggleVisibility: () -> Unit,
    imeAction: ImeAction,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    enabled: Boolean,
    fieldTag: String,
    toggleTag: String,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    var isFocused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val interactionSource = remember { MutableInteractionSource() }
    val hasError = !errorText.isNullOrBlank()
    val borderColor = when {
        hasError -> CrimsonRed
        isFocused -> NeonGreen
        else -> CardBorder
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (hasError) CrimsonRed.copy(alpha = 0.08f) else DarkSurface)
                .border(
                    width = if (isFocused || hasError) 1.5.dp else 1.dp,
                    color = borderColor,
                    shape = RoundedCornerShape(10.dp)
                )
                .clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = null
                ) {
                    focusRequester.requestFocus()
                }
                .padding(start = 12.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = if (hasError) CrimsonRed else if (isFocused) NeonGreen else NeonGreen.copy(alpha = 0.8f),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = TextSecondary.copy(alpha = 0.75f),
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = if (enabled) TextPrimary else TextSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    cursorBrush = SolidColor(NeonGreen),
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = imeAction
                    ),
                    keyboardActions = keyboardActions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { isFocused = it.isFocused }
                        .testTag(fieldTag)
                )
            }
            IconButton(
                onClick = onToggleVisibility,
                modifier = Modifier
                    .size(48.dp)
                    .testTag(toggleTag)
            ) {
                Icon(
                    imageVector = if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = if (visible) "Hide password" else "Show password",
                    tint = if (hasError) CrimsonRed else if (visible) NeonGreen else TextSecondary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
        if (hasError) {
            Text(
                text = errorText!!,
                color = Color(0xFFFCA5A5),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 14.sp,
                modifier = Modifier
                    .padding(start = 4.dp, top = 2.dp)
                    .testTag("${fieldTag}_error")
            )
        }
    }
}

@Composable
internal fun ForgotPasswordDialog(
    initialEmail: String,
    isLoading: Boolean,
    onSendResetLink: (email: String) -> Unit,
    onDismiss: () -> Unit
) {
    var resetEmailInput by remember(initialEmail) { mutableStateOf(initialEmail) }
    var resetLocalError by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = !isLoading) {
        onDismiss()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.74f))
            .clickable(
                enabled = !isLoading,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onDismiss() }
            .imePadding()
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(CardSurface)
                .border(1.dp, NeonGreen.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* consume clicks inside modal */ }
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Reset Password",
                color = TextPrimary,
                fontWeight = FontWeight.Black,
                fontSize = 18.sp
            )

            Text(
                text = "Enter your registered Gmail address and we will send you a password reset link.",
                color = TextSecondary,
                fontSize = 12.5.sp,
                lineHeight = 17.sp
            )

            CompactAuthField(
                value = resetEmailInput,
                onValueChange = {
                    resetEmailInput = it.trim()
                    resetLocalError = null
                },
                placeholder = "Registered Gmail (example@gmail.com)",
                leadingIcon = Icons.Default.Email,
                errorText = resetLocalError,
                enabled = !isLoading,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Done
                ),
                testTag = "forgot_password_email_input"
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDismiss,
                    enabled = !isLoading,
                    colors = ButtonDefaults.textButtonColors(contentColor = TextSecondary),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        val err = AuthValidation.validateLoginEmail(resetEmailInput)
                        if (err != null) {
                            resetLocalError = err
                        } else {
                            resetLocalError = null
                            onSendResetLink(resetEmailInput.trim())
                            onDismiss()
                        }
                    },
                    enabled = !isLoading,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonGreen,
                        contentColor = ObsidianBg
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("forgot_password_submit_button")
                ) {
                    Text(
                        text = "Send Reset Link",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun ProfileSetupDialog(
    initialEmail: String,
    onSaveProfile: (fullName: String, ffName: String, ffUid: String, phone: String, refCode: String) -> Unit
) {
    var fullName by remember { mutableStateOf("") }
    var ffName by remember { mutableStateOf("") }
    var ffUid by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var refCode by remember { mutableStateOf("") }
    var termsAccepted by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { /* Force completion */ },
        containerColor = CardSurface,
        title = {
            Column {
                Text(
                    text = "Player Registration",
                    color = TextPrimary,
                    fontWeight = FontWeight.Black,
                    fontSize = 20.sp
                )
                Text(
                    text = "Set up your Free Fire in-game credentials",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = fullName,
                    onValueChange = { fullName = it },
                    label = { Text("Full Legal Name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("full_name_input")
                )

                OutlinedTextField(
                    value = ffName,
                    onValueChange = { ffName = it },
                    label = { Text("Free Fire Player Name (IGN)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ff_name_input")
                )

                OutlinedTextField(
                    value = ffUid,
                    onValueChange = { ffUid = it.filter { ch -> ch.isDigit() }.take(13) },
                    label = { Text("Free Fire UID") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ff_uid_input")
                )

                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Mobile Number (for UPI/payouts)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonGreen,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("phone_input")
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Checkbox(
                        checked = termsAccepted,
                        onCheckedChange = { termsAccepted = it },
                        colors = CheckboxDefaults.colors(checkedColor = NeonGreen)
                    )
                    Text(
                        text = "I am 18+ and accept Fair Play & Anti-Cheat Rules",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        color = CrimsonRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val uidError = AuthValidation.validateFfUid(ffUid)
                    if (fullName.isBlank()) {
                        errorMessage = "Please enter your full legal name"
                    } else if (ffName.isBlank()) {
                        errorMessage = "Please enter your Free Fire in-game name"
                    } else if (uidError != null) {
                        errorMessage = uidError
                    } else if (!termsAccepted) {
                        errorMessage = "You must agree to the tournament rules"
                    } else {
                        errorMessage = null
                        onSaveProfile(fullName, ffName, ffUid, phone, refCode)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                modifier = Modifier.testTag("submit_profile_button")
            ) {
                Text("Complete & Enter", fontWeight = FontWeight.Bold)
            }
        }
    )
}
