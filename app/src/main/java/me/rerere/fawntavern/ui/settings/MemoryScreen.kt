package me.rerere.fawntavern.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.fawntavern.R
import me.rerere.fawntavern.data.memory.MemoryRecord
import me.rerere.fawntavern.data.memory.MemorySettings
import me.rerere.fawntavern.data.memory.MemoryStore
import me.rerere.fawntavern.data.memory.MemoryType
import me.rerere.fawntavern.ui.components.AppTopBar
import me.rerere.fawntavern.ui.components.NumberField
import me.rerere.fawntavern.ui.components.SectionHeader
import me.rerere.fawntavern.ui.components.SliderField
import me.rerere.fawntavern.ui.components.SwitchField
import me.rerere.fawntavern.ui.components.Space16

/**
 * 记忆与 RAG 设置页：开关、召回条数/预算/阈值、自动抽取、语义通道，以及记忆库浏览（钉住/删除）。
 *
 * 设置集中在 [MemoryStore]（SharedPreferences），内置 Memory 扩展在生成时读取 —— 因此本页
 * 改完下一轮生成立即生效，不需要额外刷新动作。
 */
@Composable
fun MemoryScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(MemoryStore.settings) }
    val records by MemoryStore.observeRecords().collectAsState(emptyList())

    fun patch(transform: (MemorySettings) -> MemorySettings) {
        settings = transform(settings).clamping
        MemoryStore.updateSettings { settings }
    }

    val scrollState = rememberScrollState()
    Scaffold(
        topBar = { AppTopBar(stringResource(R.string.memory_title), onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = Space16)
                .verticalScroll(scrollState)
                .padding(top = Space16),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SwitchField(
                label = stringResource(R.string.memory_enable),
                checked = settings.enabled,
                onChange = { value -> patch { it.copy(enabled = value) } },
            )
            SwitchField(
                label = stringResource(R.string.memory_auto_extract),
                checked = settings.autoExtract,
                onChange = { value -> patch { it.copy(autoExtract = value) } },
            )
            SwitchField(
                label = stringResource(R.string.memory_extract_on_compact),
                checked = settings.extractOnCompact,
                onChange = { value -> patch { it.copy(extractOnCompact = value) } },
            )

            SectionHeader(stringResource(R.string.memory_section_recall))
            NumberField(
                label = stringResource(R.string.memory_rag_limit),
                value = settings.ragLimit.toFloat(),
                onChange = { value -> patch { it.copy(ragLimit = value.toInt()) } },
            )
            NumberField(
                label = stringResource(R.string.memory_token_budget),
                value = settings.tokenBudget.toFloat(),
                onChange = { value -> patch { it.copy(tokenBudget = value.toInt()) } },
            )
            SliderField(
                label = stringResource(R.string.memory_threshold),
                value = settings.similarityThreshold,
                min = 0f,
                max = 0.9f,
                onChange = { value -> patch { it.copy(similarityThreshold = value) } },
            )
            SwitchField(
                label = stringResource(R.string.memory_char_scope),
                checked = settings.charScoped,
                onChange = { value -> patch { it.copy(charScoped = value) } },
            )
            SwitchField(
                label = stringResource(R.string.memory_logging),
                checked = settings.logging,
                onChange = { value -> patch { it.copy(logging = value) } },
            )

            SectionHeader(stringResource(R.string.memory_section_extract))
            PlainField(
                label = stringResource(R.string.memory_extraction_model),
                value = settings.extractionModelId,
                onValueChange = { value -> patch { it.copy(extractionModelId = value.trim()) } },
            )
            SliderField(
                label = stringResource(R.string.memory_half_life),
                value = settings.episodicHalfLifeDays,
                min = 1f,
                max = 90f,
                onChange = { value -> patch { it.copy(episodicHalfLifeDays = value) } },
            )

            SectionHeader(stringResource(R.string.memory_section_vector))
            SwitchField(
                label = stringResource(R.string.memory_embedding_enable),
                checked = settings.embeddingEnabled,
                onChange = { value -> patch { it.copy(embeddingEnabled = value) } },
            )
            PlainField(
                label = stringResource(R.string.memory_embedding_model),
                value = settings.embeddingModel,
                onValueChange = { value -> patch { it.copy(embeddingModel = value.trim()) } },
            )

            Text(
                text = stringResource(R.string.memory_cache_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionHeader("${stringResource(R.string.memory_section_library)}（${records.size}）")
            HorizontalDivider()
            if (records.isEmpty()) {
                Text(
                    text = stringResource(R.string.memory_library_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                records.forEach { record ->
                    MemoryRow(
                        record = record,
                        onTogglePin = { scope.launch { MemoryStore.setPinned(record.id, it) } },
                        onDelete = { scope.launch { MemoryStore.delete(record.id) } },
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = {
                        scope.launch { MemoryStore.clear() }
                    },
                ) { Text(stringResource(R.string.memory_clear)) }
            }
            Spacer(Modifier)
        }
    }
}

@Composable
private fun MemoryRow(
    record: MemoryRecord,
    onTogglePin: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (record.type == MemoryType.FACT) {
                    stringResource(R.string.memory_fact)
                } else {
                    stringResource(R.string.memory_episodic)
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = " · " + record.charKey.ifBlank { stringResource(R.string.memory_global) },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onTogglePin(!record.pinned) }) {
                Text(
                    stringResource(
                        if (record.pinned) R.string.memory_unpin else R.string.memory_pin
                    )
                )
            }
            TextButton(onClick = onDelete) { Text(stringResource(R.string.memory_delete)) }
        }
        Text(
            text = record.content,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun PlainField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
