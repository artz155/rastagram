package com.ayurust.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ayurust.app.security.AppLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-screen PIN gate shown instead of the app while [AppLock.locked] is set.
 * The dots fill as digits are typed; the check key submits the PIN once, so a
 * failed submission is one throttled attempt rather than one per partially
 * typed prefix. While a lockout is active the remaining time is shown and the
 * check key does nothing.
 */
@Composable
fun LockScreen(
    lock: AppLock,
    onUnlocked: () -> Unit,
    onBiometricUnlock: (() -> Unit)? = null,
) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var remainingMillis by remember { mutableLongStateOf(lock.remainingLockoutMillis()) }
    var busy by remember { mutableStateOf(false) }
    // Bumped for every submission; a result from an older attempt is ignored
    // even if it arrives after the PIN has been edited or the screen re-created.
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val strings = LocalUiStrings.current

    // Count down without blocking the frame. The effect restarts whenever the
    // submit handler records a new deadline.
    LaunchedEffect(remainingMillis) {
        while (remainingMillis > 0L) {
            delay(500L)
            remainingMillis = lock.remainingLockoutMillis()
        }
        // The countdown reached zero: the lockout message is no longer true.
        if (remainingMillis == 0L && error != null) error = null
    }

    val submit = {
        if (!busy) {
            val submitted = pin
            val current = ++attempt
            busy = true
            error = null
            scope.launch {
                val result = lock.verify(submitted)
                // The screen may have been disposed or another attempt started
                // while the KDF ran.
                if (current != attempt) return@launch
                busy = false
                pin = ""
                when (result) {
                    is AppLock.PinResult.Success -> {
                        lock.unlock()
                        onUnlocked()
                    }

                    is AppLock.PinResult.Wrong -> {
                        if (result.remainingMillis > 0L) {
                            remainingMillis = result.remainingMillis
                            error = formatPinLockout(strings, result.remainingMillis)
                        } else {
                            error = strings.wrongPinTryAgain
                        }
                    }

                    is AppLock.PinResult.Locked -> {
                        remainingMillis = result.remainingMillis
                        error = formatPinLockout(strings, result.remainingMillis)
                    }
                }
            }
        }
    }

    val locked = remainingMillis > 0L
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "AyuRust",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = when {
                    error != null -> error.orEmpty()
                    locked -> formatPinLockout(strings, remainingMillis)
                    else -> strings.enterYourPin
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (error != null || locked) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(8) { index ->
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .background(
                                color = if (index < pin.length) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                shape = CircleShape,
                            ),
                    )
                }
            }
            Spacer(Modifier.height(36.dp))
            Keypad(
                onDigit = { digit ->
                    if (!locked && !busy && pin.length < 8) pin += digit
                },
                onBackspace = { if (!locked && !busy && pin.isNotEmpty()) pin = pin.dropLast(1) },
                onSubmit = { if (pin.length >= 4) submit() },
            )
            onBiometricUnlock?.let { unlock ->
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = unlock) {
                    Text("Unlock with fingerprint")
                }
            }
        }
    }
}

@Composable
private fun Keypad(
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val rows = listOf(
        listOf('1', '2', '3'),
        listOf('4', '5', '6'),
        listOf('7', '8', '9'),
    )
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                row.forEach { digit ->
                    KeyButton(label = digit.toString()) { onDigit(digit) }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            IconButton(
                onClick = onSubmit,
                modifier = Modifier
                    .size(72.dp)
                    .semantics { contentDescription = strings.ok },
            ) {
                Text(
                    text = "\u2713",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            KeyButton(label = "0") { onDigit('0') }
            IconButton(onClick = onBackspace, modifier = Modifier.size(72.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Backspace,
                    contentDescription = strings.clear,
                )
            }
        }
    }
}

@Composable
private fun KeyButton(label: String, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(72.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
