package me.rerere.fawntavern.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.fawntavern.R
import me.rerere.fawntavern.ui.components.Space4
import me.rerere.fawntavern.ui.components.Space8

/**
 * 「想起」标签行（对应 cicatavern 的 recall-line）。
 *
 * 显示这一轮从记忆库里召回的条目：一条「✦ 想起」标记 + 每个条目的短标题。
 * 整行可点 → 打开记忆库（记忆与 RAG 页），那里能看全部记忆、钉住、删除。
 */
@Composable
internal fun RecallLine(
    tags: List<String>,
    onOpenMemory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tags.isEmpty()) return
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onOpenMemory)
            .padding(horizontal = Space4, vertical = Space4)
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space8),
    ) {
        Text(
            text = stringResource(R.string.recall_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        tags.forEach { tag ->
            Text(
                text = tag,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
                    .padding(horizontal = Space8, vertical = 2.dp),
            )
        }
    }
}
