package com.ayurust.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ayurust.data.model.TelegramLoginStep

/**
 * Login gate. The developer API credentials are entered once and encrypted by
 * [com.ayurust.app.security.SecretStore]; the phone/code/password screens map
 * one-to-one onto Rust's login state machine.
 */
@Composable
fun LoginScreen(
    state: LoginUiState,
    onSaveCredentials: (apiId: String, apiHash: String) -> Unit,
    onSendCode: (phone: String) -> Unit,
    onSubmitCode: (code: String) -> Unit,
    onSubmitPassword: (password: String) -> Unit,
    onResendCode: () -> Unit,
    onRetry: () -> Unit,
    onResetCredentials: () -> Unit,
) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("AyuRust", style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                "Telegram client with a Rust core",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))

            Card(modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when {
                        state.restoring -> {
                            CircularProgressIndicator(
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            )
                            Text(
                                "Restoring session…",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            )
                        }

                        state.needsCredentials -> CredentialsForm(
                            busy = state.busy || state.floodWaitSeconds > 0,
                            onSave = onSaveCredentials,
                        )

                        state.auth.step == TelegramLoginStep.AUTHORIZED -> {
                            Text("Signed in", style = MaterialTheme.typography.titleLarge)
                            Text(state.auth.me ?: "Telegram account")
                        }

                        state.auth.step == TelegramLoginStep.AWAITING_PASSWORD -> {
                            Text("Two-step verification", style = MaterialTheme.typography.titleLarge)
                            state.auth.passwordHint?.let {
                                Text("Hint: $it", style = MaterialTheme.typography.bodySmall)
                            }
                            PasswordForm(busy = state.busy || state.floodWaitSeconds > 0, onSubmit = onSubmitPassword)
                        }

                        state.auth.step == TelegramLoginStep.AWAITING_CODE -> {
                            Text("Enter the code", style = MaterialTheme.typography.titleLarge)
                            Text(
                                state.auth.phone ?: "Sent by Telegram",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            CodeForm(
                                busy = state.busy || state.floodWaitSeconds > 0,
                                onSubmit = onSubmitCode,
                                onResend = onResendCode,
                            )
                        }

                        else -> {
                            Text("Sign in", style = MaterialTheme.typography.titleLarge)
                            PhoneForm(busy = state.busy || state.floodWaitSeconds > 0, onSubmit = onSendCode)
                        }
                    }

                    state.floodWaitSeconds.takeIf { it > 0 }?.let { seconds ->
                        Text(
                            "Telegram rate limit: ${seconds}s remaining",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (state.busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                    }
                    state.error?.let { error ->
                        Text(
                            error,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            onClick = onRetry,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        ) {
                            Text("Retry")
                        }
                    }
                    if (!state.needsCredentials && state.auth.step != TelegramLoginStep.AUTHORIZED) {
                        TextButton(
                            onClick = onResetCredentials,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        ) {
                            Text("Change API credentials")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CredentialsForm(busy: Boolean, onSave: (String, String) -> Unit) {
    var apiId by remember { mutableStateOf("") }
    var apiHash by remember { mutableStateOf("") }
    Text(
        "Enter the api_id and api_hash from my.telegram.org. They are encrypted with Android Keystore.",
        style = MaterialTheme.typography.bodySmall,
    )
    OutlinedTextField(
        value = apiId,
        onValueChange = { apiId = it.filter(Char::isDigit) },
        label = { Text("API ID") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = apiHash,
        onValueChange = { apiHash = it.trim() },
        label = { Text("API hash") },
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = { onSave(apiId, apiHash) },
        enabled = !busy && apiId.isNotBlank() && apiHash.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Continue")
    }
}

@Composable
private fun PhoneForm(busy: Boolean, onSubmit: (String) -> Unit) {
    var phone by remember { mutableStateOf("+") }
    OutlinedTextField(
        value = phone,
        onValueChange = { phone = it },
        label = { Text("Phone number") },
        placeholder = { Text("+15551234567") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = { onSubmit(phone) },
        enabled = !busy && phone.length >= 8,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Send code")
    }
    Text(
        "AyuRust is an unofficial client. Your phone number, login code and " +
            "messages go directly to Telegram; nothing is sent to the developer.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun CodeForm(
    busy: Boolean,
    onSubmit: (String) -> Unit,
    onResend: () -> Unit,
) {
    var code by remember { mutableStateOf("") }
    OutlinedTextField(
        value = code,
        onValueChange = { code = it.filter(Char::isDigit).take(6) },
        label = { Text("Login code") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = { onSubmit(code) },
        enabled = !busy && code.length >= 4,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Sign in")
    }
    TextButton(
        onClick = onResend,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Resend code")
    }
}

@Composable
private fun PasswordForm(busy: Boolean, onSubmit: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text("Password") },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = { onSubmit(password) },
        enabled = !busy && password.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Sign in")
    }
}
