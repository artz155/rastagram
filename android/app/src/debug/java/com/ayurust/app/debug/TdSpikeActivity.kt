package com.ayurust.app.debug

import android.app.ActivityManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ayurust.app.BuildConfig
import com.ayurust.app.debug.td.TdSpikeController
import com.ayurust.ui.theme.AyuTheme
import kotlinx.coroutines.delay

/**
 * Debug-only screen for the TDLib spike: proves login, chat list and text
 * sending through `libtdjson.so`, and shows the process memory so the cost of
 * the engine can be measured on a real device.
 */
class TdSpikeActivity : ComponentActivity() {

    private val controller by lazy { TdSpikeController(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AyuTheme {
                TdSpikeScreen(controller)
            }
        }
    }

    override fun onDestroy() {
        controller.stop()
        super.onDestroy()
    }
}

@Composable
private fun TdSpikeScreen(controller: TdSpikeController) {
    val state by controller.state.collectAsState()
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var memoryMb by remember { mutableLongStateOf(0L) }
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(Unit) {
        while (true) {
            memoryMb = processMemoryMb(context)
            delay(1_000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("TDLib spike", style = MaterialTheme.typography.titleLarge)
        Text(
            "версия: ${state.version ?: "—"} · RAM процесса: $memoryMb МБ" +
                (state.lastRoundTripMs?.let { " · RTT: $it мс" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(state.status, style = MaterialTheme.typography.titleSmall)
        state.fatal?.let { Text("ошибка: $it", color = MaterialTheme.colorScheme.error) }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { controller.start(BuildConfig.AYU_API_ID, BuildConfig.AYU_API_HASH) },
                enabled = !state.running,
            ) { Text("Старт") }
            Button(onClick = { controller.requestChats() }, enabled = state.ready) {
                Text("Чаты")
            }
            Button(onClick = { controller.stop() }, enabled = state.running) { Text("Стоп") }
        }

        if (state.needsPhone) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("+7…") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { controller.submitPhone(phone) }) { Text("OK") }
            }
        }
        if (state.needsCode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("Код") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { controller.submitCode(code) }) { Text("OK") }
            }
        }
        if (state.needsPassword) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Пароль 2FA") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { controller.submitPassword(password) }) { Text("OK") }
            }
        }

        Text("Чаты (${state.chats.size}) — нажми, чтобы отправить тест")
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(state.chats, key = { it.id }) { chat ->
                Text(
                    text = chat.title,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            controller.sendText(
                                chat.id,
                                "ayu spike ${System.currentTimeMillis()}",
                            )
                        }
                        .padding(vertical = 6.dp),
                )
            }
        }

        Text("Лог", style = MaterialTheme.typography.titleSmall)
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(state.log) { line ->
                Text(line, fontSize = 11.sp)
            }
        }
    }
}

private fun processMemoryMb(context: Context): Long {
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        ?: return 0
    val pid = android.os.Process.myPid()
    val pss = manager.getProcessMemoryInfo(intArrayOf(pid)).firstOrNull()?.totalPss ?: 0
    return pss / 1024L
}
