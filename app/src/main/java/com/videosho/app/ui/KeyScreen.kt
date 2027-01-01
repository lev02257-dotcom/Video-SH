package com.videosho.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.videosho.app.data.ApiKeyStore
import com.videosho.app.data.ArenaApi
import com.videosho.app.viewmodel.ChatViewModel

@Composable
fun KeyScreen(viewModel: ChatViewModel) {
    val context = LocalContext.current
    var keyText by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    val checkState by viewModel.keyCheckState.collectAsState()

    val checking = checkState is ChatViewModel.KeyCheckState.Checking
    val error = checkState as? ChatViewModel.KeyCheckState.Error
    val plausible = ApiKeyStore.isPlausibleFormat(keyText)
    val showFormatHint = keyText.isNotBlank() && !plausible

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 40.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "▶  Video-SH",
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = "Видео, сгенерированное кодом",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Опишите ролик в чате — нейросеть напишет код анимации (JavaScript/canvas), " +
                "а приложение выполнит его на телефоне и соберёт настоящий MP4. Можно прикладывать " +
                "пример видео и музыку: биты музыки попадут в код, а сама музыка — в финальный файл.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text("Шаг 1. Возьмите API-ключ Arena", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            text = "Откройте страницу ключей, создайте ключ и скопируйте его. Он начинается с sk-arena-…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedButton(
            onClick = {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(ArenaApi.DASHBOARD_KEYS_URL))
                context.startActivity(intent)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Открыть platform.arena.ai/dashboard/keys")
        }

        Spacer(modifier = Modifier.height(2.dp))
        Text("Шаг 2. Вставьте ключ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = keyText,
            onValueChange = { keyText = it },
            label = { Text("API-ключ (sk-arena-…)") },
            placeholder = { Text("sk-arena-…") },
            singleLine = true,
            enabled = !checking,
            isError = showFormatHint || error != null,
            supportingText = {
                when {
                    showFormatHint -> Text("Ключ должен начинаться с sk-arena и не содержать пробелов")
                    else -> Text("Ключ хранится только на телефоне в зашифрованном виде (Android Keystore) и отправляется лишь на api.arena.ai")
                }
            },
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { showKey = !showKey }) {
                    Text(if (showKey) "Скрыть" else "Показать")
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        if (error != null) {
            Text(
                text = error.message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        Button(
            onClick = { viewModel.checkKey(keyText) },
            enabled = !checking && keyText.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            if (checking) {
                CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp), strokeWidth = 2.dp)
                Text("Проверяю ключ на api.arena.ai…")
            } else {
                Text("Продолжить — открыть новый чат")
            }
        }

        if (error != null && error.isNetwork) {
            TextButton(
                onClick = { viewModel.saveKeyWithoutCheck(keyText) },
                enabled = !checking,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text("Продолжить без проверки (ключ проверится при первом сообщении)")
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = "Спишется баланс вашего аккаунта Arena за запросы к моделям. " +
                    "Никогда не вставляйте ключ в публичные чаты и не делитесь им — если ключ засвечен, отзовите его на странице ключей и создайте новый.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
