package me.rerere.fawntavern.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.fawntavern.R
import me.rerere.fawntavern.ui.components.Space12
import me.rerere.fawntavern.ui.components.Space16
import org.json.JSONObject

/**
 * 摘要扩展的会话状态：`summary` 是压缩后的剧情存档，`covered` 是已折叠到的消息下标。
 */
internal data class CompactionState(
    val summary: String = "",
    val covered: Int = 0,
    val chars: Int = 0,
) {
    val hasContent: Boolean get() = summary.isNotBlank()

    companion object {
        const val EXT_ID = "builtin.summarize"

        fun parse(blob: String?): CompactionState {
            if (blob.isNullOrBlank()) return CompactionState()
            return try {
                val o = JSONObject(blob)
                val summary = o.optString("summary")
                CompactionState(
                    summary = summary,
                    covered = o.optInt("covered", 0),
                    chars = summary.length,
                )
            } catch (_: Exception) {
                CompactionState()
            }
        }
    }
}

/**
 * 「已压缩上下文」提示条（对应 cicatavern 的 compaction-note）。
 *
 * 摘要把较早的对话折叠成一段存档后，模型在新上下文里接着写；用户需要知道
 * "前面的内容去哪了"、压缩了多少轮、存档多长 —— 否则会觉得角色失忆。
 * 点「查看 / 修改」可以展开存档原文。
 */
@Composable
internal fun CompactionNotice(
    state: CompactionState,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.hasContent) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f))
            .padding(horizontal = Space16, vertical = Space12),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.compaction_notice_fmt,
                    state.covered,
                    state.chars,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onExpand) {
                Text(stringResource(R.string.compaction_view_edit))
            }
        }
    }
}
