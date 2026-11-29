package com.ayurust.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ayurust.app.ui.components.TelegramField
import com.ayurust.app.ui.components.TelegramPlaneLogo
import com.ayurust.app.ui.components.TelegramPrimaryButton
import com.ayurust.data.model.QrLoginCode
import com.ayurust.data.model.QrLoginStatus
import com.ayurust.data.model.TelegramLoginStep
import com.ayurust.ui.strings.LocalUiStrings
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** A slot the login screen may send the user back to. */
data class LoginAccountChoice(val slot: Int, val label: String)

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
    onStartQr: () -> Unit = {},
    onStopQr: () -> Unit = {},
    /** Non-null on a secondary slot, e.g. "Account 2". */
    accountLabel: String? = null,
    /** Other registered slots, offered when this slot is not signed in. */
    accountChoices: List<LoginAccountChoice> = emptyList(),
    onSwitchAccount: (Int) -> Unit = {},
) {
    val strings = LocalUiStrings.current
    var switchOpen by remember { mutableStateOf(false) }
    Scaffold(containerColor = MaterialTheme.colorScheme.surface) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 468.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                TelegramPlaneLogo()
                Spacer(Modifier.height(18.dp))
                Text("AyuRust", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    strings.loginSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                accountLabel?.let { label ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center,
                    )
                }
                if (accountLabel != null && accountChoices.isNotEmpty()) {
                    TextButton(onClick = { switchOpen = true }) {
                        Text(strings.switchAccount)
                    }
                }
                Spacer(Modifier.height(24.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when {
                        state.restoring -> {
                            CircularProgressIndicator(
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            )
                            Text(
                                strings.restoringSession,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            )
                        }

                        state.needsCredentials -> CredentialsForm(
                            busy = state.busy || state.floodWaitSeconds > 0,
                            onSave = onSaveCredentials,
                        )

                        state.auth.step == TelegramLoginStep.AUTHORIZED -> {
                            LoginStepTitle(strings.signedIn)
                            LoginStepCaption(state.auth.me ?: strings.telegramAccount)
                        }

                        state.auth.step == TelegramLoginStep.AWAITING_PASSWORD -> {
                            LoginStepTitle(strings.twoStepVerification)
                            state.auth.passwordHint?.let {
                                LoginStepCaption(strings.hint.format(it))
                            }
                            PasswordForm(busy = state.busy || state.floodWaitSeconds > 0, onSubmit = onSubmitPassword)
                        }

                        state.auth.step == TelegramLoginStep.AWAITING_CODE -> {
                            LoginStepTitle(strings.enterCode)
                            LoginStepCaption(state.auth.phone ?: strings.sentByTelegram)
                            CodeForm(
                                busy = state.busy || state.floodWaitSeconds > 0,
                                onSubmit = onSubmitCode,
                                onResend = onResendCode,
                            )
                        }

                        else -> {
                            if (state.qr != null || state.qrLoading) {
                                QrLoginPanel(
                                    code = state.qr?.code,
                                    status = state.qr?.status ?: QrLoginStatus.WAITING,
                                    loading = state.qrLoading,
                                    onUsePhone = onStopQr,
                                )
                            } else {
                                LoginStepTitle(strings.signIn)
                                PhoneForm(
                                    busy = state.busy || state.floodWaitSeconds > 0,
                                    onSubmit = onSendCode,
                                )
                                TextButton(
                                    onClick = onStartQr,
                                    enabled = !state.busy && state.floodWaitSeconds == 0,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(strings.qrLoginAction)
                                }
                            }
                        }
                    }

                    state.floodWaitSeconds.takeIf { it > 0 }?.let { seconds ->
                        Text(
                            strings.rateLimit.format(seconds),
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
                            Text(strings.retry)
                        }
                    }
                    if (!state.needsCredentials && state.auth.step != TelegramLoginStep.AUTHORIZED) {
                        TextButton(
                            onClick = onResetCredentials,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        ) {
                            Text(strings.changeApiCredentials)
                        }
                    }
                }
            }
        }
    }
    if (switchOpen) {
        AlertDialog(
            onDismissRequest = { switchOpen = false },
            title = { Text(strings.accounts) },
            text = {
                Column {
                    accountChoices.forEach { choice ->
                        TextButton(
                            onClick = {
                                switchOpen = false
                                onSwitchAccount(choice.slot)
                            },
                        ) { Text(choice.label) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { switchOpen = false }) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun LoginStepTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.headlineSmall,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun LoginStepCaption(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun CredentialsForm(busy: Boolean, onSave: (String, String) -> Unit) {
    var apiId by remember { mutableStateOf("") }
    var apiHash by remember { mutableStateOf("") }
    val strings = LocalUiStrings.current
    Text(
        strings.credentialsHint,
        style = MaterialTheme.typography.bodySmall,
    )
    TelegramField(
        value = apiId,
        onValueChange = { apiId = it.filter(Char::isDigit) },
        label = { Text(strings.apiId) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    TelegramField(
        value = apiHash,
        onValueChange = { apiHash = it.trim() },
        label = { Text(strings.apiHash) },
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    TelegramPrimaryButton(
        onClick = { onSave(apiId, apiHash) },
        enabled = !busy && apiId.isNotBlank() && apiHash.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(strings.continueAction)
    }
}

@Composable
private fun PhoneForm(busy: Boolean, onSubmit: (String) -> Unit) {
    var phone by remember { mutableStateOf("+") }
    val strings = LocalUiStrings.current
    TelegramField(
        value = phone,
        onValueChange = { phone = it },
        label = { Text(strings.phoneNumber) },
        placeholder = { Text(strings.phonePlaceholder) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    TelegramPrimaryButton(
        onClick = { onSubmit(phone) },
        enabled = !busy && phone.length >= 8,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(strings.sendCode)
    }
    Text(
        strings.loginDisclaimer,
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
    val strings = LocalUiStrings.current
    TelegramField(
        value = code,
        onValueChange = { code = it.filter(Char::isDigit).take(6) },
        label = { Text(strings.loginCode) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    TelegramPrimaryButton(
        onClick = { onSubmit(code) },
        enabled = !busy && code.length >= 4,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(strings.signIn)
    }
    TextButton(
        onClick = onResend,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(strings.resendCode)
    }
}

@Composable
private fun PasswordForm(busy: Boolean, onSubmit: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    val strings = LocalUiStrings.current
    TelegramField(
        value = password,
        onValueChange = { password = it },
        label = { Text(strings.password) },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    TelegramPrimaryButton(
        onClick = { onSubmit(password) },
        enabled = !busy && password.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(strings.signIn)
    }
}

/**
 * "Link desktop device" panel: the QR image comes from the same token Telegram
 * hands to the terminal tool, so the phone scans it exactly like Telegram Web.
 * The ViewModel repolls every two seconds and refreshes the code shortly before
 * it expires; this composable only renders the latest [code] and [status].
 */
@Composable
private fun QrLoginPanel(
    code: QrLoginCode?,
    status: QrLoginStatus,
    loading: Boolean,
    onUsePhone: () -> Unit,
) {
    val strings = LocalUiStrings.current
    LoginStepTitle(strings.qrLoginTitle)
    val url = code?.url?.takeIf { it.isNotBlank() }
    val image = remember(url) { url?.let { qrBitmap(it, QR_SIZE_PX) } }
    val drawable = image != null && QrLoginPolicy.canDraw(code, status)
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(260.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White)
                .padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (drawable && image != null) {
                Image(
                    bitmap = image,
                    contentDescription = strings.qrLoginTitle,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                CircularProgressIndicator()
            }
        }
    }
    val caption = when {
        status is QrLoginStatus.MIGRATE -> strings.qrLoginMigrating
        status == QrLoginStatus.EXPIRED -> strings.qrLoginExpired
        drawable -> strings.qrLoginHint
        loading -> strings.qrLoginHint
        else -> strings.qrLoginExpired
    }
    LoginStepCaption(caption)
    TextButton(onClick = onUsePhone, modifier = Modifier.fillMaxWidth()) {
        Text(strings.qrLoginUsePhone)
    }
}

private const val QR_SIZE_PX = 720

/** QR matrix to bitmap; null only when the encoder rejects the payload. */
private fun qrBitmap(text: String, sizePx: Int): ImageBitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.MARGIN to 1,
        EncodeHintType.CHARACTER_SET to "UTF-8",
    )
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        for (x in 0 until sizePx) {
            pixels[y * sizePx + x] =
                if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
    }
    android.graphics.Bitmap
        .createBitmap(pixels, sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
        .asImageBitmap()
}.getOrNull()
