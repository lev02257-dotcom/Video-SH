package com.videosho.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.videosho.app.data.ArenaModel

@Composable
fun ModelPickerDialog(
    currentModel: String,
    models: List<ArenaModel>,
    loading: Boolean,
    errorText: String?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onRefresh: () -> Unit,
    onCustomId: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var customId by remember { mutableStateOf("") }
    val filtered = if (query.isBlank()) {
        models
    } else {
        models.filter {
            it.id.contains(query, ignoreCase = true) ||
                (it.ownedBy?.contains(query, ignoreCase = true) == true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Выберите нейросеть") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Модели вашего ключа Arena",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onRefresh, enabled = !loading) {
                        if (loading) {
                            CircularProgressIndicator(strokeWidth = 2.dp)
                        } else {
                            Text("↻", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }

                if (errorText != null) {
                    Text(errorText, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Поиск модели") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(filtered, key = { it.id }) { model ->
                        val selected = model.id == currentModel
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(model.id) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = selected, onClick = { onSelect(model.id) })
                            Column(Modifier.weight(1f)) {
                                Text(
                                    model.id,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                                val sub = when {
                                    model.id == "arena-auto" -> "Автовыбор лучшей модели под задачу (рекомендуется для кода)"
                                    !model.ownedBy.isNullOrBlank() -> model.ownedBy
                                    else -> null
                                }
                                if (sub != null) {
                                    Text(
                                        sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    if (filtered.isEmpty()) {
                        item {
                            Text(
                                "Ничего не нашлось. Нажмите ↻, чтобы обновить список с сервера, или введите ID модели вручную ниже.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = customId,
                    onValueChange = { customId = it },
                    label = { Text("Свой ID модели (если нет в списке)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (customId.isNotBlank()) {
                    TextButton(
                        onClick = { onCustomId(customId.trim()) },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Использовать: ${customId.trim()}")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        }
    )
}
